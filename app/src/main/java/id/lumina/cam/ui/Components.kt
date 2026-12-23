package id.lumina.cam.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.lumina.cam.camera.FlashOpt
import id.lumina.cam.effects.BokehShape
import id.lumina.cam.effects.ColorLook
import id.lumina.cam.effects.SceneType
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal val Ink = Color(0xFF1D1550)
internal val Soft = Color(0xFFBDB8D6)

/** Klik dengan efek membal kecil saat ditekan. */
@Composable
internal fun Modifier.bounceClick(onClick: () -> Unit): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val cb by rememberUpdatedState(onClick)
    val s by animateFloatAsState(
        if (pressed) 0.86f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    return this
        .graphicsLayer { scaleX = s; scaleY = s }
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = { pressed = true; tryAwaitRelease(); pressed = false },
                onTap = { cb() },
            )
        }
}

/** Deretan yang item terpilihnya meluncur halus ke tengah. */
@Composable
internal fun <T> SlidingCarousel(
    items: List<T>,
    selected: Int,
    gap: Dp,
    modifier: Modifier = Modifier,
    itemContent: @Composable (item: T, index: Int, sel: Float) -> Unit,
) {
    val centers = remember(items.size) { mutableStateListOf<Float>().apply { repeat(items.size) { add(0f) } } }
    var width by remember { mutableFloatStateOf(0f) }
    val target = if (selected in centers.indices && width > 0f) width / 2f - centers[selected] else 0f
    val offset by animateFloatAsState(target, spring(dampingRatio = 0.8f, stiffness = 300f), label = "carousel")
    Box(modifier.fillMaxWidth().clipToBounds().onSizeChanged { width = it.width.toFloat() }) {
        Row(
            Modifier
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .offset { IntOffset(offset.roundToInt(), 0) },
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { i, item ->
                val sel by animateFloatAsState(if (i == selected) 1f else 0f, tween(220), label = "sel")
                Box(Modifier.onGloballyPositioned { c -> centers[i] = c.positionInParent().x + c.size.width / 2f }) {
                    itemContent(item, i, sel)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- atas

@Composable
internal fun TopBar(
    flash: FlashOpt,
    hdrOn: Boolean,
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
        val flashIcon = flashIconFor(flash)
        val on = flash != FlashOpt.Mati
        val borderColor by animateColorAsState(if (on) Violet else Color.Transparent, tween(200), label = "flashBorder")
        Box(
            Modifier
                .size(34.dp, 30.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                .bounceClick(onFlash),
            contentAlignment = Alignment.Center,
        ) {
            Icon(flashIcon, "Flash", tint = if (on) Violet else Soft, modifier = Modifier.size(20.dp))
        }
        Text(
            "GAYA", color = Color(0xFFD6D2E6), fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.bounceClick(onGaya),
        )
        val hColor by animateColorAsState(if (hdrOn) Violet else Soft, tween(200), label = "hdr")
        Row(Modifier.bounceClick(onHdr)) {
            Text("H", color = hColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("DR", color = Color(0xFFD6D2E6), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        val aiColor by animateColorAsState(if (ai) Violet else Color(0xFFD6D2E6), tween(200), label = "ai")
        Icon(Icons.Filled.AutoAwesome, "AI", tint = aiColor, modifier = Modifier.size(20.dp).bounceClick(onAi))
        Icon(
            Icons.Filled.Settings, "Pengaturan kamera", tint = Color(0xFFD6D2E6),
            modifier = Modifier.size(20.dp).bounceClick(onSettings),
        )
    }
}

internal fun flashIconFor(f: FlashOpt): ImageVector = when (f) {
    FlashOpt.Mati -> Icons.Filled.FlashOff
    FlashOpt.Nyala -> Icons.Filled.FlashOn
    FlashOpt.Auto -> Icons.Filled.FlashAuto
    FlashOpt.Senter -> Icons.Filled.FlashlightOn
}

@Composable
internal fun FlashMenu(selected: FlashOpt, onSelect: (FlashOpt) -> Unit, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xC707060B)).padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlashOpt.values().forEach { opt ->
            val on = opt == selected
            val bg by animateColorAsState(if (on) Color(0xFF1F1C30) else Color.Transparent, tween(180), label = "fbg")
            Column(
                Modifier
                    .size(54.dp, 56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .border(if (on) 1.5.dp else 0.dp, if (on) Violet else Color.Transparent, RoundedCornerShape(10.dp))
                    .bounceClick { onSelect(opt) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(flashIconFor(opt), opt.label, tint = if (on) Violet else Soft, modifier = Modifier.size(20.dp))
                Spacer(Modifier.height(3.dp))
                Text(opt.label, fontSize = 10.sp, color = if (on) Color.White else Soft)
            }
        }
    }
}

@Composable
internal fun SceneChip(scene: SceneType) {
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xB307060B)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(Icons.Filled.AutoAwesome, null, tint = Violet, modifier = Modifier.size(13.dp))
        Text("AI · " + scene.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------- pratinjau

@Composable
internal fun GridOverlay() {
    Canvas(Modifier.fillMaxWidth().height(2000.dp)) {
        val c = Color(0x24FFFFFF)
        for (i in 1..2) {
            drawLine(c, Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), 1f)
            drawLine(c, Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), 1f)
        }
    }
}

@Composable
internal fun LensRow(values: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        values.forEachIndexed { i, mm ->
            val on = i == selected
            val bg by animateColorAsState(if (on) Violet else Color(0x8C000000), tween(220), label = "lensBg")
            val sc by animateFloatAsState(
                if (on) 1.15f else 1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                label = "lensScale",
            )
            Box(
                Modifier
                    .graphicsLayer { scaleX = sc; scaleY = sc }
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .border(1.dp, if (on) Violet else Color(0xFF6A5FB0), CircleShape)
                    .bounceClick { onSelect(i) },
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
internal fun RoundIcon(icon: ImageVector, desc: String, active: Boolean, onClick: () -> Unit) {
    val bc by animateColorAsState(if (active) Violet else Color.Transparent, tween(200), label = "riBorder")
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0x8C000000))
            .border(1.dp, bc, CircleShape)
            .bounceClick(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Color(0xFFD9D3FF), modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun ApertureSlider(strength: Float, onChange: (Float) -> Unit) {
    val f = 16f * (1.4f / 16f).pow(strength)
    Column(Modifier.width(200.dp).padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Violet).padding(horizontal = 8.dp, vertical = 2.dp)) {
            Text(
                "f/" + String.format(Locale.US, "%.1f", f),
                color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            )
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

// ---------------------------------------------------------------- baki efek

@Composable
internal fun LookTray(selected: ColorLook, onSelect: (ColorLook) -> Unit) {
    val all = remember { ColorLook.values().toList() }
    Box(Modifier.fillMaxWidth().background(Color(0x8C07060B)).padding(vertical = 10.dp)) {
        SlidingCarousel(items = all, selected = all.indexOf(selected), gap = 10.dp) { look, _, sel ->
            LookTile(look, sel, onSelect)
        }
    }
}

@Composable
private fun LookTile(look: ColorLook, sel: Float, onSelect: (ColorLook) -> Unit) {
    val a = Color(look.tileA)
    val b = Color(look.tileB)
    Column(
        Modifier.graphicsLayer { scaleX = 1f + 0.12f * sel; scaleY = 1f + 0.12f * sel }.bounceClick { onSelect(look) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(colorStops = arrayOf(0f to a, 0.5f to a, 0.5f to b, 1f to b)))
                .border(if (sel > 0.5f) 2.dp else 0.dp, Violet, RoundedCornerShape(10.dp))
        )
        Spacer(Modifier.height(3.dp))
        Text(
            look.label, fontSize = 10.sp, maxLines = 1,
            color = lerp(Soft, Color.White, sel),
            fontWeight = if (sel > 0.5f) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
internal fun BokehTray(selected: BokehShape, onSelect: (BokehShape) -> Unit) {
    val all = remember { BokehShape.values().toList() }
    Box(Modifier.fillMaxWidth().background(Color(0x8C07060B)).padding(vertical = 10.dp)) {
        SlidingCarousel(items = all, selected = all.indexOf(selected), gap = 8.dp) { shape, _, sel ->
            BokehTile(shape, sel, onSelect)
        }
    }
}

@Composable
private fun BokehTile(shape: BokehShape, sel: Float, onSelect: (BokehShape) -> Unit) {
    Box(
        Modifier
            .graphicsLayer { scaleX = 1f + 0.1f * sel; scaleY = 1f + 0.1f * sel }
            .size(58.dp, 68.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF14121F))
            .border(if (sel > 0.5f) 2.dp else 0.dp, Violet, RoundedCornerShape(10.dp))
            .bounceClick { onSelect(shape) },
    ) {
        BokehArt(shape, Modifier.fillMaxWidth().height(50.dp))
        Text(
            shape.label,
            fontSize = 10.sp,
            color = lerp(Color(0xFFBDB8D6), Color.White, sel),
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
                    val ang = Math.toDegrees(
                        atan2((c.y - size.height / 2).toDouble(), (c.x - size.width / 2).toDouble())
                    ).toFloat() + 90f
                    rotate(ang, c) {
                        drawOval(
                            gold.copy(alpha = 0.55f),
                            Offset(c.x - r, c.y - r * 0.55f),
                            androidx.compose.ui.geometry.Size(r * 2, r * 1.1f),
                        )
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

// ---------------------------------------------------------------- bawah

@Composable
internal fun ModeRow(mode: Mode, onSelect: (Mode) -> Unit) {
    val all = remember { Mode.values().toList() }
    SlidingCarousel(items = all, selected = all.indexOf(mode), gap = 18.dp) { m, _, sel ->
        Text(
            m.label,
            fontSize = (13f + 2f * sel).sp,
            fontWeight = if (sel > 0.5f) FontWeight.Medium else FontWeight.Normal,
            color = lerp(Soft, Color.White, sel),
            maxLines = 1,
            modifier = Modifier.clickable { onSelect(m) },
        )
    }
}

@Composable
internal fun Shutter(mode: Mode, recording: Boolean, busy: Boolean, onClick: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val cb by rememberUpdatedState(onClick)
    val scale by animateFloatAsState(
        if (pressed) 0.9f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "shutterScale",
    )
    val innerSize by animateDpAsState(
        when {
            mode == Mode.Video && recording -> 28.dp
            pressed -> 48.dp
            else -> 56.dp
        },
        spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "shutterInner",
    )
    val corner by animateDpAsState(if (mode == Mode.Video && recording) 6.dp else 30.dp, tween(200), label = "corner")
    val innerColor by animateColorAsState(if (mode == Mode.Video) Color(0xFFE5484D) else Color.Transparent, tween(250), label = "innerColor")
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(78.dp)
            .border(3.dp, Color(0xFFF4F1FF), CircleShape)
            .clip(CircleShape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = { pressed = true; tryAwaitRelease(); pressed = false },
                    onTap = { cb() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(corner))
                .background(innerColor)
                .border(if (mode == Mode.Video) 0.dp else 4.dp, Violet, RoundedCornerShape(corner))
        )
        if (busy) {
            CircularProgressIndicator(color = Violet, strokeWidth = 3.dp, modifier = Modifier.size(66.dp))
        }
    }
}

@Composable
internal fun SettingRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp)
        Switch(checked = value, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Violet))
    }
}
