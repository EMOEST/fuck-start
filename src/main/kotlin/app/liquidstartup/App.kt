package app.liquidstartup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import app.liquidstartup.scene.MaterialBase
import app.liquidstartup.startup.Kind
import app.liquidstartup.ui.DetailPanel
import app.liquidstartup.ui.DialogOverlay
import app.liquidstartup.ui.FloatingSidebar
import app.liquidstartup.ui.ItemListPanel
import app.liquidstartup.ui.ListWidth
import app.liquidstartup.ui.Palette
import app.liquidstartup.ui.SettingsLayer
import app.liquidstartup.ui.SidebarWidth
import app.liquidstartup.ui.TitleBar
import app.liquidstartup.ui.ToastHost
import app.liquidstartup.ui.WelcomeOverlay
import app.liquidstartup.ui.continuousRounded
import app.liquidstartup.ui.materialGlass
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

@Composable
fun App(state: AppState, window: ComposeWindow, windowState: WindowState, demo: String = "", onExit: () -> Unit = {}) {
    val backdrop = rememberLayerBackdrop()          // 底层材质：三栏玻璃材质 / 对话框从这一层采样
    val contentBackdrop = rememberLayerBackdrop()   // 三栏内容层：顶栏的渐进模糊与胶囊玻璃从这一层采样

    LaunchedEffect(Unit) {
        state.init()
        when (demo) {
            "modal" -> state.dialog = DialogState.Add()
            "about" -> state.dialog = DialogState.About
            "collapsed" -> state.sidebarVisible = false
            "disabled" -> {
                state.chooseFilter(Filter.Disabled)
                state.selectedId = state.filteredItems.firstOrNull { it.kind == Kind.Registry && !it.legacy }?.id
            }
            "task" -> {
                state.chooseFilter(Filter.Disabled)
                state.selectedId = state.filteredItems.firstOrNull { it.kind == Kind.Task }?.id
            }
            "settings" -> state.openSettings()
            "settings-collapsed" -> {
                state.sidebarVisible = false
                state.openSettings()
            }
            "machine" -> {
                state.chooseFilter(Filter.All)
                state.selectedId = state.filteredItems.firstOrNull { it.adminRequired && !it.legacy }?.id
            }
            "welcome" -> state.previewWelcome("东东")
        }
    }
    LaunchedEffect(state.exiting) {
        if (state.exiting) onExit()
    }
    DisposableEffect(window) {
        val listener = object : WindowAdapter() {
            override fun windowGainedFocus(e: WindowEvent?) { state.onWindowActivated() }
        }
        window.addWindowFocusListener(listener)
        onDispose { window.removeWindowFocusListener(listener) }
    }

    val maximized = windowState.placement == WindowPlacement.Maximized
    Box(
        Modifier
            .fillMaxSize()
            .clip(if (maximized) RectangleShape else continuousRounded(16.dp))
            .background(Palette.base)
    ) {
        // ① 底层材质：深炭底 + 一点被虚化的桌面壁纸 + 柔光，用官方 LayerBackdrop 录制
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            MaterialBase(state)
        }

        // ② 平面层：列表 + 详情两块玻璃材质板，整块被 contentBackdrop 录制，供顶栏采样做渐进模糊；
        //    侧栏展开时，左侧（悬浮卡片下面）铺着与列表列完全相同的玻璃材质 —— 侧栏与列表之间没有分界线，
        //    分界线只留在列表｜详情之间（1px 暗缝）
        Box(Modifier.fillMaxSize().layerBackdrop(contentBackdrop)) {
            Row(Modifier.fillMaxSize()) {
                if (state.sidebarVisible) {
                    Box(Modifier.width(SidebarWidth).fillMaxHeight().materialGlass(backdrop, state.glassTint(Palette.listTint, 0.30f)))
                }
                ItemListPanel(state, backdrop)
                Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.seamDark))
                DetailPanel(state, backdrop, Modifier.weight(1f).fillMaxHeight())
            }
        }

        // ③ 顶栏：渐进模糊背景（核随 y 衰减）+ 列表列头 / 工具胶囊 / 搜索胶囊，压在平面层上方；
        //    侧栏展开时左区只占位，交通灯与新建 / 侧栏按钮在下面的悬浮侧栏卡片顶部
        TitleBar(state, contentBackdrop, window, windowState)

        // ③a 列表｜详情 的 1px 暗缝：在顶栏渐进模糊之上再画一条清晰的（与平面层里那条完全对齐）。
        //     顶栏高斯模糊采样的是 contentBackdrop（里面含暗缝），会把分界线糊掉；这条不参与模糊采样，
        //     所以上方只糊列表/详情内容，分界线从窗口顶端到底部始终是一条清晰的直线。位置随侧栏收起/展开挪动。
        Box(
            Modifier
                .offset(x = if (state.sidebarVisible) SidebarWidth + ListWidth else ListWidth)
                .width(1.dp)
                .fillMaxHeight()
                .background(Palette.seamDark)
        )

        // ③b 左侧悬浮侧栏：液态玻璃圆角卡片，浮在平面层与顶栏之上（顶部空白区域仍可拖动窗口）
        FloatingSidebar(state, backdrop, window, windowState)

        // ④ 覆盖层
        SettingsLayer(state, contentBackdrop)
        DialogOverlay(state, backdrop)
        ToastHost(state)
        // ⑤ 启动欢迎层（设置了自定义用户名时）：官方 blur 面纱 + 粒子文字「欢迎，名字」+ 丝滑退场
        WelcomeOverlay(state, contentBackdrop)
    }
}
