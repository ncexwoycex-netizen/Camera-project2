package id.lumina.cam.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.common.util.concurrent.ListenableFuture
import id.lumina.cam.effects.ColorLook
import id.lumina.cam.effects.HdrFusion
import id.lumina.cam.effects.PhotoPipeline
import id.lumina.cam.effects.PortraitCfg
import id.lumina.cam.effects.SceneType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.suspendCancellableCoroutine

enum class FlashOpt(val label: String) { Mati("Mati"), Nyala("Nyala"), Auto("Auto"), Senter("Senter") }

/** Mati = tanpa HDR, Perangkat = ekstensi HDR bawaan HP, Software = gabungan 3 foto. */
enum class HdrMode { Mati, Perangkat, Software }

/** lensOk = true jika lensa yang diminta benar-benar dibuka (bukan sekadar didekati dengan zoom). */
data class BindResult(
    val message: String?,
    val boundId: String?,
    val hdr: HdrMode,
    val lensOk: Boolean = true,
)

private suspend fun <T> ListenableFuture<T>.awaitResult(ctx: Context): T =
    suspendCancellableCoroutine { cont ->
        addListener({
            try { cont.resume(get()) } catch (e: Exception) { cont.resumeWithException(e) }
        }, ContextCompat.getMainExecutor(ctx))
    }

private fun ImageProxy.toUpright(front: Boolean): Bitmap {
    val bmp = toBitmap()
    val m = Matrix()
    m.postRotate(imageInfo.rotationDegrees.toFloat())
    if (front) m.postScale(-1f, 1f)
    var out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    val side = max(out.width, out.height)
    if (side > 2400) {
        val s = 2400f / side
        out = Bitmap.createScaledBitmap(out, (out.width * s).toInt(), (out.height * s).toInt(), true)
    }
    return out
}

private class UseCases(
    val preview: Preview,
    val image: ImageCapture,
    val recorder: Recorder,
    val video: VideoCapture<Recorder>,
)

private class Attempt(
    val selector: CameraSelector,
    val ext: Int,
    val physicalId: String?,
    val lensOk: Boolean,
)

class CameraEngine(private val ctx: Context) {

    private val mainExec = ContextCompat.getMainExecutor(ctx)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private var provider: ProcessCameraProvider? = null
    private var ext: ExtensionsManager? = null
    private var camera: Camera? = null
    private var recording: Recording? = null
    private var lastBoundId: String? = null
    private var flashOpt = FlashOpt.Auto

    val boundId: String? get() = lastBoundId

    private val resolution = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .build()

    private var recorder: Recorder = Recorder.Builder()
        .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
        .build()
    private var preview: Preview = Preview.Builder().setResolutionSelector(resolution).build()
    private var imageCapture: ImageCapture = ImageCapture.Builder()
        .setResolutionSelector(resolution)
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        .build()
    private var videoCapture: VideoCapture<Recorder> = VideoCapture.withOutput(recorder)

    fun createPreviewView(): PreviewView = PreviewView(ctx).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }

    suspend fun init() {
        val p = ProcessCameraProvider.getInstance(ctx).awaitResult(ctx)
        provider = p
        ext = try { ExtensionsManager.getInstanceAsync(ctx, p).awaitResult(ctx) } catch (e: Exception) { null }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun selectorForId(id: String): CameraSelector =
        CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == id } }
            .build()

    /** Bangun use case baru; physicalId dipakai untuk membuka lensa fisik (mis. ultra wide) dari kamera logis. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun buildUseCases(physicalId: String?): UseCases {
        val rec = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
            .build()
        val pb = Preview.Builder().setResolutionSelector(resolution)
        val ib = ImageCapture.Builder()
            .setResolutionSelector(resolution)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        val vb = VideoCapture.Builder(rec)
        if (physicalId != null) {
            Camera2Interop.Extender(pb).setPhysicalCameraId(physicalId)
            Camera2Interop.Extender(ib).setPhysicalCameraId(physicalId)
            Camera2Interop.Extender(vb).setPhysicalCameraId(physicalId)
        }
        return UseCases(pb.build(), ib.build(), rec, vb.build())
    }

    /**
     * Pasang kamera ke preview.
     * Urutan percobaan untuk lensa tertentu: buka lewat ID kamera, lalu lewat ID fisik pada kamera utama,
     * lalu kamera utama biasa (lensOk = false, pemanggil memakai zoom).
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun bind(
        owner: LifecycleOwner,
        view: PreviewView,
        front: Boolean,
        lens: LensInfo?,
        hdr: Boolean,
        night: Boolean,
    ): BindResult {
        val p = provider ?: return BindResult("Kamera belum siap", null, HdrMode.Mati)
        p.unbindAll()
        recording = null

        val fallback = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val wanted = when {
            night -> ExtensionMode.NIGHT
            hdr -> ExtensionMode.HDR
            else -> ExtensionMode.NONE
        }
        var msg: String? = null
        val attempts = mutableListOf<Attempt>()

        fun addAttempt(base: CameraSelector, physical: String?, lensOk: Boolean) {
            if (wanted != ExtensionMode.NONE && physical == null) {
                val m = ext
                val usable = try { m != null && m.isExtensionAvailable(base, wanted) } catch (e: Exception) { false }
                if (usable && m != null) {
                    attempts += Attempt(m.getExtensionEnabledCameraSelector(base, wanted), wanted, null, lensOk)
                } else if (night) {
                    msg = "Mode malam bawaan tidak didukung di perangkat ini"
                }
            }
            attempts += Attempt(base, ExtensionMode.NONE, physical, lensOk)
        }

        if (!front && lens != null) {
            if (lens.openable) {
                addAttempt(selectorForId(lens.cameraId), null, true)
                addAttempt(fallback, lens.cameraId, true)
            } else if (lens.parentId != null) {
                addAttempt(selectorForId(lens.parentId), lens.cameraId, true)
            }
        }
        addAttempt(fallback, null, lens == null || front)

        for (a in attempts) {
            try {
                val uc = buildUseCases(a.physicalId)
                uc.preview.setSurfaceProvider(view.surfaceProvider)
                val cam = p.bindToLifecycle(owner, a.selector, uc.preview, uc.image, uc.video)
                preview = uc.preview
                imageCapture = uc.image
                recorder = uc.recorder
                videoCapture = uc.video
                camera = cam
                lastBoundId = try { Camera2CameraInfo.from(cam.cameraInfo).cameraId } catch (e: Exception) { null }
                val mode = when {
                    !hdr || night -> HdrMode.Mati
                    a.ext == ExtensionMode.HDR -> HdrMode.Perangkat
                    else -> HdrMode.Software
                }
                softHdr = mode == HdrMode.Software && !front
                applyFlash()
                return BindResult(msg, lastBoundId, mode, a.lensOk)
            } catch (e: Exception) {
                p.unbindAll()
            }
        }
        return BindResult("Gagal membuka kamera", null, HdrMode.Mati, false)
    }

    @Volatile private var softHdr = false

    fun setFlash(opt: FlashOpt) {
        flashOpt = opt
        applyFlash()
    }

    private fun applyFlash() {
        imageCapture.flashMode = when (flashOpt) {
            FlashOpt.Nyala -> ImageCapture.FLASH_MODE_ON
            FlashOpt.Auto -> ImageCapture.FLASH_MODE_AUTO
            else -> ImageCapture.FLASH_MODE_OFF
        }
        camera?.cameraControl?.enableTorch(flashOpt == FlashOpt.Senter)
    }

    fun zoomRange(): Pair<Float, Float> {
        val z = camera?.cameraInfo?.zoomState?.value ?: return Pair(1f, 1f)
        return Pair(z.minZoomRatio, z.maxZoomRatio)
    }

    fun currentZoom(): Float = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f

    fun setZoomRatio(ratio: Float): Float {
        val cam = camera ?: return 1f
        val zs = cam.cameraInfo.zoomState.value ?: return 1f
        val r = ratio.coerceIn(zs.minZoomRatio, zs.maxZoomRatio)
        cam.cameraControl.setZoomRatio(r)
        return r
    }

    /** Dekati panjang fokus tertentu lewat zoom pada kamera yang sedang aktif. */
    fun zoomToMm(target: Int, lenses: List<LensInfo>) {
        val base = lenses.firstOrNull { it.cameraId == lastBoundId }?.mm
            ?: lenses.firstOrNull { it.cameraId == "0" }?.mm
            ?: lenses.minByOrNull { abs(it.mm - 26) }?.mm
            ?: return
        setZoomRatio(target.toFloat() / base)
    }

    fun focusAt(view: PreviewView, x: Float, y: Float) {
        val pt = view.meteringPointFactory.createPoint(x, y)
        camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(pt).build())
    }

    fun takePhoto(
        front: Boolean,
        look: ColorLook,
        scene: SceneType?,
        portrait: PortraitCfg?,
        applyEffects: Boolean,
        useSoftHdr: Boolean,
        onDone: (Uri?, String?) -> Unit,
    ) {
        if (useSoftHdr && softHdr && !front) {
            takeHdr(look, scene, portrait, applyEffects, onDone)
        } else {
            takeNormal(front, look, scene, portrait, applyEffects, onDone)
        }
    }

    private fun stamp() = "LUM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun takeNormal(
        front: Boolean,
        look: ColorLook,
        scene: SceneType?,
        portrait: PortraitCfg?,
        applyEffects: Boolean,
        onDone: (Uri?, String?) -> Unit,
    ) {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, stamp())
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/LuminaCam")
            }
        }
        val meta = ImageCapture.Metadata().apply { isReversedHorizontal = front }
        val opts = ImageCapture.OutputFileOptions.Builder(
            ctx.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv
        ).setMetadata(meta).build()

        imageCapture.takePicture(opts, mainExec, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                val uri = output.savedUri
                if (uri == null) { onDone(null, "Foto gagal disimpan"); return }
                val needs = applyEffects && PhotoPipeline.needsProcessing(look, scene, portrait)
                if (!needs) { onDone(uri, null); return }
                worker.execute {
                    val err = try {
                        PhotoPipeline.runOnUri(ctx, uri, look, scene, portrait); null
                    } catch (e: Throwable) {
                        "Efek gagal diterapkan: ${e.message}"
                    }
                    mainExec.execute { onDone(uri, err) }
                }
            }

            override fun onError(exception: ImageCaptureException) {
                onDone(null, "Gagal memotret: ${exception.message}")
            }
        })
    }

    /** HDR software: 3 foto (gelap, normal, terang) lalu digabung. */
    private fun takeHdr(
        look: ColorLook,
        scene: SceneType?,
        portrait: PortraitCfg?,
        applyEffects: Boolean,
        onDone: (Uri?, String?) -> Unit,
    ) {
        val cam = camera
        val state = cam?.cameraInfo?.exposureState
        if (cam == null || state == null || !state.isExposureCompensationSupported) {
            takeNormal(false, look, scene, portrait, applyEffects, onDone)
            return
        }
        val step = state.exposureCompensationStep.toFloat().let { if (it > 0f) it else 1f }
        val range = state.exposureCompensationRange
        val lo = Math.round(-2f / step).coerceIn(range.lower, range.upper)
        val hi = Math.round(2f / step).coerceIn(range.lower, range.upper)
        val order = listOf(0, lo, hi).distinct()
        val frames = mutableListOf<Bitmap>()
        val capture = imageCapture
        val previousFlash = capture.flashMode
        capture.flashMode = ImageCapture.FLASH_MODE_OFF

        fun finish(error: String?) {
            cam.cameraControl.setExposureCompensationIndex(0)
            capture.flashMode = previousFlash
            if (error != null || frames.isEmpty()) {
                onDone(null, error ?: "HDR gagal")
                return
            }
            worker.execute {
                val result = try {
                    val merged = if (frames.size >= 2) HdrFusion.fuse(frames) else frames[0]
                    val out = if (applyEffects) PhotoPipeline.processBitmap(merged, look, scene, portrait) else merged
                    val uri = PhotoPipeline.saveBitmap(ctx, out, stamp())
                    Pair(uri, null as String?)
                } catch (e: Throwable) {
                    Pair(null as Uri?, "HDR gagal: ${e.message}")
                }
                mainExec.execute { onDone(result.first, result.second) }
            }
        }

        fun shot(i: Int) {
            if (i >= order.size) { finish(null); return }
            cam.cameraControl.setExposureCompensationIndex(order[i]).addListener({
                mainHandler.postDelayed({
                    capture.takePicture(mainExec, object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val bmp: Bitmap? = try { image.toUpright(false) } catch (e: Exception) { null } finally { image.close() }
                            if (bmp != null) frames += bmp
                            shot(i + 1)
                        }

                        override fun onError(exception: ImageCaptureException) {
                            finish("Gagal memotret: ${exception.message}")
                        }
                    })
                }, 280)
            }, mainExec)
        }
        shot(0)
    }

    val isRecording: Boolean get() = recording != null

    @SuppressLint("MissingPermission")
    fun toggleRecording(onState: (recording: Boolean, uri: Uri?, error: String?) -> Unit) {
        val active = recording
        if (active != null) {
            active.stop()
            return
        }
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, stamp())
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/LuminaCam")
            }
        }
        val out = MediaStoreOutputOptions.Builder(ctx.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(cv)
            .build()
        var pending = recorder.prepareRecording(ctx, out)
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled()
        }
        recording = pending.start(mainExec) { event ->
            when (event) {
                is VideoRecordEvent.Start -> onState(true, null, null)
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    if (event.hasError()) onState(false, null, "Rekaman gagal (kode ${event.error})")
                    else onState(false, event.outputResults.outputUri, null)
                }
                else -> Unit
            }
        }
    }
}
