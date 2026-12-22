package id.lumina.cam.effects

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
import kotlin.math.max

/** Olah foto yang sudah tersimpan (gaya warna, AI, dan bokeh potret), lalu timpa file yang sama. */
object PhotoPipeline {

    fun run(ctx: Context, uri: Uri, look: ColorLook, ai: Boolean, portrait: PortraitCfg?) {
        var bmp = decodeUpright(ctx, uri, 4096)
        if (portrait != null) {
            bmp = PortraitProcessor.process(bmp, portrait.strength, portrait.shape)
        }
        val total = ColorMatrix()
        var changed = false
        look.matrix()?.let { total.postConcat(it); changed = true }
        if (ai) { total.postConcat(cm(sat = 1.1f, contrast = 1.05f)); changed = true }

        val out = if (changed) {
            val o = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(total) }
            Canvas(o).drawBitmap(bmp, 0f, 0f, p)
            o
        } else bmp

        ctx.contentResolver.openOutputStream(uri, "wt")?.use {
            out.compress(Bitmap.CompressFormat.JPEG, 95, it)
        }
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
