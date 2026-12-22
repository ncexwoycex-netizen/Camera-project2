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
 * Mode Potret: pisahkan orang dari latar (ML Kit), buramkan latar,
 * lalu gambar titik cahaya berbentuk sesuai gaya bokeh di area latar yang terang.
 */
object PortraitProcessor {

    private val segmenter by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
    }

    fun process(src: Bitmap, strength: Float, shape: BokehShape): Bitmap {
        val maxSide = 1600
        val scale = min(1f, maxSide / max(src.width, src.height).toFloat())
        val base: Bitmap =
            if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true)
            else src.copy(Bitmap.Config.ARGB_8888, true)
        val w = base.width
        val h = base.height

        val mask = try {
            Tasks.await(segmenter.process(InputImage.fromBitmap(base, 0)))
        } catch (e: Exception) {
            return base
        }
        val mw = mask.width
        val mh = mask.height
        val bb = mask.buffer
        bb.rewind()
        val mArr = FloatArray(mw * mh)
        for (i in mArr.indices) mArr[i] = bb.getFloat()

        fun maskAt(x: Int, y: Int): Float {
            val mx = (x * mw / w).coerceIn(0, mw - 1)
            val my = (y * mh / h).coerceIn(0, mh - 1)
            val m = mArr[my * mw + mx]
            // haluskan tepi
            val t = ((m - 0.2f) / 0.6f).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        val blurred = blur(base, strength)

        // titik cahaya di latar
        val canvas = Canvas(blurred)
        val step = max(8, max(w, h) / 48)
        val radius = step * (0.45f + 0.9f * strength)
        var count = 0
        var y = step / 2
        while (y < h && count < 700) {
            var x = step / 2
            while (x < w && count < 700) {
                if (maskAt(x, y) < 0.3f) {
                    val c = base.getPixel(x, y)
                    val luma = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
                    if (luma > 215f) {
                        val tangent = Math.toDegrees(
                            atan2((y - h / 2f).toDouble(), (x - w / 2f).toDouble())
                        ).toFloat() + 90f
                        drawShape(canvas, shape, x.toFloat(), y.toFloat(), radius, c, tangent)
                        count++
                    }
                }
                x += step
            }
            y += step
        }

        // gabungkan: orang tajam, latar buram
        val sharp = IntArray(w * h)
        val soft = IntArray(w * h)
        base.getPixels(sharp, 0, w, 0, 0, w, h)
        blurred.getPixels(soft, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (yy in 0 until h) {
            for (xx in 0 until w) {
                val i = yy * w + xx
                val m = maskAt(xx, yy)
                val a = sharp[i]
                val b = soft[i]
                val r = (Color.red(a) * m + Color.red(b) * (1f - m)).toInt()
                val g = (Color.green(a) * m + Color.green(b) * (1f - m)).toInt()
                val bl = (Color.blue(a) * m + Color.blue(b) * (1f - m)).toInt()
                out[i] = Color.rgb(r, g, bl)
            }
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    private fun blur(src: Bitmap, strength: Float): Bitmap {
        val k = (6 + strength * 34).toInt().coerceAtLeast(2)
        val sw = max(2, src.width / k)
        val sh = max(2, src.height / k)
        var cur = Bitmap.createScaledBitmap(src, sw, sh, true)
        while (cur.width < src.width) {
            val nw = min(src.width, cur.width * 2)
            val nh = min(src.height, cur.height * 2)
            cur = Bitmap.createScaledBitmap(cur, nw, nh, true)
        }
        if (cur.width != src.width || cur.height != src.height) {
            cur = Bitmap.createScaledBitmap(cur, src.width, src.height, true)
        }
        return cur.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun drawShape(c: Canvas, shape: BokehShape, cx: Float, cy: Float, r: Float, color: Int, tangent: Float) {
        val rgb = color and 0x00FFFFFF
        fun argb(a: Int) = (a shl 24) or rgb
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        when (shape) {
            BokehShape.Klasik -> {
                fill.color = argb(95)
                c.drawCircle(cx, cy, r, fill)
                line.color = argb(170)
                line.strokeWidth = r * 0.12f
                c.drawCircle(cx, cy, r * 0.94f, line)
            }
            BokehShape.Lembut -> {
                fill.color = argb(70)
                c.drawCircle(cx, cy, r, fill)
            }
            BokehShape.Cincin -> {
                fill.color = argb(30)
                c.drawCircle(cx, cy, r, fill)
                line.color = argb(200)
                line.strokeWidth = r * 0.25f
                c.drawCircle(cx, cy, r * 0.85f, line)
            }
            BokehShape.Kilau -> {
                fill.color = argb(80)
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
                fill.color = argb(95)
                c.drawOval(RectF(cx - r, cy - r * 0.55f, cx + r, cy + r * 0.55f), fill)
                c.restore()
            }
            BokehShape.Hati -> {
                fill.color = argb(130)
                c.drawPath(heart(cx, cy, r), fill)
            }
            BokehShape.Bintang -> {
                fill.color = argb(130)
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
