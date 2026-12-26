package app.liquidstartup.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liquidstartup.AppState
import app.liquidstartup.Filter
import app.liquidstartup.startup.Kind
import app.liquidstartup.startup.SOURCE_LABELS
import app.liquidstartup.startup.StartupItem
import app.liquidstartup.startup.sourceShort
import com.kyant.backdrop.Backdrop

fun filterTitle(filter: Filter): String = when (filter) {
    Filter.All -> "全部启动项"
    Filter.Enabled -> "已启用"
    Filter.Disabled -> "已禁用"
    is Filter.Source -> SOURCE_LABELS[filter.id] ?: "启动项"
}

fun letterOf(name: String): String = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"

fun thinScrollbarStyle(): androidx.compose.foundation.ScrollbarStyle = androidx.compose.foundation.ScrollbarStyle(
    minimalHeight = 24.dp,
    thickness = 6.dp,
    shape = CircleShape,
    hoverDurationMillis = 300,
    unhoverColor = Color.White.copy(alpha = 0.20f),
    hoverColor = Color.White.copy(alpha = 0.38f)
)

/**
 * 列表栏：一整栏玻璃材质（官方 materialGlass），列头已放进顶栏，这里从顶栏下方开始排列表。
 * 行 = 截图里的三段式：标题（15sp 半粗）/ 灰字预览（13sp）/ 小图标 + 来源（11.5sp）+ 右侧圆角缩略图；
 * 选中行是 #454546 的圆角条（带左右 8dp 边距）。
 */
@Composable
fun ItemListPanel(state: AppState, backdrop: Backdrop, modifier: Modifier = Modifier) {
    val list = state.filteredItems
    Column(modifier.width(ListWidth).fillMaxHeight().materialGlass(backdrop, state.glassTint(Palette.listTint, 0.30f))) {
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val emptyText = when {
                    !state.loaded -> "正在读取启动项…"
                    state.loadError != null -> "读取启动项失败：${state.loadError}"
                    state.search.trim().isNotEmpty() ->
                        if (state.hiddenSystemTaskCount > 0) "没有匹配的启动项（系统任务已隐藏）" else "没有匹配的启动项"
                    state.hiddenSystemTaskCount > 0 -> "Windows 系统任务已隐藏，可在设置中恢复显示"
                    else -> "这里还没有启动项"
                }
                T(
                    emptyText,
                    Modifier.padding(horizontal = 24.dp),
                    color = Palette.text3, size = 13.sp, textAlign = TextAlign.Center, lineHeight = 20.sp
                )
            }
        } else {
            val listState = rememberLazyListState()
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = ContentTopInset, bottom = if (state.sidebarVisible) 14.dp else 76.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    items(list, key = { it.id }) { item ->
                        ItemRow(item, selected = item.id == state.selectedId, state = state) {
                            state.selectedId = item.id
                        }
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(listState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                    style = thinScrollbarStyle()
                )
            }
        }
    }
}

@Composable
private fun ItemRow(item: StartupItem, selected: Boolean, state: AppState, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    LaunchedEffect(item.exePath) { state.requestIcon(item) }
    val bg = when {
        selected -> Palette.selRow
        hovered -> Color.White.copy(alpha = 0.045f)
        else -> Color.Transparent
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(continuousRounded(10.dp))
                .background(bg)
                .hoverable(source)
                .clickable(interactionSource = source, indication = null) { onClick() }
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                T(
                    item.name,
                    color = if (item.enabled) Palette.text else Palette.text2,
                    size = 15.sp, weight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                T(
                    item.command,
                    color = Palette.text2, size = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    val kindIcon = when (item.kind) {
                        Kind.Registry, Kind.RunOnce -> VIcons.register
                        Kind.Folder -> VIcons.folder
                        Kind.Task -> VIcons.task
                    }
                    VIcon(kindIcon, Palette.text3, size = 13.dp)
                    val meta = buildString {
                        append(item.sourceShort)
                        if (item.task?.isMicrosoftTask == true) append(" · 微软")
                        if (item.task?.hidden == true) append(" · 隐藏")
                        if (!item.enabled) append(" · 已禁用")
                    }
                    T(
                        meta,
                        color = Palette.text3, size = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            ItemThumb(item, state, dimmed = !item.enabled)
        }
    }
}

/** 行右侧的圆角缩略图（对应截图里「猪猪」那张照片）：只有图标本身，没有外框/底色（透在玻璃材质上）；取不到图标就灰字首字母 */
@Composable
fun ItemThumb(item: StartupItem, state: AppState, size: Dp = 44.dp, dimmed: Boolean = false) {
    val bmp = state.icons[item.exePath]
    Box(
        Modifier
            .size(size)
            .graphicsLayer { alpha = if (dimmed) 0.45f else 1f },
        contentAlignment = Alignment.Center
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.High
            )
        } else {
            T(letterOf(item.name), color = Palette.text2, size = 18.sp, weight = FontWeight.Medium)
        }
    }
}
