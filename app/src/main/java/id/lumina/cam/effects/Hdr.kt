package id.lumina.cam.effects

import android.graphics.Bitmap
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * HDR software: beberapa foto dengan eksposur berbeda (gelap, normal, terang)
 * digabung. Tiap piksel diambil lebih banyak dari foto yang eksposurnya paling pas.
 */
object HdrFusion {

    fun fuse(frames: List<Bitmap>, maxSide: Int = 2000): Bitmap {
        val first = frames[0]
        val scale = min(1f, maxSide / max(first.width, first.height).toFloat())
        val w = (first.width * scale).toInt().coerceAtLeast(2)
        val h = (first.height * scale).toInt().coerceAtLeast(2)
        val n = w * h

        val px = frames.map { f ->
            val b = if (f.width == w && f.height == h) f else Bitmap.createScaledBitmap(f, w, h, true)
            IntArray(n).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        }

        var weights = px.map { arr ->
            val wt = FloatArray(n)
            for (i in 0 until n) {
                val p = arr[i]
                val r = (p shr 16) and 255
                val g = (p shr 8) and 255
                val b = p and 255
                val l = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                val d = l - 0.5f
                val well = exp(-(d * d) / (2f * 0.2f * 0.2f))
                val sat = (max(r, max(g, b)) - min(r, min(g, b))) / 255f
                wt[i] = well * (0.5f + sat) + 0.0001f
            }
            wt
        }

        val rad = max(6, max(w, h) / 150)
        weights = weights.map { boxBlurF(boxBlurF(it, w, h, rad), w, h, rad) }

        val out = IntArray(n)
        for (i in 0 until n) {
            var sum = 0f
            var r = 0f
            var g = 0f
            var b = 0f
            for (k in px.indices) {
                val wk = weights[k][i]
                val p = px[k][i]
                sum += wk
                r += wk * ((p shr 16) and 255)
                g += wk * ((p shr 8) and 255)
                b += wk * (p and 255)
            }
            val ri = (r / sum).toInt().coerceIn(0, 255)
            val gi = (g / sum).toInt().coerceIn(0, 255)
            val bi = (b / sum).toInt().coerceIn(0, 255)
            out[i] = (255 shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    private fun boxBlurF(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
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
}
