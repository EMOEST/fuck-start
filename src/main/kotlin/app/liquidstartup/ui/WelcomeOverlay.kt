package app.liquidstartup.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liquidstartup.AppState
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

// 欢迎层时间轴（秒）：粒子汇聚成字 → 停留 → 粒子向外散开 + 面纱淡出（最慢的粒子在 2.55+0.30+0.82=3.67s 散完）
private const val FORM_END = 1.15f
private const val HOLD_END = 2.55f
private const val TOTAL = 3.7f

private class WelcomeParticle(
    val home: Offset,
    val start: Offset,
    val delay: Float,
    val wobblePhase: Float,
    val exitDir: Offset,
    val exitDist: Float,
    val exitDelay: Float,
    val radius: Float,
    val brightness: Float
)

private class WelcomeRaster(val bitmap: ImageBitmap, val particles: List<WelcomeParticle>) {
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height
}

/** 把「欢迎，名字」栅格化，采样笔画像素作为粒子的最终位置，并给每个粒子随机起点 / 抖动 / 散开方向 */
private fun rasterizeWelcome(text: String, measurer: TextMeasurer, density: Density): WelcomeRaster {
    val fontSize = when {
        text.length <= 6 -> 46.sp
        text.length <= 10 -> 38.sp
        text.length <= 15 -> 30.sp
        else -> 24.sp
    }
    val layout = measurer.measure(
        text = text,
        style = TextStyle(color = Color.White, fontSize = fontSize, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
    )
    val w = layout.size.width.coerceAtLeast(1)
    val h = layout.size.height.coerceAtLeast(1)
    val bitmap = ImageBitmap(w, h)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, GraphicsCanvas(bitmap), Size(w.toFloat(), h.toFloat())) {
        drawText(layout, topLeft = Offset.Zero)
    }
    val pixels = bitmap.toPixelMap()
    val homes = ArrayList<Offset>()
    val step = 2
    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            if (pixels[x, y].alpha > 0.35f) homes += Offset(x + 0.5f, y + 0.5f)
            x += step
        }
        y += step
    }
    val rnd = java.util.Random(text.hashCode().toLong())
    val cx = w / 2f
    val cy = h / 2f
    val particles = homes.map { home ->
        val angle = rnd.nextFloat() * (2f * Math.PI.toFloat())
        val dist = 240f + rnd.nextFloat() * 520f
        val start = Offset(home.x + cos(angle) * dist, home.y + sin(angle) * dist * 0.72f)
        val outAngle = atan2(home.y - cy, home.x - cx) + (rnd.nextFloat() - 0.5f) * 1.3f
        WelcomeParticle(
            home = home,
            start = start,
            delay = rnd.nextFloat(),
            wobblePhase = rnd.nextFloat() * 6.28f,
            exitDir = Offset(cos(outAngle), sin(outAngle)),
            exitDist = 120f + rnd.nextFloat() * 260f,
            exitDelay = rnd.nextFloat(),
            radius = 1.1f + rnd.nextFloat() * 0.9f,
            brightness = 0.72f + rnd.nextFloat() * 0.28f
        )
    }
    return WelcomeRaster(bitmap, particles)
}

/**
 * 按时段变化的欢迎语（仿 Claude 的问候习惯）：
 * 05–08 早上好 · 09–11 上午好 · 12–13 中午好 · 14–17 下午好 · 18–22 晚上好 · 23–04 夜深了
 */
fun welcomeGreeting(hour: Int): String = when (hour) {
    in 5..8 -> "早上好"
    in 9..11 -> "上午好"
    in 12..13 -> "中午好"
    in 14..17 -> "下午好"
    in 18..22 -> "晚上好"
    else -> "夜深了"
}

/** 当前时刻的欢迎语，例如「下午好，东东」「夜深了，东东」 */
fun welcomeTextFor(name: String, hour: Int = java.time.LocalTime.now().hour): String = "${welcomeGreeting(hour)}，$name"

/**
 * 启动欢迎层：官方 `drawPlainBackdrop` 的 blur 面纱盖在应用内容层上（淡入 / 退场淡出），
 * 中间用粒子从四周汇聚出「时段问候，名字」（早上好 / 上午好 / 中午好 / 下午好 / 晚上好 / 夜深了），
 * 停留片刻后粒子向外散开、淡出，再露出主界面。
 * 点击任意处可跳过停留直接进入退场；`welcomeHold`（仅 LG_DEMO=welcome）停在成型画面便于截图。
 */
@Composable
fun WelcomeOverlay(state: AppState, backdrop: Backdrop) {
    val name = state.welcomeName ?: return
    val text = remember(name) { welcomeTextFor(name) }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val raster = remember(text, density) { rasterizeWelcome(text, measurer, density) }
    val time = remember(raster) { mutableFloatStateOf(0f) }
    val veilAlpha = remember(raster) { mutableFloatStateOf(0f) }

    fun applyTime(t: Float) {
        time.floatValue = t
        val veilIn = (t / 0.30f).coerceIn(0f, 1f)
        val exitT = ((t - HOLD_END) / (TOTAL - HOLD_END)).coerceIn(0f, 1f)
        veilAlpha.floatValue = veilIn * (1f - exitT * exitT * (3f - 2f * exitT))
    }

    LaunchedEffect(raster) {
        applyTime(0f)
        val start = withFrameNanos { it }
        var offset = 0f
        while (true) {
            val now = withFrameNanos { it }
            var t = (now - start) / 1_000_000_000f + offset
            if (state.welcomeSkip && t < HOLD_END) {
                offset += HOLD_END - t
                t = HOLD_END
            }
            if (state.welcomeHold) {
                // 演示：动画推进到成型后停住，保持画面方便截图
                applyTime(minOf(t, FORM_END + 0.6f))
                if (t >= FORM_END + 0.6f) break
            } else {
                if (t >= TOTAL) {
                    state.dismissWelcome()
                    break
                }
                applyTime(t)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { state.skipWelcome() } }
    ) {
        // 面纱：官方 blur 采样应用内容层 + 深色压暗，进入时淡入、退场时随粒子散开淡出
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = veilAlpha.floatValue }
                .drawPlainBackdrop(
                    backdrop = backdrop,
                    shape = { RectangleShape },
                    effects = { blur(26.dp.toPx()) }
                )
        )
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = veilAlpha.floatValue * 0.62f }
                .background(Palette.base)
        )
        Canvas(Modifier.fillMaxSize()) {
            drawWelcomeParticles(raster, time.floatValue)
        }
    }
}

private fun DrawScope.drawWelcomeParticles(raster: WelcomeRaster, t: Float) {
    val rasterW = raster.width.toFloat()
    val rasterH = raster.height.toFloat()
    val topLeft = Offset((size.width - rasterW) / 2f, (size.height - rasterH) / 2f - size.height * 0.03f)

    // 成型后的柔和底光 + 一层淡字（让粒子形成的文字更清晰）
    val formed = ((t - 0.35f) / (FORM_END - 0.35f)).coerceIn(0f, 1f)
    val exitOut = ((t - HOLD_END) / (TOTAL - HOLD_END)).coerceIn(0f, 1f)
    val glow = formed * (1f - exitOut)
    if (glow > 0f) {
        val center = Offset(size.width / 2f, topLeft.y + rasterH / 2f)
        val radius = maxOf(rasterW, rasterH) * 1.2f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFFF3D6).copy(alpha = 0.10f * glow), Color.Transparent),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center,
            blendMode = BlendMode.Plus
        )
        drawImage(raster.bitmap, topLeft = topLeft, alpha = 0.26f * glow)
    }

    // 粒子：从四周汇聚到笔画位置 → 停留时轻微闪烁 → 向外散开并淡出
    for (p in raster.particles) {
        val form = ((t - p.delay * 0.38f) / 0.85f).coerceIn(0f, 1f)
        if (form <= 0f) continue
        val ease = 1f - (1f - form) * (1f - form) * (1f - form)
        var x = topLeft.x + p.start.x + (p.home.x - p.start.x) * ease
        var y = topLeft.y + p.start.y + (p.home.y - p.start.y) * ease
        x += sin(t * 2.1f + p.wobblePhase) * 1.25f
        y += cos(t * 1.7f + p.wobblePhase) * 0.95f
        var alpha = form * p.brightness
        val et = ((t - HOLD_END - p.exitDelay * 0.30f) / 0.82f).coerceIn(0f, 1f)
        if (et > 0f) {
            val e = et * et
            x += p.exitDir.x * p.exitDist * e
            y += p.exitDir.y * p.exitDist * e - 22f * e
            alpha *= (1f - et) * (1f - et)
        }
        if (alpha <= 0.01f) continue
        val center = Offset(x, y)
        drawCircle(Color(0xFFFFF5DC).copy(alpha = alpha * 0.22f), radius = p.radius * 3.2f, center = center, blendMode = BlendMode.Plus)
        drawCircle(Color.White.copy(alpha = alpha), radius = p.radius, center = center, blendMode = BlendMode.Plus)
    }
}
