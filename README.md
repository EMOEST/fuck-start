# fuck start · Liquid Glass 自启动管理（Kotlin / Compose Multiplatform Desktop）

> 交接/接手先读 [HANDOVER.md](HANDOVER.md)（当前状态、硬约束、关键坑、验证情况、待办）；本文件是功能与设计说明。

面向 Windows 10 / 11 的自启动管理器（窗口标题、任务栏 / Alt-Tab 预览、关于、exe、MSI 安装包、安装目录与开始菜单快捷方式统一叫 **fuck start**）：**Kotlin + Compose Multiplatform Desktop 1.13.0**，玻璃全部来自官方液态玻璃库 **[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 的 `io.github.kyant0:backdrop-desktop:2.0.2`**（`shapes-desktop:1.2.1`），没有手写着色器。作者：东东。

```
.\run.bat                  # 开发运行：自动查找 JDK 21 并执行 gradlew run（找不到会在窗口里说明原因）
.\gradlew.bat run          # 需已设置 JAVA_HOME（JDK 21）
.\gradlew.bat run --args="--selftest"   # 启动项读写自测（不启动界面）
.\gradlew.bat createDistributable       # 打免 JDK 的可分发文件夹（见下）
```

> `run.bat` 按 `JAVA_HOME` → `%USERPROFILE%\.gradle\jdks\*` → `%USERPROFILE%\.jdks\*`（含嵌套目录）→ 常见 JDK 安装位置（Eclipse Adoptium / Oracle / Microsoft / Zulu / Liberica / Android Studio 与 JetBrains 自带 jbr）→ PATH 里的 `java` 顺序查找，并校验其 `release` 里 `JAVA_VERSION >= 21`；找不到或启动失败时窗口会停住显示原因与解决办法（不会像旧版那样一闪而过）。`gradle.properties` 没有写死任何本机路径。

## 在别的电脑上运行 / 分发

- **给普通用户（推荐，不需要 JDK）**：
  - 绿色版：`.\gradlew.bat createDistributable` → `build\compose\binaries\main\app\fuck start`（约 113 MB，内置 Java 运行时）。把整个文件夹拷到别的 64 位 Win10/11 电脑，双击 `fuck start.exe` 即可。
  - MSI 安装包：`.\gradlew.bat packageReleaseMsi` → `build\compose\binaries\main-release\msi\fuck start-0.1.5.msi`（约 44 MB；release 版经 ProGuard 瘦身 —— **只 shrink、关闭优化**：`buildTypes.release.proguard { optimize.set(false) }`，开启优化会把 WelcomeOverlay 这类含 Long 局部变量的 Compose 函数压出非法栈映射帧导致 VerifyError；`main-release\app\fuck start` 也可直接运行）。**支持覆盖安装**：同版本重建包或更高版本直接双击即可 —— 安装器先卸载旧版本再装新版本（`Product Id="*"` 每次打包生成新 ProductCode，UpgradeCode 固定为 `{F8E73964-CFF8-385F-B42B-73BC3FC080A2}`，Upgrade 表把 `<= 当前版本` 都算作可升级，`> 当前版本` 仍按降级阻止）。这是通过 `packaging/msi/main.wxs`（覆盖 JDK 21 jpackage 默认模板）+ `build.gradle.kts` 里 `packageReleaseMsi` 的 `doLast` 重新调用 jpackage（`--resource-dir packaging/msi`）实现的。
  - 耗时：首次打包会从 GitHub 下载 WiX 3.11（本次网络花了约 22 分钟；下载后缓存在 `%USERPROFILE%\.gradle\compose-jb\wix311.zip`，之后不再下载）。无改动重打 1–2 秒；改源码后重打绿色版实测约 10 秒；MSI 首次约 1 分 47 秒（test4 含覆盖安装重打包实测首次 2m12s、之后约 30s）。
  - 未签名的 exe 第一次运行可能被 SmartScreen 提示“更多信息 → 仍要运行”。
- **开发运行 `run.bat`**：目标电脑需要 **JDK 21**，且首次运行需联网下载 Gradle 9.9.3 与 Maven 依赖；可以用 `winget install EclipseAdoptium.Temurin.21.JDK` 安装 JDK 21 后重试。

旧版 Electron/JS 重写实现归档在 `legacy-electron/`；`legacy-electron/README.md` 里是它那一版的说明。

## 设计：玻璃是分隔内容的材质，不是卡片

照着 macOS 备忘录截图的精髓做的，所有颜色都取自截图像素采样：

- **一整块深炭色圆角窗口**（`#1E1E1E` 底），不是浮在壁纸上的玻璃卡片。
- **三栏就是三块玻璃材质**：列表 `#262425`、详情 `#1E1E1E` 是平面层，各自用官方 `Modifier.drawBackdrop` 对底层材质做 `blur(24dp) + colorControls` 再叠深色 tint；列表｜详情之间是 1px 暗缝（`#191718`，和截图一致），都从窗口顶端铺到底，顶栏压在它们上面。**暗缝另有一条画在顶栏渐进模糊之上的清晰副本**（App.kt ③a，全高 1dp，`offset = 侧栏可见 ? SidebarWidth + ListWidth : ListWidth`；它不在 `contentBackdrop` 里、不参与顶栏采样），所以上方高斯模糊只糊列表/详情内容，不会把分界线糊掉。**左侧侧栏是一块悬浮在平面层之上的液态玻璃圆角卡片**（照 macOS 26 备忘录）：展开时平面层最左侧 240dp 铺的是与列表列**完全相同**的 `materialGlass`（同一 tint、同一玻璃），所以侧栏与列表之间没有分界线，1px 暗缝只存在于列表｜详情之间。卡片 222dp 宽、20dp 圆角，左/上/下各留 10dp、右侧到列表列留 8dp；玻璃是 `floatingGlass`（官方 `vibrancy + blur(16dp) + lens(14,24,depthEffect)` + 投影 + 一道很淡的柔光边：`Highlight(width=1dp, blurRadius=2dp, white 0.08)`，不做生硬的 1px 白线；tint `#2C2A2B` 0.80，壁纸可见强度越高越透）；交通灯、收起侧栏与新建按钮都在卡片顶部（顺序同备忘录：侧栏开关在左、新建在右），卡片顶部空白处仍可拖动窗口 / 双击最大化。
- **圆角 = 苹果风格连续曲率（squircle）**：所有圆角矩形都用官方 `com.kyant.shapes` 的 `RoundedCornerStyle.Continuous`（`ui/Common.kt` 的 `continuousRounded(radius)`；曲率从直边 0 渐变过渡，不再是圆弧硬转；`Capsule` 胶囊保持官方默认）。覆盖：窗口外框 16dp（maximized 时 `RectangleShape`）、悬浮侧栏卡片 20dp、对话框 16dp、设置弹层 20dp、列表行 10dp、侧栏导航行 8dp、壁纸预览 12dp、设置按钮 12dp、玻璃输入框 12dp / 对话框输入框 9dp（`drawBackdrop` 的 `clipOutline` 支持 Generic 路径，和官方效果管线兼容）；纯圆（`CircleShape`：交通灯、图标 hover 底、滚动条）不变。欢迎层的面纱铺满窗口、跟随窗口外框的连续曲率圆角。
- **底层材质**（`scene/Material.kt`，放进官方 `rememberLayerBackdrop()` / `Modifier.layerBackdrop`）：深炭底 + 壁纸（`settings.wallpaperOpacity` 0..1，未自定义时本地壁纸 0.86 / 系统壁纸 0.22）+ 两处极淡柔光。通透度 `t = ((s − 0.22) / 0.78).coerceIn(0, 1)`：t=0（默认系统壁纸）保持原基线（压暗 0.80/0.90、模糊 64dp、image alpha 0.22）；t→1 时壁纸变清晰（本地 blur 18→0dp、系统 64→8dp）、压暗淡出（s≤0.22 时 0.95/0.97→0.80/0.90，之后随 t 到 0/0.10 顶部不压暗、底部只留 0.10）、image alpha 升到 s；三栏玻璃 tint 也按 t 在深色基线与低透明度之间插值（`AppState.glassTint`，t=1 时列表 0.30 / 详情 0.42 / 悬浮侧栏 0.26）—— 拉高后壁纸真实透出，24dp 模糊 + lens 折射的液态玻璃效果才看得出来。
- **顶栏渐进模糊**（`ui/Common.kt` 的 `ProgressiveBlurBar`）：三栏内容层另被 `contentBackdrop` 录制，顶栏背景从它采样，用三段官方高斯 `blur()`（**16dp → 8dp → 3dp → 清晰**，卷积核大小随 y 逐段递减）经官方 `runtimeShaderEffect` 的 AlphaMask 遮罩在 y 方向交叉渐隐，顶部再叠一层向下渐隐的栏材质色 tint。列表/侧栏/详情滚动时内容从顶栏下方"糊着沉入"；初始内容从 `ContentTopInset = 84dp`（顶栏 58 + 拖尾 26）之下开始，静止时全部清晰。
- **玻璃只出现在控件级**：顶栏工具组（＋ / ⟳ / 文件夹）是「透明填充 + 1px 亮边」的轮廓胶囊（采样 `contentBackdrop`）；搜索框是 `#2B2B2B` 填充的胶囊（有内容时带清除 ×）；详情页操作是两片薄胶囊（`blur(3dp) + lens(8,12) + HighlightStyle.Plain` 亮边），没有投影。
- **单色灰阶 + 系统黄**：唯一强调色 `#FFD60A`（侧栏选中行的图标与文字、输入焦点、对话框主按钮）；列表选中行 `#454546`，侧栏选中行 `#383735`。
- **排版照备忘录**：侧栏 30dp 行高 + 右侧灰色计数 + `注册表 / 启动文件夹 / 计划任务 / 本机` 分组；列表三段式行（15sp 半粗标题 → 13sp 灰色命令预览 → 小图标 + 来源）+ 右侧**无框纯图标**缩略图（只有 exe 图标本身，透在玻璃材质上）；详情顶部居中灰色元信息、左上 19sp 粗体标题、13.5sp 正文、发丝线分隔的字段、大片留白。
- **侧栏收起/展开**：点悬浮侧栏卡片顶部的侧栏图标收起（卡片弹性滑出 + 淡出，列表列同时从窗口左缘开始）；收起后交通灯、新建与侧栏图标回到顶栏左区（146dp，压在列表列左端，列表列头占剩余 202dp，右区仍从 348dp 起 —— 对齐关系不变；收起状态下侧栏图标在 (124, 28)）。展开时卡片弹性滑入，平面层左侧 240dp 仍是同一块列表玻璃（卡片浮在上面）。左下角设置按钮与设置弹层收在卡片左下角内侧（22dp 缩进）。
- **启动欢迎层**（设置了自定义用户名时，每次打开软件播放）：官方 `drawPlainBackdrop` 的 `blur(26dp)` 面纱盖在应用内容层上（进入淡入、退场淡出）再叠深色压暗；欢迎语**随时段变化**（仿 Claude 的问候习惯，`WelcomeOverlay.kt` 的 `welcomeGreeting(hour)`）：05–08「早上好」· 09–11「上午好」· 12–13「中午好」· 14–17「下午好」· 18–22「晚上好」· 23–04「夜深了」，拼成「下午好，东东」这样的 `时段问候，名字`（`welcomeTextFor(name)`）。把文字用 `TextMeasurer` 画进 `ImageBitmap` 并按笔画像素采样（步长 2px）成粒子，粒子从四周汇聚到笔画位置（三次缓出 + 逐粒延迟）→ 停留时轻微闪烁（同时叠一层 26% 淡字 + 暖色底光）→ 向外散开上飘并淡出，面纱同步抬起（丝滑退场）→ 露出主界面。时间轴：汇聚 1.15s → 停留到 2.55s → 散开到 3.7s；点击任意处可跳过停留直接进入退场。`LG_DEMO=welcome` 停在成型画面便于截图（「下午好，东东」）。

| 主界面（左下角设置按钮） | 侧栏收起 | 设置弹层（壁纸透明度 / 个性化 / 列表 / 管理员） |
| --- | --- | --- |
| ![main](preview/main.png) | ![collapsed](preview/collapsed.png) | ![settings](preview/settings.png) |

| 启动欢迎层（粒子文字「欢迎，东东」） | 设置 · 自定义本地壁纸 | 已禁用（StartupApproved） |
| --- | --- | --- |
| ![welcome](preview/welcome.png) | ![settings-custom](preview/settings-custom.png) | ![disabled](preview/disabled.png) |

| 计划任务 · 已禁用 | 添加对话框 | 关于（左图标 / 右上 fuck start / 右下 东东 · v0.1.1） |
| --- | --- | --- |
| ![task](preview/task.png) | ![modal](preview/modal.png) | ![about](preview/about.png) |

> `preview/` 截图是 v0.1.1 的（v0.1.2 壁纸真透明、v0.1.3 分界线不被顶栏模糊、v0.1.4 时段欢迎语与连续曲率圆角、v0.1.5 新图标与默认隐藏系统任务，均未重新截图）。新图标对比图在 `preview/icon-preview.png`（左原版 Folia·F / 右新版·T）、256 候选在 `preview/icon-new-256.png`。

> `preview/` 里旧的 `scrolled.png`、`toggle-*.png` 是更早版本界面的截图，已被上面的新截图取代。

## 目录结构

```
build.gradle.kts / settings.gradle.kts / gradle.properties / run.bat
packaging/msi/main.wxs   覆盖安装用的 WiX 模板（覆盖 JDK 21 jpackage 默认 main.wxs：新 ProductCode + 同版本/新版本可升级）
src/main/kotlin/app/liquidstartup/
  Main.kt                 入口（无边框透明圆角 Window，标题/图标来自 AppInfo + icon.png；命令行 --elevated/--op/--id；LG_SHOT / LG_DEMO；Esc 顺序：对话框 → 设置弹层 → 清搜索；--selftest）
  App.kt                  根布局：LayerBackdrop 底层材质 → contentBackdrop 录制的三块栏玻璃 + 1px 缝线 → 顶栏 → 设置层 → 对话框/Toast；窗口聚焦自动刷新
  AppInfo.kt              应用信息（NAME = "fuck start"、AUTHOR = "东东"、VERSION = "0.1.5"，与 build.gradle.kts 保持一致）
  AppState.kt             状态（items / filter / search / selection / dialog / toasts / icons / 排序 / 侧栏 / 提权流程 / 设置与壁纸 / 壁纸透明度实时预览与回滚 / 自定义用户名 / 欢迎层状态与跳过）
  SelfTest.kt             --selftest：注册表 + 启动文件夹 + 旧版禁用区 + 计划任务（管理员下）读写自测
  liquid/                 官方示例组件（Apache-2.0，来自 Kyant0/AndroidLiquidGlass app 模块，仅改包名）
    LiquidToggle.kt  LiquidButton.kt  InteractiveHighlight.kt  DampedDragAnimation.kt
    DragGestureInspector.kt  AwaitFrame.kt
    LiquidPressable.kt    从官方 LiquidButton 派生的可交互玻璃控件（+ hover 弹性缩放/亮边，用于设置按钮/弹层内所有按钮）
    GlassSlider.kt        官方风格的液态玻璃连续滑块（沿用 LiquidToggle 的 DampedDragAnimation + 官方 drawBackdrop 拇指折射/高光/色散；拖拇指或点击轨道）
  settings/AppSettings.kt 设置模型与持久化（%LOCALAPPDATA%\LiquidGlassStartup\settings.json：wallpaper + hideSystemTasks + ownerName + wallpaperOpacity；本地壁纸复制到 wallpaper\custom.<ext>）
  scene/Material.kt       底层材质（深炭底 + 壁纸：通透度 t 驱动模糊 18→0dp / 64→8dp、image alpha、压暗渐变 + 柔光）
  ui/
    Common.kt             Palette（截图采样色）· materialGlass / chipGlass / dialogGlass / popoverGlass / floatingGlass / ProgressiveBlurBar
    TitleBar.kt           渐进模糊背景 + 中区列表列头 + ⋯ · 右区胶囊工具组 + 信息 + 搜索胶囊；侧栏展开时左区只占位（交通灯/新建/侧栏按钮在悬浮侧栏卡片顶部），收起时左区 146dp 显示交通灯/新建/侧栏图标；标题栏拖动（MouseInfo 屏幕逻辑坐标锚定）
    Sidebar.kt            悬浮侧栏卡片（FloatingSidebar：floatingGlass + AnimatedVisibility 弹性滑入滑出 + 卡片顶部交通灯/收起/新建）+ 分组导航 + 底 padding 76dp；「本机」行：设了自定义用户名显示「某某的电脑」
    ItemList.kt  DetailPane.kt  Dialogs.kt  Icons.kt（含 app 图标加载 AppIcon）
    SettingsPanel.kt      左下角设置层：LiquidPressable 玻璃按钮 + 液态玻璃设置弹层（壁纸 + 壁纸透明度玻璃滑块 / 个性化：GlassTextField 用户名 + 保存 / 隐藏系统任务 / 管理员权限 / 页脚）
    WelcomeOverlay.kt     启动欢迎层：官方 blur 面纱 + 文字栅格采样成粒子汇聚「时段问候，名字」（welcomeGreeting/welcomeTextFor）+ 停留闪烁 + 散开淡出退场（点击可跳过）
  startup/
    StartupItem.kt        数据模型（Registry / RunOnce / Folder / Task、TaskInfo、来源标签、触发器/延迟文案）
    StartupRepository.kt  启动项读写：PowerShell 桥（内嵌脚本经 stdin 执行，不落盘）+ StartupApproved + RunOnce 禁用区 + 计划任务 + 图标 + 文件选择（程序/图片）
    Elevation.kt          提权重启：命令行参数解析、PendingOp（可空 = 仅申请权限）、打包/开发两种重启方式
src/main/resources/startup.ps1   注册表 / 计划任务 / 图标 / 文件对话框（可选 filter）/ 提权 / 定位文件（UTF-8 TSV 行协议；无 param 块，$Action/$Payload 由 Kotlin 经 stdin 注入）
src/main/resources/icon.png, icon.ico   应用图标（v0.1.5 起：取自 E:\midio2\Folia\Folia.exe 的黑色超椭圆底原像素 + 同款白色分段积木拼成的 T —— 顶横 128×40、竖干 43×78、底块 43×40，厚度 40–43px / 缝 6–7px / 圆角 4.5px；icon.png 512×512，ico 7 帧 PNG 16–256，用于窗口/任务栏/exe/MSI）
```

## 官方液态玻璃用法

```kotlin
val backdrop = rememberLayerBackdrop()                    // ① 录制底层材质
Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) { MaterialBase(state) }
Column(Modifier.materialGlass(backdrop, Palette.sidebarTint)) { ... }   // ② 栏 = 玻璃材质
Row(Modifier.chipGlass(backdrop)) { ... }                                // ③ 控件 = 薄胶囊玻璃
```

| 修饰符（`ui/Common.kt`） | 官方 API 参数 | 说明 |
| --- | --- | --- |
| `materialGlass(backdrop, tint)` | `shape = RectangleShape`，`blur(24dp); colorControls(saturation=1.1)`，`highlight = null`，`shadow = null`，`onDrawSurface = drawRect(tint)` | 整栏玻璃板：只有模糊 + 调色 + 深色 tint |
| `chipGlass(backdrop, tint, edge)` | `shape = Capsule()`，`vibrancy(); blur(3dp); lens(8dp, 12dp)`，`Highlight(width=1dp, style = HighlightStyle.Plain(white 0.085))`，`shadow = null` | 控件级薄胶囊：1px 亮边，无投影 |
| `dialogGlass(backdrop)` | `RoundedRectangle(16dp)`，`colorControls; blur(10dp); lens(14dp, 20dp, depthEffect=true)`，`Highlight.Plain`，`Shadow(36dp)` | 深色磨砂对话框 |
| `ProgressiveBlurBar(backdrop)` | `drawPlainBackdrop` + `blur(16/8/3dp)` + `runtimeShaderEffect` AlphaMask（`fadeStart/fadeEnd` 两个 uniform） | 顶栏渐进模糊：三段高斯核沿 y 递减交叉渐隐 + 渐隐 tint |
| 开关 | 官方 `LiquidToggle` + 一个 `revision` 参数（`drawBackdrop` + `InteractiveHighlight` 着色器 + `DampedDragAnimation`，`rememberCombinedBackdrop` 让滑块折射轨道） | 自启动管理刚需；`revision` 用于失败/取消提权时强制回弹（见下） |
| `LiquidPressable`（`liquid/LiquidPressable.kt`） | 从官方 `LiquidButton` 派生：`vibrancy(); blur(2dp); lens(12dp, 24dp)` + `InteractiveHighlight`（径向高光 + `tanh` 位移跟随 + 方向性拉伸 + spring 回弹）+ hover 的 spring 放大/亮边/叠光 | 左下角设置按钮与弹层内所有按钮；`enabled=false` 时门控按压动画与手型光标 |
| `popoverGlass(backdrop)` | `RoundedRectangle(20dp)`，`vibrancy; blur(16dp); lens(18dp, 30dp, depthEffect=true)`，`Highlight.Plain`，`Shadow(20dp)`，0.91 `dialogFill` | 设置弹层表面；弹层内控件采样 `rememberCombinedBackdrop(contentBackdrop, popoverBackdrop)`（先录下压暗后的弹层表面），避免透出远处列表图标 |
| `floatingGlass(backdrop, tint)` | `RoundedRectangle(20dp)`，`vibrancy; blur(16dp); lens(14dp, 24dp, depthEffect=true)`，`Highlight(1dp, blurRadius 2dp, Plain white 0.08)`（很淡的柔光边），`Shadow(30dp, y+8, black 0.36)`，tint 由调用方传 | 悬浮侧栏卡片（浮在平面层之上；`glassTint` 随通透度 t 插值：t=0 原 0.80，t=1 降到 0.26，真实透出壁纸） |
| `GlassSlider`（`liquid/GlassSlider.kt`） | 轨道 Capsule（底色 + 系统黄已选段）；拇指沿用官方 `LiquidToggle` 做法：`drawBackdrop` + `rememberCombinedBackdrop(backdrop, trackBackdrop)` + `blur → lens(chromaticAberration)` + `Highlight.Ambient` + `InnerShadow` + 速度拉伸；`DampedDragAnimation` 拖拽/弹性 + `LaunchedEffect(value, revision)` 外部同步 | 设置里的「壁纸透明度」滑块（0–1；拖动实时预览、松手写盘、失败回弹） |

`LiquidButton.kt` 也一并保留在 `liquid/`（官方参考组件，当前顶栏/详情改用更克制的 `chipGlass` 胶囊）。

### 官方组件注意点

`LiquidToggle` 在 `remember(animationScope)` 里创建 `DampedDragAnimation`，只持有**首次组合**时的 `selected` / `onSelect` lambda（之后换新 lambda 也不会更新拖拽回调）；所以每一项都用 `key(item.id)` 包住，`selected` / `onSelect` 必须实时读状态（`DetailPane.kt`）。另外新增了 `revision` 参数作为同步效果的 `LaunchedEffect` key：失败/取消提权后 `toggleEpoch++` → 效果重启、冷流无条件发射一次当前 `selected()` → 滑块弹簧弹回真实状态（只把回滚计数读在 `selected()` 里不够，`snapshotFlow` 会把相等的布尔值去重）：

```kotlin
key(item.id) {
    LiquidToggle(
        selected = { state.items.firstOrNull { it.id == item.id }?.enabled ?: false },
        onSelect = { next -> state.items.firstOrNull { it.id == item.id }?.let { state.toggle(it, next) } },
        backdrop = backdrop,
        revision = state.toggleEpoch
    )
}
```

另外它只有 40×24dp 的滑块本体接收手势，点击轨道空白处不会触发（原版设计）。

## 自启动管理

### 扫描位置

| 来源 id | 位置 | 启用/禁用机制 |
| --- | --- | --- |
| `hkcu-run` | `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` | `HKCU\...\Explorer\StartupApproved\Run` |
| `hklm-run` | `HKLM\Software\Microsoft\Windows\CurrentVersion\Run`（64 位视图） | `HKLM\...\StartupApproved\Run`（需管理员） |
| `hklm-run32` | `HKLM\Software\Microsoft\Windows\CurrentVersion\Run`（32 位视图，即 WOW6432Node） | `HKLM\...\StartupApproved\Run32`（64 位视图键，需管理员） |
| `hkcu-runonce` | `HKCU\Software\Microsoft\Windows\CurrentVersion\RunOnce` | 移入禁用区（见下） |
| `hklm-runonce` | `HKLM\Software\Microsoft\Windows\CurrentVersion\RunOnce`（64 位视图） | 移入禁用区（需管理员） |
| `hklm-runonce32` | `HKLM\...\CurrentVersion\RunOnce`（32 位视图） | 移入禁用区（需管理员） |
| `startup-user` | `%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup` | `HKCU\...\StartupApproved\StartupFolder`（值名 = 文件名含扩展名） |
| `startup-common` | `%ProgramData%\Microsoft\Windows\Start Menu\Programs\Startup` | `HKLM\...\StartupApproved\StartupFolder`（需管理员） |
| `task-logon` | 任务计划程序中带**已启用登录触发器**的任务（`MSFT_TaskLogonTrigger`，含 COM 处理程序任务；同时带开机触发器的也归入此类，详情页会一并列出） | 原位 `Disable-ScheduledTask` / `Enable-ScheduledTask`（通常需管理员） |
| `task-boot` | 任务计划程序中带**已启用开机触发器**的任务（`MSFT_TaskBootTrigger`）且没有已启用登录触发器（如 `Autochk\Proxy`、`QueueReporting` 等） | 同 `task-logon`：原位 `Disable-ScheduledTask` / `Enable-ScheduledTask`（通常需管理员） |

启动文件夹路径由脚本用 `[Environment]::GetFolderPath('Startup'/'CommonStartup')` 解析（失败才回退 `%APPDATA%`/`%ProgramData%` + 英文相对路径），不依赖界面语言；注册表读写全部用 `OpenBaseKey` + 显式 `Registry64/Registry32` 视图，不写死 `WOW6432Node` 路径，32 位系统自动跳过 32 位视图来源。

### 启用 / 禁用语义（与任务管理器一致）

- **Run / Run32 / 启动文件夹**：写来源**同 hive** 的 `StartupApproved` 12 字节 `REG_BINARY`（`int32 状态 + 8 字节 UTC FILETIME`）。判定只看首字节最低位：**奇数 = 禁用，偶数或缺省 = 启用**（本机实测过 `02/03/04/07` 等值）。禁用写 `type | 1` + 当前 UTC FILETIME，启用写 `type & ~1` + 清零时间戳（普通项即 `03`+时间 / `02`+零）。写入后回读校验；保留 `0x04/0x08` 等其它位（`0x08` 显示为锁定提示）。
  - 原注册表值 / 文件**留在原位**，任务管理器、Windows 设置 > 应用 > 启动项 看到的状态与此处完全一致；详情页显示禁用时间（来自 FILETIME）。
  - **移除** = 删除原值/文件（启动文件夹文件进回收站）**并清理对应 StartupApproved 记录**，避免同名项以后继承了旧的 `03` 标记；同时清掉与被移除项同名的旧版禁用区遗留记录 / 备份文件（否则刷新后会以遗留项形式“复活”）。
  - **添加**（只写 HKCU Run `REG_SZ`）：同名检查（含禁用区），并清理/写入同名旧审批标记为启用。
- **RunOnce**：Windows 没有对应的 StartupApproved 键（任务管理器也不显示它），因此禁用 = 把值连同类型移入禁用区（`token = base64url(JSON {sourceId, name, kind})`）：当前用户 RunOnce → `HKCU\Software\LiquidGlassStartup\Disabled`；系统级 RunOnce（`hklm-runonce`/`hklm-runonce32`）→ `HKLM\Software\LiquidGlassStartup\Disabled`（与源同 hive，跨用户/跨账户可见；需管理员）。启用按精确 token 原路还原（保留 `!`/`*` 前缀名，以及 String / ExpandString / MultiString / Binary / DWord / QWord 类型）；同一 source+name 的旧 token 会在再次禁用时合并清理。
- **计划任务**：列出带「已启用登录触发器」或「已启用开机触发器」的任务（`task-logon` / `task-boot`；任务本身被禁用时触发器仍为启用，所以禁用项不会从列表消失；触发器被禁用的任务按系统行为排除）。详情页「触发器」显示「登录时 · 任意用户 · 延迟 1 分钟」/「开机时 · 延迟 30 秒」，两者都有时用「；」连接并注明「登录 + 开机触发」。开关读写 `Settings.Enabled`，`State` 只用于「正在运行/已禁用」状态显示；启用/禁用后**重新查询任务计划程序**做回读校验（`Enable-ScheduledTask` 返回的对象不回显新状态，不能直接拿它校验）。禁用是任务级的，会同时停用它的每日/事件/解锁等其它触发器，详情页会写明；本应用不删除计划任务（`移除` 按钮对任务隐藏），COM 处理程序任务没有 exe 路径，「打开文件位置」改为打开任务计划程序（`taskschd.msc`）。`\Microsoft\Windows\` 下的任务标记为「微软」/「Windows 组件」，隐藏任务标记「隐藏」，都照常显示（本机的隐藏更新器任务确实在登录时启动）；设置里可开启「隐藏系统任务」把带「微软」标记的计划任务从列表、计数与搜索结果中隐藏（默认关闭，配置写入 `settings.json` 的 `hideSystemTasks`）。
  - **非管理员时的可见范围**：部分计划任务带有只允许管理员读取的 ACL（本机实测 14 个：AMD / ASUS / Edge / Google 更新器、OneDrive 管理员启动任务、`UCPD velocity` 等），普通权限下 `Get-ScheduledTask` / `schtasks /query` 会直接报 Access denied、列表里看不到，以管理员身份运行时才显示（本机登录任务 43 → 57）；设置面板里对此有说明。
- **旧版禁用区兼容**：上一版移入 `HKCU\Software\LiquidGlassStartup\Disabled` 的 Run 值和 `%APPDATA%\LiquidGlassStartup\Disabled\<folderId>__<文件名>` 的启动文件夹文件仍会列出（标记为旧版遗留，与现役同名的记录不重复显示）；启用会还原到原位置并清掉审批标记，移除会清理旧记录（文件夹备份只有文件，直接进回收站）并顺手清掉可能残留的 StartupApproved 记录。

### 管理员权限（按需 UAC 提权重启）

- 应用平时以普通权限运行；需要修改系统级项（HKLM 各项、公共启动文件夹、或非用户自有的计划任务）时弹出「需要管理员权限」确认框，确认后经 `Start-Process`/`ProcessStartInfo Verb=runas` 弹出 UAC 并以管理员身份**重启本应用**，新实例带 `--elevated --op=toggle|remove --id=<b64url> --enabled=0|1 --origin-user=<b64url>` 自动完成刚才的操作并提示结果；旧窗口在新实例启动后退出。
  - 打包运行时重启启动器 exe（`jpackage.app-path`）；开发运行（`gradlew run` / IDE）时用 `javaw.exe` + 现有 JVM 参数 + classpath + `app.liquidstartup.MainKt` 重启。
  - 用户取消 UAC → 提示「已取消管理员授权」并回弹开关；已提权时侧栏「本机」行显示「· 管理员」。
  - **跨账户提权**（标准用户输入另一个管理员凭据）：新实例的 HKCU / `%APPDATA%` 属于管理员账户，因此只允许操作系统级项（HKLM、公共启动文件夹、系统 RunOnce 的 HKLM 禁用区、计划任务）；原用户的个人启动项与旧版遗留项会被拒绝并提示，不会写进管理员的配置。
- 脚本用 `ProcessStartInfo{Verb='runas'}` 而不是 `Start-Process -Verb RunAs`（PS 5.1 后者会吞掉 Win32 错误码 1223，无法区分用户取消与失败）。

### 左下角设置、应用内壁纸与关于

- **左下角设置按钮**：固定在窗口左下角（侧栏收起时也可见；侧栏列表底部留 76dp，收起时列表底部也留 76dp）。按钮与弹层内所有控件都用从官方 `LiquidButton` 派生的 `LiquidPressable`：官方 `drawBackdrop` 的 `vibrancy + blur(2dp) + lens(12dp,24dp)` 折射、`InteractiveHighlight` 径向高光着色器、按下放大 4dp 并沿拖动方向拉伸、松手 spring 回弹；桌面端额外加 hover：弹簧放大 1.2% + 亮边增强 + 白色叠光（只在绘制 lambda 里读动画值，不逐帧重组）。
- **设置弹层**（`popoverGlass`：`RoundedRectangle(20dp)` + `vibrancy + blur(16dp) + lens(18dp,30dp,depthEffect)` + 1px 亮边 + 阴影 + 0.91 dialogFill；`AnimatedVisibility` 淡入 + 弹性上滑；点遮罩 / 再点按钮 / Esc 关闭）：
  - **软件内壁纸**：当前壁纸预览 + 状态（`跟随 Windows 桌面壁纸` / `本地图片 · custom.jpg`），`选择本地图片…`（原生图片文件对话框：png/jpg/jpeg/bmp/webp/gif，≤48MB）与 `恢复默认`。选中的图片复制到 `%LOCALAPPDATA%\LiquidGlassStartup\wallpaper\custom.<ext>`，选择写入 `%LOCALAPPDATA%\LiquidGlassStartup\settings.json`（临时文件 + 原子替换）；源文件被删 / 损坏会自动回退桌面壁纸。底层材质：本地壁纸 alpha 0.86 / blur 18dp / 压暗 0.30→0.46，系统壁纸 alpha 0.22 / blur 64dp / 压暗 0.80→0.90；三栏 tint 随壁纸可见强度插值（自选壁纸默认降到 0.70 / 0.68 / 0.80）。
  - **壁纸透明度**：官方玻璃滑块 `GlassSlider`（拖动实时预览、松手写盘；`settings.json` 的 `wallpaperOpacity` 0..1，缺省 `-1` = 未自定义）。滑块显示 0%–100%（0% 深色不透明、100% 壁纸清晰透出、玻璃最通透；系统壁纸默认 22%、本地壁纸默认 86%）。映射见设计一节：通透度 t = ((s−0.22)/0.78) 夹 0..1，同时驱动壁纸模糊/alpha、压暗渐变（`Material.kt`）与三栏玻璃 tint（`AppState.glassTint` → t=1 时 列表 0.30 / 详情 0.42 / 悬浮侧栏 0.26）。写盘失败会回滚到拖动前的值并 `settingsEpoch++` 让滑块弹回。
  - **个性化 · 自定义用户名**：`GlassTextField`（官方 `drawBackdrop` 玻璃输入框：vibrancy + blur 2dp + lens 8,14 + 亮边，聚焦时亮边变系统黄；整块玻璃面点击聚焦）+ `保存`（LiquidPressable，未改动时禁用；点玻璃输入框后回车也可提交，中文输入法下先回车上屏再回车/点保存）。最多 16 字，空 = 清除；存 `settings.json` 的 `ownerName`。设置后：侧栏「本机」显示「某某的电脑」（否则仍为 主机名 · 用户名）；**每次打开软件**（含提权重启的新实例）播放启动欢迎层「时段问候，某某」（如「下午好，某某」，随当前时段变化，见设计一节）；设置里显示提示「启动时播放随时段变化的粒子欢迎语（现在：「下午好，某某」），侧栏显示「某某的电脑」」。
  - **隐藏系统任务**：一个官方 `LiquidToggle`（轨道 64×28dp，采样弹层的组合 backdrop），开启后列表、侧栏计数、顶栏数量与搜索结果都排除带「微软」标记的计划任务（`\Microsoft\` 下的 Windows 组件与微软任务），只看第三方启动项；空列表/搜索无结果时提示「系统任务已隐藏，可在设置中恢复显示」。**默认开启**（`AppSettings.hideSystemTasks = true`）；`settings.json` 升到 `version: 2`：v1 旧配置一律迁移为隐藏（即使里面写着 `false`，那只是旧默认被顺手写盘），v2 才记住用户手动关闭的选择；写盘成功才生效，保存失败时 `settingsEpoch++` 让滑块弹回。切换壁纸（`settings.copy(...)`）不会覆盖这个开关。
  - **管理员权限**：普通权限时显示说明 + `申请管理员权限`（走同一 `DialogState.Elevate(op = null)` → UAC 重启；新实例只提示「已以管理员身份运行」）；已提权时显示「已以管理员身份运行」状态。说明文字注明「少数受系统保护的计划任务也只在管理员身份下可见」。
  - **页脚**：`fuck start` 左，`东东 · v0.1.5` 右。
- **关于对话框**：头部为「左侧应用图标（64dp）/ 右上软件名 `fuck start` / 右下小字 `东东 · v0.1.5`」，下面保留扫描位置、机制说明与旧版禁用区说明。版本号在 `AppInfo.VERSION` 与 `build.gradle.kts` 的 `version` / `packageVersion`（`appVersion`）保持一致；每次迭代依次递增（0.1.0 → … → 0.1.5）。
- **应用身份**：窗口标题、任务栏悬停 / Alt-Tab 预览、关于与设置页脚统一显示 `fuck start`；窗口/任务栏图标来自 `src/main/resources/icon.png`（`Window(icon=...)`，512×512），打包 exe/MSI 用 `src/main/resources/icon.ico`（`nativeDistributions.windows.iconFile`，7 帧 PNG 16–256）。**图标（v0.1.5）**：黑色超椭圆底直接沿用 `E:\midio2\Folia\Folia.exe` 的图标原像素（透明圆角/抗锯齿不变），原白色分段 F（4 块圆角积木）擦除后，用同样厚度的积木拼成居中的 T（顶横 128×40 / 竖干 43×78 / 底块 43×40，厚度 40–43px、缝 6–7px、圆角 4.5px、纯白）；预览见 `preview/icon-preview.png`。

### 其他交互

- **窗口拖动**：标题栏空白处按住拖动（双击最大化/还原）。拖动开始时用 `java.awt.MouseInfo` 记录光标屏幕逻辑坐标与窗口位置，每帧按屏幕位移绝对定位 —— 修复了旧实现把 Compose 物理像素 `dragAmount` 加到 AWT 逻辑坐标上、在 125%/150% 缩放下形成正反馈把窗口瞬间甩出屏幕外（表现为“一拖动就闪退”，进程其实还活着）的问题。
- **开关回弹**：`LiquidToggle` 增加 `revision` 并作为 `LaunchedEffect` key；`DetailPane` 传 `state.toggleEpoch` 并用 `key(item.id)` 隔离每一项的动画。取消提权对话框 / 取消 UAC / 操作失败时滑块会弹回真实状态（旧实现把回滚计数读在 `snapshotFlow` 的 block 里，返回值被等值去重吞掉，导致开关停在错误位置）。
- **打开文件位置**：改用 `SHOpenFolderAndSelectItems`（`reveal` 动作，路径走 base64 payload，空格/中文/逗号都安全）；文件不存在时回退打开父文件夹或提示。
- **自动刷新**：窗口重新获得焦点且空闲时静默重读系统状态（1.5s 节流；对话框打开/等待选择文件时不刷新）。
- **键盘**：`Esc` 依次关闭当前对话框 → 关闭设置弹层 → 清空搜索框；添加对话框里 `Enter` 提交；搜索框有内容时显示清除 ×。
- **健壮性细节**：刷新在忙碌时被忽略、`list` 结果带代际号（过期结果不会覆盖切换/移除后的新状态）；操作期间标题栏的新建/关于按钮不可用；异步发现需要管理员时若已有对话框打开，会提示“请先关闭当前窗口后重试”而不是覆盖用户输入；图标批次失败会在下次刷新重试；添加写入成功后若随后刷新失败，只提示“已添加，但刷新列表失败”，不会把已写入的项误报成添加失败；读取失败时列表/详情空态持续显示失败原因。
- **图标**：`startup.ps1` 的 `icons` 动作用 Windows Shell `IShellItemImageFactory`（`SIIGBF_ICONONLY`）一次批量取回全部 **96×96 原生图标**（预乘 alpha 的 BGRA DIB 解预乘后存 PNG，透明通道保留），失败才回退 32×32 `ExtractAssociatedIcon`；仍取不到就是灰字首字母（无底框）。列表右侧缩略图只画图标本身、不加底框/描边，`FilterQuality.High` 缩到 44dp。
- **顶栏图标**：新建（✎）、侧栏开关、＋ 添加、⟳ 刷新、打开启动文件夹、ⓘ 关于；列表列头的 ⋯ 切换排序（名称 / 来源）。

### 桥接与脚本协议

- 脚本正文内嵌在 jar 里；Kotlin 通过 `ProcessBuilder` 启动 `%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe`（32 位 JVM 在 64 位系统上自动走 `Sysnative`）`-NoProfile -NonInteractive -Command -`，把「`$Action='…'` + `$Payload='<base64(UTF-8(JSON))>'` + 脚本正文」整体 base64 后作为一行引导命令从**标准输入**喂进去执行：**不写临时脚本文件、不落盘**（提权后的进程不会执行用户可写目录里的脚本，也不受 `-File` 相关执行策略 / AppLocker 脚本规则限制），且不受 32,767 字符命令行限制；受限语言模式下引导命令先输出 `CLM`，Kotlin 给出明确报错。
- 输出为 UTF-8 TSV 行协议：
  - `list`：`I` 系统信息（是否管理员 / 用户 / 是否 64 位 / build / 语言模式 / 两个启动文件夹路径）· `S` 注册表值 · `A` StartupApproved 标记（b64 原始字节）· `D` 禁用区记录 · `T` 计划任务（22 列：路径 / 名称 / 启用 / 执行 / 参数 / 目录 / 登录用户 / 登录延迟 / 隐藏 / 其它触发器 / 作者 / 描述 / 运行级别 / 登录类型 / COM 类 / COM 数据 / 运行账户 / 状态 / 登录触发器 / 开机触发器 / 开机延迟；自由文本一律 base64）· `E` 单来源错误 · `DONE`。
  - 其他动作：`OK[<TAB>data]`、`CANCELLED`（UAC 取消）或 `ERR<TAB>[CODE<TAB>]b64(message)`，`CODE` 为 `NEED_ADMIN` / `NOT_FOUND` / `FAILED`；Kotlin 按错误码给出中文提示（不靠本地化文本匹配）。
  - 动作：`list`、`setApproval`、`deleteApproval`、`removeReg`（同时清掉同名禁用区遗留 token）、`disableRunOnce`、`enableRunOnce`（优先按精确 token 还原）、`deleteDisabled`（在 HKCU/HKLM 两个禁用区中查找）、`add`、`setTaskEnabled`、`trash`（只允许两个启动文件夹与旧版禁用区内的文件）、`reveal`、`open`（带路径分隔符时必须是已存在的文件夹）、`pickFile`、`resolveShortcut`、`elevate`、`icons`、`wallpaper`。
- 读线程 + `waitFor(timeout)` 修复了旧版“先阻塞读输出导致超时永不生效”的问题（默认 25s，`pickFile` 600s，`elevate` 300s）；输出行只去掉行尾 `\r`（不再 `trim()` 掉协议里的空尾列）；计划任务枚举失败会作为 `E` 行 / `ERR` 报出来而不是静默变空（`Get-ScheduledTask` 用 `-ErrorAction Stop`）；受限语言模式（ConstrainedLanguage）会明确报错而不是返回空列表；`$ProgressPreference='SilentlyContinue'` 抑制 CLIXML 进度噪声。

## 已验证

- `.\run.bat --args="--selftest"`（普通权限，脚本经 stdin 执行；开始与结束都会自愈式清理上次中断可能留下的测试残留）全部通过：
  - 注册表 Run：`add → disable`（值留在 Run 中、`disabledSince` 非空、StartupApproved 为 `03`）`→ enable`（`02`+清零、命令还原）`→ remove`（值删除且审批记录清理）。
  - RunOnce：`disable`（值移出 RunOnce、进入禁用区带 token）`→ enable`（原类型与命令还原）`→ remove`。
  - 旧版禁用区：写入旧格式 token → 列表识别为遗留项 → `enable` 还原到 HKCU Run 并清理 token/审批 → `remove`（审批记录一并清理）；旧版启动文件夹备份（只有文件、无注册表 token）：识别为遗留项 → `remove` 直接回收备份文件且不报错。
  - 启动文件夹：`disable`（文件保留原位、StartupApproved\StartupFolder 写 `03`）`→ enable → remove`（进回收站、审批记录清理）。
  - 计划任务：本机 43 个登录触发任务全部解析（含 17 个 COM 处理程序任务、隐藏任务、微软任务）；普通权限下验证 `NOT_FOUND` 错误分类；**任务创建/禁用/启用/删除只在管理员模式下运行**（Windows 要求管理员才能注册登录 / 开机触发任务），提权运行见下。
  - 自测结束后无残留：Run 仍 13 项、StartupApproved\Run 仍 22 条、RunOnce / 禁用区 / 启动文件夹均为原状、无测试任务。
- **2026-12-26 · test4 接手补验**：
  - 普通权限 `.\run.bat --args="--selftest"` 通过（60 项：34 启用 / 26 禁用 / 43 任务，`SELFTEST OK`）；`createDistributable` 在 test4 重建成功（8s → `build\compose\binaries\main\app\fuck start\fuck start.exe`），本轮未再启动验证。
  - 提权 selftest（`gradlew run --args="--selftest" --no-daemon`；复用普通权限的 Gradle daemon 会得到 `elevated=false`，必须 `--no-daemon`）在本机静默提权下跑到计划任务生命周期：**禁用成功**，但**重新启用时报「任务状态回读不一致」**——根因是 `Enable-ScheduledTask` 返回的对象不回显新状态（`Settings.Enabled` 仍是 `False`），旧脚本拿返回值做回读校验。已改为重新 `Get-ScheduledTask` 回读（带短重试与诊断信息）；按用户要求本轮未再复跑验证。
  - 提权时可见 57 个登录任务（307 个任务），普通权限 43 个（225 个）：差的 14 个是带管理员 ACL 的任务（AMD / ASUS / Edge / Google 更新器、OneDrive 管理员启动任务、`UCPD velocity` 等），非管理员 `schtasks /query` 直接报 Access is denied——Windows 权限边界，不是缺陷；设置面板已说明。
  - 新增「开机触发（BootTrigger）计划任务」与「隐藏系统任务」开关，并补充了 selftest 的开机任务用例：当时仅通过 `compileKotlin` 编译与 1 个精简审查 agent（无 high/medium 发现），**未跑 selftest / 截图 / 真实交互验证**；v0.1.1 已刷新 `preview/` 截图（主界面已含「开机时触发」分组与隐藏系统任务开关）。
- 界面截图验证（`preview/`）：主界面（60 项 = 17 个本机全部禁用的 Run/启动文件夹项 + 43 个登录任务，34 启用 / 26 禁用；左下角有设置按钮）、侧栏收起、设置弹层（壁纸预览 + 选择本地图片/恢复默认 + 管理员权限 + 页脚）、自定义本地壁纸效果（三栏透出暖色洗色 + 设置预览 `本地图片 · custom.jpg`）、已禁用注册表项详情（StartupApproved 0x03 + 禁用时间）、已禁用任务详情（登录时 · 任意用户 · 延迟 1 小时 + 其他触发器「每日」）、添加对话框、新关于页（左图标 / 右上 fuck start / 右下 东东 · v0.1.0）。
- 真实鼠标自动化（打包版 exe，125% 缩放）：标题栏拖动 100×50 像素 → 窗口位移精确 (100,50) 且进程存活，随后拖回精确回到 (298,106)；点击 HKLM 项 `SecurityHealth` 的开关 → 弹出「需要管理员权限」且开关已弹回关态，Esc 取消后保持关态、条目仍为「已禁用」；点「移除」→ 确认框 → 再点「移除」→ 正确切换为「移除它需要管理员权限」提权确认框；点击左下角设置按钮 → 弹层打开；点击「恢复默认」→ 切回系统壁纸、toast 提示、`settings.json` 写回 `system`；自定义亮色壁纸截图确认三栏可见壁纸洗色。设置弹层内控件改用组合 backdrop 后，收起侧栏时关闭按钮 / 恢复默认不再透出列表图标。
- exe 图标：从打包出的 `fuck start.exe` 提取的关联图标为新设计的玻璃开关图标。
- 打包产物验证：`createDistributable` 生成的 `main\app\fuck start\fuck start.exe` 与 `packageReleaseMsi` 生成的 release 版 exe 均脱离 Gradle/JDK 独立启动成功（路径含空格也正常；自动截图退出码 0，界面加载 60 项）；MSI 安装包 `fuck start-0.1.0.msi`（44.1 MB）已生成，未实际执行安装流程测试。
- 脚本动作单独验证：`resolveShortcut` 对真实的 `.lnk` 返回目标与参数；`list` 冷启动约 1.6s（含 225 个计划任务枚举）。
- **2026-12-26 · v0.1.1（悬浮侧栏之后的 4 项新要求）**：
  - 截图（`LG_SHOT`，已更新 `preview/`）：main（71 项 = 60 + 11 个仅开机触发任务；侧栏与列表同材质无缝衔接、卡片柔光边很淡；列表｜详情 1px 暗缝）、settings（壁纸透明度玻璃滑块 22% / 个性化玻璃输入框 + 保存 / 隐藏系统任务 / 管理员 / 页脚 v0.1.1）、welcome（`LG_DEMO=welcome` 成型画面「欢迎，东东」）、about（v0.1.1）、collapsed、settings-collapsed、disabled、task、settings-custom（自选壁纸 86%）。
  - 真实鼠标/键盘（dev 窗口，user32 注入）：点设置 → 拖「壁纸透明度」拇指 22%→100% → `settings.json` 写入 `wallpaperOpacity:1.0`、界面变通透；点玻璃输入框任意位置 → 黄框聚焦 + 输入 `DongDong`（修复：空值时 `BasicTextField` 核心文本节点只有光标宽，改成整块玻璃面 `clickable { focusRequester.requestFocus() }`）→ 点「保存」→ toast + 提示文案更新 + `ownerName` 落盘。（中文输入法下首次回车被 IME 上屏吃掉，需再点保存或再回车。）
  - 真实启动（预置 `ownerName:"东东"`）：窗口出现后约 0.5s 粒子从四周汇聚、约 1.5s 成型「欢迎，东东」并停留、约 2.8–3.3s 粒子散开 + 面纱抬起、约 4s 回到主界面且侧栏「本机」显示「东东的电脑」；测试后已还原用户 `settings.json`。
  - release 包（ProGuard）启动验证：发现 `optimize` 开启时 ProGuard 内联把 `WelcomeOverlayKt.WelcomeOverlay` 压出非法栈映射帧 → release 版启动抛 `VerifyError`；已在 `build.gradle.kts` 的 `buildTypes.release.proguard { optimize.set(false) }` 关闭优化（只 shrink），重打后 release exe 启动正常，欢迎层在 release 版同样正常播放（`LG_SHOT` + 真实启动截图）。
  - 覆盖安装（用户实操 + 事件日志）：0.1.0 MSI 覆盖旧版、0.1.1 MSI 升级 0.1.0、同版本 0.1.1 覆盖 0.1.1 均安装成功，卸载项 ProductCode 随之更新。
  - 精简审查 1 agent：无 high/medium；采纳 2 条 low（退场总时长 3.45→3.7s 让最慢粒子也散完；`wallpaperOpacity` 写盘改定点小数避免极小值变科学计数法）。未改的 low：焦点已在输入框时点击框内不能移动光标（核心文本节点只覆盖文字宽度）、保存失败与二次拖动并发的回滚竞态（需磁盘写失败）、`LG_DEMO=welcome` 下点击跳过无效（仅演示模式）。
- **2026-12-26 · v0.1.2（壁纸真透明）**：把壁纸透明度改成「真通透」映射（见设计一节：t=((s−0.22)/0.78)，t→1 时壁纸 blur→0/8dp、压暗→0/0.10、玻璃 tint→列表 0.30 / 详情 0.42 / 悬浮侧栏 0.26；t=0 与 v0.1.1 默认系统壁纸外观一致）。按用户要求只做 `compileKotlin` + 打包 0.1.2 MSI（release app 目录被运行中的 exe 锁住，改在临时副本目录构建后拷回），**未跑界面/截图验证**，透明度效果由用户自测。
- **2026-12-26 · v0.1.3（顶栏模糊不再糊分界线）**：用户反馈「二三栏目上方的高斯模糊把分界线也模糊了」——`ProgressiveBlurBar` 从 `contentBackdrop` 采样，1px 暗缝在里面被一起模糊。修复：`App.kt` ③a 在 `TitleBar` 之后补一条全高 1dp `Palette.seamDark` 覆盖在模糊之上（不参与 `contentBackdrop` 采样，位置随侧栏收起/展开在 `ListWidth` / `SidebarWidth + ListWidth` 之间切换）。一次 `LG_SHOT`（用户当期设置：自定义壁纸 + 透明度 100% + 用户名东东）放大核对：顶部模糊区里分界线是从窗口顶端直下的清晰直线；同时确认 100% 透明度下壁纸/液态玻璃观感正常。release MSI 未再跑交互验证。
- **2026-12-26 · v0.1.4（时段欢迎语 + 连续曲率圆角）**：① 欢迎语改为随时段变化 `welcomeGreeting(hour)`（早上好/上午好/中午好/下午好/晚上好/夜深了），设置提示同步显示当前时段示例；② 所有圆角矩形换成官方 `com.kyant.shapes.RoundedCornerStyle.Continuous`（`continuousRounded(radius)`：窗口 16 / 悬浮侧栏 20 / 对话框 16 / 设置弹层 20 / 列表行 10 / 侧栏行 8 / 壁纸预览与设置按钮 12 / 玻璃输入框 12·9；Capsule 与 CircleShape 不变）。`LG_SHOT` 两张核对：welcome 显示「下午好，东东」，settings 显示新提示文案与 v0.1.4；release MSI 在临时副本目录构建后拷回（用户运行中的 release exe 锁住 app 目录）。未跑交互验证。
- **2026-12-26 · v0.1.5（新图标 + 隐藏系统任务默认开启）**：① `AppSettings.hideSystemTasks` 默认 `true`，`settings.json` 升到 `version:2`（v1 旧文件一律迁移为隐藏；手动关闭后写 v2 记住）；② 新应用图标（Folia 底 + 白色分段 T）替换 `icon.png`（512）与 `icon.ico`（16/24/32/48/64/128/256 PNG 帧），从打包出的 release `fuck start.exe` 提取 256/48/32/16 图标核对为 T；`compileKotlin` 通过、`packageReleaseMsi` 正常打出 `fuck start-0.1.5.msi`（45.1 MB，16:32）。未跑界面/交互验证。
- **未在本机自动验证**（需要交互式 UAC / 会弹系统窗口；本机当前 UAC 为 `ConsentPromptBehaviorAdmin=0`，管理员会静默提权，所以「取消 UAC」与「跨账户」两条路径无法在本机自动触发）：`elevate` 提权重启全流程（同意 / 取消 / 跨账户提示）、`pickFile` 文件对话框（自动化点击时前台被其它窗口抢占未点中；代码与调研阶段验证过的 WinForms 对话框路径一致，自定义图片 filter 未实测）、`reveal` 打开资源管理器选中、HKLM 侧写入与任务切换的成功路径（本轮尝试自动化后中止，未完成）。

## 开发开关（环境变量与命令行）

- `LG_SHOT=<png 路径>`：启动后自动截取窗口并退出（用 `--no-daemon` 运行以保证环境变量传入，例如 `$env:LG_SHOT="$env:TEMP\shot.png"; .\run.bat`）。
- `LG_DEMO=modal|about|collapsed|disabled|task|settings|settings-collapsed|machine|welcome`：截图前打开添加对话框 / 关于对话框 / 收起侧栏 / 选中第一个已禁用的注册表项 / 选中第一个已禁用的计划任务（登录或开机）/ 打开设置弹层 / 收起侧栏并打开设置弹层 / 选中第一个需要管理员权限的系统级注册表项 / 停在欢迎层粒子文字的成型画面（当前时段问候如「下午好，东东」，不自动退场）。
- 命令行（由提权重启自动传入，一般无需手动指定）：`--elevated`、`--op=toggle|remove`、`--id=<base64url>`、`--enabled=0|1`、`--origin-user=<base64url>`、`--origin-pid=<pid>`。
- `--selftest`：运行自测后退出（不启动界面）。
