package app.liquidstartup

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.liquidstartup.startup.parseLaunchArgs
import app.liquidstartup.ui.rememberAppIconPainter
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.Rectangle
import java.io.File
import javax.imageio.ImageIO

fun main(args: Array<String>) {
    if (args.contains("--selftest")) {
        kotlin.system.exitProcess(runSelfTest())
    }

    val launch = parseLaunchArgs(args)
    // 开发用：LG_SHOT=<png 路径> 启动后自动截屏并退出；LG_DEMO=modal|about|collapsed 切换演示状态
    val shotPath = System.getenv("LG_SHOT")
    val demo = System.getenv("LG_DEMO") ?: ""

    application {
        val scope = rememberCoroutineScope()
        val state = remember { AppState(scope, launch) }
        // 默认 1500×940，屏幕放不下时收缩到可见区域
        val area = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val winW = minOf(1500, area.width - 24).coerceAtLeast(960)
        val winH = minOf(940, area.height - 24).coerceAtLeast(620)
        val windowState = rememberWindowState(
            size = DpSize(winW.dp, winH.dp),
            position = WindowPosition(Alignment.Center)
        )
        val appIcon = rememberAppIconPainter()
        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = AppInfo.NAME,
            icon = appIcon,
            undecorated = true,
            transparent = true,
            resizable = true,
            onPreviewKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                    when {
                        state.dialog != null -> {
                            if (!state.busy) state.dialog = null
                            true
                        }
                        state.settingsOpen -> {
                            state.closeSettings()
                            true
                        }
                        state.search.isNotEmpty() -> {
                            state.changeSearch("")
                            true
                        }
                        else -> false
                    }
                } else false
            }
        ) {
            val composeWindow = window
            LaunchedEffect(Unit) {
                composeWindow.minimumSize = Dimension(1120, 700)
            }

            App(state, composeWindow, windowState, demo, onExit = { exitApplication() })

            if (shotPath != null) {
                LaunchedEffect(Unit) {
                    delay(5200)
                    try {
                        composeWindow.isAlwaysOnTop = true
                        composeWindow.toFront()
                        delay(450)
                        val bounds: Rectangle = composeWindow.bounds
                        val img = java.awt.Robot().createScreenCapture(bounds)
                        File(shotPath).absoluteFile.parentFile?.mkdirs()
                        ImageIO.write(img, "png", File(shotPath))
                        println("[LG_SHOT] saved $shotPath bounds=$bounds")
                    } catch (e: Throwable) {
                        println("[LG_SHOT] error $e")
                    }
                    exitApplication()
                }
            }
        }
    }
}
