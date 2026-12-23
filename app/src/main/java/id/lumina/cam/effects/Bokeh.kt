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

// ------------------------------------------------------------------ pemisah subjek

/** Memisahkan subjek (orang, hewan, benda) dari latar; dipakai foto dan pratinjau langsung. */
internal object Subject {

    private val selfie by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
    }

    private val general by lazy {
        SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
        )
    }

    /** Topeng 0..1 berukuran w*h bitmap, atau null jika tidak ada subjek yang jelas. */
    fun mask(bmp: Bitmap, timeoutSec: Long): FloatArray? {
        val w = bmp.width
        val h = bmp.height
        val n = w * h

        // 1) subjek umum
        try {
            val res = Tasks.await(general.process(InputImage.fromBitmap(bmp, 0)), timeoutSec, TimeUnit.SECONDS)
            val buf = res.foregroundConfidenceMask
            if (buf != null && buf.capacity() >= n) {
                val arr = FloatArray(n)
                buf.rewind()
                buf.get(arr, 0, n)
                if (arr.average() > 0.02) return arr
            }
        } catch (e: Throwable) {
            // lanjut
        }

        // 2) cadangan: segmentasi selfie (khusus orang)
        try {
            val mask = Tasks.await(selfie.process(InputImage.fromBitmap(bmp, 0)), timeoutSec, TimeUnit.SECONDS)
            val mw = mask.width
            val mh = mask.height
            val bb = mask.buffer
            bb.rewind()
            val raw = FloatArray(mw * mh)
            for (i in raw.indices) raw[i] = bb.getFloat()
            if (raw.average() > 0.02) {
                val arr = FloatArray(n)
                for (y in 0 until h) {
                    val my = (y * mh / h).coerceIn(0, mh - 1)
                    for (x in 0 until w) {
                        val mx = (x * mw / w).coerceIn(0, mw - 1)
                        arr[y * w + x] = raw[my * mw + mx]
                    }
                }
                return arr
            }
        } catch (e: Throwable) {
            // lanjut
        }
        return null
    }

    /** Cadangan terakhir: fokus elips di tengah. */
    fun fallbackMask(w: Int, h: Int): FloatArray {
        val arr = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - w / 2f) / (w * 0.32f)
                val dy = (y - h * 0.52f) / (h * 0.30f)
                arr[y * w + x] = (1.6f - (dx * dx + dy * dy)).coerceIn(0f, 1f)
            }
        }
        return arr
    }
}

// ------------------------------------------------------------------ alat bantu

private fun luma(p: Int): Float =
    0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255)

private fun smooth01(v: Float): Float {
    val t = ((v - 0.25f) / 0.5f).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun bilerp(a: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
    val xc = x.coerceIn(0f, w - 1f)
    val yc = y.coerceIn(0f, h - 1f)
    val x0 = xc.toInt()
    val y0 = yc.toInt()
    val x1 = min(x0 + 1, w - 1)
    val y1 = min(y0 + 1, h - 1)
    val tx = xc - x0
    val ty = yc - y0
    val top = a[y0 * w + x0] * (1f - tx) + a[y0 * w + x1] * tx
    val bot = a[y1 * w + x0] * (1f - tx) + a[y1 * w + x1] * tx
    return top * (1f - ty) + bot * ty
}

/** Rata-rata kotak (tepi diperpanjang), dua arah. */
private fun boxMean(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
    val tmp = FloatArray(w * h)
    val out = FloatArray(w * h)
    val div = (2 * r + 1).toFloat()
    for (y in 0 until h) {
        val row = y * w
        var s = 0f
        for (i in -r..r) s += src[row + i.coerceIn(0, w - 1)]
        for (x in 0 until w) {
            tmp[row + x] = s / div
            s += src[row + (x + r + 1).coerceAtMost(w - 1)] - src[row + (x - r).coerceAtLeast(0)]
        }
    }
    for (x in 0 until w) {
        var s = 0f
        for (i in -r..r) s += tmp[i.coerceIn(0, h - 1) * w + x]
        for (y in 0 until h) {
            out[y * w + x] = s / div
            s += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x]
        }
    }
    return out
}

/** Tiga kali blur kotak, hampir sama dengan blur gaussian. */
private fun blur3(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
    var a = src
    repeat(3) { a = boxMean(a, w, h, r) }
    return a
}

/** Guided filter: haluskan topeng mengikuti tepi gambar sehingga potongannya rapi. */
private fun guided(g: FloatArray, p: FloatArray, w: Int, h: Int, r: Int, eps: Float): FloatArray {
    val n = w * h
    val mI = boxMean(g, w, h, r)
    val mP = boxMean(p, w, h, r)
    val mII = boxMean(FloatArray(n) { g[it] * g[it] }, w, h, r)
    val mIP = boxMean(FloatArray(n) { g[it] * p[it] }, w, h, r)
    val a = FloatArray(n)
    val b = FloatArray(n)
    for (i in 0 until n) {
        val varI = mII[i] - mI[i] * mI[i]
        val cov = mIP[i] - mI[i] * mP[i]
        a[i] = cov / (varI + eps)
        b[i] = mP[i] - a[i] * mI[i]
    }
    val mA = boxMean(a, w, h, r)
    val mB = boxMean(b, w, h, r)
    return FloatArray(n) { (mA[it] * g[it] + mB[it]).coerceIn(0f, 1f) }
}

private fun boxBlurInt(src: IntArray, w: Int, h: Int, r: Int): IntArray {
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

// ------------------------------------------------------------------ foto potret

/**
 * Mode Potret (pengolahan setelah foto):
 * 1. pisahkan subjek dari latar, lalu haluskan tepinya mengikuti tepi gambar (guided filter),
 * 2. buramkan latar HANYA dari piksel latar sehingga tidak ada lingkaran putih di tepi subjek,
 * 3. blur makin kuat makin jauh dari subjek (kesan kedalaman),
 * 4. tambahkan titik cahaya bokeh sesuai gaya yang dipilih,
 * 5. pertajam subjek dan gabungkan.
 */
object PortraitProcessor {

    fun process(src: Bitmap, strength: Float, shape: BokehShape): Bitmap {
        val maxSide = 2048
        val scale = min(1f, maxSide / max(src.width, src.height).toFloat())
        val base: Bitmap =
            if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true)
            else src.copy(Bitmap.Config.ARGB_8888, true)
        val w = base.width
        val h = base.height
        val n = w * h
        val sharp = IntArray(n)
        base.getPixels(sharp, 0, w, 0, 0, w, h)

        // 1) topeng pada resolusi kecil, dirapikan mengikuti tepi gambar
        val ms = min(1f, 768f / max(w, h).toFloat())
        val mw = max(2, (w * ms).toInt())
        val mh = max(2, (h * ms).toInt())
        val small = Bitmap.createScaledBitmap(base, mw, mh, true)
        var mask = Subject.mask(small, 25) ?: Subject.fallbackMask(mw, mh)
        val sp = IntArray(mw * mh)
        small.getPixels(sp, 0, mw, 0, 0, mw, mh)
        val guide = FloatArray(mw * mh) { luma(sp[it]) / 255f }
        mask = guided(guide, mask, mw, mh, max(3, max(mw, mh) / 70), 0.0015f)
        for (i in mask.indices) mask[i] = smooth01(mask[i])

        // 2) bahan blur pada resolusi 1/3
        val d = 3
        val dw = max(2, w / d)
        val dh = max(2, h / d)
        val dn = dw * dh
        val cr = FloatArray(dn)
        val cg = FloatArray(dn)
        val cb = FloatArray(dn)
        val mds = FloatArray(dn)
        for (y in 0 until dh) {
            for (x in 0 until dw) {
                var sr = 0f
                var sg = 0f
                var sb = 0f
                var c = 0
                val x0 = x * d
                val y0 = y * d
                for (yy in y0 until min(h, y0 + d)) {
                    for (xx in x0 until min(w, x0 + d)) {
                        val p = sharp[yy * w + xx]
                        sr += ((p shr 16) and 255)
                        sg += ((p shr 8) and 255)
                        sb += (p and 255)
                        c++
                    }
                }
                val i = y * dw + x
                cr[i] = sr / c
                cg[i] = sg / c
                cb[i] = sb / c
                mds[i] = bilerp(mask, mw, mh, (x + 0.5f) / dw * mw - 0.5f, (y + 0.5f) / dh * mh - 0.5f)
            }
        }
        val wb = FloatArray(dn) { val v = 1f - mds[it]; v * v }
        val pr = FloatArray(dn) { cr[it] * wb[it] }
        val pg = FloatArray(dn) { cg[it] * wb[it] }
        val pb = FloatArray(dn) { cb[it] * wb[it] }

        val dim = max(dw, dh)
        val r1 = max(2, (dim * (0.003f + 0.016f * strength)).toInt())
        val r2 = r1 * 2
        val fbR = blur3(cr, dw, dh, r2)
        val fbG = blur3(cg, dw, dh, r2)
        val fbB = blur3(cb, dw, dh, r2)

        fun normBlur(r: Int): Array<FloatArray> {
            val bw = blur3(wb, dw, dh, r)
            val br = blur3(pr, dw, dh, r)
            val bg = blur3(pg, dw, dh, r)
            val bbl = blur3(pb, dw, dh, r)
            val oR = FloatArray(dn)
            val oG = FloatArray(dn)
            val oB = FloatArray(dn)
            for (i in 0 until dn) {
                if (bw[i] > 0.03f) {
                    oR[i] = br[i] / bw[i]
                    oG[i] = bg[i] / bw[i]
                    oB[i] = bbl[i] / bw[i]
                } else {
                    oR[i] = fbR[i]
                    oG[i] = fbG[i]
                    oB[i] = fbB[i]
                }
            }
            return arrayOf(oR, oG, oB)
        }

        val near = normBlur(r1)
        val far = normBlur(r2)
        val mBlur = blur3(mds, dw, dh, max(2, r2 * 2))
        val bgR = FloatArray(dn)
        val bgG = FloatArray(dn)
        val bgB = FloatArray(dn)
        for (i in 0 until dn) {
            val t0 = (1f - min(1f, mBlur[i] * 2.2f)).coerceIn(0f, 1f)
            val t = t0 * t0 * (3f - 2f * t0)
            bgR[i] = near[0][i] * (1f - t) + far[0][i] * t
            bgG[i] = near[1][i] * (1f - t) + far[1][i] * t
            bgB[i] = near[2][i] * (1f - t) + far[2][i] * t
        }

        // 3) titik cahaya bokeh pada lapisan terpisah
        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(layer)
        val step = max(10, max(w, h) / 48)
        val rad = step * (0.45f + 0.9f * strength)
        var count = 0
        var cy = 0
        while (cy < h && count < 600) {
            var cx = 0
            while (cx < w && count < 600) {
                var bestL = 0f
                var bx = -1
                var by = -1
                for (j in 0..2) {
                    for (i in 0..2) {
                        val x = min(w - 1, cx + (i * step) / 3 + step / 6)
                        val y = min(h - 1, cy + (j * step) / 3 + step / 6)
                        val l = luma(sharp[y * w + x])
                        if (l > bestL && bilerp(mask, mw, mh, x.toFloat() * mw / w, y.toFloat() * mh / h) < 0.3f) {
                            bestL = l
                            bx = x
                            by = y
                        }
                    }
                }
                if (bx >= 0 && bestL > 205f) {
                    val tangent = Math.toDegrees(
                        atan2((by - h / 2f).toDouble(), (bx - w / 2f).toDouble())
                    ).toFloat() + 90f
                    drawShape(canvas, shape, bx.toFloat(), by.toFloat(), rad, sharp[by * w + bx], tangent)
                    count++
                }
                cx += step
            }
            cy += step
        }
        val layerPx = IntArray(n)
        layer.getPixels(layerPx, 0, w, 0, 0, w, h)

        // 4) gabungkan: latar buram + bokeh, subjek dipertajam
        val soft = boxBlurInt(sharp, w, h, 2)
        val darken = 1f - 0.05f * strength
        val out = IntArray(n)
        for (y in 0 until h) {
            val fy = (y + 0.5f) / h * dh - 0.5f
            val my = y.toFloat() * mh / h
            for (x in 0 until w) {
                val i = y * w + x
                val m = bilerp(mask, mw, mh, x.toFloat() * mw / w, my)
                val fx = (x + 0.5f) / w * dw - 0.5f
                var br = bilerp(bgR, dw, dh, fx, fy)
                var bgn = bilerp(bgG, dw, dh, fx, fy)
                var bbl = bilerp(bgB, dw, dh, fx, fy)
                val lp = layerPx[i]
                val la = lp ushr 24
                if (la > 0) {
                    val a = la / 255f
                    br = 255f - (255f - br) * (255f - ((lp shr 16) and 255) * a) / 255f
                    bgn = 255f - (255f - bgn) * (255f - ((lp shr 8) and 255) * a) / 255f
                    bbl = 255f - (255f - bbl) * (255f - (lp and 255) * a) / 255f
                }
                br *= darken
                bgn *= darken
                bbl *= darken

                val s = sharp[i]
                val sb = soft[i]
                val fr = (((s shr 16) and 255) + 0.55f * (((s shr 16) and 255) - ((sb shr 16) and 255))).coerceIn(0f, 255f)
                val fg = (((s shr 8) and 255) + 0.55f * (((s shr 8) and 255) - ((sb shr 8) and 255))).coerceIn(0f, 255f)
                val fb = ((s and 255) + 0.55f * ((s and 255) - (sb and 255))).coerceIn(0f, 255f)

                val rr = (fr * m + br * (1f - m)).toInt().coerceIn(0, 255)
                val gg = (fg * m + bgn * (1f - m)).toInt().coerceIn(0, 255)
                val bb = (fb * m + bbl * (1f - m)).toInt().coerceIn(0, 255)
                out[i] = Color.rgb(rr, gg, bb)
            }
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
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

// ------------------------------------------------------------------ bokeh langsung di pratinjau

/**
 * Bokeh langsung: dari bingkai pratinjau dibuat lapisan latar buram (piksel subjek transparan)
 * yang ditumpuk di atas pratinjau asli, sehingga subjek tetap tajam dan latar buram saat membidik.
 */
object LiveBokeh {
    private var prev: FloatArray? = null
    private var pw = 0
    private var ph = 0

    fun render(frame: Bitmap, strength: Float): Bitmap {
        val w = 224
        val h = max(2, (w * frame.height / frame.width.toFloat()).toInt())
        val n = w * h
        val small = Bitmap.createScaledBitmap(frame, w, h, true)

        val mask = Subject.mask(small, 3) ?: Subject.fallbackMask(w, h)
        val p = prev
        if (p != null && pw == w && ph == h) {
            for (i in 0 until n) mask[i] = 0.5f * p[i] + 0.5f * mask[i]
        }
        prev = mask.copyOf()
        pw = w
        ph = h

        val px = IntArray(n)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val cr = FloatArray(n) { ((px[it] shr 16) and 255).toFloat() }
        val cg = FloatArray(n) { ((px[it] shr 8) and 255).toFloat() }
        val cb = FloatArray(n) { (px[it] and 255).toFloat() }
        val wb = FloatArray(n) { val v = 1f - smooth01(mask[it]); v * v }
        val r = max(2, (w * (0.012f + 0.05f * strength)).toInt())
        val bw = blur3(wb, w, h, r)
        val br = blur3(FloatArray(n) { cr[it] * wb[it] }, w, h, r)
        val bg = blur3(FloatArray(n) { cg[it] * wb[it] }, w, h, r)
        val bbl = blur3(FloatArray(n) { cb[it] * wb[it] }, w, h, r)
        val fr = blur3(cr, w, h, r)
        val fg = blur3(cg, w, h, r)
        val fb = blur3(cb, w, h, r)

        val out = IntArray(n)
        for (i in 0 until n) {
            val m = smooth01(mask[i])
            val rr: Float
            val gg: Float
            val bb: Float
            if (bw[i] > 0.03f) {
                rr = br[i] / bw[i]
                gg = bg[i] / bw[i]
                bb = bbl[i] / bw[i]
            } else {
                rr = fr[i]
                gg = fg[i]
                bb = fb[i]
            }
            val a = ((1f - m) * 255f).toInt().coerceIn(0, 255)
            out[i] = (a shl 24) or
                (rr.coerceIn(0f, 255f).toInt() shl 16) or
                (gg.coerceIn(0f, 255f).toInt() shl 8) or
                bb.coerceIn(0f, 255f).toInt()
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }
}
