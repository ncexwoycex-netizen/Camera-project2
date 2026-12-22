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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import id.lumina.cam.camera.CameraEngine
import id.lumina.cam.camera.FlashOpt
import id.lumina.cam.camera.LensDetector
import id.lumina.cam.camera.LensInfo
import id.lumina.cam.effects.BokehShape
import id.lumina.cam.effects.ColorLook
import id.lumina.cam.effects.PortraitCfg
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay

enum class Mode(val label: String) {
    Video("Video"), Foto("Foto"), Potret("Potret"), Malam("Malam hari")
}

private enum class OpenPanel { None, Flash, Look, Bokeh, Aperture }

private val PORTRAIT_MM = listOf(23, 35, 50, 85, 100)
private val Ink = Color(0xFF1D1550)
private val Soft = Color(0xFFBDB8D6)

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
    val engine = remember { CameraEngine(ctx) }
    val previewView = remember { engine.createPreviewView() }

    var ready by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(Mode.Foto) }
    var front by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf(FlashOpt.Auto) }
    var hdr by remember { mutableStateOf(true) }
    var ai by remember { mutableStateOf(false) }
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
    var lastUri by remember { mutableStateOf<Uri?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }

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
        val lens = lenses.getOrNull(lensIdx)
        val lensId = if (!front && mode != Mode.Potret) lens?.takeIf { it.openable }?.cameraId else null
        val res = engine.bind(owner, previewView, front, lensId, hdr, mode == Mode.Malam)
        res.message?.let { message = it }
        engine.setFlash(flash)
        zoomRatio = 1f
        if (!front) {
            if (mode == Mode.Potret) {
                engine.zoomToMm(portraitMm, lenses)
            } else if (lens != null && res.boundId != lens.cameraId) {
                engine.zoomToMm(lens.mm, lenses)
            } else {
                engine.setZoomRatio(1f)
            }
        }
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
        if (message != null) { delay(2500); message = null }
    }
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) { delay(900); focusPoint = null }
    }
    LaunchedEffect(mode) { panel = OpenPanel.None }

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
            engine.takePhoto(
                front = front,
                look = look,
                ai = ai,
                portrait = if (mode == Mode.Potret) PortraitCfg(shape, strength) else null,
                applyEffects = applyEffects,
            ) { uri, err ->
                busy = false
                if (uri != null) lastUri = uri
                message = err ?: if (uri != null) "Foto tersimpan" else null
            }
        }
    }

    val thumb = remember(lastUri) {
        lastUri?.let { u ->
            runCatching { ctx.contentResolver.loadThumbnail(u, Size(160, 160), null).asImageBitmap() }.getOrNull()
        }
    }

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
        TopBar(
            flash = flash,
            hdr = hdr,
            ai = ai,
            onFlash = { toggle(OpenPanel.Flash) },
            onGaya = { toggle(OpenPanel.Look) },
            onHdr = { hdr = !hdr },
            onAi = { ai = !ai },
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
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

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

            message?.let {
                Text(
                    it,
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xB307060B))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            if (recording) {
                Text(
                    "● REC",
                    color = Color(0xFFE5484D),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp),
                )
            }

            if (panel == OpenPanel.Flash) {
                FlashMenu(
                    selected = flash,
                    onSelect = { flash = it; panel = OpenPanel.None },
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                )
            }

            // bagian bawah pratinjau
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (panel) {
                    OpenPanel.Look -> LookTray(look) { look = it }
                    OpenPanel.Bokeh -> BokehTray(shape) { shape = it }
                    else -> {
                        if (mode == Mode.Potret && panel == OpenPanel.Aperture) {
                            ApertureSlider(strength) { strength = it }
                        }
                        Box(Modifier.fillMaxWidth().padding(bottom = 10.dp, start = 10.dp, end = 10.dp)) {
                            val values = if (mode == Mode.Potret) PORTRAIT_MM else lenses.map { it.mm }
                            if (!front && values.isNotEmpty()) {
                                Box(Modifier.align(Alignment.Center)) {
                                    LensRow(
                                        values = values,
                                        selected = if (mode == Mode.Potret) PORTRAIT_MM.indexOf(portraitMm) else lensIdx,
                                    ) { i ->
                                        if (mode == Mode.Potret) portraitMm = PORTRAIT_MM[i] else lensIdx = i
                                    }
                                }
                            }
                            if (mode == Mode.Potret) {
                                Column(
                                    Modifier.align(Alignment.BottomEnd),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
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
                        .clickable { openGallery(ctx, lastUri) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumb != null) {
                        Image(thumb, "Galeri", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Icon(Icons.Filled.PhotoLibrary, "Galeri", tint = Violet)
                    }
                }
                Shutter(mode, recording, onShutter)
                Icon(
                    Icons.Filled.Cameraswitch,
                    "Ganti kamera",
                    tint = Color(0xFFD6D2E6),
                    modifier = Modifier.size(34.dp).clickable { front = !front },
                )
            }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Tutup") } },
            title = { Text("Pengaturan kamera") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingRow("Garis bantu (grid)", grid) { grid = it }
                    SettingRow("Terapkan gaya & efek ke foto", applyEffects) { applyEffects = it }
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

// ---------------------------------------------------------------- bagian atas

@Composable
private fun TopBar(
    flash: FlashOpt,
    hdr: Boolean,
    ai: Boolean,
    onFlash: () -> Unit,
    onGaya: () -> Unit,
    onHdr: () -> Unit,
    onAi: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val flashIcon = when (flash) {
            FlashOpt.Mati -> Icons.Filled.FlashOff
            FlashOpt.Nyala -> Icons.Filled.FlashOn
            FlashOpt.Auto -> Icons.Filled.FlashAuto
            FlashOpt.Senter -> Icons.Filled.FlashlightOn
        }
        Box(
            Modifier
                .size(34.dp, 30.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, if (flash != FlashOpt.Mati) Violet else Color.Transparent, RoundedCornerShape(8.dp))
                .clickable(onClick = onFlash),
            contentAlignment = Alignment.Center,
        ) {
            Icon(flashIcon, "Flash", tint = if (flash != FlashOpt.Mati) Violet else Soft, modifier = Modifier.size(20.dp))
        }
        Text("GAYA", color = Color(0xFFD6D2E6), fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable(onClick = onGaya))
        Row(Modifier.clickable(onClick = onHdr)) {
            Text("H", color = if (hdr) Violet else Soft, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("DR", color = Color(0xFFD6D2E6), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Icon(Icons.Filled.AutoAwesome, "AI", tint = if (ai) Violet else Color(0xFFD6D2E6), modifier = Modifier.size(20.dp).clickable(onClick = onAi))
        Icon(Icons.Filled.Settings, "Pengaturan kamera", tint = Color(0xFFD6D2E6), modifier = Modifier.size(20.dp).clickable(onClick = onSettings))
    }
}

@Composable
private fun FlashMenu(selected: FlashOpt, onSelect: (FlashOpt) -> Unit, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xC707060B)).padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlashOpt.values().forEach { opt ->
            val on = opt == selected
            val icon = when (opt) {
                FlashOpt.Mati -> Icons.Filled.FlashOff
                FlashOpt.Nyala -> Icons.Filled.FlashOn
                FlashOpt.Auto -> Icons.Filled.FlashAuto
                FlashOpt.Senter -> Icons.Filled.FlashlightOn
            }
            Column(
                Modifier
                    .size(54.dp, 56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) Color(0xFF1F1C30) else Color.Transparent)
                    .border(if (on) 1.5.dp else 0.dp, if (on) Violet else Color.Transparent, RoundedCornerShape(10.dp))
                    .clickable { onSelect(opt) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, opt.label, tint = if (on) Violet else Soft, modifier = Modifier.size(20.dp))
                Spacer(Modifier.height(3.dp))
                Text(opt.label, fontSize = 10.sp, color = if (on) Color.White else Soft)
            }
        }
    }
}

// ---------------------------------------------------------------- pratinjau

@Composable
private fun GridOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color(0x24FFFFFF)
        for (i in 1..2) {
            drawLine(c, Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), 1f)
            drawLine(c, Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), 1f)
        }
    }
}

@Composable
private fun LensRow(values: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        values.forEachIndexed { i, mm ->
            val on = i == selected
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (on) Violet else Color(0x8C000000))
                    .border(1.dp, if (on) Violet else Color(0xFF6A5FB0), CircleShape)
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                if (on) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$mm", fontSize = 11.sp, lineHeight = 11.sp, color = Ink, fontWeight = FontWeight.Medium)
                        Text("mm", fontSize = 7.sp, lineHeight = 7.sp, color = Ink)
                    }
                } else {
                    Text("$mm", fontSize = if (mm >= 100) 10.sp else 11.sp, color = Color(0xFFECE9F7))
                }
            }
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, desc: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color(0x8C000000))
            .border(1.dp, if (active) Violet else Color.Transparent, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Color(0xFFD9D3FF), modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun ApertureSlider(strength: Float, onChange: (Float) -> Unit) {
    val f = 16f * (1.4f / 16f).pow(strength)
    Column(Modifier.width(190.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Violet).padding(horizontal = 8.dp, vertical = 2.dp)) {
            Text("f/" + String.format(Locale.US, "%.1f", f), color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = strength,
            onValueChange = onChange,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Violet,
                inactiveTrackColor = Color(0xFF4A4478),
            ),
        )
    }
}

@Composable
private fun LookTray(selected: ColorLook, onSelect: (ColorLook) -> Unit) {
    val all = ColorLook.values().toList()
    val idx = all.indexOf(selected)
    Box(Modifier.fillMaxWidth().background(Color(0x8C07060B)).padding(vertical = 10.dp)) {
        CenteredCarousel(
            gap = 10.dp,
            left = { all.take(idx).forEach { LookTile(it, false, onSelect) } },
            center = { LookTile(selected, true, onSelect) },
            right = { all.drop(idx + 1).forEach { LookTile(it, false, onSelect) } },
        )
    }
}

@Composable
private fun LookTile(look: ColorLook, on: Boolean, onSelect: (ColorLook) -> Unit) {
    val a = Color(look.tileA)
    val b = Color(look.tileB)
    Column(Modifier.clickable { onSelect(look) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(colorStops = arrayOf(0f to a, 0.5f to a, 0.5f to b, 1f to b)))
                .border(if (on) 2.dp else 0.dp, if (on) Violet else Color.Transparent, RoundedCornerShape(10.dp))
        )
        Spacer(Modifier.height(3.dp))
        Text(look.label, fontSize = 10.sp, color = if (on) Color.White else Soft, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, maxLines = 1)
    }
}

@Composable
private fun BokehTray(selected: BokehShape, onSelect: (BokehShape) -> Unit) {
    val all = BokehShape.values().toList()
    val idx = all.indexOf(selected)
    Box(Modifier.fillMaxWidth().background(Color(0x8C07060B)).padding(vertical = 10.dp)) {
        CenteredCarousel(
            gap = 8.dp,
            left = { all.take(idx).forEach { BokehTile(it, false, onSelect) } },
            center = { BokehTile(selected, true, onSelect) },
            right = { all.drop(idx + 1).forEach { BokehTile(it, false, onSelect) } },
        )
    }
}

@Composable
private fun BokehTile(shape: BokehShape, on: Boolean, onSelect: (BokehShape) -> Unit) {
    Box(
        Modifier
            .size(58.dp, 68.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF14121F))
            .border(if (on) 2.dp else 0.dp, if (on) Violet else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable { onSelect(shape) },
    ) {
        BokehArt(shape, Modifier.fillMaxWidth().height(50.dp))
        Text(
            shape.label,
            fontSize = 10.sp,
            color = if (on) Color.White else Color(0xFFECE9F7),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
        )
    }
}

@Composable
private fun BokehArt(shape: BokehShape, modifier: Modifier) {
    Canvas(modifier) {
        val gold = Color(0xFFF0C987)
        val pts = listOf(
            Offset(0.30f, 0.35f) to 0.19f,
            Offset(0.72f, 0.30f) to 0.12f,
            Offset(0.65f, 0.72f) to 0.19f,
            Offset(0.24f, 0.78f) to 0.10f,
        )
        for ((p, rr) in pts) {
            val c = Offset(p.x * size.width, p.y * size.height)
            val r = rr * size.width
            when (shape) {
                BokehShape.Klasik -> {
                    drawCircle(gold.copy(alpha = 0.35f), r, c)
                    drawCircle(gold.copy(alpha = 0.7f), r, c, style = Stroke(r * 0.12f))
                }
                BokehShape.Lembut -> drawCircle(Violet.copy(alpha = 0.4f), r, c)
                BokehShape.Cincin -> drawCircle(gold.copy(alpha = 0.85f), r * 0.85f, c, style = Stroke(r * 0.25f))
                BokehShape.Kilau -> {
                    drawCircle(gold.copy(alpha = 0.45f), r * 0.8f, c)
                    drawLine(gold.copy(alpha = 0.5f), Offset(c.x - r * 1.6f, c.y), Offset(c.x + r * 1.6f, c.y), 1.5f)
                    drawPath(sparklePath(c, r), Color(0xFFFFF7E0))
                }
                BokehShape.Pusaran -> {
                    val ang = Math.toDegrees(atan2((c.y - size.height / 2).toDouble(), (c.x - size.width / 2).toDouble())).toFloat() + 90f
                    rotate(ang, c) {
                        drawOval(gold.copy(alpha = 0.55f), Offset(c.x - r, c.y - r * 0.55f), androidx.compose.ui.geometry.Size(r * 2, r * 1.1f))
                    }
                }
                BokehShape.Hati -> drawPath(heartPath(c, r), Color(0xFFE0405A))
                BokehShape.Bintang -> drawPath(starPath(c, r), gold)
            }
        }
    }
}

private fun heartPath(c: Offset, r: Float) = Path().apply {
    moveTo(c.x, c.y + r * 0.9f)
    cubicTo(c.x - r * 1.3f, c.y + r * 0.1f, c.x - r * 0.9f, c.y - r * 0.9f, c.x, c.y - r * 0.35f)
    cubicTo(c.x + r * 0.9f, c.y - r * 0.9f, c.x + r * 1.3f, c.y + r * 0.1f, c.x, c.y + r * 0.9f)
    close()
}

private fun starPath(c: Offset, r: Float) = Path().apply {
    for (i in 0 until 10) {
        val rad = if (i % 2 == 0) r else r * 0.45f
        val ang = (-90.0 + i * 36.0) * PI / 180.0
        val x = c.x + (rad * cos(ang)).toFloat()
        val y = c.y + (rad * sin(ang)).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun sparklePath(c: Offset, r: Float) = Path().apply {
    moveTo(c.x, c.y - r * 1.6f)
    lineTo(c.x + r * 0.25f, c.y - r * 0.25f)
    lineTo(c.x + r * 1.6f, c.y)
    lineTo(c.x + r * 0.25f, c.y + r * 0.25f)
    lineTo(c.x, c.y + r * 1.6f)
    lineTo(c.x - r * 0.25f, c.y + r * 0.25f)
    lineTo(c.x - r * 1.6f, c.y)
    lineTo(c.x - r * 0.25f, c.y - r * 0.25f)
    close()
}

// ---------------------------------------------------------------- bagian bawah

@Composable
private fun ModeRow(mode: Mode, onSelect: (Mode) -> Unit) {
    val all = Mode.values().toList()
    val idx = all.indexOf(mode)
    CenteredCarousel(
        gap = 18.dp,
        left = { all.take(idx).forEach { ModeLabel(it, false, onSelect) } },
        center = { ModeLabel(mode, true, onSelect) },
        right = { all.drop(idx + 1).forEach { ModeLabel(it, false, onSelect) } },
    )
}

@Composable
private fun ModeLabel(m: Mode, on: Boolean, onSelect: (Mode) -> Unit) {
    Text(
        m.label,
        fontSize = if (on) 15.sp else 13.sp,
        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
        color = if (on) Color.White else Soft,
        maxLines = 1,
        modifier = Modifier.clickable { onSelect(m) },
    )
}

@Composable
private fun Shutter(mode: Mode, recording: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(78.dp).border(3.dp, Color(0xFFF4F1FF), CircleShape).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (mode == Mode.Video) {
            Box(
                Modifier
                    .size(if (recording) 28.dp else 56.dp)
                    .clip(if (recording) RoundedCornerShape(6.dp) else CircleShape)
                    .background(Color(0xFFE5484D))
            )
        } else {
            Box(Modifier.size(56.dp).border(4.dp, Violet, CircleShape))
        }
    }
}

/** Deretan yang item aktifnya selalu tepat di tengah; item di tepi terpotong. */
@Composable
private fun CenteredCarousel(
    gap: Dp,
    left: @Composable RowScope.() -> Unit,
    center: @Composable () -> Unit,
    right: @Composable RowScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).clipToBounds()) {
            Row(
                Modifier.align(Alignment.CenterEnd).wrapContentWidth(Alignment.End, unbounded = true),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
                content = left,
            )
        }
        Spacer(Modifier.width(gap))
        center()
        Spacer(Modifier.width(gap))
        Box(Modifier.weight(1f).clipToBounds()) {
            Row(
                Modifier.align(Alignment.CenterStart).wrapContentWidth(Alignment.Start, unbounded = true),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
                content = right,
            )
        }
    }
}

@Composable
private fun SettingRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp)
        Switch(checked = value, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Violet))
    }
}
