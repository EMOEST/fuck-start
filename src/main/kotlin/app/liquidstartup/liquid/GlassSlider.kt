// 液态玻璃连续滑块：沿用官方 LiquidToggle 的组合方式（DampedDragAnimation 拖拽/弹性 + 官方 drawBackdrop 的折射 / 高光 / 色散）
package app.liquidstartup.liquid

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/**
 * 液态玻璃滑块（值域 0..1）：
 *  - 轨道：Capsule，底色 + 已选部分（默认系统黄），由 DampedDragAnimation 的值驱动；
 *  - 拇指：和官方 LiquidToggle 相同的液态玻璃水滴 —— 平时是白色，按下/拖动时变透明并折射轨道（色散 lens + 高光 + 内阴影 + 速度拉伸）；
 *  - 拖拇指或点击轨道任意位置都能改值；外部值变化 / revision 变化时用弹簧对齐（失败回滚）。
 */
@Composable
fun GlassSlider(
    value: () -> Float,
    onValueChange: (Float) -> Unit,
    onValueChangeStarted: () -> Unit = {},
    onValueChangeFinished: () -> Unit = {},
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    revision: Int = 0,
    accentColor: Color = Color(0xFFFFD60A),
    trackColor: Color = Color(0xFF787880).copy(alpha = 0.34f)
) {
    val density = LocalDensity.current
    val thumbW = 22.dp
    val thumbH = 22.dp
    val pad = 4.dp
    val thumbWpx = with(density) { thumbW.toPx() }
    val padPx = with(density) { pad.toPx() }

    val animationScope = rememberCoroutineScope()
    var trackWidth by remember { mutableIntStateOf(0) }
    val travelPx = (trackWidth - thumbWpx - padPx * 2f).coerceAtLeast(1f)
    // DampedDragAnimation 在 remember 里只记住首次组合时的 lambda，所以可变参数 / 回调都经 State 读取最新值
    val travelState = remember { mutableFloatStateOf(travelPx) }
    travelState.floatValue = travelPx
    val changeStarted by rememberUpdatedState(onValueChangeStarted)
    val changeFinished by rememberUpdatedState(onValueChangeFinished)
    val changeValue by rememberUpdatedState(onValueChange)

    var didDrag by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(value().coerceIn(0f, 1f)) }
    val dampedDragAnimation = remember(animationScope) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = fraction,
            valueRange = 0f..1f,
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 1.25f,
            onDragStarted = { changeStarted() },
            onDragStopped = {
                if (didDrag) didDrag = false
                changeFinished()
            },
            onDrag = { _, dragAmount ->
                if (!didDrag) didDrag = dragAmount.x != 0f
                val next = (fraction + dragAmount.x / travelState.floatValue).coerceIn(0f, 1f)
                if (next != fraction) {
                    fraction = next
                    changeValue(next)
                }
            }
        )
    }
    LaunchedEffect(dampedDragAnimation) {
        snapshotFlow { fraction }.collectLatest { f -> dampedDragAnimation.updateValue(f) }
    }
    // 与 LiquidToggle 相同的同步效果：外部值变化（回滚 / 重置）或 revision 变化时，冷流无条件先发一次当前值
    LaunchedEffect(value, revision) {
        snapshotFlow { value().coerceIn(0f, 1f) }.collectLatest { target ->
            if (abs(target - fraction) > 0.0005f) {
                fraction = target
                dampedDragAnimation.animateToValue(target)
            }
        }
    }

    val trackBackdrop = rememberLayerBackdrop()

    Box(
        modifier
            .height(30.dp)
            .onSizeChanged { trackWidth = it.width }
            .pointerInput(travelPx, thumbWpx) {
                detectTapGestures { pos ->
                    val target = ((pos.x - padPx - thumbWpx / 2f) / travelPx).coerceIn(0f, 1f)
                    changeStarted()
                    fraction = target
                    dampedDragAnimation.animateToValue(target)
                    changeValue(target)
                    changeFinished()
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        // 轨道（胶囊）：底色 + 已选部分（画到拇指中心）
        Box(
            Modifier
                .layerBackdrop(trackBackdrop)
                .clip(Capsule())
                .drawBehind {
                    val t = dampedDragAnimation.value
                    drawRect(trackColor)
                    val fillW = (padPx + travelPx * t + thumbWpx / 2f).coerceIn(0f, size.width)
                    if (fillW > 0f) {
                        drawRoundRect(accentColor, size = Size(fillW, size.height), cornerRadius = CornerRadius(size.height / 2f))
                    }
                }
                .fillMaxWidth()
                .height(12.dp)
        )

        // 拇指：液态玻璃水滴（同官方 LiquidToggle 的拇指做法）
        Box(
            Modifier
                .graphicsLayer {
                    translationX = padPx + travelPx * dampedDragAnimation.value
                }
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(
                        backdrop,
                        rememberBackdrop(trackBackdrop) { drawBackdrop ->
                            val progress = dampedDragAnimation.pressProgress
                            val scaleX = lerp(2f / 3f, 0.75f, progress)
                            val scaleY = lerp(0f, 0.75f, progress)
                            scale(scaleX, scaleY) {
                                drawBackdrop()
                            }
                        }
                    ),
                    shape = { Capsule() },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        blur(6f.dp.toPx() * (1f - progress))
                        lens(
                            4f.dp.toPx() * progress,
                            9f.dp.toPx() * progress,
                            chromaticAberration = true
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Ambient.copy(
                            width = Highlight.Ambient.width / 1.5f,
                            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                            alpha = progress
                        )
                    },
                    shadow = {
                        Shadow(
                            radius = 4f.dp,
                            color = Color.Black.copy(alpha = 0.10f)
                        )
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(
                            radius = 4f.dp * progress,
                            alpha = progress
                        )
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 50f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(Color.White.copy(alpha = 1f - progress))
                    }
                )
                .size(thumbW, thumbH)
        )
    }
}
