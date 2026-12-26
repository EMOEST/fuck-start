package app.liquidstartup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.runtimeShaderEffect
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle

/** 颜色全部取自 macOS 备忘录截图的像素采样 */
object Palette {
    val base = Color(0xFF1E1E1E)                              // 窗口/详情底色
    val sidebarTint = Color(0xFF272526).copy(alpha = 0.90f)   // 侧栏玻璃材质 tint
    val sidebarFloatTint = Color(0xFF2C2A2B).copy(alpha = 0.80f) // 悬浮侧栏玻璃卡片的 tint（比平面层略亮、略透）
    val listTint = Color(0xFF262425).copy(alpha = 0.88f)      // 列表玻璃材质 tint
    val detailTint = Color(0xFF1E1E1E).copy(alpha = 0.94f)    // 详情玻璃材质 tint
    val text = Color(0xFFF5F5F7)
    val text2 = Color(0xFFA2A0A1)
    val text3 = Color(0xFF7E7D80)
    val yellow = Color(0xFFFFD60A)                            // 系统黄：唯一的强调色
    val danger = Color(0xFFFF6B60)
    val hairlineLight = Color.White.copy(alpha = 0.08f)       // 字段之间的发丝线
    val seamDark = Color(0xFF191718)                          // 列表 → 详情 的暗缝（截图为一条暗线）
    val selRow = Color(0xFF454546)                            // 列表选中行
    val selSideRow = Color(0xFF383735)                        // 侧栏选中行
    val chipFill = Color(0xFF2B2B2B)                          // 搜索框填充
    val dialogFill = Color(0xFF2A2A2C)
    val fieldBg = Color(0xFF1C1C1D)
}

/** 苹果风格连续曲率圆角（官方 com.kyant.shapes 的 Continuous 样式：曲率从直边 0 渐变过渡，替代圆弧硬转） */
fun continuousRounded(radius: Dp): Shape = RoundedRectangle(radius, RoundedCornerStyle.Continuous)

/** BasicText 的统一封装 */
@Composable
fun T(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Palette.text,
    size: TextUnit = 13.sp,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    lineHeight: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign = TextAlign.Unspecified,
    fontFamily: FontFamily? = null
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = size,
            fontWeight = weight,
            lineHeight = lineHeight,
            letterSpacing = letterSpacing,
            textAlign = textAlign,
            fontFamily = fontFamily
        ),
        maxLines = maxLines,
        overflow = overflow
    )
}

// ------------------------------------------------------------------ 布局常量（顶栏与三栏共用）
val SidebarWidth = 240.dp
val ListWidth = 348.dp
val TopBarHeight = 58.dp
val TopBarFadeHeight = 26.dp   // 顶栏下沿的渐进模糊/渐隐拖尾高度
val ContentTopInset = TopBarHeight + TopBarFadeHeight + 4.dp   // 三栏初始内容从拖尾下方开始，滚动时才进入模糊区
// 悬浮侧栏（照 macOS 备忘录）：圆角液态玻璃卡片浮在平面层之上，左/上/下留 10dp、右侧到列表列留 8dp
val SidebarFloatInset = 10.dp
val SidebarFloatGap = 8.dp
val SidebarFloatWidth = SidebarWidth - SidebarFloatInset - SidebarFloatGap   // 222dp
val SidebarFloatRadius = 20.dp

// ------------------------------------------------------------------ glass materials
// 全部基于官方 io.github.kyant0:backdrop 的 Modifier.drawBackdrop。
// 这里玻璃是"承载与分隔内容的材质"：三栏各是一块对底层深色材质做 blur + colorControls 再上 tint 的
// 磨砂玻璃板，靠 1px 缝线分隔；控件级只保留薄胶囊（blur 3dp + 很小的 lens + 1px 亮边），没有投影。

/** 栏材质：整栏玻璃板（无圆角、无高光、无阴影） */
fun Modifier.materialGlass(backdrop: Backdrop, tint: Color): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { RectangleShape },
    effects = {
        blur(24.dp.toPx())
        colorControls(saturation = 1.1f)
    },
    highlight = null,
    shadow = null,
    onDrawSurface = { drawRect(tint) }
)

/** 控件级薄玻璃胶囊：blur(3dp) + lens(8, 12) + 1px 亮边（官方 HighlightStyle.Plain） */
fun Modifier.chipGlass(
    backdrop: Backdrop,
    tint: Color = Color.Transparent,
    edge: Color = Color.White.copy(alpha = 0.085f)
): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { Capsule() },
    effects = {
        vibrancy()
        blur(3.dp.toPx())
        lens(8.dp.toPx(), 12.dp.toPx())
    },
    highlight = { Highlight(width = 1.dp, blurRadius = 0.25.dp, style = HighlightStyle.Plain(color = edge)) },
    shadow = null,
    onDrawSurface = { drawRect(tint) }
)

/** 对话框：深色磨砂玻璃（官方效果管线，去掉彩色，只留很淡的亮边） */
fun Modifier.dialogGlass(backdrop: Backdrop): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { RoundedRectangle(16.dp, RoundedCornerStyle.Continuous) },
    effects = {
        colorControls(saturation = 1.1f)
        blur(10.dp.toPx())
        lens(14.dp.toPx(), 20.dp.toPx(), depthEffect = true)
    },
    highlight = { Highlight(width = 1.dp, blurRadius = 0.25.dp, style = HighlightStyle.Plain(color = Color.White.copy(alpha = 0.10f))) },
    shadow = { Shadow(radius = 36.dp, offset = DpOffset(0.dp, 14.dp), color = Color.Black.copy(alpha = 0.5f)) },
    onDrawSurface = { drawRect(Palette.dialogFill.copy(alpha = 0.96f)) }
)

/** 左下角设置弹层：比对话框更通透的液态玻璃（保留少量底层透出，弹层内控件的折射才看得见） */
fun Modifier.popoverGlass(backdrop: Backdrop): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { RoundedRectangle(20.dp, RoundedCornerStyle.Continuous) },
    effects = {
        vibrancy()
        blur(16.dp.toPx())
        lens(18.dp.toPx(), 30.dp.toPx(), depthEffect = true)
    },
    highlight = { Highlight(width = 1.dp, blurRadius = 0.5.dp, style = HighlightStyle.Plain(color = Color.White.copy(alpha = 0.14f))) },
    shadow = { Shadow(radius = 20.dp, offset = DpOffset(0.dp, 8.dp), color = Color.Black.copy(alpha = 0.48f)) },
    onDrawSurface = { drawRect(Palette.dialogFill.copy(alpha = 0.91f)) }
)

/**
 * 悬浮侧栏卡片（macOS 26 备忘录式）：官方效果管线的液态玻璃圆角卡片。
 * 包围线刻意做得很克制：一道很淡的柔光边（低 alpha + 较大 blurRadius 的羽化边缘，不是生硬的 1px 白线），
 * lens 折射也收小一点，配柔和投影让卡片像一整块浮在平面上的玻璃。
 */
fun Modifier.floatingGlass(backdrop: Backdrop, tint: Color): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { RoundedRectangle(SidebarFloatRadius, RoundedCornerStyle.Continuous) },
    effects = {
        vibrancy()
        blur(16.dp.toPx())
        lens(14.dp.toPx(), 24.dp.toPx(), depthEffect = true)
    },
    highlight = { Highlight(width = 1.dp, blurRadius = 2.dp, style = HighlightStyle.Plain(color = Color.White.copy(alpha = 0.08f))) },
    shadow = { Shadow(radius = 30.dp, offset = DpOffset(0.dp, 8.dp), color = Color.Black.copy(alpha = 0.36f)) },
    onDrawSurface = { drawRect(tint) }
)

/**
 * 顶栏渐进模糊（官方 blur() + runtimeShaderEffect 遮罩，参考官方 ProgressiveBlurContent 的 AlphaMask 写法）：
 * 三段高斯卷积核 16dp → 8dp → 3dp → 无 随 y 逐段交叉渐隐，核大小沿 y 轴递减；
 * 最后叠一层向下渐隐的栏材质色 tint。所有模糊都是真高斯，没有多采样噪点。
 */
private const val ALPHA_FADE_SHADER = """
uniform shader content;
uniform float fadeStart;
uniform float fadeEnd;

half4 main(float2 coord) {
    float a = 1.0 - smoothstep(fadeStart, fadeEnd, coord.y);
    half4 c = content.eval(coord);
    return c * a;
}
"""

private fun Modifier.fadingBlur(
    backdrop: Backdrop,
    key: String,
    radius: Dp,
    fadeStart: Dp,
    fadeEnd: Dp
): Modifier = drawPlainBackdrop(
    backdrop = backdrop,
    shape = { RectangleShape },
    effects = {
        blur(radius.toPx())
        runtimeShaderEffect(key, ALPHA_FADE_SHADER, "content") {
            setFloatUniform("fadeStart", fadeStart.toPx())
            setFloatUniform("fadeEnd", fadeEnd.toPx())
        }
    }
)

/** 顶栏背景：从内容层采样，卷积核大小随 y 递减的渐进模糊（16 → 8 → 3 dp → 清晰）+ 向下渐隐 tint */
@Composable
fun ProgressiveBlurBar(backdrop: Backdrop, modifier: Modifier = Modifier) {
    val total = TopBarHeight + TopBarFadeHeight   // 58 + 22 = 80dp
    Box(modifier.fillMaxWidth().height(total)) {
        // ③ 最弱模糊 3dp：66dp 起向下沿交叉渐隐回清晰
        Box(Modifier.fillMaxSize().fadingBlur(backdrop, "PB3", 3.dp, total - 14.dp, total))
        // ② 中等模糊 8dp：36..62dp 间由 blur16 交叉过渡到 blur3
        Box(Modifier.fillMaxWidth().height(62.dp).fadingBlur(backdrop, "PB2", 8.dp, 36.dp, 62.dp))
        // ① 最强模糊 16dp：顶部 0..14dp 全强，14..38dp 间向 blur8 过渡
        Box(Modifier.fillMaxWidth().height(38.dp).fadingBlur(backdrop, "PB1", 16.dp, 14.dp, 38.dp))
        // 栏材质色：顶部浓、向下渐隐（盖在模糊上，让顶栏文字始终可读）
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Palette.base.copy(alpha = 0.72f),
                        0.6f to Palette.base.copy(alpha = 0.30f),
                        1f to Color.Transparent
                    )
                )
            )
        )
    }
}

// ------------------------------------------------------------------ small building blocks

/** 对话框里的实色胶囊按钮 */
@Composable
fun PillButton(
    label: String,
    bg: Color,
    fg: Color = Palette.text,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .clip(Capsule())
            .background(bg)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        T(label, color = fg, size = 13.sp, weight = FontWeight.SemiBold)
    }
}

/** 细发丝线 */
@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = Palette.hairlineLight) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(color))
}
