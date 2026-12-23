package id.lumina.cam.effects

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Bentuk titik cahaya bokeh (nama orisinal). */
enum class BokehShape(val label: String) {
    Klasik("Klasik"),
    Lembut("Lembut"),
    Kilau("Kilau"),
    Cincin("Cincin"),
    Pusaran("Pusaran"),
    Hati("Hati"),
    Bintang("Bintang"),
}

data class PortraitCfg(val shape: BokehShape, val strength: Float)

/**
 * Mode Potret:
 * 1. pisahkan subjek (orang, hewan, benda) dari latar,
 * 2. buramkan latar dengan blur halus,
 * 3. gambar titik cahaya berbentuk sesuai gaya bokeh pada area latar yang terang,
 * 4. gabungkan kembali.
 */
object PortraitProcessor {

    private val selfie by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
    }

    fun process(src: Bitmap, strength: Float, shape: BokehShape): Bitmap {
        val maxSide = 1280
        val scale = min(1f, maxSide / max(src.width, src.height).toFloat())
        val base: Bitmap =
            if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true)
            else src.copy(Bitmap.Config.ARGB_8888, true)
        val w = base.width
        val h = base.height
        val n = w * h
        val sharp = IntArray(n)
        base.getPixels(sharp, 0, w, 0, 0, w, h)

        // topeng subjek, tepinya dihaluskan agar tidak bergerigi
        val raw = subjectMask(base)
        var fm = IntArray(n) {
            val v = (raw[it].coerceIn(0f, 1f) * 255f).toInt()
            (255 shl 24) or (v shl 16) or (v shl 8) or v
        }
        val featherR = max(2, max(w, h) / 220)
        repeat(2) { fm = boxBlur(fm, w, h, featherR) }
        val m = FloatArray(n) {
            val t = (((fm[it] and 255) / 255f) - 0.15f) / 0.7f
            val c = t.coerceIn(0f, 1f)
            c * c * (3f - 2f * c)
        }

        // latar buram (3 kali blur kotak = hampir sama dengan blur gaussian)
        val radius = max(3, (max(w, h) * (0.004f + 0.022f * strength)).toInt())
        var soft = sharp
        repeat(3) { soft = boxBlur(soft, w, h, radius) }
        val softBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        softBmp.setPixels(soft, 0, w, 0, 0, w, h)

        // titik cahaya bokeh di latar
        val canvas = Canvas(softBmp)
        val step = max(10, max(w, h) / 45)
        val r = step * (0.45f + 0.9f * strength)
        var count = 0
        var cy = 0
        while (cy < h && count < 500) {
            var cx = 0
            while (cx < w && count < 500) {
                var bestL = 0f
                var bx = -1
                var by = -1
                for (j in 0..2) for (i in 0..2) {
                    val x = min(w - 1, cx + (i * step) / 3 + step / 6)
                    val y = min(h - 1, cy + (j * step) / 3 + step / 6)
                    val p = sharp[y * w + x]
                    val l = 0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)
                    if (l > bestL && m[y * w + x] < 0.3f) {
                        bestL = l
                        bx = x
                        by = y
                    }
                }
                if (bx >= 0 && bestL > 205f) {
                    val tangent = Math.toDegrees(
                        atan2((by - h / 2f).toDouble(), (bx - w / 2f).toDouble())
                    ).toFloat() + 90f
                    drawShape(canvas, shape, bx.toFloat(), by.toFloat(), r, sharp[by * w + bx], tangent)
                    count++
                }
                cx += step
            }
            cy += step
        }
        val withBokeh = IntArray(n)
        softBmp.getPixels(withBokeh, 0, w, 0, 0, w, h)

        // gabungkan: subjek tajam, latar buram
        val out = IntArray(n)
        for (i in 0 until n) {
            val a = sharp[i]
            val b = withBokeh[i]
            val mm = m[i]
            val rr = (Color.red(a) * mm + Color.red(b) * (1f - mm)).toInt()
            val gg = (Color.green(a) * mm + Color.green(b) * (1f - mm)).toInt()
            val bl = (Color.blue(a) * mm + Color.blue(b) * (1f - mm)).toInt()
            out[i] = Color.rgb(rr, gg, bl)
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    /** Topeng subjek 0..1 berukuran w*h. Mencoba beberapa cara, terakhir fokus elips di tengah. */
    private fun subjectMask(bmp: Bitmap): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val n = w * h

        // 1) subjek umum: orang, hewan, benda
        try {
            val opts = SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
            val res = Tasks.await(
                SubjectSegmentation.getClient(opts).process(InputImage.fromBitmap(bmp, 0)),
                25, TimeUnit.SECONDS
            )
            val buf = res.foregroundConfidenceMask
            if (buf != null && buf.capacity() >= n) {
                val arr = FloatArray(n)
                buf.rewind()
                buf.get(arr, 0, n)
                if (arr.average() > 0.02) return arr
            }
        } catch (e: Throwable) {
            // lanjut ke cara berikutnya
        }

        // 2) cadangan: segmentasi selfie (khusus orang)
        try {
            val mask = Tasks.await(selfie.process(InputImage.fromBitmap(bmp, 0)), 15, TimeUnit.SECONDS)
            val mw = mask.width
            val mh = mask.height
            val bb = mask.buffer
            bb.rewind()
            val rawM = FloatArray(mw * mh)
            for (i in rawM.indices) rawM[i] = bb.getFloat()
            if (rawM.average() > 0.02) {
                val arr = FloatArray(n)
                for (y in 0 until h) {
                    val my = (y * mh / h).coerceIn(0, mh - 1)
                    for (x in 0 until w) {
                        val mx = (x * mw / w).coerceIn(0, mw - 1)
                        arr[y * w + x] = rawM[my * mw + mx]
                    }
                }
                return arr
            }
        } catch (e: Throwable) {
            // lanjut
        }

        // 3) cadangan terakhir: fokus elips di tengah
        val arr = FloatArray(n)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - w / 2f) / (w * 0.32f)
                val dy = (y - h * 0.52f) / (h * 0.30f)
                arr[y * w + x] = (1.6f - (dx * dx + dy * dy)).coerceIn(0f, 1f)
            }
        }
        return arr
    }

    private fun boxBlur(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = src[row + i.coerceIn(0, w - 1)]
                sr += (p shr 16) and 255
                sg += (p shr 8) and 255
                sb += p and 255
            }
            for (x in 0 until w) {
                tmp[row + x] = (255 shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = src[row + (x + r + 1).coerceAtMost(w - 1)]
                val sub = src[row + (x - r).coerceAtLeast(0)]
                sr += ((add shr 16) and 255) - ((sub shr 16) and 255)
                sg += ((add shr 8) and 255) - ((sub shr 8) and 255)
                sb += (add and 255) - (sub and 255)
            }
        }
        for (x in 0 until w) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = tmp[i.coerceIn(0, h - 1) * w + x]
                sr += (p shr 16) and 255
                sg += (p shr 8) and 255
                sb += p and 255
            }
            for (y in 0 until h) {
                out[y * w + x] = (255 shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = tmp[(y + r + 1).coerceAtMost(h - 1) * w + x]
                val sub = tmp[(y - r).coerceAtLeast(0) * w + x]
                sr += ((add shr 16) and 255) - ((sub shr 16) and 255)
                sg += ((add shr 8) and 255) - ((sub shr 8) and 255)
                sb += (add and 255) - (sub and 255)
            }
        }
        return out
    }

    private fun drawShape(c: Canvas, shape: BokehShape, cx: Float, cy: Float, r: Float, color: Int, tangent: Float) {
        val rgb = color and 0x00FFFFFF
        fun argb(a: Int) = (a shl 24) or rgb
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        when (shape) {
            BokehShape.Klasik -> {
                fill.color = argb(110)
                c.drawCircle(cx, cy, r, fill)
                line.color = argb(190)
                line.strokeWidth = r * 0.12f
                c.drawCircle(cx, cy, r * 0.94f, line)
            }
            BokehShape.Lembut -> {
                fill.color = argb(90)
                c.drawCircle(cx, cy, r, fill)
            }
            BokehShape.Cincin -> {
                fill.color = argb(35)
                c.drawCircle(cx, cy, r, fill)
                line.color = argb(210)
                line.strokeWidth = r * 0.25f
                c.drawCircle(cx, cy, r * 0.85f, line)
            }
            BokehShape.Kilau -> {
                fill.color = argb(95)
                c.drawCircle(cx, cy, r * 0.8f, fill)
                line.color = Color.argb(150, 255, 244, 214)
                line.strokeWidth = r * 0.08f
                c.drawLine(cx - r * 1.6f, cy, cx + r * 1.6f, cy, line)
                fill.color = Color.argb(170, 255, 247, 224)
                c.drawPath(sparkle(cx, cy, r), fill)
            }
            BokehShape.Pusaran -> {
                c.save()
                c.rotate(tangent, cx, cy)
                fill.color = argb(110)
                c.drawOval(RectF(cx - r, cy - r * 0.55f, cx + r, cy + r * 0.55f), fill)
                c.restore()
            }
            BokehShape.Hati -> {
                fill.color = argb(150)
                c.drawPath(heart(cx, cy, r), fill)
            }
            BokehShape.Bintang -> {
                fill.color = argb(150)
                c.drawPath(star(cx, cy, r), fill)
            }
        }
    }

    private fun heart(cx: Float, cy: Float, r: Float): Path = Path().apply {
        moveTo(cx, cy + r * 0.9f)
        cubicTo(cx - r * 1.3f, cy + r * 0.1f, cx - r * 0.9f, cy - r * 0.9f, cx, cy - r * 0.35f)
        cubicTo(cx + r * 0.9f, cy - r * 0.9f, cx + r * 1.3f, cy + r * 0.1f, cx, cy + r * 0.9f)
        close()
    }

    private fun star(cx: Float, cy: Float, r: Float): Path = Path().apply {
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else r * 0.45f
            val ang = (-90.0 + i * 36.0) * PI / 180.0
            val px = cx + (rad * cos(ang)).toFloat()
            val py = cy + (rad * sin(ang)).toFloat()
            if (i == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }

    private fun sparkle(cx: Float, cy: Float, r: Float): Path = Path().apply {
        moveTo(cx, cy - r * 1.6f)
        lineTo(cx + r * 0.25f, cy - r * 0.25f)
        lineTo(cx + r * 1.6f, cy)
        lineTo(cx + r * 0.25f, cy + r * 0.25f)
        lineTo(cx, cy + r * 1.6f)
        lineTo(cx - r * 0.25f, cy + r * 0.25f)
        lineTo(cx - r * 1.6f, cy)
        lineTo(cx - r * 0.25f, cy - r * 0.25f)
        close()
    }
}
