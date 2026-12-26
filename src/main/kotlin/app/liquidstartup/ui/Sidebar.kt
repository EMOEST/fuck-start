package app.liquidstartup.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowState
import app.liquidstartup.AppState
import app.liquidstartup.DialogState
import app.liquidstartup.Filter
import app.liquidstartup.startup.SOURCE_LABELS
import com.kyant.backdrop.Backdrop

/** 侧栏按机制分组（短名，宽 240dp 给计数留位置） */
private val SIDEBAR_GROUPS: List<Pair<String, List<Pair<String, String>>>> = listOf(
    "注册表" to listOf(
        "hkcu-run" to "当前用户 Run",
        "hklm-run" to "本机 Run",
        "hklm-run32" to "本机 32 位 Run",
        "hkcu-runonce" to "当前用户 RunOnce",
        "hklm-runonce" to "本机 RunOnce",
        "hklm-runonce32" to "本机 32 位 RunOnce"
    ),
    "启动文件夹" to listOf(
        "startup-user" to "用户启动文件夹",
        "startup-common" to "公共启动文件夹"
    ),
    "计划任务" to listOf(
        "task-logon" to "登录时触发",
        "task-boot" to "开机时触发"
    )
)

/**
 * 左侧悬浮侧栏（照 macOS 26 备忘录）：一块圆角液态玻璃卡片浮在平面层（列表 + 详情）之上，四周留缝。
 * 交通灯、收起侧栏与新建按钮都在卡片顶部；展开时顶栏左区只留占位（TitleBar），收起后这些按钮回到顶栏左区。
 * 展开 / 收起带弹性滑入滑出（卡片盖在顶栏之上，只有卡片上的按钮与列表项接收指针，顶部空白处仍可拖动窗口）。
 */
@Composable
fun FloatingSidebar(state: AppState, backdrop: Backdrop, window: ComposeWindow, windowState: WindowState) {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = state.sidebarVisible,
            enter = slideInHorizontally(spring(dampingRatio = 0.78f, stiffness = 380f)) { -it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(200)) { -it } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            SidebarCard(state, backdrop, window, windowState)
        }
    }
}

@Composable
private fun SidebarCard(state: AppState, backdrop: Backdrop, window: ComposeWindow, windowState: WindowState) {
    Box(
        Modifier
            .padding(start = SidebarFloatInset, top = SidebarFloatInset, bottom = SidebarFloatInset)
            .width(SidebarFloatWidth)
            .fillMaxHeight()
    ) {
        // 只负责绘制、不挂任何指针处理：玻璃卡片浮在底层材质上（blur/lens/亮边/投影），
        // 顶部空白区域的事件会落到下面 TitleBar 的拖动层，所以按住卡片顶部空白也能拖窗口 / 双击最大化。
        Box(
            Modifier
                .matchParentSize()
                .floatingGlass(backdrop, state.glassTint(Palette.sidebarFloatTint, 0.26f))
        )
        Column(Modifier.fillMaxSize()) {
            // 卡片顶部：交通灯 + 收起侧栏 + 新建启动项（顺序与 macOS 备忘录一致：侧栏开关在左、新建在右）
            Row(
                Modifier.fillMaxWidth().height(46.dp).padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrafficLights(window, windowState)
                Spacer(Modifier.weight(1f))
                GlyphButton(VIcons.sidebar, "隐藏侧栏") { state.sidebarVisible = false }
                GlyphButton(VIcons.compose, "新建启动项") { if (!state.busy) state.dialog = DialogState.Add() }
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 2.dp, bottom = 76.dp)
            ) {
                val c = state.counts
                NavRow(VIcons.layers, "全部启动项", c.total, state.filter == Filter.All) { state.chooseFilter(Filter.All) }
                NavRow(VIcons.checkCircle, "已启用", c.enabled, state.filter == Filter.Enabled) { state.chooseFilter(Filter.Enabled) }
                NavRow(VIcons.pauseCircle, "已禁用", c.disabled, state.filter == Filter.Disabled) { state.chooseFilter(Filter.Disabled) }

                for ((title, rows) in SIDEBAR_GROUPS) {
                    SectionLabel(title)
                    for ((id, label) in rows) {
                        if (!SOURCE_LABELS.containsKey(id)) continue
                        val active = (state.filter as? Filter.Source)?.id == id
                        NavRow(VIcons.folder, label, c.bySource[id] ?: 0, active) { state.chooseFilter(Filter.Source(id)) }
                    }
                }

                SectionLabel("本机")
                // 设置了自定义用户名时显示「某某的电脑」，否则照旧显示 主机名 · 用户名
                val owner = state.settings.ownerName.trim()
                val machine = buildList {
                    if (owner.isNotEmpty()) add("${owner}的电脑") else { add(state.hostName); add(state.userName) }
                    if (state.info.elevated) add("管理员")
                }.filter { it.isNotBlank() }.joinToString(" · ")
                if (machine.isNotEmpty()) {
                    T(
                        machine,
                        Modifier.padding(start = 19.dp, end = 12.dp, top = 4.dp),
                        color = Palette.text3, size = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    T(
        text,
        Modifier.padding(start = 19.dp, end = 10.dp, top = 16.dp, bottom = 5.dp),
        color = Palette.text3, size = 11.5.sp, weight = FontWeight.Medium, letterSpacing = 0.3.sp
    )
}

@Composable
private fun NavRow(icon: ImageVector, label: String, count: Int, active: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val bg = when {
        active -> Palette.selSideRow
        hovered -> Color.White.copy(alpha = 0.05f)
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .height(30.dp)
            .clip(continuousRounded(8.dp))
            .background(bg)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null) { onClick() }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        VIcon(icon, if (active) Palette.yellow else Color.White.copy(alpha = 0.86f), size = 17.dp)
        Spacer(Modifier.width(0.dp))
        T(
            label,
            Modifier.weight(1f),
            color = if (active) Palette.yellow else Palette.text,
            size = 13.5.sp,
            weight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        T(count.toString(), color = if (active) Palette.text.copy(alpha = 0.72f) else Palette.text3, size = 12.sp)
    }
}
