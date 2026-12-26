package app.liquidstartup.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 细线 SF Symbols 风格图标（24×24 viewBox，SVG path 数据直接进 ImageVector） */
object VIcons {
    private fun svg(name: String, vararg paths: String, width: Float = 1.7f): ImageVector {
        val builder = ImageVector.Builder(
            name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
        )
        for (d in paths) {
            builder.addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            )
        }
        return builder.build()
    }

    val layers = svg("layers", "M12 3 3 8l9 5 9-5-9-5Z", "m3 13 9 5 9-5")
    val checkCircle = svg("checkCircle", "M12 21a9 9 0 1 0 0-18a9 9 0 0 0 0 18Z", "m8.5 12.2 2.4 2.4 4.6-4.8")
    val pauseCircle = svg("pauseCircle", "M12 21a9 9 0 1 0 0-18a9 9 0 0 0 0 18Z", "M10 9v6", "M14 9v6")
    val register = svg(
        "register",
        "M7.5 4h9A3.5 3.5 0 0 1 20 7.5v9a3.5 3.5 0 0 1-3.5 3.5h-9A3.5 3.5 0 0 1 4 16.5v-9A3.5 3.5 0 0 1 7.5 4Z",
        "M8 9h8", "M8 12.5h8", "M8 16h5"
    )
    val folder = svg(
        "folder",
        "M3 7.5A2.5 2.5 0 0 1 5.5 5h3.2l2 2.2h7.8A2.5 2.5 0 0 1 21 9.7v7.8a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5v-10Z"
    )
    val folderOpen = svg(
        "folderOpen",
        "M3 7.5A2.5 2.5 0 0 1 5.5 5h3.2l2 2.2h7.8A2.5 2.5 0 0 1 21 9.7v1.3",
        "M3.2 11h17.6l-1.5 6.9a2 2 0 0 1-2 1.6H5.7a2 2 0 0 1-2-1.6L3.2 11Z"
    )
    val external = svg("external", "M14 5h5v5", "M19 5 10.5 13.5", "M9 7H7a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2v-2")
    val trash = svg(
        "trash",
        "M4 7h16", "M9 7V5a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2",
        "M6.5 7l.8 11.2A2 2 0 0 0 9.3 20h5.4a2 2 0 0 0 2-1.8L17.5 7"
    )
    val inbox = svg("inbox", "M4 13.5 6 5h12l2 8.5", "M4 13.5V18a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-4.5h-5.2a2.8 2.8 0 0 1-5.6 0H4Z")
    val plus = svg("plus", "M12 5v14", "M5 12h14")
    val refresh = svg("refresh", "M20 11a8 8 0 0 0-14.9-3M4 5v4h4", "M4 13a8 8 0 0 0 14.9 3M20 19v-4h-4")
    val search = svg("search", "M11 17.5a6.5 6.5 0 1 0 0-13a6.5 6.5 0 0 0 0 13Z", "m16 16 4.2 4.2")

    // 备忘录「新建」图标：方框 + 铅笔
    val compose = svg(
        "compose",
        "M12.5 4.5H6.5A2.5 2.5 0 0 0 4 7v10.5A2.5 2.5 0 0 0 6.5 20H17a2.5 2.5 0 0 0 2.5-2.5V11.5",
        "M17.6 3.9a1.7 1.7 0 0 1 2.4 2.4L12 14.3l-3.1.8.8-3.1 7.9-8.1Z"
    )
    // 侧边栏切换：圆角矩形 + 左侧竖线
    val sidebar = svg("sidebar", "M7 5h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Z", "M9.5 5v14")
    // 省略号（三个圆点）
    val more = ImageVector.Builder(name = "more", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        for (x in listOf(6f, 12f, 18f)) {
            addPath(
                pathData = addPathNodes("M$x 12h.01"),
                stroke = SolidColor(Color.White),
                strokeLineWidth = 3f,
                strokeLineCap = StrokeCap.Round
            )
        }
    }.build()
    // 信息 i
    val info = svg("info", "M12 21a9 9 0 1 0 0-18a9 9 0 0 0 0 18Z", "M12 11v5", "M12 7.8h.01")
    // 计划任务：时钟
    val task = svg("task", "M12 21a9 9 0 1 0 0-18a9 9 0 0 0 0 18Z", "M12 7.5V12l3 2")
    // 清除（×）
    val close = svg("close", "M6.5 6.5l11 11", "M17.5 6.5l-11 11")
    // 设置：三条滑杆
    val sliders = svg(
        "sliders",
        "M4 7h8", "M16 7h4", "M4 12h2", "M10 12h10", "M4 17h11", "M19 17h1",
        "M14 5a2 2 0 1 0 0 4a2 2 0 0 0 0-4Z",
        "M8 10a2 2 0 1 0 0 4a2 2 0 0 0 0-4Z",
        "M17 15a2 2 0 1 0 0 4a2 2 0 0 0 0-4Z"
    )
    // 管理员权限：盾牌
    val shield = svg("shield", "M12 3 5 6v5c0 4.5 3 8.2 7 9.5 4-1.3 7-5 7-9.5V6l-7-3Z", "m9 12 2 2 4-4.2")
    // 壁纸：图片
    val image = svg(
        "image",
        "M5.5 4h13A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18.5v-13A1.5 1.5 0 0 1 5.5 4Z",
        "m4 16 4.5-4.5 4 4 2.5-2.5L20 18",
        "M9.2 9.6a1.1 1.1 0 1 0 0-2.2a1.1 1.1 0 0 0 0 2.2Z"
    )
}

@Composable
fun VIcon(vector: ImageVector, tint: Color, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    Image(
        imageVector = vector,
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint)
    )
}

/** 应用图标（src/main/resources/icon.png），用于窗口/任务栏图标、设置按钮与关于对话框 */
@Composable
fun rememberAppIconPainter(): Painter? = remember {
    runCatching {
        val bytes = app.liquidstartup.AppInfo::class.java.classLoader.getResourceAsStream("icon.png")!!.use { it.readBytes() }
        app.liquidstartup.scene.decodeImage(bytes)?.let { BitmapPainter(it) }
    }.getOrNull()
}

@Composable
fun AppIcon(modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val painter = rememberAppIconPainter()
    if (painter != null) {
        Image(
            painter = painter,
            contentDescription = null,
            modifier = modifier.size(size)
        )
    }
}
