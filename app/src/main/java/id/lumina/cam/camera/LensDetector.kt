package id.lumina.cam.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Satu lensa belakang: ID kamera, panjang fokus setara 35 mm, apakah ID bisa dibuka langsung,
 * dan (jika lensa fisik) ID kamera logis yang memuatnya.
 */
data class LensInfo(
    val cameraId: String,
    val mm: Int,
    val openable: Boolean,
    val parentId: String? = null,
)

object LensDetector {

    /** Baca semua ID kamera belakang (termasuk ID fisik dan ID tersembunyi) menjadi daftar lensa berurutan mm. */
    fun detectBack(ctx: Context): List<LensInfo> {
        val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val topIds = mgr.cameraIdList.toSet()
        val found = mutableListOf<LensInfo>()

        for (id in mgr.cameraIdList) {
            val ch = try { mgr.getCameraCharacteristics(id) } catch (e: Exception) { continue }
            if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            mmOf(ch)?.let { found += LensInfo(id, it, true, null) }
            for (pid in ch.physicalCameraIds) {
                if (found.any { it.cameraId == pid }) continue
                val pch = try { mgr.getCameraCharacteristics(pid) } catch (e: Exception) { continue }
                mmOf(pch)?.let { found += LensInfo(pid, it, pid in topIds, id) }
            }
        }

        // Beberapa HP menyembunyikan ID lensa dari daftar resmi, tetapi karakteristiknya masih bisa dibaca.
        val firstBack = found.firstOrNull { it.openable }?.cameraId
        for (i in 0..9) {
            val id = i.toString()
            if (id in topIds || found.any { it.cameraId == id }) continue
            val ch = try { mgr.getCameraCharacteristics(id) } catch (e: Throwable) { continue }
            if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            mmOf(ch)?.let { found += LensInfo(id, it, false, firstBack) }
        }

        // satu lensa per kelompok mm yang berdekatan; utamakan ID yang bisa dibuka langsung
        val result = mutableListOf<LensInfo>()
        for (lens in found.sortedBy { it.mm }) {
            val idx = result.indexOfFirst { abs(it.mm - lens.mm) <= 2 }
            if (idx < 0) result += lens
            else if (!result[idx].openable && lens.openable) result[idx] = lens
        }
        return result
    }

    private fun mmOf(ch: CameraCharacteristics): Int? {
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: return null
        val size = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val diag = hypot(size.width, size.height)
        if (diag <= 0f) return null
        return (focal * 43.27f / diag).roundToInt()
    }
}
