import org.gradle.api.tasks.PathSensitivity
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.5.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
    id("org.jetbrains.compose") version "1.13.0"
}

group = "app.liquidstartup"
val appVersion = "0.1.5"
version = appVersion

val appName = "fuck start"
val appDescription = "fuck start · 液态玻璃风格 Windows 自启动管理"
val appIcon = file("src/main/resources/icon.ico")

dependencies {
    implementation(compose.desktop.currentOs)
    // 官方液态玻璃库（Kyant0/AndroidLiquidGlass，release 2.0.2）
    implementation("io.github.kyant0:backdrop-desktop:2.0.2")
    implementation("io.github.kyant0:shapes-desktop:1.2.1")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

compose.desktop {
    application {
        mainClass = "app.liquidstartup.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = appName
            packageVersion = appVersion
            description = appDescription
            windows {
                iconFile.set(appIcon)
            }
        }

        // release 只做 shrink、不做 ProGuard 优化：优化（内联/合并）会把 WelcomeOverlay 这类含 Long 局部变量、
        // 内联 withFrameNanos 的 Compose 函数压出非法栈映射帧，release 版启动时抛 VerifyError（debug 版正常）。
        buildTypes.release.proguard {
            optimize.set(false)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// MSI 覆盖安装（同版本重装 / 新版本升级）
// JDK 21 自带的 jpackage 模板只把「严格小于当前版本」的已装产品当作可升级，同版本会被 Windows Installer
// 直接拒绝（「已安装该产品的另一个版本」）；而 ProductCode 又是确定性的，所以重打同版本永远装不上。
// Compose 的 packageReleaseMsi 不暴露 WiX 模板覆盖，因此任务结束后用同一组 jpackage 参数 + --resource-dir
// 重新打一次包，换成 packaging/msi/main.wxs（基于 JDK 21 原模板）：
//   * Product Id="*"：每次打包生成新的 ProductCode；UpgradeCode 仍由 jpackage 按包名确定（保持不变）；
//   * Upgrade 表把 <= 当前版本的已装产品都算作可升级（含同版本）→ RemoveExistingProducts 先卸旧再装新；
//   * 更高版本仍被检测并阻止（DowngradeErrorMessage）。
// 注意：这里镜像了 packageReleaseMsi 的 jpackage 参数；若以后在 nativeDistributions.windows 里加选项
// （menu/shortcut/upgradeUuid 等），记得同步加到下面的 args 里。
// ---------------------------------------------------------------------------------------------
tasks.matching { it.name == "packageReleaseMsi" }.configureEach {
    val wixOverrideDir = layout.projectDirectory.dir("packaging/msi")
    inputs.dir(wixOverrideDir)
        .withPropertyName("msiUpgradeWixOverride")
        .withPathSensitivity(PathSensitivity.RELATIVE)

    doLast {
        val jpackage = File(System.getProperty("java.home"), "bin/jpackage.exe")
        check(jpackage.isFile) { "找不到 jpackage.exe：$jpackage（需要带 jpackage 的 JDK 21）" }
        val wixDir = file("build/wix311")
        check(File(wixDir, "candle.exe").isFile) { "找不到 WiX 工具（$wixDir），请先运行一次 Compose 的 unzipWix 任务" }
        val destDir = file("build/compose/binaries/main-release/msi")
        val appImage = file("build/compose/binaries/main-release/app/$appName")
        val msiFile = File(destDir, "$appName-$appVersion.msi")
        check(appImage.isDirectory) { "找不到应用镜像：$appImage" }

        // 先删掉 Compose 用默认模板打出的 MSI：重新打包失败时宁可让任务失败，也不要留下不能覆盖安装的包
        msiFile.delete()
        val args = listOf(
            "--app-image", appImage.absolutePath,
            "--win-dir-chooser",
            "--type", "msi",
            "--dest", destDir.absolutePath,
            "--name", appName,
            "--icon", appIcon.absolutePath,
            "--description", appDescription,
            "--app-version", appVersion,
            "--resource-dir", wixOverrideDir.asFile.absolutePath
        )
        val execOutput = providers.exec {
            commandLine(listOf(jpackage.absolutePath) + args)
            // 与 Compose 的 jvmToolEnvironment 一致：把解压出来的 WiX 放进 PATH，jpackage 才能找到 candle/light
            environment("PATH", wixDir.absolutePath + ";" + (System.getenv("PATH") ?: ""))
            isIgnoreExitValue = true
        }
        val exitCode = execOutput.result.get().exitValue
        val out = execOutput.standardOutput.asText.get()
        val err = execOutput.standardError.asText.get()
        if (exitCode != 0) {
            throw GradleException("jpackage 重新打包 MSI 失败（退出码 $exitCode）\n$out\n$err")
        }
        check(msiFile.isFile) { "jpackage 结束但没有生成 $msiFile\n$out\n$err" }
        logger.lifecycle("MSI（支持覆盖安装：同版本重装 / 新版本升级）已写出：${msiFile.absolutePath}")
    }
}
