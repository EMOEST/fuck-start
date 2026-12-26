# HANDOVER · fuck start（自启动管理器）

> 新会话请先读本文件，再读 [README.md](README.md)。  
> 项目位置：`C:\Users\bugou\Desktop\test4`（2026-12-26 从 `test3` 迁来的干净源码副本；`test3` 保留原样作为备份，含旧构建产物）。
> 本文档记录**当前状态、用户偏好/硬约束、架构与关键坑、验证情况、已知限制与待办**，是接手时最权威的说明。

## 0. 一分钟速览

- **是什么**：Windows 10/11 自启动管理器（任务管理器同款 StartupApproved + RunOnce + 登录触发计划任务 + 按需 UAC 提权 + 旧版禁用区兼容），仿 macOS 备忘录三栏深色液态玻璃 UI。
- **技术栈**：Kotlin 2.5.0 + Compose Multiplatform Desktop 1.13.0，JDK 21；玻璃全部来自官方 **Kyant0/AndroidLiquidGlass**（`io.github.kyant0:backdrop-desktop:2.0.2`、`shapes-desktop:1.2.1`），无手写着色器。
- **产品身份**：显示名/窗口标题/任务栏/Alt-Tab/关于/exe/MSI/安装目录/快捷方式统一叫 **fuck start**；作者 **东东**；版本 **0.1.0**（`AppInfo.VERSION` 与 `build.gradle.kts` 的 `version`/`packageVersion` 两处保持同步）；图标为自绘的玻璃开关（`src/main/resources/icon.png` + `icon.ico`）。
- **本机当前状态**（2026-12-26 接手轮结束）：普通权限 `--selftest` 通过，60 个启动项（34 启用 / 26 禁用：17 个 Run/启动文件夹项里 16 个禁用 + 43 个登录任务）。提权后 `Get-ScheduledTask` 能看到更多受 ACL 保护的计划任务（本机 57 个登录任务；另有 12 个带已启用开机触发器的任务，其中部分可能同时是登录任务）。无测试残留、无自定义壁纸设置、无本应用进程运行。
- **test4 状态**：当前版本 **0.1.5**（`AppInfo.VERSION` 与 build.gradle.kts 的 `appVersion` 同步）；**MSI 最新为 `build\compose\binaries\main-release\msi\fuck start-0.1.5.msi`（45.1 MB，2026-12-26 16:32；本目录正常构建，release app 也已是 0.1.5）**。v0.1.5：① `AppSettings.hideSystemTasks` 默认 **true**（`settings.json` 版本升到 2：v1 旧文件一律迁移为隐藏，v2 才记住用户关闭选择；用户现有 v1 文件 `hideSystemTasks:true` 迁移后仍为 true）；② 新应用图标：基于 `E:\midio2\Folia\Folia.exe` 的黑色超椭圆底原像素 + 白色分段积木 T（顶横 128×40 / 竖干 43×78 / 底块 43×40，厚 40–43px / 缝 6–7px / 圆角 4.5px）；已写 `src/main/resources/icon.png`（512，原底 2× bicubic + T 2× 矢量重绘）与 `icon.ico`（7 帧 PNG 16–256，小尺寸由 256 HQ bicubic 缩小）；旧图标备份在 `%TEMP%\lg_folia_icon\old_icon.*`；从打包 exe 提取 256/48/32/16 图标核对为 T；预览对比 `preview/icon-preview.png`、`preview/icon-new-256.png`。v0.1.5 只做编译/打包/图标核对，未跑界面交互验证。v0.1.4 MSI 已从 msi 目录移除，只剩 0.1.5。

## 1. 用户偏好与硬约束（务必遵守）

1. **液态玻璃只用官方库**：所有玻璃/模糊/折射必须走官方 `Modifier.drawBackdrop` / `drawPlainBackdrop` / `effects { vibrancy / blur / lens / colorControls / runtimeShaderEffect }` 与官方形状（`Capsule` / `RoundedRectangle`），**不要手写着色器**。官方组件在 `src/main/kotlin/app/liquidstartup/liquid/`（`LiquidToggle`、`LiquidButton`、`InteractiveHighlight`、`DampedDragAnimation`、`DragGestureInspector`、`AwaitFrame`）。
2. **顶栏渐进模糊的卷积核大小随 y 轴改变**：`ui/Common.kt` 的 `ProgressiveBlurBar` 是三段高斯 `16dp → 8dp → 3dp → 清晰`，核半径沿 y 递减并经 `runtimeShaderEffect` 的 AlphaMask 交叉渐隐。改顶栏/滚动/模糊时保持这个结构。
3. **界面中文**；面向**所有 64 位 Win10/11 电脑**（不假设本机路径、不依赖中文系统；注册表显式 64/32 位视图、启动文件夹用已知文件夹 API）。
4. **交互质量要求高**：按钮要求官方液态玻璃交互（弹性/折射/高光/hover）；必须用**真实鼠标点击/拖动**验证过才算完成（用户之前就抓到"拖动闪退"和"取消提权后开关不回弹"两个真问题）。
5. **不照抄 GitHub 项目**：用户原话"可以参考高 star 项目但不能一股脑纯抄，要有自己的思路"。
6. 用户是**东东**（作者），沟通用中文；喜欢先讲清楚根因再改。改名 `fuck start` 是用户明确指定的显示名，不要擅自改回。
7. 审查工作流可**精炼**：用户嫌全量"2 审查 + 1 验证"太慢（10 分钟级）；以后大改一轮用 **1 个审查 agent 只审改动文件、只报 high/medium、最多 5 条**即可，小改只做编译 + `--selftest` + 自查/真实交互测试。

## 2. 快速命令

```powershell
# 开发运行（自动查找 JDK 21：JAVA_HOME → ~/.gradle/jdks → ~/.jdks → 常见目录 → PATH；失败会停住显示原因）
.\run.bat
# 自测（~45s；真实注册表/启动文件夹测试项，开始与结束自愈清理）
.\run.bat --args="--selftest"
# 编译 / 打绿色版（~10s 增量）/ 打 MSI（首次 1m47s，之后改源码约 18s）
.\gradlew.bat compileKotlin
.\gradlew.bat createDistributable     # → build\compose\binaries\main\app\fuck start\fuck start.exe（~113 MB）
.\gradlew.bat packageReleaseMsi       # → build\compose\binaries\main-release\msi\fuck start-<版本>.msi（当前 0.1.1，~44 MB；末尾用 packaging/msi/main.wxs 重打以支持覆盖安装；test4 实测首次 2m12s、之后 ~30s–1m16s；要先关掉正在运行的 release exe，否则 release app 目录被锁）
```

- **提权 selftest**：本机管理员是静默提权（`ConsentPromptBehaviorAdmin=0`、`PromptOnSecureDesktop=0`）。从提权 cmd 跑 `gradlew.bat run --args="--selftest" --no-daemon` —— **必须 `--no-daemon`**，否则会复用普通权限的 Gradle daemon，应用进程仍是 `elevated=false`、跳过任务生命周期。本轮这样跑到计划任务「禁用成功 → 重新启用报回读不一致」（已修，见 §5），之后按用户要求停止验证、未复跑。
- 本机没有全局 JDK / PATH 里没有 java；`gradle.properties` 不写死路径。在 PowerShell 里直接调 `gradlew.bat` 前需 `$env:JAVA_HOME="$env:USERPROFILE\.gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2"`（`run.bat` 会自己设）。
- **打包缓存**：WiX 3.11 已缓存于 `%USERPROFILE%\.gradle\compose-jb\wix311.zip`（首次从 GitHub 下载可能 20+ 分钟，有缓存后 `downloadWix SKIPPED`）；该缓存全局有效，test4 不用重新下载。`gradlew clean` 只删 `build/wix311`，不删 zip。
- **打包被锁**：如果旧的 `fuck start.exe` 还在运行，会锁住 `build\compose\binaries\...\app` 导致 `createReleaseDistributableImpl` 报 `Unable to delete directory`。先正常关闭旧窗口（可 `PostMessage(hwnd, WM_CLOSE)`），不要强杀用户没让杀的进程。
- 环境：Windows 11 Pro 26340 zh-CN，2560×1440 @125%（density 1.25）；app 用 Windows PowerShell 5.1（`powershell.exe`）。
- 开发开关：`LG_SHOT=<png 路径>` 启动后自动截图并退出；`LG_DEMO=modal|about|collapsed|disabled|task|settings|settings-collapsed|machine`；`--selftest`；命令行（提权重启用）`--elevated [--op=toggle|remove] --id=<b64url> --enabled=0|1 --origin-user=<b64url> --origin-pid=<pid>`。

## 3. 功能现状（都已实现）

- **来源（10 个）**：`hkcu-run`、`hklm-run`、`hklm-run32`、`hkcu-runonce`、`hklm-runonce`、`hklm-runonce32`、`startup-user`、`startup-common`、`task-logon`（带已启用 `MSFT_TaskLogonTrigger` 的计划任务；同时带开机触发器的也归这里）、`task-boot`（只有已启用 `MSFT_TaskBootTrigger` 的计划任务）。侧栏按 注册表 / 启动文件夹 / 计划任务（登录时触发 / 开机时触发）分组。
- **启用/禁用**：
  - Run / Run32 / 启动文件夹 → 写来源**同 hive** 的 `Explorer\StartupApproved` 12 字节标记（首字节奇偶：奇=禁用；写 `type|1`+UTC FILETIME / `type&~1`+清零；保留 `0x04/0x08` 位；回读校验）。原值/文件留在原位，与任务管理器状态一致；显示禁用时间、锁定位提示。
  - RunOnce → 无系统标记：禁用移入禁用区（用户 `HKCU\Software\LiquidGlassStartup\Disabled`，系统级 `HKLM\Software\LiquidGlassStartup\Disabled`），token=`base64url(JSON{sourceId,name,kind})`；启用按精确 token 还原（保留 `!`/`*` 前缀与 String/ExpandString/MultiString/Binary/DWord/QWord 类型）；再次禁用会折叠同 source+name 旧 token。
  - 计划任务 → 原位 `Disable/Enable-ScheduledTask`；`Settings.Enabled` 为准；任务级禁用会一并停用其它触发器（详情页写明）；不提供删除。登录/开机触发器都列出：详情「触发器」显示「开机时 [· 延迟 …]；登录时 · 用户 [· 延迟 …]」，类型标注「登录触发 / 开机触发 / 登录 + 开机触发」，开关文案也有「开机时自动运行」。启用/禁用后重新 `Get-ScheduledTask` 回读（不要信 cmdlet 返回值）。
  - 移除 → 删值/回收站 + 清理 StartupApproved + 清理同名旧版禁用区遗留；旧版遗留项（HKCU token / `%APPDATA%\LiquidGlassStartup\Disabled\<folderId>__<file>`）也列出，可启用还原或移除。
  - 添加 → 写 HKCU Run（`REG_SZ`），清理同名旧审批标记为启用；「选择程序…」原生文件框支持 `.exe/.com/.lnk/.bat/.cmd/.vbs/.ps1` 解析（`.url` 拒绝）。
- **按需 UAC 提权**：系统级项（HKLM、公共启动文件夹、部分计划任务）在普通权限下先弹「需要管理员权限」确认框 → `ProcessStartInfo{Verb='runas'}` 提权重启（打包用 `jpackage.app-path`；开发用 `javaw` + 当前 JVM 参数/classpath + `MainKt`）→ 新实例自动执行挂起操作；取消 UAC 提示并回弹开关；跨账户提权只允许系统级操作（个人项/遗留项拒绝并提示）；设置面板里可单独「申请管理员权限」（`op = null`）。
- **左下角设置**：`LiquidPressable` 玻璃胶囊按钮 + `popoverGlass` 液态玻璃弹层（淡入/弹性上滑；点遮罩、再点按钮、Esc 关闭；内部控件采样组合 backdrop 避免透出列表图标）：
  - 软件内壁纸：预览 + 状态、`选择本地图片…`（png/jpg/jpeg/bmp/webp/gif，≤48MB 且 ≤4000 万像素）、`恢复默认`；图片复制到 `%LOCALAPPDATA%\LiquidGlassStartup\wallpaper\custom.<ext>`；设置原子写入 `%LOCALAPPDATA%\LiquidGlassStartup\settings.json`；自定义壁纸时底层更亮 + 三栏 tint 降低（0.70/0.68/0.80）；损坏/缺失自动回退桌面壁纸。
  - 隐藏系统任务：官方 `LiquidToggle`（`controlBackdrop`、`revision = settingsEpoch`）切换 `settings.hideSystemTasks`（默认 `false`，写入 `settings.json`）；开启后 `AppState.visibleItems` 排除 `task.isMicrosoftTask` 的条目，`counts`、`filteredItems`、空态提示（`hiddenSystemTaskCount`）随之变化；先写盘成功再生效，失败 `settingsEpoch++` 回弹。
  - 管理员权限：已提权显示状态；否则「申请管理员权限」。普通权限说明里写明「少数受系统保护的计划任务也只在管理员身份下可见」。
  - 页脚：`fuck start` ／ `东东 · v0.1.0`。
- **关于对话框**：左图标（64dp）/ 右上 `fuck start` / 右下小字 `东东 · v0.1.0`；下方扫描位置（含「任务计划程序 · 登录时 / 开机时触发的任务」）、机制说明、旧版禁用区说明。
- **应用身份/图标/名称**：见第 0 节；`AppInfo.NAME/AUTHOR/VERSION`；`Window(icon=rememberAppIconPainter())`；`build.gradle.kts` `nativeDistributions { packageName = "fuck start"; description = "fuck start · 液态玻璃风格 Windows 自启动管理"; windows { iconFile.set(file("src/main/resources/icon.ico")) } }`。
- **交互修复（上一轮）**：标题栏拖动（MouseInfo 逻辑坐标、按下即锚定）、开关回弹（`LiquidToggle(revision)` + `LaunchedEffect(selected, revision)` + `key(item.id)`）、弹层组合 backdrop、禁用按钮不播放按压、遮罩退出防双击穿透、确认移除后正确弹提权框、壁纸并发/超大图/原子写/失败回滚/清理、忙碌时点开关回弹、系统壁纸懒加载。
- **2026-12-26 接手轮改动（⚠️ 除悬浮侧栏外仅编译 + 精简审查，未跑验证）**：开机触发计划任务（`task-boot`、T 行 22 列、SelfTest 开机任务用例）、隐藏系统任务开关（设置/持久化/空态）、`setTaskEnabled` 回读修复（重新查询）、侧栏「开机时触发」、关于页扫描文案、设置面板 ACL 说明、`run.bat` cp936 重执行引导与旧 `LiquidStartup` 路径文案修正。
- **2026-12-26 悬浮侧栏 UI（照 macOS 26 备忘录，v0.1.0）**：左侧栏改成悬浮在平面层（列表 + 详情）之上的液态玻璃圆角卡片 —— `Common.kt` 新增 `SidebarFloatInset/Gap/Width/Radius`、`Palette.sidebarFloatTint`、`Modifier.floatingGlass(backdrop, tint)`；`Sidebar.kt` 改为 `FloatingSidebar`（`AnimatedVisibility` 弹性滑入/滑出、卡片 222dp × 全高 −20dp、20dp 圆角、10dp 左/上/下缝、8dp 右缝；卡片顶部一行：交通灯 + 侧栏收起 + 新建，滚动区 `weight(1f)`、底部 padding 76dp）；`TitleBar.kt` 的 `TrafficLights`/`GlyphButton` 改 `internal` 供卡片复用，侧栏展开时顶栏左区只留 `Spacer(SidebarWidth)`（收起时左区 146dp 仍显示交通灯/新建/侧栏按钮）；`App.kt` 平面层 Row 用 `Spacer(SidebarWidth)` 留位、`FloatingSidebar` 叠在 `TitleBar` 之后（卡片顶部空白处无指针处理，事件落到下面 TitleBar 拖动层）；`SettingsPanel.kt` 设置按钮/弹层改为 22dp / 82dp 缩进，收在卡片左下角内侧。
- **v0.1.1（2026-12-26）**：
  - 无缝平面 + 柔化边线：`App.kt` 侧栏展开时左侧 `SidebarWidth` 不是空位而是铺与列表**完全相同**的 `materialGlass(listTint, glassTint(0.68))` → 侧栏与列表无分界线，1px 暗缝只在列表｜详情之间；`floatingGlass` 改成很淡的柔光边（`Highlight(1dp, blurRadius 2dp, white 0.08)`、`blur 16`、`lens(14,24)`、`Shadow(30, y+8, 0.36)`）。
  - 壁纸透明度（**v0.1.2 改为真通透**）：`AppSettings.wallpaperOpacity`（Float，<0 = 未自定义；`effectiveWallpaperOpacity`：本地 0.86 / 系统 0.22）；通透度 `t = ((s−0.22)/0.78).coerceIn(0,1)`。`Material.kt`：image alpha = s；模糊 本地 `lerp(18,0,t)dp` / 系统 `lerp(64,8,t)dp`；压暗 s≤0.22 时 0.95/0.97→0.80/0.90，之后 `lerp(0.80,0,t)` / `lerp(0.90,0.10,t)`。`AppState.glassTint(base, translucentAlpha)`：alpha = base + (translucent − base)·t；调用方低值：列表/左侧延伸条 `0.30f`、详情 `0.42f`、悬浮侧栏 `0.26f`（t=0 时全部回到原深色基线，默认系统壁纸外观与 v0.1.1 一致）。设置面板「壁纸透明度」用 `liquid/GlassSlider.kt`（沿用 LiquidToggle 的 DampedDragAnimation + 官方 drawBackdrop 拇指折射；拖动 preview、松手 commit、失败回滚 `settingsEpoch++`）。
  - 自定义用户名 + 欢迎层：`AppSettings.ownerName`（≤16 字，空=未设置）；设置面板「个性化」`GlassTextField`（官方 drawBackdrop + FocusRequester 整面点击聚焦）+ `保存`（LiquidPressable）；侧栏「本机」显示「某某的电脑」；每次启动（含提权重启）若已设置则显示 `ui/WelcomeOverlay.kt`：官方 `drawPlainBackdrop blur(26dp)` 面纱 + 深色压暗（`graphicsLayer alpha = veilAlpha`），用 `TextMeasurer` 把「欢迎，名字」画进 `ImageBitmap`、按笔画像素（步长 2px）采样成粒子（`withFrameNanos` 时间轴：汇聚 1.15s → 停留到 2.55s → 散开淡出到 3.7s；点击跳过 = 跳到 HOLD_END 开始退场；`LG_DEMO=welcome` 用 `welcomeHold` 停在成型画面）。
  - 版本：`0.1.0 → 0.1.1`（`AppInfo.VERSION`、`build.gradle.kts` 的 `appVersion`，同时用于 `version` / `packageVersion` / MSI 参数）；之后按迭代递增到 0.1.4。
  - **v0.1.4**：欢迎语改为按时段变化（`WelcomeOverlay.kt` 的 `welcomeGreeting(hour)`：05–08 早上好 · 09–11 上午好 · 12–13 中午好 · 14–17 下午好 · 18–22 晚上好 · 23–04 夜深了；`welcomeTextFor(name)` = `"${greeting}，$name"`；设置里提示显示当前时段示例）。圆角全部换苹果风格连续曲率：官方 `com.kyant.shapes.RoundedCornerStyle.Continuous`，统一走 `ui/Common.kt` 的 `continuousRounded(radius)`（窗口 16 / 悬浮侧栏 20 / 对话框 16 / 设置弹层 20 / 列表行 10 / 侧栏行 8 / 壁纸预览与设置按钮 12 / GlassTextField 12 / Dialogs.GlassInput 9；`Capsule` 与 `CircleShape` 保持不变）。backdrop 的 `internal.OutlineKt.clipOutline` 支持 `Outline.Generic`（clipPath），所以 Continuous 形状能直接用于 `drawBackdrop` ✓。
  - **release ProGuard**：`buildTypes.release.proguard { optimize.set(false) }` —— 否则 ProGuard 内联会把 `WelcomeOverlayKt.WelcomeOverlay`（含 Long 局部变量 + `withFrameNanos`）压出非法栈映射帧，release 启动抛 `VerifyError`（debug 正常）。
- 其余旧能力：自动刷新（窗口聚焦 1.5s 节流）、搜索/筛选/来源分组、排序（名称/来源）、96×96 图标批量提取、`SHOpenFolderAndSelectItems` 定位、添加文件框、Toast、Esc 关闭顺序（对话框 → 设置弹层 → 清搜索）。

## 4. 代码地图（关键文件）

```
build.gradle.kts          packageName="fuck start"、version/packageVersion=0.1.0、iconFile、description
gradle.properties         不写死 JDK 路径（run.bat 找 JDK 21）
run.bat                   开发入口：自动探测并校验 JDK 21；找不到/失败停住并给中文提示（timeout.exe，非交互自动退出）
src/main/resources/
  startup.ps1             注册表/计划任务/图标/文件框/提权/定位；TSV 行协议；**无 param 块**；UTF-8 with BOM 必须保留
  icon.png / icon.ico     自绘玻璃开关图标（ico 7 帧 16–256）
src/main/kotlin/app/liquidstartup/
  Main.kt                 入口：窗口标题/图标、Esc 顺序、LG_SHOT/LG_DEMO、--selftest、launchArgs
  App.kt                  两层 backdrop（backdrop 底层材质 / contentBackdrop 三栏内容）→ 三栏 → TitleBar → SettingsLayer → DialogOverlay → ToastHost；demo 分支
  AppInfo.kt              NAME="fuck start" / AUTHOR="东东" / VERSION="0.1.0"
  AppState.kt             全部状态：items/filter/search/selected/dialog/toasts/icons/info/settings/wallpaper/toggleEpoch/settingsEpoch/stateGen/visibleItems/hiddenSystemTaskCount/welcomeName/welcomeSkip/welcomeHold；init/reload/handleLaunch/toggle/remove/submitAdd/pickProgram/pickWallpaper/restoreSystemWallpaper/setHideSystemTasks/saveOwnerName/previewWelcome/skipWelcome/dismissWelcome/wallpaperOpacity/begin-preview-commitWallpaperOpacity/glassTint/requestElevate/confirmElevate/requestElevateOnly/onWindowActivated/preloadIcons
  SelfTest.kt             --selftest（注册表 Run / RunOnce / 旧版 token+文件夹 / 启动文件夹 / 计划任务：登录任务 + 开机任务；开始结束自愈清理）
  settings/AppSettings.kt AppSettings(wallpaper, hideSystemTasks, ownerName, wallpaperOpacity=-1 未自定义) + SettingsStore（load/save(Boolean,@Synchronized,唯一 tmp+原子替换)/customFile/saveCustomWallpaper(先写新再删旧,原子)/clearCustomWallpapers）
  startup/StartupItem.kt  模型（Kind=Registry/RunOnce/Folder/Task；TaskInfo：logonTrigger/bootTrigger/bootDelaysIso/triggerShortLabel/triggerSummary；SOURCE_LABELS/SHORT 含 task-boot；MACHINE_SOURCES/USER_SCOPE_SOURCES/APPROVAL_SOURCES/RUNONCE_SOURCES/RUN_SOURCES；trigger/state/delay 文案）
  startup/StartupRepository.kt  PS 桥 runPs（stdin 引导）、list 解析（I/S/A/D/T/E；T 行 22 列，p[19..21] 可选）、setEnabled/remove/add/openLocation/openStartupFolder/pickFile/pickImage/pickExecutable/resolveShortcut/commandForPickedFile/elevate/loadIcons/wallpaperPath
  startup/Elevation.kt    LaunchArgs、parseLaunchArgs、PendingOp(Toggle/Remove)、buildElevatePayload(op: PendingOp?, ...)
  scene/Material.kt       底层材质（深炭底 + 壁纸：系统 64dp 虚化 / 自选 18dp；可见强度 state.wallpaperOpacity 驱动 alpha 与压暗渐变 + 柔光）
  liquid/                 官方组件（Apache-2.0）：LiquidToggle（+revision）、LiquidPressable（新，LiquidButton 派生 + hover + enabled 门控）、InteractiveHighlight（+canPress）、DampedDragAnimation、DragGestureInspector、AwaitFrame、LiquidButton、GlassSlider（新：连续滑块，同 LiquidToggle 做法 + 点击轨道跳转）
  ui/Common.kt            Palette、T()、continuousRounded(radius)（官方 Continuous 圆角 Shape）、materialGlass/dialogGlass/popoverGlass/floatingGlass（均 Continuous）/chipGlass/ProgressiveBlurBar/PillButton/Hairline、布局常量
  ui/TitleBar.kt          顶栏 + 交通灯 + 拖动（awaitEachGesture + MouseInfo 锚定）+ 工具胶囊 + 搜索（清除 ×）
  ui/Sidebar.kt           悬浮侧栏卡片 FloatingSidebar/SidebarCard（floatingGlass、AnimatedVisibility 滑入滑出、卡片顶部交通灯/收起/新建）+ 分组导航（计划任务：登录时触发 / 开机时触发）+ 底 padding 76dp；ui/ItemList.kt 列表 + kind 图标 + 底 padding + 隐藏系统任务空态；ui/DetailPane.kt 详情 + LiquidToggle(key(item.id), revision) + 登录/开机触发器文案（tint/空态）
  ui/Dialogs.kt           DialogOverlay/Add/ConfirmRemove/Elevate/About/ToastHost
  ui/SettingsPanel.kt     SettingsLayer/SettingsButton/SettingsPopover（组合 backdrop、scrim AnimatedVisibility、壁纸 + 壁纸透明度 GlassSlider / 个性化 GlassTextField + 保存 / 隐藏系统任务 LiquidToggle / 管理员/页脚；按钮/弹层 22dp/82dp 缩进收在悬浮卡片左下角内侧）
  ui/WelcomeOverlay.kt    启动欢迎层（官方 blur 面纱 + TextMeasurer 栅格采样粒子「欢迎，名字」+ withFrameNanos 时间轴 + 点击跳过；LG_DEMO=welcome 停住）
  ui/Icons.kt             VIcons（含 sliders/shield/image/task/close）、rememberAppIconPainter、AppIcon
preview/                  最新截图（main/collapsed/settings/settings-collapsed/settings-custom/about/disabled/task/modal；scrolled/toggle-* 为历史旧图）
legacy-electron/          旧版 Electron 实现归档（不动）
```

## 5. 关键坑（改代码前必读）

- **StartupApproved**：标记在**源同 hive**；全部用 **Registry64** 视图（含 `Run32` 在 HKLM StartupApproved 下，不在 WOW6432Node）；值名 = Run 值名 / 启动文件夹**文件名含扩展名**；判定只看首字节奇偶；写 `02`+零（启用）或 `03`+UTC FILETIME（禁用），保留其它位；孤儿 flag 在 add/remove 时清理；列表去重对 Reg/文件夹名大小写不敏感。
- **RunOnce**：无 StartupApproved；用户/系统分存 HKCU/HKLM 的 `Software\LiquidGlassStartup\Disabled`；token 精确还原；旧的同 source+name token 在 disable 时折叠；`deleteDisabled` 在两个 hive 里找 token；`removeReg` 也清同名 store token；`REG_BINARY` 存 base64、DWord/QWord 存十进制。
- **计划任务**：`Get-ScheduledTask -ErrorAction Stop`（失败出 `E`/`ERR`，不能静默空）；筛选 `CimClass.CimClassName -eq 'MSFT_TaskLogonTrigger'` 或 `'MSFT_TaskBootTrigger'` 且触发器 Enabled（CIM 只给基类 `MSFT_TaskTrigger` 时从 XML 找 `<LogonTrigger>` / `<BootTrigger>`，排除 `<Enabled>false</Enabled>`）；`[bool]$t.Settings.Enabled` 为开关，`State` 只做显示；`setTaskEnabled` 枚举后按 `TaskPath -eq` + `TaskName -eq` 精确匹配（不要用 `Get-ScheduledTask -TaskPath/-TaskName` 通配）；`RunLevel`/`LogonType` 等只做展示；ComHandler 无 exe。
- **计划任务回读**：`Enable-ScheduledTask` / `Disable-ScheduledTask` 返回的对象**不回显新状态**（提权实测 Enable 返回的 `Settings.Enabled` 仍是 False，旧校验因此报「任务状态回读不一致」）。回读必须重新 `Get-ScheduledTask` 精确匹配（12 次 × 100ms 短重试），失败报 `ERR` 带期望值。
- **计划任务 ACL 可见性**：非管理员 `Get-ScheduledTask` 拿不到受 ACL 保护的任务（本机 225 vs 提权 307 个任务；登录任务 43 vs 57；差的 14 个是 AMD/ASUS/Edge/Google 更新器、OneDrive 管理员启动任务、`UCPD velocity` 等，`schtasks /query` 报 Access is denied）。这是 Windows 权限边界，不绕过；设置面板已说明。
- **T 行协议**：22 列，`p[19]` hasLogon、`p[20]` hasBoot、`p[21]` bootDelays（b64）；Kotlin 用 `getOrNull` 兼容旧格式（缺列按 hasLogon=true）；有登录触发器（含同时有开机）归 `task-logon`，只有开机的归 `task-boot`；`otherTriggers` 排除 Logon 和 Boot。
- **隐藏系统任务**：过滤只在 `AppState.visibleItems`（`counts`、`filteredItems` 都从它算，`hiddenSystemTaskCount` 给空态提示）；任何 `AppSettings` 构造都要用 `settings.copy(...)` 以免丢掉 `hideSystemTasks`（壁纸三处已改）；保存失败 `settingsEpoch++` 作 `LiquidToggle` 的 revision；`settings.json` 旧文件缺字段默认 false。
- **提权 selftest 与 Gradle daemon**：在提权 shell 里跑 `gradlew run` 会复用普通权限的 Gradle daemon → 应用进程 `elevated=false`；必须 `--no-daemon`。
- **悬浮侧栏**：`FloatingSidebar` 必须叠在 `TitleBar` 之后（否则顶栏拖动层/模糊会盖住卡片并抢指针）；卡片顶部空白处不要挂 pointerInput（事件落到下面 TitleBar 的拖动层，才能按住卡片顶部拖窗口）；卡片内滚动区用 `weight(1f)`（不能用 `fillMaxSize`，否则会超出卡片 46dp 盖过底部圆角）；卡片玻璃采样 `backdrop`（底层材质）而 `SettingsButton`/弹层仍采样 `contentBackdrop`（展开时卡片区域在 contentBackdrop 里是空的，按钮只靠 0.42 tint 呈现，若之后觉得按钮折射不自然可把卡片再录进 combined backdrop）；`SidebarFloatWidth = SidebarWidth − 10 − 8`。
- **MSI 覆盖安装（2026-12-26）**：JDK 21 jpackage 默认模板只把「版本 < 当前」的已装产品当可升级（Upgrade 行 `IncludeMaximum=no`），同版本重生成包（ProductCode 对同版本是确定性的，PackageCode 变了）会被 Windows Installer 1638 拒绝（「已安装该产品的另一个版本。无法继续安装…」）；新版本→旧版本的升级本身 jpackage 也是允许的（`WinMsiBundler` 设 `JpAllowUpgrades/JpAllowDowngrades=yes`）。现在 `build.gradle.kts` 在 Compose 的 `packageReleaseMsi` 之后 `doLast` 用同一组 jpackage 参数 + `--resource-dir packaging/msi` 重新打包，换成 `packaging/msi/main.wxs`（基于 JDK 21 原模板，只改 4 处）：`Product Id="*"`（每次打包生成新 ProductCode）、Upgrade 行 `<= 当前版本` 可升级（`IncludeMaximum=yes`，`RemoveExistingProducts Before="CostInitialize"` 先卸旧再装新）、`> 当前版本` 仍被 `JpDisallowDowngrade` 阻止、UpgradeCode 不变（`{F8E73964-CFF8-385F-B42B-73BC3FC080A2}`）。已核验产物：ProductCode 每次不同、Upgrade 行 attrs=0x301（`<=`）/0x2（OnlyDetect `>`）。**注意**：① 改 `nativeDistributions.windows` 选项时要同步 `doLast` 里的 args（它镜像了 Compose 的 jpackage 参数）；② XML 注释里不能出现 `--`（candle 会报 104 退出）；③ 输出目录被锁（正在运行的 `main-release\app\fuck start\fuck start.exe` 或「Windows Installer」报错弹窗）时 Compose 任务会在删除/校验输出目录时失败（锁住时还会删掉 release app 目录里的 cfg/icudtl 等 → 关掉进程后重跑一次 `packageReleaseMsi` 即恢复）；④ 实测用户已成功用覆盖安装升级多次（0.1.0→0.1.1、0.1.1 同版本覆盖）。
- **ProGuard 优化坑（v0.1.1）**：release 构建默认 `optimize=true`，ProGuard 内联会把 `WelcomeOverlayKt.WelcomeOverlay`（Compose 函数里内联 `withFrameNanos` 的 Long 局部）压出非法栈映射帧，启动即 `java.lang.VerifyError: Instruction type does not match stack map`（application event log 无记录；用 `JPACKAGE_DEBUG=1` 启动 packaged exe 才看到 composition 错误）。已设 `buildTypes.release.proguard { optimize.set(false) }`（只 shrink）。以后 release 版崩溃先对比 debug 版；改 WelcomeOverlay 后务必跑一次 release exe（`main-release\app\fuck start\fuck start.exe`）验证。
- **玻璃输入框聚焦**：`BasicTextField` 空值时内部核心文本节点只有光标宽，点在装饰层上不聚焦。`GlassTextField` 在 decorationBox 的玻璃 Box 上 `clickable { focusRequester.requestFocus() }` 且 BasicTextField `modifier.focusRequester(...)`。中文输入法下输入字母会出现候选窗，第一次回车只上屏（被 IME 吃），保存走「保存」按钮或再回车。
- **欢迎层**：时间轴常量 FORM_END=1.15 / HOLD_END=2.55 / TOTAL=3.7（最慢粒子 2.55+0.30+0.82=3.67 也在 TOTAL 内）；`time`/`veilAlpha` 在 `withFrameNanos` 循环里写（不重组，只重绘）；点击跳过 = timeline 跳到 HOLD_END；`welcomeHold` 仅 LG_DEMO=welcome 用（停在成型画面，点击跳过无效）。`ownerName` 在 `init()` 读完 settings 后立刻设置 welcomeName（不等列表加载）。
- **顶栏模糊与分界线（v0.1.3）**：列表｜详情 1px 暗缝在平面层 Row 里（属于 `contentBackdrop`），顶栏 `ProgressiveBlurBar` 采样 contentBackdrop 时会把它一起糊掉（用户反馈的 bug）。`App.kt` ③a 在 `TitleBar` 之后按 `offset(x = if (state.sidebarVisible) SidebarWidth + ListWidth else ListWidth)` 再画一条全高 1dp `Palette.seamDark`（不属于 contentBackdrop、不参与模糊采样）→ 上方只糊内容、分界线始终清晰；无 pointerInput 不挡点击。改 `ListWidth`/侧栏宽度时注意对齐（Row 里的 seam、③a offset、TitleBar 列头宽度）。
- **设置新增字段**：`settings.json` 加 `ownerName`（字符串）与 `wallpaperOpacity`（数字，`-1` = 未自定义；写盘用 `%.4f` 定点小数）；`AppSettings` 任何构造继续用 `settings.copy(...)`；通透度映射见 §3 v0.1.2（`AppState.glassTransparency`：s≤0.22 → 0，s=1 → 1；三栏 tint 的 `translucentAlpha` 在 App.kt / ItemList.kt / DetailPane.kt / Sidebar.kt 四处调用点）。v0.1.5 起 `hideSystemTasks` 默认 `true`、`settings.json` 写 `version:2`，`SettingsStore.load` 对 `version < 2` 的旧文件一律按隐藏处理（迁移）。
- **run.bat**：UTF-8 无 BOM + 中文注释；在 cp936 下同一 cmd 里 `chcp 65001` 后，cmd 会按旧代码页偏移读后面的中文并当成命令执行（实测噪声 `'安装位置' is not recognized`）。已加 ASCII 引导：`LG_RUN_UTF8` 标记 → `chcp 65001` → `"%ComSpec%" /d /c call "%~f0" %*` → 新 cmd 里整体按 UTF-8 解析；进入正文后清掉标记变量。
- **PowerShell 桥**：不落盘——`powershell.exe -NoProfile -NonInteractive -Command -`，stdin 一行引导 `Invoke-Expression`（base64 UTF-8 的「`$Action='…'` + `$Payload='…'` + 脚本正文」）；`startup.ps1` **没有 param 块**，函数必须在顶层 try 之前定义；输出 UTF-8 TSV；`ERR\t[CODE\t]b64(msg)`（CODE：`NEED_ADMIN`/`NOT_FOUND`/`FAILED`）；`runPs` 逐行只 `trimEnd('\r')`（不要 trim 掉空尾列）；读线程 + `waitFor(timeout)`；报错行判断 `ERR\t` 兼容 2 列/3 列；**每次编辑 startup.ps1 后确认仍有 UTF-8 BOM**（`EF BB BF`），Edit 工具可能弄丢，补回；`$ProgressPreference='SilentlyContinue'`；CLM 时引导输出 `CLM`。
- **提权流程**：`DialogState.Elevate(op: PendingOp?, message)`；`requestElevate` 在 `dialog != null` 时**拒绝**（防止覆盖用户输入）——所以 `remove()` 里已知需要管理员的同步分支必须**先 `dialog = null` 再 requestElevate**（审查抓到的 high bug，已修）；`toggle()` 等从详情页触发时 dialog 为 null 无此问题；跨账户（originUser != info.user）只允许非 USER_SCOPE_SOURCES 且非 legacy 的项；`--elevated` 无 `--op` 时新实例只 toast「已以管理员身份运行」。
- **LiquidToggle 回弹**：`snapshotFlow` 对相等值去重，把回滚计数读进 `selected()` 不会发射。必须 `LiquidToggle(revision = state.toggleEpoch)` 且 `LaunchedEffect(selected, revision)`；`DampedDragAnimation` 在 `remember` 里记住首次 lambda → 每项用 `key(item.id)`；`toggle()` 的 `busy` 早退要 `toggleEpoch++`（否则滑块停在点击态）。
- **窗口拖动**：不要用 Compose `dragAmount`（物理像素）加 AWT 逻辑坐标（125% 缩放会正反馈把窗口甩出屏幕，进程其实未退出）；用 `MouseInfo.getPointerInfo().location` 在 `awaitFirstDown` 时锚定窗口/光标，每帧 `setLocation(startWindow + (ptr - startPointer))`；子控件 `change.isConsumed` 时 break；2dp 触发阈值；不要改成 `onDragStart` 才采样（会丢首段位移）。
- **设置弹层**：`popoverGlass` 画在 `matchParentSize().layerBackdrop(popoverBackdrop).popoverGlass(backdrop)` 上；内部 `LiquidPressable` 必须用 `rememberCombinedBackdrop(contentBackdrop, popoverBackdrop)`，否则会直接折射出远处列表的彩色图标（关闭按钮曾变绿球）；scrim 用 `AnimatedVisibility(exit = fadeOut(150))` 延迟移除防双击穿透；`SettingsLayer` 必须在 `contentBackdrop` 录制块之外、`DialogOverlay` 之前；弹层按钮必须压在 scrim 之后声明。
- **LiquidPressable**：`enabled` 同时门控 `clickable`、`InteractiveHighlight(canPress = { enabledState.value })` 和 `pointerHoverIcon(Hand/Default)`；hover 动画只在绘制 lambda 读 state；不要在 `effects {}` 里读动画值。
- **壁纸/设置**：`File.length()` 先于读文件；`ImageIO` 读尺寸拒绝 >4000 万像素；`SettingsStore.save` 返回 Boolean（失败不改内存状态/不报成功）；`saveCustomWallpaper` 先写唯一 tmp 原子替换、成功后再删旧扩展名；恢复默认/配置损坏回退调用 `clearCustomWallpapers()`；系统壁纸懒加载（自选壁纸用户不跑 wallpaper PS）。
- **名称/版本/图标**：`AppInfo.NAME/AUTHOR/VERSION` 与 `build.gradle.kts`（`packageName`/`packageVersion`/`version`/`description`）保持同步；`packageName = "fuck start"` 带空格，exe 路径 `...\fuck start\fuck start.exe`，MSI `fuck start-0.1.1.msi`（每次迭代递增版本：0.1.0 → 0.1.1）；`icon.ico` 必须保持多尺寸；修改 packageName 后旧 `LiquidStartup` MSI 不会自动升级（目前没装过旧的）。
- **UI 坐标/DPI**：窗口无边框透明 1500×940 逻辑；`LG_SHOT`/真实截图 1500×940 逻辑像素；`Graphics.CopyFromScreen` 用物理像素（逻辑×1.25）；`GetWindowRect`/`SetCursorPos`/`MouseInfo` 在 PowerShell 工具进程里是逻辑坐标；`GetDpiForWindow` 取缩放。
- **其它**：`runPs` 过滤掉 `<`/`#<` 行（CLIXML）；`startup.ps1` 的 `'icons'`/`'wallpaper'` 保持原样；`SelfTest` 的 `run()` 用读线程 + `waitFor`；`AppState.reload` 用 `stateGen` 丢弃过期结果；`refresh()` 忙碌时忽略；`onWindowActivated` 在 dialog/picking/busy 时不刷新。

## 6. 测试与验证方法

- **`--selftest`**（纯自测部分 ~45–60s，test4 用 `run.bat` 整体实测 1m9s 含 Gradle 启动）：每个步骤都重新 `list`（每次起 PowerShell + 枚举计划任务 ≈1.6–2s），所以慢是正常的。覆盖：Run 审批禁用/启用/移除/清理、RunOnce、旧版 token、旧版文件夹备份移除、启动文件夹、计划任务列举 + `NOT_FOUND` 分类；开始与结束都自愈清理。**任务完整生命周期（登录任务 + 开机任务：创建/禁用/启用/删除）只在 elevated 下跑**（普通权限仅验证列举与错误分类）；提权请用 `--no-daemon`（见 §2）。
- **截图**：`LG_SHOT` + `LG_DEMO`（见上）；一轮 5 张 × ~9s。
- **真实鼠标自动化**（本轮用过，脚本在 `%TEMP%\lg_ui_*.ps1`，未入库；需要时重写）：
  - `Add-Type` P/Invoke `user32`：`EnumWindows` 按标题包含 `fuck start` 找窗口、`AttachThreadInput + ShowWindow + BringWindowToTop + SetForegroundWindow` 强制前台并校验 `GetForegroundWindow`、`SetCursorPos + mouse_event` 点击/拖动、`keybd_event(0x1B)` 发 Esc、`GetWindowRect` 取逻辑坐标、`GetDpiForWindow` 换算物理后 `Graphics.CopyFromScreen` 整窗截图。
  - 坑：桌面其它窗口（微信/Claude）会抢前台或遮挡截图——**先强制置前并校验，失败就中止不点**；启动后等 **~3.6s** 再点（等列表加载完）；测试完恢复原前台，只杀自己启动的进程；注意 jpackage 启动器会拉起子进程，窗口 pid != `Start-Process` 返回的 pid，用 `GetWindowThreadProcessId(hwnd)` 拿窗口进程来关。
  - 本轮已通过的真实交互：① 点 HKLM `SecurityHealth` 开关 → 弹「需要管理员权限」时开关已回弹关态 → Esc 取消仍关态；② 标题栏拖 100×50 → 窗口位移精确 (100,50) → 拖回 (298,106)；③ 点「移除」→ 确认框 → 再点「移除」→ 正确弹出「移除它需要管理员权限」；④ 点左下角设置按钮 → 弹层打开；⑤ 点「恢复默认」→ 系统壁纸 + `settings.json=system`；⑥ 自定义亮色壁纸截图；⑦ docs 里记录过 exe 图标提取为自绘图标、打包版/release 版独立启动 exit 0。
- **2026-12-26 test4 接手轮结果**：
  - 普通权限基线 `run.bat --args="--selftest"` 通过（60 项 / 34 启用 / 26 禁用 / 43 任务）。
  - 提权 selftest（静默提权 + `--no-daemon`）：`elevated=true`，74 项 / 57 任务；跑到计划任务「禁用成功 → 启用失败：任务状态回读不一致」中止；`finally` cleanup 正常、无残留。已把回读改成重新 `Get-ScheduledTask` 并加了开机任务用例（**仍未复跑**）。
  - v0.1.1（截图 + 真实交互 + release 启动，详见 README「已验证」）：`LG_SHOT` 9 张已刷新 preview（main 71 项含开机任务 / settings 含壁纸透明度滑块与个性化输入框 / welcome 粒子文字 / about v0.1.1 等）；真实鼠标拖动透明度 22%→100%、输入 DongDong 并点保存（`settings.json` 落盘）；真实启动欢迎层汇聚→成型→散开→回主界面、侧栏「东东的电脑」；release（proguard optimize=false）exe 启动与欢迎层正常（此前发现 optimize 导致 WelcomeOverlay VerifyError 已修）；精简审查无 high/medium。未跑：selftest 全量复跑、真实的 MSI 双击安装（用户已实操多次成功）。
- **未自动验证（接手后优先补）**：UAC **同意**后的完整提权重启（新实例执行 pending toggle/remove、取消 UAC toast、跨账户提示；本机 `ConsentPromptBehaviorAdmin=0` 管理员静默提权，所以「同意」路径可自动化、「取消 / 跨账户」无法在本机触发）、计划任务切换成功路径（需管理员，回读修复后复跑提权 selftest 即可覆盖）、原生 `pickFile` 对话框（选择程序/选择图片，自定义图片 filter 未实测）、`reveal` 打开资源管理器并选中、HKLM 实际写入成功路径、MSI 安装流程。

## 7. 已知限制 / 可继续做的事（roadmap）

- 计划任务覆盖「登录触发 + 开机触发」（已做）；仍无 SessionStateChange 解锁、UWP/MSIX StartupTask、服务/Winlogon/RunServices；任务不提供删除；登录任务里同时带开机触发器的归 `task-logon`（详情会写「登录 + 开机触发」）。
- 「隐藏系统任务」开关已做（默认显示全部，设置里开启）；`preview/` 截图尚未更新（设置弹层与侧栏有新增内容）。
- 单实例互斥未做（可同时开两个窗口；UAC 提权重启后旧窗口退出、新窗口出现）。
- 窗口拖动在**多显示器混合 DPI** 下未测；如出问题可改用 `PointerEvent.awtEventOrNull` 的屏幕坐标或原生 `HTCAPTION`。
- 无「启动影响」（Task Manager 高/中/低）、无延迟启动、无批量多选、无导出/撤销/备份历史、无托盘。
- 版本号两处维护（`AppInfo.VERSION` / `build.gradle.kts`）；可抽成统一资源生成。
- exe/MSI 未签名（SmartScreen 会提示）；MSI 安装未实测；`preview/scrolled.png`、`toggle-off/on.png` 是历史旧图（README 有说明）。
- 旧版 Electron 时代的自建禁用区兼容代码保留着，用户全迁移后可考虑移除。
- 项目**不是 git 仓库**；建议 `git init` 做首次提交以便回滚（用户未要求，做前可顺口问一句）。
- 精简审查：按用户偏好，大改一轮用 1 个审查 agent 只审改动文件、只报 high/medium；不要每次全量 2+1。
- 下一步待办：复跑提权 selftest（`--no-daemon`）确认回读修复与开机任务用例；跑普通 selftest / 截图刷新 preview（settings/task 等）/ 真实交互验证隐藏系统任务开关；必要时重打绿色版与 MSI。

## 8. 交接时的本机状态

- `test4`：源码树 ~6.3 MB；`build/` 含 `compileKotlin` 产物、`createDistributable` 绿色版（`build\compose\binaries\main\app\fuck start\`）与 release 版 + MSI（`build\compose\binaries\main-release\msi\fuck start-0.1.4.msi`，45.3 MB，16:05；0.1.4 的 release app 因用户运行中的 `build\...\main-release\app\fuck start\fuck start.exe` 锁目录而在临时副本目录构建后拷回，本目录 `main-release\app` 可能仍是 0.1.3 —— 关掉运行中的 exe 后重跑一次 `packageReleaseMsi` 可刷新）。
- 本机已装 `fuck start` 0.1.1（用户 15:23 装的是 optimize=true 那版，启动 VerifyError；15:28 的 0.1.1 与后续 0.1.2/0.1.3 可覆盖安装）。用户自己的 `settings.json` 当前是 `{"version":1,"wallpaper":"custom:custom.jpg","hideSystemTasks":false,"ownerName":"东东","wallpaperOpacity":1.0000}`（用户自测设置的，保留）；`preview/` 为 v0.1.1 截图。
- 全局 `~/.gradle` 缓存完整（依赖、Gradle 9.9.3、WiX zip、JBR21），打包无需重新下载。
- 注册表/启动文件夹：自测与中止的提权 selftest 都已清理，无测试残留（HKCU Run 13 项、RunOnce 0、禁用区 0、StartupApproved\Run（HKCU）21 条、无 `LiquidGlass` 测试任务）。
- `%LOCALAPPDATA%\LiquidGlassStartup\`：无 `settings.json`、无 `wallpaper/`（跟随系统壁纸）。
- 无 `fuck start` 进程在运行。
- 本机 UAC：`EnableLUA=1`、`ConsentPromptBehaviorAdmin=0`、`PromptOnSecureDesktop=0`（管理员 runas 静默提权，不弹 UAC 窗口）。
- 本机 60 项中 `com.qwen.work.cn` 处于启用状态，其余 16 个 Run/启动文件夹项禁用——不是 bug。提权后能看到 57 个登录任务（多 14 个 ACL 任务）与 12 个带已启用开机触发器的任务。
- `%TEMP%` 里有本轮留下的脚本/截图（`lg_e2e_*.ps1`、`lg_elev_dump.*`、`lg_runbat_test.bat` 等），未入库，可忽略或删除。

## 9. 接手后的建议顺序

1. 读本文件 → `README.md` → 快速过 `AppState.kt` / `StartupRepository.kt` / `startup.ps1` / `TitleBar.kt` / `DetailPane.kt` / `SettingsPanel.kt` / `LiquidToggle.kt` / `LiquidPressable.kt`。
2. **先补本轮没跑的验证**：`.\run.bat --args="--selftest"`（普通权限）→ 提权 `--no-daemon` selftest（验证任务启用回读修复与开机任务用例）→ `LG_SHOT` 截图看侧栏「开机时触发」与设置弹层里的「隐藏系统任务」开关 → 真实鼠标点一次该开关（隐藏/恢复、计数变化、写 `settings.json`）。
3. 若继续交互打磨：用静默提权自动化验证一次 UAC 同意后的提权重启（挑 HKLM 项开关 → 「以管理员身份重启」→ 新窗口 toast 与状态 → 再改回原状），顺手验证任务开关成功路径（`--no-daemon` selftest 已覆盖）。
4. 每次改动后：`--selftest` + 相关截图/真实交互测试；需要分发产物时重跑 `createDistributable` / `packageReleaseMsi` 并在本机启动验证。
5. 收尾/交付时更新 README「已验证 / 未验证」与 `preview/` 截图（目前 preview 还没包含开机触发行与隐藏系统任务开关）。
