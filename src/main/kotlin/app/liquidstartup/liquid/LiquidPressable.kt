package app.liquidstartup.liquid

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * 从官方 LiquidButton 派生的可交互液态玻璃控件（保留官方效果管线，并补上桌面 hover）：
 *  - 光学：drawBackdrop 的 vibrancy + blur + lens 折射（按下/拖动时随位移与形变滑动）；
 *  - 按压：InteractiveHighlight 的径向高光着色器 + 4dp 级放大 + 沿拖动方向拉伸；
 *  - 弹性：InteractiveHighlight 的 spring 回弹 + hover 的 spring 缩放/亮边；
 *  - hover：只在绘制 lambda 里读动画值，避免每帧重组。
 */
@Composable
fun LiquidPressable(
    onClick: () -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: () -> Shape = { Capsule() },
    blurRadius: Dp = 2.dp,
    lensRadius: Dp = 12.dp,
    lensHeight: Dp = 24.dp,
    pressLift: Dp = 4.dp,
    dragFollow: Float = 0.05f,
    rimAlpha: Float = 0.10f,
    hoverScale: Float = 0.012f,
    shadow: (() -> Shadow)? = null,
    surface: DrawScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit
) {
    val animationScope = rememberCoroutineScope()
    val enabledState = rememberUpdatedState(enabled)
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(animationScope = animationScope, canPress = { enabledState.value })
    }
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val hover = animateFloatAsState(
        targetValue = if (hovered && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 320f),
        label = "hover"
    )

    Box(
        modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = shape,
                effects = {
                    vibrancy()
                    blur(blurRadius.toPx())
                    lens(lensRadius.toPx(), lensHeight.toPx())
                },
                layerBlock = {
                    val h = hover.value
                    val width = size.width
                    val height = size.height
                    val press = interactiveHighlight.pressProgress
                    val scale = lerp(1f + hoverScale * h, 1f + hoverScale * h + pressLift.toPx() / size.height, press)
                    val maxOffset = size.minDimension
                    val offset = interactiveHighlight.offset
                    translationX = maxOffset * tanh(dragFollow * offset.x / maxOffset)
                    translationY = maxOffset * tanh(dragFollow * offset.y / maxOffset)
                    val maxDragScale = pressLift.toPx() / size.height
                    val offsetAngle = atan2(offset.y, offset.x)
                    scaleX = scale + maxDragScale * abs(cos(offsetAngle) * offset.x / size.maxDimension) * (width / height).fastCoerceAtMost(1f)
                    scaleY = scale + maxDragScale * abs(sin(offsetAngle) * offset.y / size.maxDimension) * (height / width).fastCoerceAtMost(1f)
                },
                highlight = {
                    val h = hover.value
                    val press = interactiveHighlight.pressProgress
                    Highlight(
                        width = 1.dp,
                        blurRadius = 0.25.dp,
                        style = HighlightStyle.Plain(color = Color.White.copy(alpha = (rimAlpha + 0.16f * h + 0.08f * press).coerceIn(0f, 1f)))
                    )
                },
                shadow = shadow,
                onDrawSurface = {
                    drawRect(Color.White.copy(alpha = 0.045f * hover.value))
                    surface()
                }
            )
            .clickable(
                interactionSource = hoverSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .hoverable(hoverSource)
            .then(interactiveHighlight.modifier)
            .then(interactiveHighlight.gestureModifier)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default),
        contentAlignment = Alignment.Center,
        content = content
    )
}
