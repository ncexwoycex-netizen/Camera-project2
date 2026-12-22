package id.lumina.cam.effects

import android.graphics.ColorMatrix

/** Gaya warna orisinal (nama dan nuansa buatan sendiri). Murni = warna asli, tanpa olahan. */
enum class ColorLook(val label: String, val tileA: Long, val tileB: Long) {
    Noir("Noir", 0xFF141414, 0xFF6E6E6E),
    HitamPutih("Hitam putih", 0xFF222222, 0xFFD8D8D8),
    Vivid("Vivid", 0xFFE0405A, 0xFF3AA0E0),
    Murni("Murni", 0xFF707070, 0xFFC8C8C8),
    Jernih("Jernih", 0xFF5F7A80, 0xFFA8C4C8),
    Sinema("Sinema", 0xFF1F3A4D, 0xFFE08A3A),
    Retro("Retro", 0xFF8A6A3A, 0xFFD9C08A),
    Hangat("Hangat", 0xFFC07A3A, 0xFFF0B070),
    Dingin("Dingin", 0xFF3A6A9A, 0xFF8FB8DC),
    Matte("Matte", 0xFF4A4A52, 0xFFA09AA8);

    /** null = tidak ada pengolahan warna. */
    fun matrix(): ColorMatrix? = when (this) {
        Murni -> null
        Noir -> cm(sat = 0f, contrast = 1.45f, bright = -12f)
        HitamPutih -> cm(sat = 0f, contrast = 1.12f)
        Vivid -> cm(sat = 1.4f, contrast = 1.1f)
        Jernih -> cm(sat = 1.06f, contrast = 1.08f, r = 0.98f, b = 1.03f)
        Sinema -> cm(sat = 0.88f, contrast = 1.12f, r = 1.07f, b = 0.93f)
        Retro -> cm(sat = 0.75f, contrast = 0.95f, bright = 12f, r = 1.1f, b = 0.85f)
        Hangat -> cm(r = 1.08f, b = 0.9f)
        Dingin -> cm(r = 0.92f, b = 1.1f)
        Matte -> cm(sat = 0.92f, contrast = 0.88f, bright = 18f)
    }
}

internal fun cm(
    sat: Float = 1f,
    contrast: Float = 1f,
    bright: Float = 0f,
    r: Float = 1f,
    g: Float = 1f,
    b: Float = 1f,
): ColorMatrix {
    val m = ColorMatrix()
    m.setSaturation(sat)
    val t = (1f - contrast) * 127.5f + bright
    val c = ColorMatrix(
        floatArrayOf(
            contrast * r, 0f, 0f, 0f, t,
            0f, contrast * g, 0f, 0f, t,
            0f, 0f, contrast * b, 0f, t,
            0f, 0f, 0f, 1f, 0f,
        )
    )
    m.postConcat(c)
    return m
}
