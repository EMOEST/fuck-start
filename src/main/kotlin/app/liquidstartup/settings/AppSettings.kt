package app.liquidstartup.settings

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 应用设置：
 *  - wallpaper："system" 或 "custom:<文件名>"（应用内壁纸）
 *  - hideSystemTasks：列表是否隐藏系统任务（微软 / Windows 组件的计划任务）；**默认开启**
 *  - ownerName：自定义用户名（例如「东东」→ 侧栏显示「东东的电脑」、启动时显示「时段问候，东东」；空 = 未设置）
 *  - wallpaperOpacity：壁纸可见强度 0..1；< 0 表示未自定义，按壁纸模式取默认（本地壁纸 0.86 / 系统壁纸 0.22）
 */
data class AppSettings(
    val wallpaper: String = "system",
    val hideSystemTasks: Boolean = true,
    val ownerName: String = "",
    val wallpaperOpacity: Float = -1f
) {
    val customFileName: String?
        get() = if (wallpaper.startsWith("custom:")) File(wallpaper.removePrefix("custom:")).name.takeIf { it.isNotBlank() } else null

    /** 实际生效的壁纸可见强度 0..1 */
    fun effectiveWallpaperOpacity(customWallpaper: Boolean): Float =
        wallpaperOpacity.takeIf { it >= 0f }?.coerceIn(0f, 1f) ?: if (customWallpaper) 0.86f else 0.22f
}

/**
 * 设置持久化：%LOCALAPPDATA%\LiquidGlassStartup\settings.json（不写 exe 旁边，Program Files 不可写）。
 * 自定义壁纸复制到同目录的 wallpaper\custom.<ext>，设置里只保存文件名。
 */
object SettingsStore {
    private val dir: File by lazy {
        val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), "AppData\\Local").takeIf { it.isDirectory }?.absolutePath
            ?: System.getProperty("user.home")
        File(base, "LiquidGlassStartup")
    }
    private val file: File get() = File(dir, "settings.json")
    private val wallpaperDir: File get() = File(dir, "wallpaper")

    fun load(): AppSettings {
        return try {
            if (!file.isFile) return AppSettings()
            val text = file.readText(Charsets.UTF_8)
            // 配置版本：v1 时代「隐藏系统任务」默认关（之前的默认值，保存其它设置时被顺手写成 false）；
            // v2 起默认开。v1 旧文件一律迁移为隐藏，v2 才记住用户手动关闭的选择。
            val ver = Regex("\"version\"\\s*:\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val hide = if (ver >= 2) {
                Regex("\"hideSystemTasks\"\\s*:\\s*(true|false)").find(text)?.groupValues?.get(1)?.toBoolean() ?: true
            } else true
            val raw = Regex("\"wallpaper\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)?.groupValues?.get(1)?.let(::unescape)
            val wallpaper = when {
                raw == "system" -> "system"
                raw != null && raw.startsWith("custom:") -> {
                    val name = File(raw.removePrefix("custom:")).name
                    if (name.isNotBlank()) "custom:$name" else "system"
                }
                else -> "system"
            }
            val ownerRaw = Regex("\"ownerName\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)?.groupValues?.get(1)?.let(::unescape) ?: ""
            val owner = ownerRaw.trim().take(16)
            val opacityRaw = Regex("\"wallpaperOpacity\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(text)?.groupValues?.get(1)?.toFloatOrNull()
            val opacity = if (opacityRaw != null && opacityRaw >= 0f) opacityRaw.coerceAtMost(1f) else -1f
            AppSettings(wallpaper, hide, owner, opacity)
        } catch (_: Throwable) {
            AppSettings()
        }
    }

    /** 写入设置；返回是否成功（失败时调用方不应把设置当成已生效） */
    @Synchronized
    fun save(s: AppSettings): Boolean {
        return try {
            dir.mkdirs()
            val tmp = File(dir, "settings.json.${System.nanoTime()}.tmp")
            // 定点小数写盘（极小值不会变成 1.0E-4 这种解析不了的科学计数法）
            val opacity = if (s.wallpaperOpacity >= 0f) String.format(java.util.Locale.ROOT, "%.4f", s.wallpaperOpacity.coerceIn(0f, 1f)) else "-1"
            tmp.writeText(
                "{\"version\":2,\"wallpaper\":\"${escape(s.wallpaper)}\",\"hideSystemTasks\":${s.hideSystemTasks}," +
                    "\"ownerName\":\"${escape(s.ownerName)}\",\"wallpaperOpacity\":$opacity}",
                Charsets.UTF_8
            )
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Throwable) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun customFile(name: String): File = File(wallpaperDir, File(name).name)

    /**
     * 把选中的图片复制到应用数据目录（源文件被移动/删除也不失效），返回保存后的文件名。
     * 先写临时文件并原子替换目标，成功后才删除其它扩展名的旧壁纸；失败时旧文件保持不动。
     */
    @Synchronized
    fun saveCustomWallpaper(bytes: ByteArray, ext: String): String {
        wallpaperDir.mkdirs()
        val safeExt = ext.lowercase().filter { it.isLetterOrDigit() }.take(5).ifBlank { "img" }
        val name = "custom.$safeExt"
        val target = File(wallpaperDir, name)
        val tmp = File(wallpaperDir, "custom.$safeExt.${System.nanoTime()}.tmp")
        tmp.writeBytes(bytes)
        try {
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Throwable) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
        for (old in wallpaperDir.listFiles() ?: emptyArray()) {
            if (old.isFile && old.name != name) runCatching { old.delete() }
        }
        return name
    }

    /** 删除所有已复制的自定义壁纸（恢复默认 / 配置损坏回退时调用） */
    @Synchronized
    fun clearCustomWallpapers() {
        for (f in wallpaperDir.listFiles() ?: emptyArray()) {
            if (f.isFile) runCatching { f.delete() }
        }
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun unescape(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                i++
                when (s[i]) {
                    'n' -> append('\n')
                    't' -> append('\t')
                    else -> append(s[i])
                }
            } else append(c)
            i++
        }
    }
}
