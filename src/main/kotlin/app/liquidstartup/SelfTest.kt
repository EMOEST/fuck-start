package app.liquidstartup

import app.liquidstartup.startup.Kind
import app.liquidstartup.startup.StartupException
import app.liquidstartup.startup.StartupRepository
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * `--selftest`：对真实注册表、启动文件夹与计划任务走一遍
 * 新增 → 禁用 → 启用 → 移除，结束后回收所有测试痕迹。
 * 未提权时跳过计划任务的创建/切换（Windows 要求管理员才能注册登录 / 开机触发任务），只验证列举与错误分类。
 */
fun runSelfTest(): Int = runBlocking {
    fun b64url(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

    val regName = "LiquidGlassSelfTest"
    val regCmd = "\"C:\\Windows\\System32\\notepad.exe\" --lg-test"
    val onceName = "LiquidGlassSelfTestRunOnce"
    val onceCmd = "C:\\Windows\\System32\\notepad.exe --lg-once"
    val legacyName = "LiquidGlassSelfTestLegacy"
    val legacyValue = "C:\\Windows\\System32\\notepad.exe --legacy"
    val legacyToken = b64url("{\"sourceId\":\"hkcu-run\",\"name\":\"$legacyName\",\"kind\":\"String\"}")
    val legacyFolderName = "LiquidGlassSelfTestLegacy.url"
    val folderName = "LiquidGlassSelfTest.url"
    val folderId = "dir|startup-user|" + b64url(folderName)
    val taskName = "LiquidGlassSelfTestTask"
    val bootTaskName = "LiquidGlassSelfTestBootTask"

    fun run(vararg cmd: String): Pair<Int, String> {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val buf = java.io.ByteArrayOutputStream()
        val reader = Thread { runCatching { p.inputStream.use { it.copyTo(buf) } } }.apply {
            isDaemon = true
            start()
        }
        val finished = p.waitFor(30, TimeUnit.SECONDS)
        if (!finished) {
            p.destroyForcibly()
            reader.join(500)
            return -1 to String(buf.toByteArray(), Charsets.UTF_8)
        }
        reader.join(3000)
        return p.exitValue() to String(buf.toByteArray(), Charsets.UTF_8)
    }

    fun runEncodedPs(script: String): Pair<Int, String> {
        val b64 = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        return run("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", b64)
    }

    /** true=StartupApproved 标记为禁用；false=启用；null=没有记录 */
    suspend fun approvalStateOf(sourceId: String, name: String): Boolean? {
        val raw = StartupRepository.runPs("list")
        for (line in raw) {
            if (!line.startsWith("A\t")) continue
            val p = line.split('\t')
            if (p.size < 4 || p[1] != sourceId) continue
            val n = runCatching { String(Base64.getDecoder().decode(p[2]), Charsets.UTF_8) }.getOrNull() ?: continue
            if (!n.equals(name, ignoreCase = true)) continue
            val blob = runCatching { Base64.getDecoder().decode(p[3]) }.getOrNull() ?: continue
            return blob.isNotEmpty() && (blob[0].toInt() and 1) == 1
        }
        return null
    }

    fun startupDir(): String {
        val info = StartupRepository.lastInfo
        return info?.startupUser?.takeIf { it.isNotBlank() }
            ?: File(System.getenv("APPDATA"), "Microsoft\\Windows\\Start Menu\\Programs\\Startup").absolutePath
    }

    suspend fun cleanup() {
        runCatching { run("reg.exe", "delete", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", regName, "/f") }
        runCatching { run("reg.exe", "delete", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", legacyName, "/f") }
        runCatching { run("reg.exe", "delete", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce", "/v", onceName, "/f") }
        // 扫描禁用区，把与本测试同名的 token 全部删掉（包括上次被中断遗留的）
        val testNames = setOf(regName, onceName, legacyName)
        runCatching {
            for (line in StartupRepository.runPs("list")) {
                if (!line.startsWith("D\t")) continue
                val p = line.split('\t')
                if (p.size < 2) continue
                val token = p[1]
                val meta = runCatching { String(Base64.getUrlDecoder().decode(token), Charsets.UTF_8) }.getOrNull() ?: continue
                if (testNames.any { meta.contains("\"name\":\"$it\"") }) {
                    runCatching { StartupRepository.runPs("deleteDisabled", mapOf("token" to token)) }
                }
            }
        }
        runCatching { StartupRepository.runPs("deleteApproval", mapOf("sourceId" to "hkcu-run", "name" to regName)) }
        runCatching { StartupRepository.runPs("deleteApproval", mapOf("sourceId" to "hkcu-run", "name" to legacyName)) }
        runCatching { StartupRepository.runPs("deleteApproval", mapOf("sourceId" to "startup-user", "name" to folderName)) }
        runCatching { StartupRepository.runPs("deleteApproval", mapOf("sourceId" to "startup-user", "name" to legacyFolderName)) }
        runCatching { StartupRepository.runPs("deleteApproval", mapOf("sourceId" to "startup-common", "name" to folderName)) }
        val f = File(startupDir(), folderName)
        if (f.exists()) f.delete()
        val bdir = File(System.getenv("APPDATA"), "LiquidGlassStartup\\Disabled")
        for (n in listOf("startup-user__$folderName", "startup-user__$legacyFolderName")) {
            val bf = File(bdir, n)
            if (bf.exists()) bf.delete()
        }
        runCatching { run("schtasks.exe", "/delete", "/tn", taskName, "/f") }
        runCatching { run("schtasks.exe", "/delete", "/tn", bootTaskName, "/f") }
    }

    runCatching { cleanup() }
    try {
        val first = StartupRepository.list()
        println("initial items: ${first.items.size} (enabled=${first.items.count { it.enabled }}, disabled=${first.items.count { !it.enabled }}, tasks=${first.items.count { it.kind == Kind.Task }}) elevated=${first.info?.elevated}")
        check(first.items.none { it.name == regName || it.name == onceName || it.name == legacyName || it.name == "LiquidGlassSelfTest" || it.name == taskName || it.name == bootTaskName }) { "test entry already exists" }

        // ---- 1. 注册表 Run：StartupApproved 标记
        val id = StartupRepository.add(regName, regCmd)
        println("reg added: $id")
        var it = StartupRepository.list().items.first { it.id == id }
        check(it.enabled && it.recordName == regName) { "new reg item should be enabled" }
        StartupRepository.setEnabled(it, false)
        it = StartupRepository.list().items.first { it.id == id }
        println("reg after disable -> enabled=${it.enabled} stillInRun=true disabledSince=${it.disabledSince != null} approval=${approvalStateOf("hkcu-run", regName)}")
        check(!it.enabled && it.disabledSince != null && approvalStateOf("hkcu-run", regName) == true) { "reg disable via StartupApproved failed" }
        StartupRepository.setEnabled(it, true)
        it = StartupRepository.list().items.first { it.id == id }
        println("reg after enable  -> enabled=${it.enabled} cmdMatch=${it.rawCommand == regCmd} approval=${approvalStateOf("hkcu-run", regName)}")
        check(it.enabled && it.rawCommand == regCmd && it.disabledSince == null && approvalStateOf("hkcu-run", regName) == false) { "reg enable failed" }
        StartupRepository.remove(it)
        check(StartupRepository.list().items.none { x -> x.id == id }) { "reg remove failed" }
        check(approvalStateOf("hkcu-run", regName) == null) { "approval record not cleaned after remove" }
        println("reg after remove  -> gone=true approvalCleaned=true")

        // ---- 2. RunOnce：移入禁用区
        val (rcAdd, outAdd) = run("reg.exe", "add", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce", "/v", onceName, "/t", "REG_SZ", "/d", onceCmd, "/f")
        check(rcAdd == 0) { "reg add RunOnce failed: $outAdd" }
        val onceId = "reg|hkcu-runonce|" + b64url(onceName)
        it = StartupRepository.list().items.first { it.id == onceId }
        check(it.kind == Kind.RunOnce && it.enabled) { "RunOnce item not listed as enabled" }
        StartupRepository.setEnabled(it, false)
        it = StartupRepository.list().items.first { it.id == onceId }
        println("runonce after disable -> enabled=${it.enabled} hasToken=${it.token != null} kind=${it.kind}")
        check(!it.enabled && it.token != null && it.kind == Kind.RunOnce) { "RunOnce disable failed" }
        check(run("reg.exe", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce", "/v", onceName).first != 0) { "RunOnce value still in source" }
        StartupRepository.setEnabled(it, true)
        it = StartupRepository.list().items.first { it.id == onceId }
        println("runonce after enable  -> enabled=${it.enabled} restored=${it.rawCommand == onceCmd}")
        check(it.enabled && it.rawCommand == onceCmd) { "RunOnce enable/restore failed" }
        StartupRepository.remove(it)
        check(StartupRepository.list().items.none { x -> x.id == onceId }) { "RunOnce remove failed" }
        check(run("reg.exe", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce", "/v", onceName).first != 0) { "RunOnce value still present after remove" }
        println("runonce after remove  -> gone=true")

        // ---- 3. 旧版禁用区遗留（Run 值被旧版移入 HKCU store）
        val (rcLegacy, outLegacy) = run("reg.exe", "add", "HKCU\\Software\\LiquidGlassStartup\\Disabled", "/v", legacyToken, "/t", "REG_SZ", "/d", legacyValue, "/f")
        check(rcLegacy == 0) { "seed legacy store failed: $outLegacy" }
        val legacyId = "reg|hkcu-run|" + b64url(legacyName)
        it = StartupRepository.list().items.first { it.id == legacyId }
        println("legacy listed -> enabled=${it.enabled} legacy=${it.legacy} token=${it.token != null}")
        check(!it.enabled && it.legacy && it.token != null) { "legacy store item not detected" }
        StartupRepository.setEnabled(it, true)
        it = StartupRepository.list().items.first { it.id == legacyId }
        println("legacy restored -> enabled=${it.enabled} legacy=${it.legacy} cmdMatch=${it.rawCommand == legacyValue} approval=${approvalStateOf("hkcu-run", legacyName)}")
        check(it.enabled && !it.legacy && it.rawCommand == legacyValue && approvalStateOf("hkcu-run", legacyName) != true) { "legacy restore failed" }
        check(run("reg.exe", "query", "HKCU\\Software\\LiquidGlassStartup\\Disabled", "/v", legacyToken).first != 0) { "legacy token not removed" }
        StartupRepository.remove(it)
        check(StartupRepository.list().items.none { x -> x.id == legacyId }) { "legacy remove failed" }
        check(approvalStateOf("hkcu-run", legacyName) == null) { "legacy approval not cleaned after remove" }
        println("legacy after remove -> gone=true approvalCleaned=true")

        // ---- 3b. 旧版禁用区的启动文件夹备份（只有备份文件，注册表里没有 token）
        val bdir = File(System.getenv("APPDATA"), "LiquidGlassStartup\\Disabled")
        bdir.mkdirs()
        val legacyBackupFile = File(bdir, "startup-user__$legacyFolderName")
        legacyBackupFile.writeText("[InternetShortcut]\r\nURL=https://example.com/legacy\r\n")
        val legacyFolderId = "dir|startup-user|" + b64url(legacyFolderName)
        it = StartupRepository.list().items.first { x -> x.id == legacyFolderId }
        println("legacy dir listed -> enabled=${it.enabled} legacy=${it.legacy}")
        check(!it.enabled && it.legacy && it.kind == Kind.Folder) { "legacy folder backup not detected" }
        StartupRepository.remove(it)
        check(StartupRepository.list().items.none { x -> x.id == legacyFolderId }) { "legacy folder remove failed" }
        check(!legacyBackupFile.exists()) { "legacy folder backup still exists" }
        println("legacy dir after remove -> gone=true backupGone=true")

        // ---- 4. 启动文件夹：StartupApproved\StartupFolder
        val folderFile = File(startupDir(), folderName)
        folderFile.writeText("[InternetShortcut]\r\nURL=https://example.com/\r\n")
        it = StartupRepository.list().items.first { x -> x.id == folderId }
        println("dir listed -> enabled=${it.enabled} exists=${folderFile.exists()}")
        check(it.enabled && it.kind == Kind.Folder) { "folder item not listed enabled" }
        StartupRepository.setEnabled(it, false)
        it = StartupRepository.list().items.first { x -> x.id == folderId }
        println("dir after disable -> enabled=${it.enabled} fileKept=${folderFile.exists()} disabledSince=${it.disabledSince != null}")
        check(!it.enabled && folderFile.exists() && it.disabledSince != null) { "folder disable via StartupApproved failed" }
        StartupRepository.setEnabled(it, true)
        it = StartupRepository.list().items.first { x -> x.id == folderId }
        println("dir after enable  -> enabled=${it.enabled} exists=${folderFile.exists()}")
        check(it.enabled && folderFile.exists()) { "folder enable failed" }
        StartupRepository.remove(it)
        check(StartupRepository.list().items.none { x -> x.id == folderId }) { "folder remove failed" }
        check(!folderFile.exists()) { "folder file not removed" }
        check(approvalStateOf("startup-user", folderName) == null) { "folder approval record not cleaned" }
        println("dir after remove  -> fileGone=true approvalCleaned=true")

        // ---- 5. 计划任务
        val elevated = first.info?.elevated == true
        val taskCount = StartupRepository.list().items.count { x -> x.kind == Kind.Task }
        println("tasks listed: $taskCount (elevated=$elevated)")
        if (elevated) {
            val (rcTask, outTask) = runEncodedPs("Register-ScheduledTask -TaskName '$taskName' -Trigger (New-ScheduledTaskTrigger -AtLogOn) -Action (New-ScheduledTaskAction -Execute 'C:\\Windows\\System32\\notepad.exe') -Force | Out-Null")
            check(rcTask == 0) { "register test task failed: $outTask" }
            val taskId = "task|" + b64url("\\") + "|" + b64url(taskName)
            it = StartupRepository.list().items.first { x -> x.id == taskId }
            println("task listed -> enabled=${it.enabled} trigger=${it.task?.triggerSummary()}")
            check(it.enabled && it.kind == Kind.Task) { "test task not listed enabled" }
            StartupRepository.setEnabled(it, false)
            it = StartupRepository.list().items.first { x -> x.id == taskId }
            println("task after disable -> enabled=${it.enabled} stillListed=true state=${it.task?.state}")
            check(!it.enabled) { "task disable failed" }
            StartupRepository.setEnabled(it, true)
            it = StartupRepository.list().items.first { x -> x.id == taskId }
            println("task after enable  -> enabled=${it.enabled}")
            check(it.enabled) { "task enable failed" }
            val (rcDel, outDel) = run("schtasks.exe", "/delete", "/tn", taskName, "/f")
            check(rcDel == 0) { "delete test task failed: $outDel" }
            check(StartupRepository.list().items.none { x -> x.id == taskId }) { "task still listed after delete" }
            println("task after delete  -> gone=true")

            // ---- 5b. 开机触发（BootTrigger）计划任务：来源 task-boot，触发器文案以「开机时」开头
            val (rcBoot, outBoot) = runEncodedPs("Register-ScheduledTask -TaskName '$bootTaskName' -Trigger (New-ScheduledTaskTrigger -AtStartup) -Action (New-ScheduledTaskAction -Execute 'C:\\Windows\\System32\\notepad.exe') -Force | Out-Null")
            check(rcBoot == 0) { "register boot test task failed: $outBoot" }
            val bootId = "task|" + b64url("\\") + "|" + b64url(bootTaskName)
            it = StartupRepository.list().items.first { x -> x.id == bootId }
            println("boot task listed -> source=${it.source} enabled=${it.enabled} trigger=${it.task?.triggerSummary()}")
            check(it.enabled && it.kind == Kind.Task && it.source == "task-boot") { "boot test task not listed as task-boot" }
            val bootInfo = it.task
            check(bootInfo != null && bootInfo.bootTrigger && !bootInfo.logonTrigger && bootInfo.triggerSummary().startsWith("开机时")) { "boot trigger summary wrong" }
            StartupRepository.setEnabled(it, false)
            it = StartupRepository.list().items.first { x -> x.id == bootId }
            println("boot task after disable -> enabled=${it.enabled} stillListed=true state=${it.task?.state}")
            check(!it.enabled) { "boot task disable failed" }
            StartupRepository.setEnabled(it, true)
            it = StartupRepository.list().items.first { x -> x.id == bootId }
            println("boot task after enable  -> enabled=${it.enabled}")
            check(it.enabled) { "boot task enable failed" }
            val (rcBootDel, outBootDel) = run("schtasks.exe", "/delete", "/tn", bootTaskName, "/f")
            check(rcBootDel == 0) { "delete boot test task failed: $outBootDel" }
            check(StartupRepository.list().items.none { x -> x.id == bootId }) { "boot task still listed after delete" }
            println("boot task after delete  -> gone=true")
        } else {
            val e = runCatching { StartupRepository.runPs("setTaskEnabled", mapOf("path" to "\\", "name" to "LiquidGlassSelfTestMissing", "enabled" to "0")) }.exceptionOrNull()
            println("task toggle lifecycle skipped (requires elevated process); synthetic lookup -> code=${(e as? StartupException)?.code} msg=${e?.message}")
            check(e is StartupException && e.code == "NOT_FOUND") { "setTaskEnabled NOT_FOUND classification failed: $e" }
        }

        println("SELFTEST OK")
        0
    } catch (e: Throwable) {
        println("SELFTEST FAILED: $e")
        e.printStackTrace()
        1
    } finally {
        runCatching { cleanup() }
    }
}
