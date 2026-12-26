package app.liquidstartup.ui

import androidx.compose.foundation.VerticalScrollbar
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
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liquidstartup.AppState
import app.liquidstartup.DialogState
import app.liquidstartup.liquid.LiquidToggle
import app.liquidstartup.startup.Kind
import app.liquidstartup.startup.StartupItem
import app.liquidstartup.startup.TaskInfo
import app.liquidstartup.startup.scopeMachine
import app.liquidstartup.startup.scopeText
import app.liquidstartup.startup.sourceShort
import app.liquidstartup.startup.taskStateLabel
import app.liquidstartup.startup.triggerKindLabel
import com.kyant.backdrop.Backdrop
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 详情栏：一整栏玻璃材质（官方 materialGlass，最深的 #1E1E1E tint），照备忘录的编辑器排版 ——
 * 顶部居中灰色元信息、左上角粗体标题、正文小字、大片留白；字段之间只用发丝线分隔，没有卡片。
 * 开关用官方 LiquidToggle，操作按钮是两片薄胶囊玻璃（chipGlass）。
 */
@Composable
fun DetailPanel(state: AppState, backdrop: Backdrop, modifier: Modifier = Modifier) {
    Box(modifier.materialGlass(backdrop, state.glassTint(Palette.detailTint, 0.42f))) {
        val item = state.selectedItem
        if (item == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    VIcon(VIcons.inbox, Palette.text3, size = 40.dp)
                    val emptyText = when {
                        !state.loaded -> "正在读取启动项…"
                        state.loadError != null -> "读取启动项失败：${state.loadError}"
                        state.items.isEmpty() -> "没有找到任何启动项"
                        state.filteredItems.isEmpty() && state.hiddenSystemTaskCount > 0 -> "Windows 系统任务已隐藏，可在设置中恢复显示"
                        else -> "选择一个启动项查看详情"
                    }
                    T(
                        emptyText,
                        Modifier.padding(horizontal = 32.dp),
                        color = Palette.text3, size = 13.sp, textAlign = TextAlign.Center, lineHeight = 20.sp
                    )
                }
            }
        } else {
            DetailContent(state, backdrop, item)
        }
    }
}

@Composable
private fun DetailContent(state: AppState, backdrop: Backdrop, item: StartupItem) {
    // 失败/提权回滚计数：变化时作为 revision 传给 LiquidToggle，强制滑块对齐真实状态
    val toggleEpoch = state.toggleEpoch
    val task = item.task

    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Spacer(Modifier.height(ContentTopInset))

            // 顶部居中灰色元信息（来源 · 范围）
            T(
                "${item.sourceShort} · ${item.scopeText}",
                Modifier.fillMaxWidth(),
                color = Palette.text2, size = 12.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))

            Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
                T(item.name, size = 19.sp, weight = FontWeight.Bold, lineHeight = 26.sp)

                Spacer(Modifier.height(18.dp))

                // 开关行：不做卡片，只是标题下面的一行，下面用发丝线隔开
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        T("开机时启动", size = 14.sp, weight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        T(
                            if (item.enabled) autoRunText(task) else disabledRunText(task),
                            size = 12.sp, color = Palette.text2
                        )
                    }
                    // key(item.id)：切换选中项时重建 LiquidToggle 的 DampedDragAnimation，避免它记住上一项的回调；
                    // revision = toggleEpoch：失败/取消提权时重启同步效果，滑块弹回真实状态。
                    key(item.id) {
                        LiquidToggle(
                            selected = { state.items.firstOrNull { it.id == item.id }?.enabled ?: false },
                            onSelect = { next -> state.items.firstOrNull { it.id == item.id }?.let { state.toggle(it, next) } },
                            backdrop = backdrop,
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            revision = toggleEpoch
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Hairline()
                Spacer(Modifier.height(2.dp))

                // 字段（细线分隔的正文行，不是卡片）
                Field("命令行", item.command)
                if (item.exePath.isNotEmpty() && item.exePath != item.command) {
                    Field("可执行文件", item.exePath)
                }
                Field("位置", item.location)
                Field("类型", typeLabel(item))
                if (task == null) {
                    Field("范围", scopeFieldText(item, state.info.elevated))
                } else {
                    Field("触发器", task.triggerSummary())
                    if (task.otherTriggers.isNotEmpty()) {
                        Field("其他触发器", task.otherTriggers.joinToString("、") { triggerKindLabel(it) } + "（禁用此任务时一并停用）")
                    }
                    Field("运行账户", runAccountText(task))
                    Field("任务状态", taskStateLabel(task.state) + if (task.hidden) " · 隐藏任务" else "")
                    if (task.author.isNotBlank()) Field("作者", task.author)
                    if (task.description.isNotBlank()) Field("描述", task.description)
                }
                if (item.disabledSince != null) {
                    Field("禁用时间", formatEpoch(item.disabledSince))
                }

                if (!item.enabled || item.locked) {
                    Spacer(Modifier.height(12.dp))
                    if (!item.enabled) {
                        T(disabledNote(item), color = Palette.text3, size = 12.sp, lineHeight = 19.sp)
                        Spacer(Modifier.height(4.dp))
                    }
                    if (item.locked) {
                        T(
                            "此项的 StartupApproved 标记带有锁定位（0x08），可能无法直接修改。",
                            color = Palette.text3, size = 12.sp, lineHeight = 19.sp
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // 操作：薄胶囊玻璃
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val taskOnly = item.kind == Kind.Task && item.exePath.isBlank()
                    ChipButton(if (taskOnly) VIcons.task else VIcons.external, if (taskOnly) "打开任务计划程序" else "打开文件位置", backdrop) {
                        state.openLocation(item)
                    }
                    if (item.kind != Kind.Task) {
                        ChipButton(VIcons.trash, "移除", backdrop) { state.dialog = DialogState.ConfirmRemove(item) }
                    }
                }

                Spacer(Modifier.height(28.dp))
            }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scroll),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 6.dp),
            style = thinScrollbarStyle()
        )
    }
}

private fun formatEpoch(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

private fun typeLabel(item: StartupItem): String = when (item.kind) {
    Kind.Registry -> "注册表值 · ${regKindLabel(item.regKind)}"
    Kind.RunOnce -> "注册表 RunOnce 值（仅下次登录运行一次）· ${regKindLabel(item.regKind)}"
    Kind.Folder -> if (item.legacy) "启动文件夹文件（旧版禁用区）" else "启动文件夹文件"
    Kind.Task -> "计划任务（${item.task?.triggerShortLabel ?: "登录触发"}）"
}

private fun autoRunText(task: TaskInfo?): String = when {
    task?.bootTrigger == true && task.logonTrigger -> "登录 Windows 或开机时自动运行"
    task?.bootTrigger == true -> "开机时自动运行"
    else -> "登录 Windows 时自动运行"
}

private fun disabledRunText(task: TaskInfo?): String = when {
    task?.bootTrigger == true && task.logonTrigger -> "已禁用，登录 Windows 和开机时不会运行"
    task?.bootTrigger == true -> "已禁用，开机时不会运行"
    else -> "已禁用，登录 Windows 时不会运行"
}

private fun scopeFieldText(item: StartupItem, elevated: Boolean): String = when {
    item.legacy -> if (item.scopeMachine) "所有用户（启用时需管理员权限）" else "当前用户"
    item.scopeMachine -> if (elevated) "所有用户（当前以管理员身份运行）" else "所有用户（修改时请求管理员权限）"
    else -> "当前用户"
}

private fun runAccountText(task: TaskInfo): String {
    val who = when {
        task.securityUser.isNotBlank() -> task.securityUser
        task.logonUsers.isNotEmpty() -> task.logonUsers.joinToString("、")
        else -> "任意用户"
    }
    val level = when {
        task.runLevel.equals("Highest", true) -> "最高权限"
        task.runLevel.equals("Limited", true) -> "普通权限"
        task.runLevel.isNotBlank() -> task.runLevel
        else -> ""
    }
    return if (level.isBlank()) who else "$who · $level"
}

private fun disabledNote(item: StartupItem): String = when {
    item.kind == Kind.Task -> "此项计划任务已在原位禁用（任务计划程序中显示为已禁用），重新打开开关即可恢复；其它触发器会一并停用。"
    item.legacy -> "此项由旧版禁用区保存：${item.location}。重新打开开关会把它还原到原位置并清理旧记录。"
    item.kind == Kind.RunOnce -> "此项已移入本程序的禁用区（HKCU\\Software\\LiquidGlassStartup\\Disabled），重新打开开关即可还原到原位置。"
    else -> {
        val whenText = item.disabledSince?.let { "，禁用时间 ${formatEpoch(it)}" } ?: ""
        "此项已由 Windows 启动审批（StartupApproved）标记为禁用（0x03$whenText）。原注册表值/文件仍在原位，任务管理器也显示为已禁用；重新打开开关即可恢复。"
    }
}

private fun regKindLabel(kind: String?): String = when (kind) {
    "String" -> "REG_SZ"
    "ExpandString" -> "REG_EXPAND_SZ"
    "MultiString" -> "REG_MULTI_SZ"
    else -> kind ?: "REG_SZ"
}

/** 正文里的一行字段：左 86dp 灰色标签 + 可选中的值，底部一条发丝线 */
@Composable
private fun Field(label: String, value: String, last: Boolean = false) {
    Box(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (!last) {
                    val y = size.height - 0.5.dp.toPx()
                    drawLine(Palette.hairlineLight, Offset(0f, y), Offset(size.width, y), 0.5.dp.toPx())
                }
            }
            .padding(vertical = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            T(label, Modifier.width(86.dp), color = Palette.text3, size = 12.5.sp)
            SelectionContainer(Modifier.weight(1f)) {
                T(value, color = Palette.text.copy(alpha = 0.92f), size = 13.5.sp, lineHeight = 20.sp)
            }
        }
    }
}

/** 详情页下方的薄胶囊玻璃按钮（blur 3dp + lens(8,12) + 1px 亮边） */
@Composable
private fun ChipButton(icon: ImageVector, label: String, backdrop: Backdrop, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .height(30.dp)
            .chipGlass(backdrop, tint = if (hovered) Color.White.copy(alpha = 0.06f) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null) { onClick() }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        VIcon(icon, Palette.text.copy(alpha = 0.82f), size = 14.dp)
        T(label, color = Palette.text.copy(alpha = 0.85f), size = 12.5.sp, weight = FontWeight.Medium)
    }
}
