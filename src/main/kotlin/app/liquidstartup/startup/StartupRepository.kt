package app.liquidstartup.startup

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.Collator
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

class StartupException(message: String, val code: String? = null) : Exception(message)

class ElevationCancelledException : Exception("已取消管理员授权")

data class SystemInfo(
    val elevated: Boolean = false,
    val user: String = "",
    val is64BitOs: Boolean = true,
    val build: Int = 0,
    val langMode: String = "FullLanguage",
    val startupUser: String = "",
    val startupCommon: String = ""
)

data class ListResult(val items: List<StartupItem>, val errors: List<String>, val info: SystemInfo? = null)

/**
 * Windows 启动项读写：
 *  - 注册表 Run / Run32 / RunOnce（HKCU / HKLM / 32 位视图）与两个启动文件夹经 startup.ps1 访问；
 *  - Run 与启动文件夹的启用/禁用 = 写同 hive 的 Explorer\StartupApproved 12 字节标记（与任务管理器一致）；
 *  - RunOnce 没有系统标记：禁用 = 移入 HKCU\Software\LiquidGlassStartup\Disabled（可逆）；
 *  - 计划任务（登录触发 / 开机触发）原位 Disable/Enable-ScheduledTask。
 */
object StartupRepository {

    private const val STORE_DISPLAY = "HKEY_CURRENT_USER\\Software\\LiquidGlassStartup\\Disabled"

    private val runSubKey = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private val runOnceSubKey = "Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce"

    private val displayPath = mapOf(
        "hkcu-run" to "HKEY_CURRENT_USER\\$runSubKey",
        "hklm-run" to "HKEY_LOCAL_MACHINE\\$runSubKey",
        "hklm-run32" to "HKEY_LOCAL_MACHINE\\Software\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Run",
        "hkcu-runonce" to "HKEY_CURRENT_USER\\$runOnceSubKey",
        "hklm-runonce" to "HKEY_LOCAL_MACHINE\\$runOnceSubKey",
        "hklm-runonce32" to "HKEY_LOCAL_MACHINE\\Software\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\RunOnce"
    )

    /** 旧版禁用区（只在读取遗留项与清理时使用；新版不再往这里移动文件） */
    private val legacyBackupDir: File =
        File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "LiquidGlassStartup\\Disabled")

    /** 内嵌脚本：经 stdin 以 -Command - 方式执行，不落盘（提权后也不会执行用户可写目录里的脚本，且不受脚本执行策略限制） */
    private val scriptBody: String by lazy {
        javaClass.classLoader.getResourceAsStream("startup.ps1")!!.use { input ->
            input.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF")
        }
    }

    private val PS_EXE: String by lazy {
        val root = System.getenv("SystemRoot") ?: System.getenv("windir") ?: "C:\\Windows"
        // 32 位 JVM 在 64 位系统上启动 System32 下的 powershell.exe 会被重定向到 SysWOW64，必须走 Sysnative
        val wow64 = !System.getenv("PROCESSOR_ARCHITEW6432").isNullOrBlank()
        val sysDir = if (wow64) "Sysnative" else "System32"
        val f = File(root, "$sysDir\\WindowsPowerShell\\v1.0\\powershell.exe")
        if (f.exists()) f.absolutePath else "powershell.exe"
    }

    @Volatile
    var lastInfo: SystemInfo? = null
        private set

    // ------------------------------------------------------------------ public API

    suspend fun list(): ListResult = withContext(Dispatchers.IO) {
        val lines = runPs("list")
        if (lines.any { it == "CLM" }) throw StartupException("PowerShell 处于受限语言模式（ConstrainedLanguage），无法读取启动项")
        if (lines.none { it == "DONE" }) throw StartupException("启动项读取脚本未正常完成，请检查 PowerShell 是否可用")

        val items = ArrayList<StartupItem>()
        val errors = ArrayList<String>()
        var info: SystemInfo? = null
        val approvals = HashMap<String, ApprovalState>()
        val rawS = ArrayList<Array<String>>()
        val rawD = ArrayList<Array<String>>()
        val taskItems = ArrayList<StartupItem>()

        for (line in lines) {
            val p = line.split('\t')
            when (p[0]) {
                "I" -> if (p.size >= 8) {
                    info = SystemInfo(
                        elevated = p[1] == "1",
                        user = unb64(p[2]),
                        is64BitOs = p[3] == "1",
                        build = p[4].toIntOrNull() ?: 0,
                        langMode = unb64(p[5]),
                        startupUser = unb64(p[6]),
                        startupCommon = unb64(p[7])
                    )
                }
                "S" -> if (p.size >= 5) rawS += arrayOf(p[1], unb64(p[2]), unb64(p[3]), p[4])
                "D" -> if (p.size >= 3) rawD += arrayOf(p[1], unb64(p[2]))
                "A" -> if (p.size >= 4) {
                    val blob = runCatching { Base64.getDecoder().decode(p[3]) }.getOrNull()
                    if (blob != null && blob.isNotEmpty()) {
                        approvals[approvalKey(p[1], unb64(p[2]))] = parseApproval(blob)
                    }
                }
                "T" -> if (p.size >= 19) parseTaskRow(p)?.let { taskItems += it }
                "E" -> if (p.size >= 3) errors += "${p[1]}: ${unb64(p[2])}"
            }
        }
        lastInfo = info

        for (a in rawS) {
            val source = a[0]
            val name = a[1]
            val value = a[2]
            val kind = a[3]
            val runOnce = source in RUNONCE_SOURCES
            val appr = if (source in APPROVAL_SOURCES) approvals[approvalKey(source, name)] else null
            val expanded = expandEnv(value)
            items += StartupItem(
                id = regId(source, name),
                kind = if (runOnce) Kind.RunOnce else Kind.Registry,
                source = source,
                name = name,
                command = expanded,
                rawCommand = value,
                regKind = kind,
                location = displayPath[source] ?: source,
                exePath = extractExe(expanded),
                token = null,
                enabled = appr?.let { !it.disabled } ?: true,
                recordName = if (source in APPROVAL_SOURCES) name else null,
                adminRequired = source in MACHINE_SOURCES,
                disabledSince = appr?.sinceMs,
                locked = appr?.locked ?: false
            )
        }

        val existingIds = items.map { it.id }.toHashSet()
        val liveRegKeys = rawS.map { it[0].lowercase(Locale.ROOT) + "\u0000" + it[1].lowercase(Locale.ROOT) }.toHashSet()
        val storeKeys = HashSet<String>()
        for (d in rawD) {
            val token = d[0]
            val value = d[1]
            val meta = parseToken(token) ?: continue
            val (source, name, kind) = meta
            val id = regId(source, name)
            if (id in existingIds) continue
            val key = source.lowercase(Locale.ROOT) + "\u0000" + name.lowercase(Locale.ROOT)
            if (key in liveRegKeys || !storeKeys.add(key)) continue
            val expanded = expandEnv(value)
            if (source in RUNONCE_SOURCES) {
                items += StartupItem(
                    id = id,
                    kind = Kind.RunOnce,
                    source = source,
                    name = name,
                    command = expanded,
                    rawCommand = value,
                    regKind = kind,
                    location = "$STORE_DISPLAY（原位置 ${displayPath[source] ?: source}）",
                    exePath = extractExe(expanded),
                    token = token,
                    enabled = false,
                    adminRequired = source in MACHINE_SOURCES
                )
                existingIds += id
            } else if (source in RUN_SOURCES) {
                items += StartupItem(
                    id = id,
                    kind = Kind.Registry,
                    source = source,
                    name = name,
                    command = expanded,
                    rawCommand = value,
                    regKind = kind,
                    location = "$STORE_DISPLAY（原位置 ${displayPath[source] ?: source}）",
                    exePath = extractExe(expanded),
                    token = token,
                    enabled = false,
                    recordName = name,
                    adminRequired = source in MACHINE_SOURCES,
                    legacy = true
                )
                existingIds += id
            }
        }

        val userDir = info?.startupUser?.takeIf { it.isNotBlank() } ?: defaultStartupDir("startup-user")
        val commonDir = info?.startupCommon?.takeIf { it.isNotBlank() } ?: defaultStartupDir("startup-common")
        for ((folderId, dirPath) in listOf("startup-user" to userDir, "startup-common" to commonDir)) {
            val dir = File(dirPath)
            val liveFolderKeys = HashSet<String>()
            for (f in dir.listFiles() ?: emptyArray()) {
                if (!f.isFile) continue
                val fileName = f.name
                if (fileName.equals("desktop.ini", true) || fileName.equals("Thumbs.db", true)) continue
                liveFolderKeys += folderId.lowercase(Locale.ROOT) + "\u0000" + fileName.lowercase(Locale.ROOT)
                val id = dirId(folderId, fileName)
                if (id in existingIds) continue
                val appr = approvals[approvalKey(folderId, fileName)]
                items += StartupItem(
                    id = id,
                    kind = Kind.Folder,
                    source = folderId,
                    name = displayFileName(fileName),
                    command = f.absolutePath,
                    rawCommand = f.absolutePath,
                    regKind = null,
                    location = dir.absolutePath,
                    exePath = f.absolutePath,
                    token = null,
                    enabled = appr?.let { !it.disabled } ?: true,
                    recordName = fileName,
                    adminRequired = folderId in MACHINE_SOURCES,
                    disabledSince = appr?.sinceMs,
                    locked = appr?.locked ?: false
                )
                existingIds += id
            }
            val prefix = "${folderId}__"
            for (bf in legacyBackupDir.listFiles() ?: emptyArray()) {
                if (!bf.isFile || !bf.name.startsWith(prefix)) continue
                val fileName = bf.name.substring(prefix.length)
                if ((folderId.lowercase(Locale.ROOT) + "\u0000" + fileName.lowercase(Locale.ROOT)) in liveFolderKeys) continue
                val id = dirId(folderId, fileName)
                if (id in existingIds) continue
                val original = File(dir, fileName).absolutePath
                items += StartupItem(
                    id = id,
                    kind = Kind.Folder,
                    source = folderId,
                    name = displayFileName(fileName),
                    command = original,
                    rawCommand = original,
                    regKind = null,
                    location = "旧禁用区 · ${bf.absolutePath}（原位置 ${dir.absolutePath}）",
                    exePath = bf.absolutePath,
                    token = bf.name,
                    enabled = false,
                    recordName = fileName,
                    adminRequired = false,
                    legacy = true
                )
                existingIds += id
            }
        }

        items += taskItems

        val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
        items.sortWith { a, b ->
            if (a.enabled != b.enabled) (if (a.enabled) -1 else 1) else collator.compare(a.name, b.name)
        }
        ListResult(items, errors, info)
    }

    suspend fun setEnabled(item: StartupItem, enabled: Boolean) = withContext(Dispatchers.IO) {
        when {
            item.kind == Kind.Task -> {
                val t = item.task ?: throw StartupException("无效的计划任务")
                runPs("setTaskEnabled", mapOf("path" to t.taskPath, "name" to t.taskName, "enabled" to if (enabled) "1" else "0"))
            }
            item.legacy && item.kind == Kind.Folder -> {
                if (!enabled) throw StartupException("该项已处于禁用状态")
                restoreLegacyFolder(item)
            }
            item.legacy -> {
                if (!enabled) throw StartupException("该项已处于禁用状态")
                runPs("enableRunOnce", mapOf("sourceId" to item.source, "name" to item.name, "token" to (item.token ?: "")))
            }
            item.kind == Kind.RunOnce -> {
                if (enabled) runPs("enableRunOnce", mapOf("sourceId" to item.source, "name" to item.name, "token" to (item.token ?: "")))
                else runPs("disableRunOnce", mapOf("sourceId" to item.source, "name" to item.name))
            }
            else -> {
                runPs(
                    "setApproval",
                    mapOf(
                        "sourceId" to item.source,
                        "name" to (item.recordName ?: item.name),
                        "enabled" to if (enabled) "1" else "0"
                    )
                )
            }
        }
        Unit
    }

    suspend fun remove(item: StartupItem) = withContext(Dispatchers.IO) {
        when {
            item.kind == Kind.Task -> throw StartupException("计划任务请在任务计划程序中管理")
            item.legacy && item.kind == Kind.Folder -> {
                // 旧版只把文件移进备份目录，没有注册表记录：回收备份文件 + 清理可能残留的审批标记即可
                runPs("trash", mapOf("path" to item.exePath))
                runCatching { runPs("deleteApproval", mapOf("sourceId" to item.source, "name" to (item.recordName ?: ""))) }
            }
            item.legacy -> {
                val raw = item.token ?: throw StartupException("缺少旧版备份信息")
                runPs("deleteDisabled", mapOf("token" to raw))
                runCatching { runPs("deleteApproval", mapOf("sourceId" to item.source, "name" to (item.recordName ?: item.name))) }
            }
            item.kind == Kind.RunOnce -> {
                val tok = item.token
                if (tok != null) runPs("deleteDisabled", mapOf("token" to tok))
                else runPs("removeReg", mapOf("sourceId" to item.source, "name" to item.name))
            }
            item.kind == Kind.Folder -> {
                runPs("trash", mapOf("path" to item.command))
                runCatching { runPs("deleteApproval", mapOf("sourceId" to item.source, "name" to (item.recordName ?: ""))) }
                val shadow = item.recordName?.let { File(legacyBackupDir, "${item.source}__$it") }
                if (shadow != null && shadow.isFile) runCatching { shadow.delete() }
            }
            else -> runPs("removeReg", mapOf("sourceId" to item.source, "name" to item.name))
        }
        Unit
    }

    suspend fun add(name: String, command: String): String = withContext(Dispatchers.IO) {
        val n = name.trim()
        val c = command.trim()
        if (n.isEmpty()) throw StartupException("请输入启动项名称")
        if (c.isEmpty()) throw StartupException("请输入要执行的命令或程序路径")
        runPs("add", mapOf("name" to n, "value" to c))
        regId("hkcu-run", n)
    }

    suspend fun openLocation(item: StartupItem) = withContext(Dispatchers.IO) {
        if (item.kind == Kind.Task) {
            val exe = item.exePath
            if (exe.isNotBlank() && File(exe).exists()) runPs("reveal", mapOf("path" to exe))
            else runPs("open", mapOf("target" to "taskschd.msc"))
            return@withContext
        }
        val target = when {
            item.legacy && item.kind == Kind.Folder -> item.exePath
            item.kind == Kind.Folder -> item.command
            else -> item.exePath
        }
        if (target.isBlank()) throw StartupException("找不到对应的文件，可能已被移动或卸载")
        if (File(target).exists()) {
            runPs("reveal", mapOf("path" to target))
        } else {
            val parent = File(target).parentFile
            if (parent != null && parent.isDirectory) {
                runPs("open", mapOf("target" to parent.absolutePath))
            } else {
                throw StartupException("找不到对应的文件，可能已被移动或卸载")
            }
        }
    }

    suspend fun openStartupFolder() = withContext(Dispatchers.IO) {
        val dir = lastInfo?.startupUser?.takeIf { it.isNotBlank() } ?: defaultStartupDir("startup-user")
        File(dir).mkdirs()
        runPs("open", mapOf("target" to dir))
    }

    suspend fun pickExecutable(initialDir: String? = null): String? = pickFile("选择程序", "", initialDir)

    suspend fun pickImage(initialDir: String? = null): String? = pickFile(
        "选择背景图片",
        "图片 (*.png;*.jpg;*.jpeg;*.bmp;*.webp;*.gif)|*.png;*.jpg;*.jpeg;*.bmp;*.webp;*.gif|所有文件 (*.*)|*.*",
        initialDir
    )

    private suspend fun pickFile(title: String, filter: String, initialDir: String?): String? = withContext(Dispatchers.IO) {
        val payload = linkedMapOf(
            "ownerPid" to ProcessHandle.current().pid().toString(),
            "title" to title,
            "initialDir" to (initialDir ?: "")
        )
        if (filter.isNotBlank()) payload["filter"] = filter
        val lines = runPs("pickFile", payload, timeoutMs = 600_000)
        val ok = lines.lastOrNull { it.startsWith("OK") } ?: return@withContext null
        val b = ok.substringAfter('\t', "")
        if (b.isEmpty()) null else unb64(b)
    }

    /** 只读解析 .lnk 的目标与参数（WScript.Shell） */
    suspend fun resolveShortcut(path: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val lines = runPs("resolveShortcut", mapOf("path" to path))
        val ok = lines.lastOrNull { it.startsWith("OK") } ?: throw StartupException("无法解析快捷方式")
        val b = ok.substringAfter('\t', "")
        if (b.isEmpty()) throw StartupException("无法解析快捷方式")
        val json = unb64(b)
        val target = Regex("\"target\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)?.let(::unescapeJson) ?: ""
        val args = Regex("\"args\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)?.let(::unescapeJson) ?: ""
        target to args
    }

    /** 把“选择程序”选到的文件转成可写入 Run 注册表的命令行 */
    suspend fun commandForPickedFile(path: String): String = withContext(Dispatchers.IO) {
        val f = File(path)
        when (f.extension.lowercase(Locale.ROOT)) {
            "exe", "com" -> quotePath(path)
            "bat", "cmd" -> "cmd.exe /c \"\"$path\"\""
            "vbs", "vbe", "js", "jse", "wsf" -> "wscript.exe \"$path\""
            "ps1" -> "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"$path\""
            "lnk" -> {
                val (target, args) = resolveShortcut(path)
                if (target.isBlank()) throw StartupException("无法从快捷方式解析出目标程序，请手动填写命令")
                val t = quotePath(target)
                if (args.isBlank()) t else "$t $args"
            }
            "url" -> throw StartupException("不支持将 .url 快捷方式写入 Run 注册表，请选择程序或 .lnk 快捷方式")
            else -> quotePath(path)
        }
    }

    /** 请求 UAC 提权重启；用户取消时抛 ElevationCancelledException */
    suspend fun elevate(payload: Map<String, String>) = withContext(Dispatchers.IO) {
        val lines = runPs("elevate", payload, timeoutMs = 300_000)
        when {
            lines.any { it == "CANCELLED" } -> throw ElevationCancelledException()
            lines.any { it.startsWith("OK") } -> Unit
            else -> throw StartupException("无法以管理员身份启动")
        }
        Unit
    }

    /** 批量取 96×96 高清图标（Shell IShellItemImageFactory，保留透明通道）：一次 PowerShell 调用返回 path→PNG */
    suspend fun loadIcons(paths: List<String>): Map<String, ImageBitmap> = withContext(Dispatchers.IO) {
        val distinct = paths.filter { it.isNotBlank() }.distinct()
        if (distinct.isEmpty()) return@withContext emptyMap()
        val joinedB64 = Base64.getEncoder().encodeToString(distinct.joinToString("\n").toByteArray(Charsets.UTF_8))
        val lines = runCatching { runPs("icons", mapOf("paths" to joinedB64)) }.getOrNull()
            ?: return@withContext emptyMap()
        val out = HashMap<String, ImageBitmap>()
        for (line in lines) {
            val p = line.split('\t')
            if (p.size < 3 || p[0] != "OK") continue
            val png = p[2]
            if (png.isEmpty()) continue
            val bmp = runCatching {
                SkiaImage.makeFromEncoded(Base64.getDecoder().decode(png)).toComposeImageBitmap()
            }.getOrNull() ?: continue
            out[unb64(p[1])] = bmp
        }
        out
    }

    suspend fun wallpaperPath(): String? = withContext(Dispatchers.IO) {
        val line = runCatching { runPs("wallpaper") }.getOrNull()?.lastOrNull { it.startsWith("OK") } ?: return@withContext null
        val b64 = line.substringAfter('\t', "")
        if (b64.isEmpty()) null else unb64(b64)
    }

    // ------------------------------------------------------------------ helpers

    private data class ApprovalState(val disabled: Boolean, val locked: Boolean, val sinceMs: Long?)

    private fun approvalKey(source: String, name: String) = source + "\u0000" + name.lowercase(Locale.ROOT)

    private fun parseApproval(blob: ByteArray): ApprovalState {
        val b0 = blob[0].toInt() and 0xFF
        val disabled = (b0 and 1) == 1
        val locked = (b0 and 8) != 0
        var since: Long? = null
        if (disabled && blob.size >= 12) {
            val ft = ByteBuffer.wrap(blob, 4, 8).order(ByteOrder.LITTLE_ENDIAN).long
            if (ft > 0) {
                val ms = ft / 10_000L - 11_644_473_600_000L
                if (ms > 0) since = ms
            }
        }
        return ApprovalState(disabled, locked, since)
    }

    private fun parseTaskRow(p: List<String>): StartupItem? {
        val taskPath = unb64(p[1])
        val taskName = unb64(p[2])
        if (taskName.isEmpty() && taskPath.isEmpty()) return null
        val exec = unb64(p[4]).trim()
        val args = unb64(p[5]).trim()
        val wd = unb64(p[6])
        val users = splitList(unb64(p[7]))
        val delays = splitList(unb64(p[8]))
        val other = splitList(unb64(p[10]))
        val author = unb64(p[11])
        val desc = unb64(p[12])
        val runLevel = unb64(p[13])
        val logonType = unb64(p[14])
        val classId = unb64(p[15])
        val comData = unb64(p[16])
        val secUser = unb64(p[17])
        val state = p[18].toIntOrNull() ?: 0
        // 追加列（p[19..21]）：hasLogon / hasBoot / bootDelays；旧格式缺省按登录任务处理
        val hasLogon = p.getOrNull(19)?.let { it == "1" } ?: true
        val hasBoot = p.getOrNull(20) == "1"
        val bootDelays = splitList(unb64(p.getOrNull(21) ?: ""))
        val command = when {
            exec.isNotEmpty() -> listOf(exec, args).filter { it.isNotEmpty() }.joinToString(" ")
            classId.isNotEmpty() -> if (comData.isNotEmpty()) "COM 处理程序 · $classId · $comData" else "COM 处理程序 · $classId"
            else -> ""
        }
        val rawCommand = when {
            exec.isNotEmpty() -> exec
            classId.isNotEmpty() -> "comhandler:$classId"
            else -> ""
        }
        val exe = if (exec.isNotEmpty()) extractExe(exec) else ""
        return StartupItem(
            id = "task|${b64url(taskPath)}|${b64url(taskName)}",
            kind = Kind.Task,
            source = if (hasLogon) "task-logon" else "task-boot",
            name = taskName,
            command = command,
            rawCommand = rawCommand,
            regKind = null,
            location = "任务计划程序 · $taskPath$taskName",
            exePath = exe,
            token = null,
            enabled = p[3] == "1",
            recordName = null,
            adminRequired = false,
            task = TaskInfo(
                taskPath, taskName, author, desc, users, delays, other, p[9] == "1", runLevel, logonType, state,
                classId, comData, secUser,
                logonTrigger = hasLogon, bootTrigger = hasBoot, bootDelaysIso = bootDelays
            )
        )
    }

    private fun splitList(s: String) = s.split(';').map { it.trim() }.filter { it.isNotEmpty() }

    private fun restoreLegacyFolder(item: StartupItem) {
        val folderId = item.source
        val fileName = item.recordName ?: item.token?.substringAfter("__", "") ?: ""
        if (fileName.isBlank()) throw StartupException("缺少旧版备份文件名")
        val dirPath = when (folderId) {
            "startup-common" -> lastInfo?.startupCommon?.takeIf { it.isNotBlank() } ?: defaultStartupDir(folderId)
            else -> lastInfo?.startupUser?.takeIf { it.isNotBlank() } ?: defaultStartupDir(folderId)
        }
        val folder = File(dirPath)
        val backup = File(legacyBackupDir, "${folderId}__$fileName")
        if (!backup.exists()) throw StartupException("未找到旧版禁用区的备份文件")
        if (File(folder, fileName).exists()) throw StartupException("原位置已存在同名文件")
        runPs("setApproval", mapOf("sourceId" to folderId, "name" to fileName, "enabled" to "1"))
        try {
            folder.mkdirs()
            Files.move(backup.toPath(), File(folder, fileName).toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AccessDeniedException) {
            throw StartupException("需要管理员权限才能完成此操作", "NEED_ADMIN")
        } catch (e: FileSystemException) {
            val msg = e.message ?: ""
            if (msg.contains("denied", true) || msg.contains("拒绝", true) || msg.contains("Access", true)) {
                throw StartupException("需要管理员权限才能完成此操作", "NEED_ADMIN")
            }
            throw StartupException("还原失败：$msg")
        }
    }

    private fun defaultStartupDir(source: String): String =
        if (source == "startup-common") {
            File(System.getenv("ProgramData") ?: "C:\\ProgramData", "Microsoft\\Windows\\Start Menu\\Programs\\Startup").absolutePath
        } else {
            File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Microsoft\\Windows\\Start Menu\\Programs\\Startup").absolutePath
        }

    private fun displayFileName(fileName: String) =
        fileName.replace(Regex("\\.(lnk|url)$", RegexOption.IGNORE_CASE), "")

    private fun regId(sourceId: String, name: String) = "reg|$sourceId|${b64url(name)}"

    private fun dirId(folderId: String, fileName: String) = "dir|$folderId|${b64url(fileName)}"

    /** token = base64url(JSON {sourceId, name, kind})，由 startup.ps1 生成 */
    private fun parseToken(token: String): Triple<String, String, String>? {
        return try {
            val json = String(Base64.getUrlDecoder().decode(token), Charsets.UTF_8)
            val src = Regex("\"sourceId\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1) ?: return null
            val name = Regex("\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1) ?: return null
            val kind = Regex("\"kind\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1) ?: "String"
            Triple(unescapeJson(src), unescapeJson(name), kind)
        } catch (_: Throwable) {
            null
        }
    }

    private fun unescapeJson(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                i++
                when (val e = s[i]) {
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    'b' -> append('\b')
                    'f' -> append('\u000C')
                    'u' -> if (i + 4 < s.length) {
                        append(s.substring(i + 1, i + 5).toInt(16).toChar())
                        i += 4
                    } else append(e)
                    else -> append(e)
                }
            } else append(c)
            i++
        }
    }

    private fun b64url(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

    private fun unb64(s: String) = if (s.isEmpty()) "" else runCatching { String(Base64.getDecoder().decode(s), Charsets.UTF_8) }.getOrDefault("")

    private fun expandEnv(value: String): String =
        Regex("%([^%]+)%").replace(value) { m ->
            val key = m.groupValues[1]
            System.getenv().entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value ?: m.value
        }

    private fun extractExe(command: String): String {
        val cmd = expandEnv(command).trim()
        if (cmd.isEmpty()) return ""
        if (cmd.startsWith("\"")) {
            val end = cmd.indexOf('"', 1)
            return if (end > 1) cmd.substring(1, end) else cmd.substring(1)
        }
        val m = Regex("^(.+?\\.(?:exe|com|bat|cmd|vbs|ps1|lnk|url|msi|dll))(?=\\s|$|,)", RegexOption.IGNORE_CASE).find(cmd)
        return m?.groupValues?.get(1) ?: cmd.split(Regex("\\s+"))[0]
    }

    private fun quotePath(p: String) = "\"$p\""

    // ------------------------------------------------------------------ PowerShell bridge

    private fun jsonString(s: String): String = buildString {
        append('"')
        for (ch in s) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append(String.format("\\u%04x", ch.code)) else append(ch)
        }
        append('"')
    }

    private val ERROR_CODES = setOf("NEED_ADMIN", "NOT_FOUND", "FAILED")

    private fun toStartupException(errLine: String): StartupException {
        val parts = errLine.split('\t')
        var code: String? = null
        var rawMsg = ""
        if (parts.size >= 2 && parts[1] in ERROR_CODES) {
            code = parts[1]
            rawMsg = if (parts.size >= 3) unb64(parts[2]) else ""
        } else if (parts.size >= 2) {
            rawMsg = unb64(parts[1])
        }
        return StartupException(friendlyError(code, rawMsg), code)
    }

    private fun friendlyError(code: String?, msg: String): String = when (code) {
        "NEED_ADMIN" -> "需要管理员权限才能完成此操作"
        "NOT_FOUND" -> "启动项已不存在，可能被其他程序修改，请刷新列表"
        else -> when {
            msg.startsWith("exists_store:") -> "同名启动项已在禁用区中，请先在列表中启用或移除它"
            msg.startsWith("exists:") || msg.contains("已存在") -> "同名启动项已存在"
            Regex("not allowed|denied|拒绝|权限|UnauthorizedAccess|不允许", RegexOption.IGNORE_CASE).containsMatchIn(msg) ->
                "需要管理员权限才能完成此操作"
            msg.contains("not found", ignoreCase = true) -> "启动项已不存在，可能被其他程序修改，请刷新列表"
            msg.isBlank() -> "操作失败"
            else -> msg
        }
    }

    internal fun runPs(action: String, payload: Map<String, String> = emptyMap(), timeoutMs: Long = 25_000): List<String> {
        val json = payload.entries.joinToString(",", "{", "}") { "${jsonString(it.key)}:${jsonString(it.value)}" }
        val b64 = Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        // 脚本经 stdin 喂给 PowerShell（-Command -）：不落盘、绕过脚本执行策略，且不受 32,767 字符命令行限制
        val full = "\$Action = '$action'\n\$Payload = '$b64'\n" + scriptBody
        val encoded = Base64.getEncoder().encodeToString(full.toByteArray(Charsets.UTF_8))
        val bootstrap = "if (\$ExecutionContext.SessionState.LanguageMode -ne 'FullLanguage') { 'CLM' } else { " +
            "\$t=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$encoded')); Invoke-Expression \$t }"
        val proc = ProcessBuilder(PS_EXE, "-NoProfile", "-NonInteractive", "-Command", "-")
            .redirectErrorStream(true).start()
        try {
            proc.outputStream.write((bootstrap + "\n").toByteArray(Charsets.US_ASCII))
            proc.outputStream.flush()
        } catch (_: Throwable) {
        }
        runCatching { proc.outputStream.close() }

        val buf = ByteArrayOutputStream()
        val reader = Thread { runCatching { proc.inputStream.use { it.copyTo(buf) } } }.apply {
            isDaemon = true
            start()
        }
        if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            proc.destroyForcibly()
            reader.join(500)
            throw StartupException("PowerShell 执行超时")
        }
        reader.join(3000)
        val text = String(buf.toByteArray(), Charsets.UTF_8)
        val lines = text.lines().map { it.trimEnd('\r') }
            .filter { it.isNotBlank() && !it.startsWith("<") && !it.startsWith("#<") }
        if (lines.any { it == "CLM" } || text.contains("ConstrainedLanguage")) {
            throw StartupException("PowerShell 处于受限语言模式（ConstrainedLanguage），无法读取启动项")
        }
        val errLine = lines.lastOrNull { it.startsWith("ERR\t") }
        if (errLine != null) throw toStartupException(errLine)
        val exit = proc.exitValue()
        if (exit != 0) {
            val tail = lines.lastOrNull { !it.startsWith("OK\t") }?.take(200).orEmpty()
            throw StartupException("PowerShell 执行失败（退出码 $exit${if (tail.isNotEmpty()) "：$tail" else ""}）")
        }
        return lines
    }
}
