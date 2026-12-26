package app.liquidstartup.startup

import java.io.File
import java.lang.management.ManagementFactory
import java.util.Base64

/** 启动参数：由提权后的新实例解析 */
data class LaunchArgs(
    val elevatedRequested: Boolean = false,
    val op: String? = null,
    val itemId: String? = null,
    val enabled: Boolean? = null,
    val originUser: String? = null,
    val originPid: Long? = null
)

/** 提权重启后要执行的操作（用户单次点击只产生一个挂起操作） */
sealed interface PendingOp {
    val itemId: String
    val label: String
    fun cliArgs(): List<String>

    data class Toggle(override val itemId: String, val enabled: Boolean, override val label: String) : PendingOp {
        override fun cliArgs(): List<String> =
            listOf("--op=toggle", "--id=" + b64url(itemId), "--enabled=" + if (enabled) "1" else "0")
    }

    data class Remove(override val itemId: String, override val label: String) : PendingOp {
        override fun cliArgs(): List<String> = listOf("--op=remove", "--id=" + b64url(itemId))
    }
}

internal fun b64url(s: String): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

private fun unb64url(s: String): String? =
    runCatching { String(Base64.getUrlDecoder().decode(s), Charsets.UTF_8) }.getOrNull()

fun parseLaunchArgs(args: Array<String>): LaunchArgs {
    fun v(prefix: String) = args.firstOrNull { it.startsWith(prefix) }?.substringAfter('=')
    return LaunchArgs(
        elevatedRequested = args.contains("--elevated"),
        op = v("--op="),
        itemId = v("--id=")?.let(::unb64url),
        enabled = v("--enabled=")?.let { it == "1" || it.equals("true", ignoreCase = true) },
        originUser = v("--origin-user=")?.let(::unb64url),
        originPid = v("--origin-pid=")?.toLongOrNull()
    )
}

/**
 * 构建传给 startup.ps1 'elevate' 的 payload：
 * 打包（jpackage）→ 重启启动器 exe；开发（gradlew run / IDE）→ javaw + 现有 JVM 参数 + classpath + MainKt。
 * 参数全部走 JSON 数组 base64，由脚本按 CommandLineToArgvW 规则加引号。
 */
fun buildElevatePayload(op: PendingOp?, originUser: String, originPid: Long, cwd: String): Map<String, String> {
    val extra = listOf("--elevated") + (op?.cliArgs() ?: emptyList()) + listOf(
        "--origin-user=" + b64url(originUser),
        "--origin-pid=$originPid"
    )
    val launcher = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }
    val exe: String
    val args: List<String>
    if (launcher != null) {
        exe = launcher
        args = extra
    } else {
        val javaw = File(System.getProperty("java.home"), "bin/javaw.exe")
        exe = if (javaw.exists()) javaw.absolutePath else ProcessHandle.current().info().command().orElse("java.exe")
        args = ManagementFactory.getRuntimeMXBean().inputArguments +
            listOf("-cp", System.getProperty("java.class.path"), "app.liquidstartup.MainKt") + extra
    }
    val argsJson = args.joinToString(",", "[", "]") { quoteJson(it) }
    return linkedMapOf(
        "exe" to exe,
        "argsB64" to Base64.getEncoder().encodeToString(argsJson.toByteArray(Charsets.UTF_8)),
        "cwd" to cwd,
        "windowStyle" to "Normal"
    )
}

private fun quoteJson(s: String): String = buildString {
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
