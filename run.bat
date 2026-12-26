@echo off
rem 切换到 UTF-8 代码页后在新的 cmd 进程里重新执行本脚本：
rem 在中文 Windows（默认 cp936）里直接双击时，若在同一个 cmd 里 chcp 65001，cmd 可能按旧代码页的
rem 偏移去读后面的中文字节，把注释片段误当成命令执行（出现 'xxx' is not recognized 噪声）。
setlocal EnableExtensions
if defined LG_RUN_UTF8 goto :utf8_ready
set "LG_RUN_UTF8=1"
chcp 65001 >nul 2>nul
"%ComSpec%" /d /c call "%~f0" %*
exit /b %ERRORLEVEL%

:utf8_ready
set "LG_RUN_UTF8="
chcp 65001 >nul 2>nul
title fuck start · run.bat

rem ============================================================
rem  启动项 · 开发运行入口
rem  需要 JDK 21（Kotlin/Compose 编译目标为 Java 21）。
rem  会自动探测：JAVA_HOME -> 缓存 JDK -> 常见安装位置 -> PATH 中的 java。
rem  在别的电脑上直接双击时若找不到 JDK，会停在窗口里说明原因而不是一闪而过。
rem ============================================================

set "APP_DIR=%~dp0"
set "JDK="

rem 1) 环境变量 JAVA_HOME（版本必须 >= 21）
if defined JAVA_HOME call :check_jdk "%JAVA_HOME%"

rem 2) Gradle 自动下载 / IntelliJ 缓存的 JDK
if not defined JDK for /d %%D in ("%USERPROFILE%\.gradle\jdks\*") do call :check_jdk "%%~fD"
if not defined JDK for /d %%D in ("%USERPROFILE%\.jdks\*") do call :check_jdk_tree "%%~fD"

rem 3) 常见 JDK 安装位置
if not defined JDK for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-21*") do call :check_jdk "%%~fD"
if not defined JDK for /d %%D in ("%ProgramFiles%\Java\jdk-21*") do call :check_jdk "%%~fD"
if not defined JDK for /d %%D in ("%ProgramFiles%\Microsoft\jdk-21*") do call :check_jdk "%%~fD"
if not defined JDK for /d %%D in ("%ProgramFiles%\Zulu\zulu-21*") do call :check_jdk "%%~fD"
if not defined JDK for /d %%D in ("%ProgramFiles%\BellSoft\LibericaJDK-21*") do call :check_jdk "%%~fD"
if not defined JDK for /d %%D in ("%ProgramFiles(x86)%\Eclipse Adoptium\jdk-21*") do call :check_jdk "%%~fD"
if not defined JDK for /d %%D in ("%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-21*") do call :check_jdk "%%~fD"
if not defined JDK call :check_jdk "%ProgramFiles%\Android\Android Studio\jbr"
if not defined JDK for /d %%D in ("%ProgramFiles%\JetBrains\*") do call :check_jdk "%%~fD\jbr"
if not defined JDK for /d %%D in ("%LOCALAPPDATA%\Programs\IntelliJ IDEA*\jbr") do call :check_jdk "%%~fD"

rem 4) PATH 里的 java（由 ...\bin\java.exe 反推 JDK 根目录）
if not defined JDK for /f "delims=" %%P in ('where java 2^>nul') do call :check_jdk "%%~dpP.."

if not defined JDK goto :no_jdk

set "JAVA_HOME=%JDK%"
echo [启动项] 使用 JDK: %JAVA_HOME%
for /f "tokens=1,* delims==" %%a in ('findstr /b "JAVA_VERSION=" "%JDK%\release" 2^>nul') do echo [启动项] Java 版本: %%~b

call "%APP_DIR%gradlew.bat" run %*
set "RC=%ERRORLEVEL%"
if "%RC%"=="0" exit /b 0

echo.
echo [启动项] 启动失败（退出码 %RC%）。常见原因：
echo   1. 首次运行需要联网下载 Gradle 9.9.3 与 Maven 依赖（services.gradle.org、repo.maven.apache.org），网络不通或被代理拦截会失败；
echo   2. JDK 不满足要求：当前使用 %JAVA_HOME%（需要 JDK 21），可设置环境变量 JAVA_HOME 指向 JDK 21 后重试；
echo   3. 项目目录包含特殊字符或权限不足时，尝试换到简单路径（例如 D:\test3）后重试。
echo 详情请查看上方 Gradle 的输出。
echo.
echo （按任意键关闭窗口，或 3 分钟后自动关闭）
"%SystemRoot%\System32\timeout.exe" /t 180 >nul 2>nul
exit /b %RC%

:no_jdk
echo.
echo [启动项] 没有找到可用的 JDK 21，无法通过 run.bat 启动。
echo   run.bat 是开发运行入口，构建与运行需要 JDK 21（Kotlin/Compose 编译目标为 Java 21）。
echo   请任选其一：
echo   1. 安装 JDK 21 后重新运行本脚本，例如在终端执行：
echo        winget install EclipseAdoptium.Temurin.21.JDK
echo   2. 把已打包好的应用直接拷到这台电脑运行（不需要 JDK）：
echo        在开发机上执行  gradlew.bat createDistributable
echo        然后把  build\compose\binaries\main\app\fuck start  整个文件夹拷过来，
echo        双击其中的 fuck start.exe 即可。
echo   3. 如果 JDK 21 已装在别处，设置环境变量 JAVA_HOME 指向它再运行。
echo   另外：首次通过 run.bat 运行还需要联网下载 Gradle 与依赖。
echo.
echo （按任意键关闭窗口，或 3 分钟后自动关闭）
"%SystemRoot%\System32\timeout.exe" /t 180 >nul 2>nul
exit /b 1

:check_jdk_tree
rem 检查目录本身及其一级子目录（例如 .jdks\temurin-21\jdk-21.x）
call :check_jdk "%~1"
if defined JDK goto :eof
for /d %%S in ("%~1\*") do call :check_jdk "%%~fS"
goto :eof

:check_jdk
rem 参数 %1 = 候选 JDK 根目录；仅在 bin\java.exe + bin\javac.exe + release 中 JAVA_VERSION >= 21 时采用
if defined JDK goto :eof
set "CAND=%~f1"
if not exist "%CAND%\bin\java.exe" goto :eof
if not exist "%CAND%\bin\javac.exe" goto :eof
if not exist "%CAND%\release" goto :eof
set "JVER="
for /f "tokens=1,* delims==" %%a in ('findstr /b "JAVA_VERSION=" "%CAND%\release" 2^>nul') do set "JVER=%%~b"
if not defined JVER goto :eof
set "JMAJ="
for /f "tokens=1 delims=.-+_ " %%m in ("%JVER%") do set "JMAJ=%%m"
if not defined JMAJ goto :eof
if "%JMAJ%"=="1" goto :eof
if %JMAJ% LSS 21 goto :eof
set "JDK=%CAND%"
goto :eof
