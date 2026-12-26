package app.liquidstartup.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liquidstartup.AppState
import app.liquidstartup.DialogState
import app.liquidstartup.ToastMsg
import app.liquidstartup.startup.Kind
import com.kyant.backdrop.Backdrop
import com.kyant.shapes.Capsule
import kotlinx.coroutines.delay

@Composable
fun DialogOverlay(state: AppState, backdrop: Backdrop) {
    val dlg = state.dialog ?: return
    Box(Modifier.fillMaxSize()) {
        // 遮罩：点击空白处关闭
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.38f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    if (!state.busy) state.dialog = null
                }
        )
        when (dlg) {
            is DialogState.ConfirmRemove -> ConfirmRemoveDialog(state, backdrop, dlg)
            is DialogState.Add -> AddDialog(state, backdrop, dlg)
            is DialogState.Elevate -> ElevateDialog(state, backdrop, dlg)
            DialogState.About -> AboutDialog(state, backdrop)
        }
    }
}

@Composable
private fun DialogCard(
    backdrop: Backdrop,
    width: Dp = 420.dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier
                .width(width)
                .dialogGlass(backdrop)
                // 吃掉点击，避免落到后面的遮罩上
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp),
            content = content
        )
    }
}

@Composable
private fun AboutDialog(state: AppState, backdrop: Backdrop) {
    DialogCard(backdrop, width = 480.dp) {
        // 头部：左图标 / 右上软件名 / 右下作者 + 版本号
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AppIcon(size = 64.dp)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                T(app.liquidstartup.AppInfo.NAME, size = 21.sp, weight = FontWeight.Bold, textAlign = TextAlign.End)
                Spacer(Modifier.height(2.dp))
                T("${app.liquidstartup.AppInfo.AUTHOR} · v${app.liquidstartup.AppInfo.VERSION}", color = Palette.text3, size = 11.5.sp, textAlign = TextAlign.End)
            }
        }
        Spacer(Modifier.height(14.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        T("液态玻璃风格 Windows 自启动管理", size = 13.5.sp)
        Spacer(Modifier.height(4.dp))
        T("玻璃材质来自官方 Kyant0/AndroidLiquidGlass（backdrop 2.0.2），Kotlin + Compose Multiplatform Desktop。", color = Palette.text2, size = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(14.dp))
        T("扫描位置", color = Palette.text3, size = 11.5.sp, weight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (line in listOf(
                    "HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                    "HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                    "…\\WOW6432Node\\…\\Run / RunOnce（本机 32 位视图）",
                    "HKEY_CURRENT_USER / HKEY_LOCAL_MACHINE\\…\\CurrentVersion\\RunOnce",
                    "%APPDATA%\\Microsoft\\Windows\\Start Menu\\Programs\\Startup",
                    "%ProgramData%\\Microsoft\\Windows\\Start Menu\\Programs\\Startup",
                    "任务计划程序 · 登录时 / 开机时触发的任务"
                )) {
                    T(line, color = Palette.text2, size = 12.sp, lineHeight = 17.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        T(
            "启用 / 禁用与任务管理器一致：写入来源同 hive 的 Explorer\\StartupApproved 标记（Run / Run32 / StartupFolder）。" +
                "RunOnce 没有系统标记，禁用时移入 HKCU\\Software\\LiquidGlassStartup\\Disabled 保存；计划任务原位启用 / 禁用。" +
                "修改系统级项需要管理员权限时会请求 UAC 并以管理员身份重启本应用。",
            color = Palette.text3, size = 11.5.sp, lineHeight = 17.sp
        )
        Spacer(Modifier.height(6.dp))
        T("旧版禁用区（HKCU\\Software\\LiquidGlassStartup\\Disabled / %APPDATA%\\LiquidGlassStartup\\Disabled）中遗留的项目仍会列出，可启用或移除。", color = Palette.text3, size = 11.5.sp, lineHeight = 17.sp)
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillButton("好", bg = Palette.yellow, fg = Color(0xFF1E1E1E)) { state.dialog = null }
        }
    }
}

@Composable
private fun ConfirmRemoveDialog(state: AppState, backdrop: Backdrop, dlg: DialogState.ConfirmRemove) {
    val item = dlg.item
    DialogCard(backdrop) {
        T("移除启动项", size = 16.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        SelectionContainer {
            T("确定移除「${item.name}」吗？", size = 13.5.sp, lineHeight = 21.sp)
        }
        Spacer(Modifier.height(6.dp))
        val note = when {
            item.legacy -> if (item.kind == Kind.Folder) "旧版禁用区的备份文件会被移入回收站。" else "将删除旧版禁用区中保存的记录（原位置不存在此值）。"
            item.kind == Kind.RunOnce -> "将从注册表 RunOnce 中删除该值，此操作不可撤销。"
            item.kind == Kind.Folder -> "启动文件夹中的文件会被移入回收站，同时清理对应的启用/禁用标记。"
            else -> "将从注册表中删除该启动项的值，同时清理对应的启用/禁用标记，此操作不可撤销。"
        }
        T(note, color = Palette.text3, size = 11.5.sp, lineHeight = 18.sp)
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillButton("取消", bg = Color.White.copy(alpha = 0.08f)) { if (!state.busy) state.dialog = null }
            PillButton("移除", bg = Color(0xFFFF453A), fg = Color.White) { if (!state.busy) state.remove(item) }
        }
    }
}

@Composable
private fun ElevateDialog(state: AppState, backdrop: Backdrop, dlg: DialogState.Elevate) {
    DialogCard(backdrop, width = 440.dp) {
        T("需要管理员权限", size = 16.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        SelectionContainer { T(dlg.message, size = 13.5.sp, lineHeight = 21.sp) }
        Spacer(Modifier.height(8.dp))
        T(
            if (dlg.op == null) "确认后将弹出 UAC 授权窗口，并以管理员身份重新启动本应用；当前窗口会关闭，壁纸设置会自动保留。"
            else "确认后将弹出 UAC 授权窗口，并以管理员身份重新启动本应用来执行该操作；当前窗口会关闭。",
            color = Palette.text3, size = 11.5.sp, lineHeight = 18.sp
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillButton("取消", bg = Color.White.copy(alpha = 0.08f)) { if (!state.busy) state.dialog = null }
            PillButton("以管理员身份重启", bg = Palette.yellow, fg = Color(0xFF1E1E1E)) { state.confirmElevate() }
        }
    }
}

@Composable
private fun AddDialog(state: AppState, backdrop: Backdrop, dlg: DialogState.Add) {
    val nameFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { nameFocus.requestFocus() }
    }
    DialogCard(
        backdrop,
        modifier = Modifier.onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) {
                if (!state.busy) state.submitAdd(dlg.name, dlg.command)
                true
            } else false
        }
    ) {
        T("添加启动项", size = 16.sp, weight = FontWeight.Bold)
        FormLabel("名称")
        GlassInput(
            value = dlg.name,
            onValueChange = { state.dialog = dlg.copy(name = it, error = null) },
            placeholder = "例如：MyTool",
            focusRequester = nameFocus
        )
        FormLabel("命令")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassInput(
                value = dlg.command,
                onValueChange = { state.dialog = dlg.copy(command = it, error = null) },
                placeholder = "\"C:\\Program Files\\App\\app.exe\" --minimized",
                modifier = Modifier.weight(1f)
            )
            PillButton(if (state.picking) "选择中…" else "选择程序…", bg = Color.White.copy(alpha = 0.10f)) { state.pickProgram() }
        }
        T(
            "将写入 HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Run（当前用户）；同名的旧禁用标记会被一并清理。",
            modifier = Modifier.padding(top = 10.dp),
            color = Palette.text3, size = 11.5.sp, lineHeight = 18.sp
        )
        if (dlg.error != null) {
            T(dlg.error, modifier = Modifier.padding(top = 8.dp), color = Palette.danger, size = 12.sp)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillButton("取消", bg = Color.White.copy(alpha = 0.08f)) { if (!state.busy) state.dialog = null }
            PillButton("添加", bg = Palette.yellow, fg = Color(0xFF1E1E1E)) { if (!state.busy) state.submitAdd(dlg.name, dlg.command) }
        }
    }
}

@Composable
private fun FormLabel(text: String) {
    T(text, Modifier.padding(top = 12.dp, bottom = 6.dp), color = Palette.text2, size = 12.sp)
}

@Composable
private fun GlassInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null
) {
    val focusSource = remember { MutableInteractionSource() }
    val focused by focusSource.collectIsFocusedAsState()
    val borderColor by animateColorAsState(
        if (focused) Palette.yellow.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.12f),
        label = "border"
    )
    val shape = continuousRounded(9.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = Palette.text, fontSize = 13.sp),
        cursorBrush = SolidColor(Palette.yellow),
        interactionSource = focusSource,
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(Palette.fieldBg)
                    .border(0.5.dp, borderColor, shape)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    T(placeholder, size = 13.sp, color = Palette.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        }
    )
}

@Composable
fun ToastHost(state: AppState) {
    Box(Modifier.fillMaxSize().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            for (t in state.toasts) {
                key(t.id) {
                    ToastItem(t, state)
                }
            }
        }
    }
}

@Composable
private fun ToastItem(t: ToastMsg, state: AppState) {
    LaunchedEffect(t.id) {
        delay(if (t.error) 4200 else 2400)
        state.dismissToast(t.id)
    }
    Row(
        Modifier
            .clip(Capsule())
            .background(Color(0xFF2C2C2E).copy(alpha = 0.96f))
            .border(
                0.5.dp,
                if (t.error) Color(0xFFFF453A).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f),
                Capsule()
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        T(t.text, color = if (t.error) Color(0xFFFFB4AE) else Palette.text, size = 12.5.sp)
    }
}
