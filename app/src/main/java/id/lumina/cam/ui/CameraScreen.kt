package id.lumina.cam.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import android.util.Size
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import id.lumina.cam.camera.CameraEngine
import id.lumina.cam.camera.FlashOpt
import id.lumina.cam.camera.HdrMode
import id.lumina.cam.camera.LensDetector
import id.lumina.cam.camera.LensInfo
import id.lumina.cam.effects.BokehShape
import id.lumina.cam.effects.ColorLook
import id.lumina.cam.effects.LiveBokeh
import id.lumina.cam.effects.PortraitCfg
import id.lumina.cam.effects.SceneDetector
import id.lumina.cam.effects.SceneType
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Mode(val label: String) {
    Video("Video"), Foto("Foto"), Potret("Potret"), Malam("Malam hari")
}

private enum class OpenPanel { None, Flash, Look, Bokeh, Aperture }

private val PORTRAIT_MM = listOf(23, 35, 50, 85, 100)

/**
 * Pembungkus AnimatedVisibility tanpa receiver. Dipakai agar pemanggilan di dalam Box yang berada
 * di dalam Column tidak salah memilih versi ColumnScope.AnimatedVisibility.
 */
@Composable
private fun Visible(
    visible: Boolean,
    modifier: Modifier = Modifier,
    enter: EnterTransition = fadeIn(),
    exit: ExitTransition = fadeOut(),
    content: @Composable () -> Unit,
) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = enter,
        exit = exit,
    ) { content() }
}

private fun hasCameraPermission(ctx: android.content.Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
fun CameraScreen() {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasCameraPermission(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res[Manifest.permission.CAMERA] == true || hasCameraPermission(ctx)
    }
    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }
    if (granted) {
        CameraContent()
    } else {
        Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.Center) {
            Text(
                "Izin kamera diperlukan untuk memakai Lumina Cam",
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(32.dp),
            )
        }
    }
}

@Composable
private fun CameraContent() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val engine = remember { CameraEngine(ctx) }
    val previewView = remember { engine.createPreviewView() }

    var ready by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(Mode.Foto) }
    var front by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf(FlashOpt.Auto) }
    var hdr by remember { mutableStateOf(true) }
    var hdrMode by remember { mutableStateOf(HdrMode.Mati) }
    var ai by remember { mutableStateOf(false) }
    var aiScene by remember { mutableStateOf<SceneType?>(null) }
    var look by remember { mutableStateOf(ColorLook.Jernih) }
    var shape by remember { mutableStateOf(BokehShape.Lembut) }
    var strength by remember { mutableFloatStateOf(0.5f) }
    var panel by remember { mutableStateOf(OpenPanel.None) }
    var showSettings by remember { mutableStateOf(false) }
    var grid by remember { mutableStateOf(true) }
    var applyEffects by remember { mutableStateOf(true) }
    var lenses by remember { mutableStateOf<List<LensInfo>>(emptyList()) }
    var lensIdx by remember { mutableIntStateOf(0) }
    var portraitMm by remember { mutableIntStateOf(50) }
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var lastUri by remember { mutableStateOf<Uri?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var zoomMin by remember { mutableFloatStateOf(1f) }
    var zoomMax by remember { mutableFloatStateOf(1f) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var liveOverlay by remember { mutableStateOf<ImageBitmap?>(null) }

    // inisialisasi kamera + deteksi lensa (ID kamera -> mm)
    LaunchedEffect(Unit) {
        try {
            engine.init()
            val found = LensDetector.detectBack(ctx)
            lenses = found
            lensIdx = found.indices.minByOrNull { abs(found[it].mm - 26) } ?: 0
            ready = true
        } catch (e: Exception) {
            message = "Kamera gagal diinisialisasi"
        }
    }

    // pasang kamera setiap mode, lensa, HDR, atau kamera depan berubah
    LaunchedEffect(ready, mode, front, lensIdx, hdr) {
        if (!ready) return@LaunchedEffect
        switching = true
        val lens = if (!front && mode != Mode.Potret && lenses.size >= 2) lenses.getOrNull(lensIdx) else null
        val res = engine.bind(owner, previewView, front, lens, hdr && mode == Mode.Foto, mode == Mode.Malam)
        hdrMode = res.hdr
        val zr = engine.zoomRange()
        zoomMin = zr.first
        zoomMax = zr.second
        zoomRatio = 1f
        if (!front) {
            if (mode == Mode.Potret) {
                engine.zoomToMm(portraitMm, lenses)
            } else if (lens != null && !res.lensOk) {
                engine.zoomToMm(lens.mm, lenses)
            }
        }
        val note: String? = when {
            res.message != null -> res.message
            lens != null && !res.lensOk -> "Lensa ${lens.mm} mm tidak bisa dibuka lewat ID, memakai zoom"
            mode == Mode.Foto && hdr && res.hdr == HdrMode.Perangkat -> "HDR perangkat aktif"
            mode == Mode.Foto && hdr && res.hdr == HdrMode.Software -> "HDR software aktif (3 foto)"
            else -> null
        }
        if (note != null) message = note
        delay(120)
        switching = false
    }
    LaunchedEffect(portraitMm) {
        if (ready && mode == Mode.Potret && !front) engine.zoomToMm(portraitMm, lenses)
    }
    LaunchedEffect(flash) { if (ready) engine.setFlash(flash) }
    LaunchedEffect(look) {
        val m = look.matrix()
        if (m == null) {
            previewView.setLayerType(View.LAYER_TYPE_NONE, null)
        } else {
            val p = android.graphics.Paint().apply { colorFilter = ColorMatrixColorFilter(m) }
            previewView.setLayerType(View.LAYER_TYPE_HARDWARE, p)
        }
    }
    LaunchedEffect(message) {
        if (message != null) { delay(2600); message = null }
    }
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) { delay(900); focusPoint = null }
    }
    LaunchedEffect(mode) { panel = OpenPanel.None }

    // AI: kenali objek di pratinjau tiap 1,5 detik
    LaunchedEffect(ai, ready) {
        if (!ai || !ready) { aiScene = null; return@LaunchedEffect }
        while (true) {
            delay(1500)
            val bmp = previewView.bitmap
            if (bmp != null) {
                aiScene = withContext(Dispatchers.Default) { SceneDetector.detect(bmp) }
            }
        }
    }

    // Bokeh langsung: tiap bingkai pratinjau diolah menjadi lapisan latar buram di atas pratinjau
    LaunchedEffect(mode, ready) {
        if (mode != Mode.Potret || !ready) { liveOverlay = null; return@LaunchedEffect }
        while (true) {
            if (!switching) {
                val frame = previewView.bitmap
                if (frame != null) {
                    val s = strength
                    val out = withContext(Dispatchers.Default) { LiveBokeh.render(frame, s) }
                    liveOverlay = out.asImageBitmap()
                }
            }
            delay(40)
        }
    }

    fun toggle(p: OpenPanel) { panel = if (panel == p) OpenPanel.None else p }

    val onShutter: () -> Unit = {
        if (mode == Mode.Video) {
            engine.toggleRecording { rec, uri, err ->
                recording = rec
                if (uri != null) { lastUri = uri; message = "Video tersimpan" }
                if (err != null) message = err
            }
        } else if (!busy) {
            busy = true
            scope.launch { capturing = true; delay(110); capturing = false }
            engine.takePhoto(
                front = front,
                look = look,
                scene = if (ai) (aiScene ?: SceneType.Umum) else null,
                portrait = if (mode == Mode.Potret) PortraitCfg(shape, strength) else null,
                applyEffects = applyEffects,
                useSoftHdr = hdr && mode == Mode.Foto,
            ) { uri, err ->
                busy = false
                if (uri != null) lastUri = uri
                message = err ?: if (uri != null) "Foto tersimpan" else null
            }
        }
    }

    // pilihan lensa: Potret = zoom digital, 2+ lensa = ID kamera, selain itu = langkah zoom
    val baseMm = lenses.firstOrNull { it.cameraId == engine.boundId }?.mm
        ?: lenses.minByOrNull { abs(it.mm - 26) }?.mm
        ?: 26
    val zoomSteps = listOf(0.6f, 1f, 2f, 5f).filter { it >= zoomMin - 0.01f && it <= zoomMax + 0.01f }
    val lensValues: List<Int> = when {
        mode == Mode.Potret -> PORTRAIT_MM
        lenses.size >= 2 -> lenses.map { it.mm }
        else -> zoomSteps.map { (baseMm * it).roundToInt() }
    }
    val lensSelected: Int = when {
        mode == Mode.Potret -> PORTRAIT_MM.indexOf(portraitMm)
        lenses.size >= 2 -> lensIdx
        else -> zoomSteps.indices.minByOrNull { abs(zoomSteps[it] - zoomRatio) } ?: 0
    }
    val onLensSelect: (Int) -> Unit = { i ->
        when {
            mode == Mode.Potret -> portraitMm = PORTRAIT_MM[i]
            lenses.size >= 2 -> lensIdx = i
            else -> zoomRatio = engine.setZoomRatio(zoomSteps[i])
        }
    }

    val thumb = remember(lastUri) {
        lastUri?.let { u ->
            runCatching { ctx.contentResolver.loadThumbnail(u, Size(160, 160), null).asImageBitmap() }.getOrNull()
        }
    }
    val previewAlpha by animateFloatAsState(if (switching) 0.25f else 1f, tween(250), label = "previewAlpha")
    val flashAlpha by animateFloatAsState(if (capturing) 0.6f else 0f, tween(if (capturing) 40 else 260), label = "flashAlpha")
    val flipRotation by animateFloatAsState(if (front) 180f else 0f, tween(420), label = "flip")

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
        TopBar(
            flash = flash,
            hdrOn = hdr,
            ai = ai,
            onFlash = { toggle(OpenPanel.Flash) },
            onGaya = { toggle(OpenPanel.Look) },
            onHdr = { hdr = !hdr; if (!hdr) message = "HDR mati" },
            onAi = { ai = !ai; message = if (ai) "AI aktif: mengenali objek" else "AI mati" },
            onSettings = { showSettings = true },
        )

        Box(
            Modifier
                .padding(horizontal = 6.dp)
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1C1A2B))
        ) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize().alpha(previewAlpha))

            // lapisan bokeh langsung (hanya mode Potret): latar buram, subjek transparan
            val overlay = liveOverlay
            if (mode == Mode.Potret && overlay != null) {
                Image(
                    bitmap = overlay,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().alpha(previewAlpha),
                    contentScale = ContentScale.FillBounds,
                )
            }

            if (grid) GridOverlay()

            // lapisan gestur: ketuk = fokus, cubit = zoom
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { off ->
                            engine.focusAt(previewView, off.x, off.y)
                            focusPoint = off
                            panel = OpenPanel.None
                        }
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, z, _ ->
                            zoomRatio = engine.setZoomRatio(zoomRatio * z)
                        }
                    }
            )

            focusPoint?.let { p ->
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(Color.White, 34f, p, style = Stroke(3f))
                }
            }

            // kilatan putih saat memotret
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flashAlpha)))

            Visible(
                visible = message != null,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
                enter = fadeIn(tween(160)) + slideInVertically(tween(200)) { -it },
                exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { -it },
            ) {
                Text(
                    message ?: "",
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xB307060B))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            Visible(
                visible = ai && aiScene != null,
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(150)),
            ) {
                SceneChip(aiScene ?: SceneType.Umum)
            }

            if (recording) {
                Text(
                    "● REC",
                    color = Color(0xFFE5484D),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                )
            }

            Visible(
                visible = panel == OpenPanel.Flash,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                enter = fadeIn(tween(160)) + slideInVertically(tween(200)) { -it / 2 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(160)) { -it / 2 },
            ) {
                FlashMenu(
                    selected = flash,
                    onSelect = { flash = it; panel = OpenPanel.None },
                    modifier = Modifier,
                )
            }

            // bagian bawah pratinjau
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Visible(
                    visible = panel == OpenPanel.Look,
                    enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
                ) { LookTray(look) { look = it } }

                Visible(
                    visible = panel == OpenPanel.Bokeh,
                    enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
                ) { BokehTray(shape) { shape = it } }

                val trayOpen = panel == OpenPanel.Look || panel == OpenPanel.Bokeh
                Visible(
                    visible = !trayOpen,
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(100)),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Visible(
                            visible = mode == Mode.Potret && panel == OpenPanel.Aperture,
                            enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                            exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
                        ) { ApertureSlider(strength) { strength = it } }

                        Box(Modifier.fillMaxWidth().padding(bottom = 10.dp, start = 10.dp, end = 10.dp)) {
                            if (!front && lensValues.isNotEmpty()) {
                                Box(Modifier.align(Alignment.Center)) {
                                    LensRow(lensValues, lensSelected, onLensSelect)
                                }
                            }
                            Visible(
                                visible = mode == Mode.Potret,
                                modifier = Modifier.align(Alignment.BottomEnd),
                                enter = fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 2 },
                                exit = fadeOut(tween(120)),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    RoundIcon(Icons.Filled.Camera, "Bukaan / kekuatan bokeh", panel == OpenPanel.Aperture) {
                                        toggle(OpenPanel.Aperture)
                                    }
                                    RoundIcon(Icons.Filled.AutoFixHigh, "Gaya bokeh", false) {
                                        toggle(OpenPanel.Bokeh)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Column(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                ModeRow(mode) { mode = it }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.size(6.dp).clip(CircleShape).background(Violet))
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1F1C30))
                        .border(1.dp, Color(0xFF3F3A5C), RoundedCornerShape(10.dp))
                        .bounceClick { openGallery(ctx, lastUri) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumb != null) {
                        Image(thumb, "Galeri", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Icon(Icons.Filled.PhotoLibrary, "Galeri", tint = Violet)
                    }
                }
                Shutter(mode, recording, busy, onShutter)
                Icon(
                    Icons.Filled.Cameraswitch,
                    "Ganti kamera",
                    tint = Color(0xFFD6D2E6),
                    modifier = Modifier
                        .size(34.dp)
                        .graphicsLayer { rotationZ = flipRotation }
                        .bounceClick { front = !front },
                )
            }
        }
    }

    if (showSettings) {
        val info = buildString {
            appendLine("Lensa terdeteksi:")
            if (lenses.isEmpty()) appendLine("  (tidak ada)")
            lenses.forEach {
                appendLine("  ID ${it.cameraId} = ${it.mm} mm" + if (!it.openable) " (lensa fisik/tersembunyi)" else "")
            }
            appendLine("Kamera aktif: ID ${engine.boundId ?: "?"}")
            append(
                "HDR: " + when (hdrMode) {
                    HdrMode.Mati -> "mati"
                    HdrMode.Perangkat -> "perangkat"
                    HdrMode.Software -> "software (3 foto)"
                }
            )
        }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Tutup") } },
            title = { Text("Pengaturan kamera") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingRow("Garis bantu (grid)", grid) { grid = it }
                    SettingRow("Terapkan gaya & efek ke foto", applyEffects) { applyEffects = it }
                    Text(info, fontSize = 12.sp, color = Soft)
                }
            },
        )
    }
}

private fun openGallery(ctx: android.content.Context, uri: Uri?) {
    try {
        val intent = if (uri != null) {
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    } catch (e: Exception) {
        // tidak ada aplikasi galeri
    }
}
