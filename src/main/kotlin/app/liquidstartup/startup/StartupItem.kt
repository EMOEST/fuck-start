package app.liquidstartup.startup

data class TaskInfo(
    val taskPath: String,
    val taskName: String,
    val author: String,
    val description: String,
    val logonUsers: List<String>,
    val logonDelaysIso: List<String>,
    val otherTriggers: List<String>,
    val hidden: Boolean,
    val runLevel: String,
    val logonType: String,
    val state: Int,
    val comClassId: String,
    val comData: String,
    val securityUser: String,
    /** 是否有已启用的登录触发器（旧版 T 行没有该列时按 true 处理） */
    val logonTrigger: Boolean = true,
    /** 是否有已启用的开机触发器（MSFT_TaskBootTrigger） */
    val bootTrigger: Boolean = false,
    val bootDelaysIso: List<String> = emptyList()
) {
    val isWindowsTask: Boolean get() = taskPath.startsWith("\\Microsoft\\Windows\\", ignoreCase = true)
    val isMicrosoftTask: Boolean get() = taskPath.startsWith("\\Microsoft\\", ignoreCase = true)

    /** 例如「登录时 · 任意用户 · 延迟 1 分钟」；同时有开机触发器时为「开机时 · 延迟 30 秒；登录时 · 任意用户」 */
    fun triggerSummary(): String {
        val parts = ArrayList<String>()
        if (bootTrigger) {
            val delays = bootDelaysIso.map { formatLogonDelay(it) }.filter { it.isNotBlank() && it != "立即" }.distinct()
            parts += buildString {
                append("开机时")
                if (delays.isNotEmpty()) append(" · 延迟 ").append(delays.joinToString("、"))
            }
        }
        if (logonTrigger) {
            val who = if (logonUsers.isEmpty()) "任意用户" else logonUsers.joinToString("、")
            val delays = logonDelaysIso.map { formatLogonDelay(it) }.filter { it.isNotBlank() && it != "立即" }.distinct()
            parts += buildString {
                append("登录时 · ").append(who)
                if (delays.isNotEmpty()) append(" · 延迟 ").append(delays.joinToString("、"))
            }
        }
        return parts.joinToString("；")
    }

    /** 详情页「类型」与说明里用的短标签：登录触发 / 开机触发 / 登录 + 开机触发 */
    val triggerShortLabel: String
        get() = when {
            logonTrigger && bootTrigger -> "登录 + 开机触发"
            bootTrigger -> "开机触发"
            else -> "登录触发"
        }
}

data class StartupItem(
    val id: String,
    val kind: Kind,
    val source: String,
    val name: String,
    val command: String,
    val rawCommand: String,
    val regKind: String?,
    val location: String,
    val exePath: String,
    val token: String?,
    val enabled: Boolean,
    /** StartupApproved 值的名字（注册表值名 / 启动文件夹文件名，含扩展名） */
    val recordName: String? = null,
    /** 已知修改/移除需要管理员权限（HKLM、公共启动文件夹的常规项） */
    val adminRequired: Boolean = false,
    /** StartupApproved 禁用时间（epoch ms） */
    val disabledSince: Long? = null,
    val locked: Boolean = false,
    /** 旧版“移入禁用区”的遗留项 */
    val legacy: Boolean = false,
    val task: TaskInfo? = null
)

enum class Kind { Registry, RunOnce, Folder, Task }

val SOURCE_LABELS: Map<String, String> = linkedMapOf(
    "hkcu-run" to "注册表 Run · 当前用户",
    "hklm-run" to "注册表 Run · 本机",
    "hklm-run32" to "注册表 Run · 本机 32 位",
    "hkcu-runonce" to "注册表 RunOnce · 当前用户",
    "hklm-runonce" to "注册表 RunOnce · 本机",
    "hklm-runonce32" to "注册表 RunOnce · 本机 32 位",
    "startup-user" to "启动文件夹 · 当前用户",
    "startup-common" to "启动文件夹 · 所有用户",
    "task-logon" to "计划任务 · 登录触发",
    "task-boot" to "计划任务 · 开机触发"
)

val SOURCE_SHORT: Map<String, String> = mapOf(
    "hkcu-run" to "HKCU Run",
    "hklm-run" to "HKLM Run",
    "hklm-run32" to "HKLM Run32",
    "hkcu-runonce" to "HKCU RunOnce",
    "hklm-runonce" to "HKLM RunOnce",
    "hklm-runonce32" to "HKLM RunOnce32",
    "startup-user" to "用户启动文件夹",
    "startup-common" to "公共启动文件夹",
    "task-logon" to "登录任务",
    "task-boot" to "开机任务"
)

val MACHINE_SOURCES: Set<String> = setOf("hklm-run", "hklm-run32", "hklm-runonce", "hklm-runonce32", "startup-common")
val USER_SCOPE_SOURCES: Set<String> = setOf("hkcu-run", "hkcu-runonce", "startup-user")
val APPROVAL_SOURCES: Set<String> = setOf("hkcu-run", "hklm-run", "hklm-run32", "startup-user", "startup-common")
val RUNONCE_SOURCES: Set<String> = setOf("hkcu-runonce", "hklm-runonce", "hklm-runonce32")
val RUN_SOURCES: Set<String> = setOf("hkcu-run", "hklm-run", "hklm-run32")

// 扩展属性：保持 UI 侧代码简洁
val StartupItem.sourceLabel: String get() = SOURCE_LABELS[source] ?: source
val StartupItem.sourceShort: String get() = SOURCE_SHORT[source] ?: source
val StartupItem.scopeMachine: Boolean get() = source in MACHINE_SOURCES
val StartupItem.removeNeedsAdmin: Boolean get() = !legacy && scopeMachine

/** 详情页顶部元信息里的范围描述 */
val StartupItem.scopeText: String
    get() {
        val t = task
        if (t != null) return when {
            t.isWindowsTask -> "Windows 组件"
            t.isMicrosoftTask -> "微软任务"
            else -> "第三方任务"
        }
        return if (scopeMachine) "所有用户" else "当前用户"
    }

fun triggerKindLabel(token: String): String = when (token) {
    "Boot" -> "开机时"
    "Logon" -> "登录时"
    "Daily" -> "每日"
    "Weekly" -> "每周"
    "Monthly" -> "每月"
    "Time" -> "定时"
    "Event" -> "事件触发"
    "Idle" -> "空闲时"
    "SessionStateChange" -> "会话切换/解锁"
    "Registration" -> "任务注册时"
    else -> token.ifBlank { "其他" }
}

fun taskStateLabel(state: Int): String = when (state) {
    1 -> "已禁用"
    2 -> "排队中"
    3 -> "就绪"
    4 -> "正在运行"
    else -> "未知"
}

/** ISO 8601 时长（PT1M、PT1H30M…）→ 中文描述 */
fun formatLogonDelay(iso: String): String {
    val s = iso.trim()
    if (s.isEmpty() || s.equals("PT0S", ignoreCase = true)) return "立即"
    val m = Regex("^P(?:(\\d+)Y)?(?:(\\d+)M)?(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?)?$").find(s) ?: return s
    fun n(i: Int) = m.groupValues.getOrNull(i)?.toIntOrNull() ?: 0
    val parts = ArrayList<String>()
    if (n(1) > 0) parts += "${n(1)} 年"
    if (n(2) > 0) parts += "${n(2)} 个月"
    if (n(3) > 0) parts += "${n(3)} 周"
    if (n(4) > 0) parts += "${n(4)} 天"
    if (n(5) > 0) parts += "${n(5)} 小时"
    if (n(6) > 0) parts += "${n(6)} 分钟"
    val sec = m.groupValues.getOrNull(7)?.toDoubleOrNull() ?: 0.0
    if (sec > 0) parts += if (sec == sec.toLong().toDouble()) "${sec.toLong()} 秒" else "${sec} 秒"
    return if (parts.isEmpty()) "立即" else parts.joinToString(" ")
}
