package app.liquidstartup.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liquidstartup.AppInfo
import app.liquidstartup.AppState
import app.liquidstartup.liquid.GlassSlider
import app.liquidstartup.liquid.LiquidPressable
import app.liquidstartup.liquid.LiquidToggle
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule

/** 左下角设置层：液态玻璃按钮 + 向上弹出的设置面板（位于 DialogOverlay 之下、三栏内容层之外） */
@Composable
fun SettingsLayer(state: AppState, contentBackdrop: Backdrop) {
    Box(Modifier.fillMaxSize()) {
        // 遮罩随弹层退出动画一起延迟移除，避免双击的第二下穿透到下面的顶栏/列表控件
        AnimatedVisibility(
            visible = state.settingsOpen,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.16f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { state.closeSettings() }
            )
        }
        AnimatedVisibility(
            visible = state.settingsOpen,
            enter = fadeIn(tween(140, 20)) + slideInVertically(spring(dampingRatio = 0.72f, stiffness = 360f)) { it / 12 },
            exit = fadeOut(tween(100)) + slideOutVertically(tween(110)) { it / 16 },
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 82.dp)
        ) {
            SettingsPopover(state, contentBackdrop)
        }
        // 声明在遮罩之后：面板打开时按钮仍可点，再点一次即关闭；位置收在悬浮侧栏卡片左下角内侧（缩进 12dp）
        SettingsButton(state, contentBackdrop, Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 22.dp))
    }
}

@Composable
private fun SettingsButton(state: AppState, backdrop: Backdrop, modifier: Modifier = Modifier) {
    LiquidPressable(
        onClick = { if (state.settingsOpen) state.closeSettings() else state.openSettings() },
        backdrop = backdrop,
        modifier = modifier.height(44.dp),
        shape = { Capsule() },
        blurRadius = 2.dp,
        lensRadius = 12.dp,
        lensHeight = 24.dp,
        pressLift = 4.dp,
        shadow = { Shadow(radius = 14.dp, offset = DpOffset(0.dp, 5.dp), color = Color.Black.copy(alpha = 0.42f)) },
        surface = { drawRect(Palette.sidebarTint.copy(alpha = 0.42f)) }
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            VIcon(VIcons.sliders, Palette.text.copy(alpha = 0.86f), size = 16.dp)
            T("设置", color = Palette.text.copy(alpha = 0.9f), size = 13.sp, weight = FontWeight.Medium)
        }
    }
}

@Composable
private fun SettingsPopover(state: AppState, backdrop: Backdrop) {
    // 先录下压暗后的弹层表面（popoverGlass），弹层内控件采样「底层内容 + 弹层表面」的组合 backdrop：
    // 控件折射/亮斑来自已被压暗的面板，而不是把远处列表里的彩色图标直接透成亮斑。
    val popoverBackdrop = rememberLayerBackdrop()
    val controlBackdrop = rememberCombinedBackdrop(backdrop, popoverBackdrop)
    var nameInput by remember { mutableStateOf(state.settings.ownerName) }
    Box(Modifier.width(324.dp)) {
        Box(Modifier.matchParentSize().layerBackdrop(popoverBackdrop).popoverGlass(backdrop))
        Column(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // 头部
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(size = 24.dp)
                Spacer(Modifier.width(8.dp))
                T("设置", size = 16.sp, weight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                LiquidPressable(
                    onClick = { state.closeSettings() },
                    backdrop = controlBackdrop,
                    modifier = Modifier.size(28.dp),
                    shape = { Capsule() },
                    blurRadius = 2.dp,
                    lensRadius = 6.dp,
                    lensHeight = 10.dp,
                    pressLift = 2.dp,
                    hoverScale = 0.02f,
                    surface = { drawRect(Color.White.copy(alpha = 0.04f)) }
                ) {
                    VIcon(VIcons.close, Palette.text2, size = 13.dp)
                }
            }

            Spacer(Modifier.height(12.dp))
            T("软件内壁纸", color = Palette.text3, size = 11.5.sp, weight = FontWeight.Medium)
            Spacer(Modifier.height(7.dp))

            // 当前壁纸预览
            Box(Modifier.fillMaxWidth().height(64.dp).clip(continuousRounded(12.dp)).background(Palette.fieldBg)) {
                val bmp = state.wallpaperBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.High
                    )
                } else {
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF3A3530), Color(0xFF1C1B1D)))))
                }
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f))))
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    T(state.wallpaperSummary, color = Color.White.copy(alpha = 0.9f), size = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LiquidPressable(
                    onClick = { state.pickWallpaper() },
                    backdrop = controlBackdrop,
                    enabled = !state.picking && !state.busy,
                    modifier = Modifier.weight(1f).height(38.dp),
                    shape = { continuousRounded(12.dp) },
                    blurRadius = 2.dp,
                    lensRadius = 8.dp,
                    lensHeight = 14.dp,
                    pressLift = 3.dp,
                    surface = { drawRect(Palette.fieldBg.copy(alpha = 0.62f)) }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VIcon(VIcons.image, Palette.text.copy(alpha = 0.86f), size = 14.dp)
                        T(if (state.picking) "选择中…" else "选择本地图片…", color = Palette.text.copy(alpha = 0.88f), size = 12.5.sp, weight = FontWeight.Medium)
                    }
                }
                LiquidPressable(
                    onClick = { state.restoreSystemWallpaper() },
                    backdrop = controlBackdrop,
                    enabled = state.customWallpaperActive && !state.busy && !state.picking,
                    modifier = Modifier.height(38.dp),
                    shape = { continuousRounded(12.dp) },
                    blurRadius = 2.dp,
                    lensRadius = 8.dp,
                    lensHeight = 14.dp,
                    pressLift = 3.dp,
                    surface = { drawRect(Palette.fieldBg.copy(alpha = 0.5f)) }
                ) {
                    T(
                        "恢复默认",
                        Modifier.padding(horizontal = 13.dp),
                        color = if (state.customWallpaperActive) Palette.text.copy(alpha = 0.86f) else Palette.text3,
                        size = 12.5.sp
                    )
                }
            }

            // 壁纸透明度（拖动实时预览，松手写盘）：官方液态玻璃滑块
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                T("壁纸透明度", color = Palette.text2, size = 12.sp)
                Spacer(Modifier.weight(1f))
                T("${state.wallpaperOpacityPercent}%", color = Palette.text3, size = 12.sp)
            }
            Spacer(Modifier.height(3.dp))
            GlassSlider(
                value = { state.wallpaperOpacity },
                onValueChange = { state.previewWallpaperOpacity(it) },
                onValueChangeStarted = { state.beginWallpaperOpacityEdit() },
                onValueChangeFinished = { state.commitWallpaperOpacity() },
                backdrop = controlBackdrop,
                revision = state.settingsEpoch,
                modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
            )
            T("0% 深色不透明 · 100% 壁纸清晰透出（玻璃更通透）", color = Palette.text3, size = 11.sp)

            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(11.dp))

            // 个性化：自定义用户名（侧栏「某某的电脑」+ 启动粒子欢迎语）
            T("个性化", color = Palette.text3, size = 11.5.sp, weight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it.take(16) },
                    placeholder = "你的名字，例如：东东",
                    backdrop = controlBackdrop,
                    modifier = Modifier.weight(1f),
                    onSubmit = { state.saveOwnerName(nameInput) }
                )
                val dirty = nameInput.trim() != state.settings.ownerName
                LiquidPressable(
                    onClick = { state.saveOwnerName(nameInput) },
                    backdrop = controlBackdrop,
                    enabled = dirty,
                    modifier = Modifier.height(38.dp),
                    shape = { Capsule() },
                    blurRadius = 2.dp,
                    lensRadius = 10.dp,
                    lensHeight = 16.dp,
                    pressLift = 3.dp,
                    surface = { drawRect(Palette.fieldBg.copy(alpha = 0.62f)) }
                ) {
                    T(
                        "保存",
                        Modifier.padding(horizontal = 14.dp),
                        color = if (dirty) Palette.text.copy(alpha = 0.9f) else Palette.text3,
                        size = 12.5.sp, weight = FontWeight.Medium
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            T(
                if (state.settings.ownerName.isNotBlank())
                    "启动时播放随时段变化的粒子欢迎语（现在：「${welcomeTextFor(state.settings.ownerName)}」），侧栏显示「${state.settings.ownerName}的电脑」"
                else "设置后：侧栏显示「某某的电脑」，启动时播放随时间变化的粒子欢迎语（早上好 / 下午好 / 晚上好 / 夜深了 …）",
                color = Palette.text3, size = 11.5.sp, lineHeight = 16.sp
            )

            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(11.dp))

            // 列表
            T("列表", color = Palette.text3, size = 11.5.sp, weight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    T("隐藏系统任务", size = 13.sp, weight = FontWeight.Medium)
                    Spacer(Modifier.height(2.dp))
                    T("隐藏带「微软」标记的计划任务，只看第三方启动项", color = Palette.text3, size = 11.5.sp, lineHeight = 16.sp)
                }
                LiquidToggle(
                    selected = { state.settings.hideSystemTasks },
                    onSelect = { state.setHideSystemTasks(it) },
                    backdrop = controlBackdrop,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    revision = state.settingsEpoch
                )
            }

            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(11.dp))

            // 管理员权限
            T("管理员权限", color = Palette.text3, size = 11.5.sp, weight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            if (state.info.elevated) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VIcon(VIcons.shield, Palette.yellow, size = 16.dp)
                    Column {
                        T("已以管理员身份运行", size = 13.sp, weight = FontWeight.Medium)
                        T("可修改系统级启动项、公共启动文件夹与计划任务，并显示全部计划任务", color = Palette.text3, size = 11.5.sp)
                    }
                }
            } else {
                T(
                    "当前以普通权限运行；修改系统级启动项、公共启动文件夹与计划任务时会请求管理员权限。少数受系统保护的计划任务也只在管理员身份下可见。",
                    color = Palette.text2, size = 11.5.sp, lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                LiquidPressable(
                    onClick = { state.requestElevateOnly() },
                    backdrop = controlBackdrop,
                    enabled = state.loaded && !state.busy,
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                    shape = { Capsule() },
                    blurRadius = 2.dp,
                    lensRadius = 10.dp,
                    lensHeight = 18.dp,
                    pressLift = 3.dp,
                    surface = { drawRect(Palette.fieldBg.copy(alpha = 0.62f)) }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VIcon(VIcons.shield, Palette.yellow, size = 15.dp)
                        T(if (!state.loaded) "正在检查权限…" else "申请管理员权限", color = Palette.text.copy(alpha = 0.92f), size = 13.sp, weight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(11.dp))
            Hairline()
            Spacer(Modifier.height(10.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                T(AppInfo.NAME, color = Palette.text3, size = 11.5.sp)
                T("${AppInfo.AUTHOR} · v${AppInfo.VERSION}", color = Palette.text3, size = 11.5.sp)
            }
        }
    }
}

/** 设置弹层里的液态玻璃输入框：官方 drawBackdrop（vibrancy + blur(2dp) + lens(8,14) + 亮边），聚焦时亮边变成系统黄；回车提交 */
@Composable
private fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    onSubmit: () -> Unit = {}
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focusRequester = remember { FocusRequester() }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = Palette.text, fontSize = 13.sp),
        cursorBrush = SolidColor(Palette.yellow),
        interactionSource = interaction,
        modifier = modifier
            .height(38.dp)
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                    onSubmit()
                    true
                } else false
            },
        decorationBox = { inner ->
            // 整块玻璃面都可点击聚焦（空值时核心文本节点只有光标宽，点中间不会落到它上面）
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { continuousRounded(12.dp) },
                        effects = {
                            vibrancy()
                            blur(2.dp.toPx())
                            lens(8.dp.toPx(), 14.dp.toPx())
                        },
                        highlight = {
                            Highlight(
                                width = 1.dp,
                                blurRadius = 0.5.dp,
                                style = HighlightStyle.Plain(
                                    color = if (focused) Palette.yellow.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.10f)
                                )
                            )
                        },
                        shadow = null,
                        onDrawSurface = { drawRect(Palette.fieldBg.copy(alpha = 0.58f)) }
                    )
                    .clickable(interactionSource = null, indication = null) { focusRequester.requestFocus() }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    T(placeholder, size = 12.5.sp, color = Palette.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        }
    )
}
