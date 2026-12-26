package app.liquidstartup.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import app.liquidstartup.AppState
import app.liquidstartup.DialogState
import com.kyant.backdrop.Backdrop
import java.awt.Frame
import java.awt.event.WindowEvent
import kotlin.math.roundToInt

fun toggleMaximize(windowState: WindowState) {
    windowState.placement =
        if (windowState.placement == WindowPlacement.Maximized) WindowPlacement.Floating else WindowPlacement.Maximized
}

/** 侧栏收起时左区（交通灯 + 新建/侧栏图标）的宽度；此时它压在列表列左端 */
private val CollapsedLeftWidth = 146.dp

/**
 * 顶栏（照备忘录的顶栏结构）：整条横跨窗口，压在三个栏材质上方。
 * 背景 = 从三栏内容层（contentBackdrop）采样的渐进模糊：卷积核大小随 y 递减（顶部最大 → 下沿 0），
 * 再叠一层向下渐隐的栏材质色，所以滚动的内容经过顶栏下方时会由糊渐清地"沉入"顶栏。
 *
 * 三区与三栏对齐：
 *  - 侧栏展开：[左区 240][中区/列表列头 348][右区 weight]
 *  - 侧栏收起：列表列从 0 开始（宽 348），所以 [左区 146 压在列表列左端][中区 348-146][右区 weight]
 */
@Composable
fun TitleBar(state: AppState, contentBackdrop: Backdrop, window: ComposeWindow, windowState: WindowState) {
    // 用 AWT 屏幕逻辑坐标（MouseInfo，与 window.location/setLocation 同一坐标系）在按下瞬间锚定，
    // 每帧按光标屏幕位移绝对定位。不能用 Compose 的 dragAmount：它是物理像素（= 逻辑×缩放比），
    // 且在窗口随光标移动时 Windows 会用同一屏幕坐标补发 MOUSE_DRAGGED，形成正反馈把窗口甩出屏幕。
    // 锚点必须在 awaitFirstDown（越过拖动阈值之前）采样，否则按下后的第一段位移会丢、窗口滞后于光标。
    val dragModifier = Modifier
        .pointerInput(window) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val startWindow = window.location
                val startPointer = java.awt.MouseInfo.getPointerInfo()?.location
                if (startPointer != null) {
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        if (!change.pressed) break
                        if (!dragging) {
                            // 2dp 触发阈值：避免和双击最大化冲突（按钮等子控件会在按下时 consume，已在上面 break）
                            if ((change.position - down.position).getDistance() < 2.dp.toPx()) continue
                            dragging = true
                        }
                        change.consume()
                        if (windowState.placement != WindowPlacement.Maximized) {
                            val ptr = java.awt.MouseInfo.getPointerInfo()?.location ?: continue
                            window.setLocation(
                                startWindow.x + (ptr.x - startPointer.x),
                                startWindow.y + (ptr.y - startPointer.y)
                            )
                        }
                    }
                }
            }
        }
        .pointerInput(windowState) {
            detectTapGestures(onDoubleTap = { toggleMaximize(windowState) })
        }

    val barTotalHeight = TopBarHeight + TopBarFadeHeight
    Box(Modifier.fillMaxWidth().height(barTotalHeight)) {
        // 顶栏背景：核随 y 递减的渐进模糊（16 → 8 → 3 dp）+ 渐隐 tint（不拦截点击，只负责绘制）
        ProgressiveBlurBar(contentBackdrop, Modifier.fillMaxWidth())

        // 顶栏本体（只有 TopBarHeight 高，负责拖动窗口与控件）
        Row(
            Modifier.fillMaxWidth().height(TopBarHeight).then(dragModifier),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val sidebarVisible = state.sidebarVisible

            // ---- 左区：侧栏展开时交通灯与按钮在悬浮侧栏卡片里（FloatingSidebar），这里只留占位让列表列头与列表列对齐；
            //      侧栏收起时卡片隐藏，交通灯 + 新建 / 侧栏切换回到顶栏左区
            if (sidebarVisible) {
                Spacer(Modifier.width(SidebarWidth))
            } else {
                Row(
                    Modifier.width(CollapsedLeftWidth).padding(start = 18.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrafficLights(window, windowState)
                    Spacer(Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlyphButton(VIcons.compose, "新建启动项") { if (!state.busy) state.dialog = DialogState.Add() }
                        GlyphButton(VIcons.sidebar, "显示 / 隐藏侧栏") { state.sidebarVisible = !state.sidebarVisible }
                    }
                }
            }

            // ---- 中区：列表列头（对应备忘录里的 "iCloud 全部 / 97个备忘录" + ⋯）
            val headerWidth = if (sidebarVisible) ListWidth else ListWidth - CollapsedLeftWidth
            Row(
                Modifier.width(headerWidth).padding(start = if (sidebarVisible) 16.dp else 6.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    T(filterTitle(state.filter), size = 17.sp, weight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.height(2.dp))
                    T(
                        if (!state.loaded) "正在读取…" else "${state.filteredItems.size}个启动项",
                        size = 12.sp, color = Palette.text2, maxLines = 1
                    )
                }
                RoundIconButton(VIcons.more, "切换排序：名称 / 来源") { state.toggleSort() }
            }

            // ---- 右区：工具胶囊组 + 信息胶囊 + 搜索胶囊（胶囊玻璃从内容层采样）
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Row(
                    Modifier.align(Alignment.CenterStart).padding(start = 28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CapsuleGroup(contentBackdrop) {
                        GlyphButton(VIcons.plus, "添加启动项") { if (!state.busy) state.dialog = DialogState.Add() }
                        GlyphButton(VIcons.refresh, "刷新") { state.refresh(manual = true) }
                        GlyphButton(VIcons.folderOpen, "打开启动文件夹") { state.openStartupFolder() }
                    }
                }
                Row(
                    Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CapsuleGroup(contentBackdrop) {
                        GlyphButton(VIcons.info, "关于") { if (!state.busy) state.dialog = DialogState.About }
                    }
                    SearchField(state, contentBackdrop)
                }
            }
        }
    }
}

/** 官方 chipGlass 做成的胶囊工具组：透明填充 + 1px 亮边（截图里工具组是轮廓胶囊） */
@Composable
private fun CapsuleGroup(backdrop: Backdrop, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.height(34.dp).chipGlass(backdrop).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** 顶栏细线图标按钮：平时无底，悬停出现淡淡圆角底（顶栏左区与悬浮侧栏卡片顶部共用） */
@Composable
internal fun GlyphButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (hovered) Color.White.copy(alpha = 0.09f) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null) { onClick() }
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center
    ) {
        VIcon(icon, if (hovered) Palette.text else Palette.text.copy(alpha = 0.88f), size = 16.dp)
    }
}

/** 带 0.5dp 细描边的圆形按钮（列表列的 ⋯ 按钮） */
@Composable
private fun RoundIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (hovered) Color.White.copy(alpha = 0.09f) else Color.Transparent)
            .border(0.5.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null) { onClick() }
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center
    ) {
        VIcon(icon, if (hovered) Palette.text else Palette.text2, size = 15.dp)
    }
}

@Composable
internal fun TrafficLights(window: ComposeWindow, windowState: WindowState) {
    val sources = remember { List(3) { MutableInteractionSource() } }
    val hovered = sources.map { it.collectIsHoveredAsState().value }
    val anyHovered = hovered.any { it }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TrafficDot(Color(0xFFFF5F57), "x", anyHovered, sources[0]) {
            window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING))
        }
        TrafficDot(Color(0xFFFEBC2E), "m", anyHovered, sources[1]) {
            window.extendedState = window.extendedState or Frame.ICONIFIED
        }
        TrafficDot(Color(0xFF28C840), "p", anyHovered, sources[2]) {
            toggleMaximize(windowState)
        }
    }
}

@Composable
private fun TrafficDot(color: Color, glyph: String, showGlyph: Boolean, source: MutableInteractionSource, onClick: () -> Unit) {
    Box(
        Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(color)
            .border(0.5.dp, Color.Black.copy(alpha = 0.22f), CircleShape)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (showGlyph) {
            Canvas(Modifier.size(12.dp)) {
                val c = Color.Black.copy(alpha = 0.55f)
                val sw = 1.3.dp.toPx()
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = 2.1.dp.toPx()
                when (glyph) {
                    "x" -> {
                        drawLine(c, Offset(cx - r * 0.75f, cy - r * 0.75f), Offset(cx + r * 0.75f, cy + r * 0.75f), sw, cap = StrokeCap.Round)
                        drawLine(c, Offset(cx + r * 0.75f, cy - r * 0.75f), Offset(cx - r * 0.75f, cy + r * 0.75f), sw, cap = StrokeCap.Round)
                    }
                    "m" -> drawLine(c, Offset(cx - r, cy), Offset(cx + r, cy), sw, cap = StrokeCap.Round)
                    "p" -> {
                        drawLine(c, Offset(cx - r, cy), Offset(cx + r, cy), sw, cap = StrokeCap.Round)
                        drawLine(c, Offset(cx, cy - r), Offset(cx, cy + r), sw, cap = StrokeCap.Round)
                    }
                }
            }
        }
    }
}

/** 搜索胶囊：截图里是 #2B2B2B 填充 + 细亮边的宽胶囊 */
@Composable
private fun SearchField(state: AppState, backdrop: Backdrop) {
    val clearSource = remember { MutableInteractionSource() }
    Row(
        Modifier
            .width(300.dp)
            .height(34.dp)
            .chipGlass(backdrop, tint = Palette.chipFill.copy(alpha = 0.5f))
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        VIcon(VIcons.search, Palette.text2, size = 15.dp)
        BasicTextField(
            value = state.search,
            onValueChange = { state.changeSearch(it) },
            singleLine = true,
            textStyle = TextStyle(color = Palette.text, fontSize = 13.sp),
            cursorBrush = SolidColor(Palette.yellow),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (state.search.isEmpty()) {
                        T("搜索", size = 13.sp, color = Palette.text2, maxLines = 1)
                    }
                    inner()
                }
            }
        )
        if (state.search.isNotEmpty()) {
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .clickable(interactionSource = clearSource, indication = null) { state.changeSearch("") }
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center
            ) {
                VIcon(VIcons.close, Palette.text2, size = 11.dp)
            }
        }
    }
}
