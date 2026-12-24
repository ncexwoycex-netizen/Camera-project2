package id.lumina.cam.effects

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions

/** Jenis objek/pemandangan yang dikenali AI, masing-masing dengan penyetelan warna sendiri. */
enum class SceneType(val label: String) {
    Orang("Orang"),
    Makanan("Makanan"),
    Tumbuhan("Tumbuhan"),
    Hewan("Hewan"),
    Pemandangan("Pemandangan"),
    Bangunan("Bangunan"),
    Teks("Dokumen"),
    Umum("Umum");

    fun matrix(): ColorMatrix = when (this) {
        Orang -> cm(sat = 0.97f, contrast = 1.02f, r = 1.03f)
        Makanan -> cm(sat = 1.25f, contrast = 1.08f, r = 1.06f, b = 0.94f)
        Tumbuhan -> cm(sat = 1.2f, contrast = 1.06f, g = 1.05f)
        Hewan -> cm(sat = 1.08f, contrast = 1.06f)
        Pemandangan -> cm(sat = 1.18f, contrast = 1.1f, b = 1.04f)
        Bangunan -> cm(sat = 1.0f, contrast = 1.12f)
        Teks -> cm(sat = 0.6f, contrast = 1.3f, bright = 10f)
        Umum -> cm(sat = 1.05f, contrast = 1.03f)
    }
}

object SceneDetector {

    private val labeler by lazy { ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS) }

    private val words: Map<SceneType, List<String>> = mapOf(
        SceneType.Orang to listOf("person", "people", "face", "selfie", "smile", "skin", "hair", "beard", "human", "child", "crowd"),
        SceneType.Makanan to listOf("food", "dish", "cuisine", "meal", "fruit", "vegetable", "dessert", "cake", "pizza", "coffee", "beverage"),
        SceneType.Tumbuhan to listOf("plant", "flower", "tree", "leaf", "grass", "garden", "flora", "petal", "shrub"),
        SceneType.Hewan to listOf("dog", "cat", "bird", "animal", "pet", "fish", "mammal", "wildlife", "insect", "horse"),
        SceneType.Pemandangan to listOf("sky", "mountain", "sea", "beach", "sunset", "cloud", "lake", "landscape", "ocean", "horizon", "sunrise"),
        SceneType.Bangunan to listOf("building", "city", "skyscraper", "architecture", "tower", "bridge", "urban"),
        SceneType.Teks to listOf("text", "document", "paper", "font", "handwriting", "book", "poster"),
    )

    /** Skor minimum per jenis. Makanan dibuat ketat agar benda berwarna cerah tidak salah dikenali. */
    private val minScore: Map<SceneType, Float> = mapOf(
        SceneType.Makanan to 0.85f,
        SceneType.Tumbuhan to 0.65f,
        SceneType.Teks to 0.7f,
    )

    /** Panggil dari thread latar belakang (memblokir sampai selesai). */
    fun detect(src: Bitmap): SceneType {
        val h = (320f * src.height / src.width).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(src, 320, h, true)
        val labels = try {
            Tasks.await(labeler.process(InputImage.fromBitmap(small, 0)))
        } catch (e: Exception) {
            return SceneType.Umum
        }
        val score = HashMap<SceneType, Float>()
        for (l in labels) {
            val t = l.text.lowercase()
            for ((type, ws) in words) {
                if (ws.any { t.contains(it) }) score[type] = (score[type] ?: 0f) + l.confidence
            }
        }
        val best = score
            .filter { (type, s) -> s >= (minScore[type] ?: 0.5f) }
            .maxByOrNull { it.value }
        return best?.key ?: SceneType.Umum
    }
}
