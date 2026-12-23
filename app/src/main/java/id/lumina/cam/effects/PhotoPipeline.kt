package id.lumina.cam.effects

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import kotlin.math.max

/** Olah foto: bokeh potret, gaya warna, penyetelan per objek (AI), dan perbaikan foto gelap. */
object PhotoPipeline {

    fun needsProcessing(look: ColorLook, scene: SceneType?, portrait: PortraitCfg?): Boolean =
        portrait != null || look.matrix() != null || scene != null

    fun processBitmap(src: Bitmap, look: ColorLook, scene: SceneType?, portrait: PortraitCfg?): Bitmap {
        var bmp = src
        if (portrait != null) {
            bmp = PortraitProcessor.process(bmp, portrait.strength, portrait.shape)
        }
        val total = ColorMatrix()
        var changed = false
        look.matrix()?.let { total.postConcat(it); changed = true }
        if (scene != null) {
            total.postConcat(scene.matrix())
            autoLevels(bmp)?.let { total.postConcat(it) }
            changed = true
        }
        if (!changed) return bmp
        val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(total) }
        Canvas(out).drawBitmap(bmp, 0f, 0f, p)
        return out
    }

    /** Olah foto yang sudah tersimpan lalu timpa file yang sama. */
    fun runOnUri(ctx: Context, uri: Uri, look: ColorLook, scene: SceneType?, portrait: PortraitCfg?) {
        val bmp = decodeUpright(ctx, uri, 4096)
        val out = processBitmap(bmp, look, scene, portrait)
        ctx.contentResolver.openOutputStream(uri, "wt")?.use {
            out.compress(Bitmap.CompressFormat.JPEG, 95, it)
        }
    }

    /** Simpan bitmap sebagai JPEG ke galeri (Pictures/LuminaCam). */
    fun saveBitmap(ctx: Context, bmp: Bitmap, name: String): Uri? {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/LuminaCam")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use {
            bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
        }
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        ctx.contentResolver.update(uri, done, null, null)
        return uri
    }

    /** Terangkan foto gelap dan lebarkan kontras bila histogramnya sempit. */
    private fun autoLevels(bmp: Bitmap): ColorMatrix? {
        val sw = 160
        val sh = (160f * bmp.height / bmp.width).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        val hist = IntArray(256)
        var sum = 0L
        for (p in px) {
            val l = (0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255))
                .toInt().coerceIn(0, 255)
            hist[l]++
            sum += l
        }
        val mean = sum / px.size.toFloat()
        fun pct(f: Float): Int {
            val target = (px.size * f).toInt()
            var acc = 0
            for (i in 0..255) {
                acc += hist[i]
                if (acc >= target) return i
            }
            return 255
        }
        val low = pct(0.01f)
        val high = pct(0.99f)
        if (high - low < 40) return null
        val scale = (255f / (high - low)).coerceIn(1f, 1.5f)
        val lift = if (mean < 90f) ((90f - mean) * 0.4f).coerceAtMost(28f) else 0f
        val off = -low * scale + lift
        return ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, off,
                0f, scale, 0f, 0f, off,
                0f, 0f, scale, 0f, off,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    }

    private fun decodeUpright(ctx: Context, uri: Uri, maxSide: Int): Bitmap {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }!!
        val orientation = cr.openInputStream(uri)!!.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
        }
        return if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    }
}
