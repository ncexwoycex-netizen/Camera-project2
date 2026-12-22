package id.lumina.cam.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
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
import id.lumina.cam.effects.PhotoPipeline
import id.lumina.cam.effects.PortraitCfg
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

enum class FlashOpt(val label: String) { Mati("Mati"), Nyala("Nyala"), Auto("Auto"), Senter("Senter") }

data class BindResult(val message: String?, val boundId: String?)

private suspend fun <T> ListenableFuture<T>.awaitResult(ctx: Context): T =
    suspendCancellableCoroutine { cont ->
        addListener({
            try { cont.resume(get()) } catch (e: Exception) { cont.resumeWithException(e) }
        }, ContextCompat.getMainExecutor(ctx))
    }

class CameraEngine(private val ctx: Context) {

    private val mainExec = ContextCompat.getMainExecutor(ctx)
    private val worker = Executors.newSingleThreadExecutor()

    private var provider: ProcessCameraProvider? = null
    private var ext: ExtensionsManager? = null
    private var camera: Camera? = null
    private var recording: Recording? = null
    private var lastBoundId: String? = null

    private val resolution = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .build()
    private val preview = Preview.Builder().setResolutionSelector(resolution).build()
    private val imageCapture = ImageCapture.Builder()
        .setResolutionSelector(resolution)
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        .build()
    private val recorder = Recorder.Builder()
        .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
        .build()
    private val videoCapture = VideoCapture.withOutput(recorder)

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

    /** Pasang kamera ke preview. lensId = ID kamera tertentu (kamera belakang). */
    @OptIn(ExperimentalCamera2Interop::class)
    fun bind(
        owner: LifecycleOwner,
        view: PreviewView,
        front: Boolean,
        lensId: String?,
        hdr: Boolean,
        night: Boolean,
    ): BindResult {
        val p = provider ?: return BindResult("Kamera belum siap", null)
        p.unbindAll()
        recording = null
        preview.setSurfaceProvider(view.surfaceProvider)

        val base = when {
            front -> CameraSelector.DEFAULT_FRONT_CAMERA
            lensId != null -> selectorForId(lensId)
            else -> CameraSelector.DEFAULT_BACK_CAMERA
        }
        val fallback = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

        var msg: String? = null
        val wanted = when {
            night -> ExtensionMode.NIGHT
            hdr -> ExtensionMode.HDR
            else -> ExtensionMode.NONE
        }
        val candidates = mutableListOf<CameraSelector>()
        if (wanted != ExtensionMode.NONE) {
            val m = ext
            val usable = try { m != null && m.isExtensionAvailable(base, wanted) } catch (e: Exception) { false }
            if (usable && m != null) {
                candidates += m.getExtensionEnabledCameraSelector(base, wanted)
            } else {
                msg = if (night) "Mode malam tidak didukung di perangkat ini" else "HDR tidak didukung di perangkat ini"
            }
        }
        candidates += base
        if (lensId != null) candidates += fallback

        for (sel in candidates) {
            try {
                val cam = p.bindToLifecycle(owner, sel, preview, imageCapture, videoCapture)
                camera = cam
                lastBoundId = try { Camera2CameraInfo.from(cam.cameraInfo).cameraId } catch (e: Exception) { null }
                return BindResult(msg, lastBoundId)
            } catch (e: Exception) {
                p.unbindAll()
            }
        }
        return BindResult("Gagal membuka kamera", null)
    }

    fun setFlash(opt: FlashOpt) {
        imageCapture.flashMode = when (opt) {
            FlashOpt.Nyala -> ImageCapture.FLASH_MODE_ON
            FlashOpt.Auto -> ImageCapture.FLASH_MODE_AUTO
            else -> ImageCapture.FLASH_MODE_OFF
        }
        camera?.cameraControl?.enableTorch(opt == FlashOpt.Senter)
    }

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
        ai: Boolean,
        portrait: PortraitCfg?,
        applyEffects: Boolean,
        onDone: (Uri?, String?) -> Unit,
    ) {
        val name = "LUM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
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
                val needs = applyEffects && (portrait != null || look.matrix() != null || ai)
                if (!needs) { onDone(uri, null); return }
                worker.execute {
                    val err = try {
                        PhotoPipeline.run(ctx, uri, look, ai, portrait); null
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

    val isRecording: Boolean get() = recording != null

    @SuppressLint("MissingPermission")
    fun toggleRecording(onState: (recording: Boolean, uri: Uri?, error: String?) -> Unit) {
        val active = recording
        if (active != null) {
            active.stop()
            return
        }
        val name = "LUM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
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
