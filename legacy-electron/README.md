# 启动项 · Liquid Glass 自启动管理框架

复刻 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Backdrop）的液态玻璃渲染管线，用 **Electron + WebGL2** 实现的 Windows 桌面框架。当前内置一个 macOS「备忘录」风格的三栏骨架，以及一个真实可用的「Windows 自启动管理」示例页面。

```
npm install
npm start
```

## 目录结构

```
electron/
  main.cjs        主进程：无边框透明窗口、IPC（启动项 / 图标 / 壁纸 / 窗口控制）
  preload.cjs     contextBridge 暴露 window.lg API
  startup.cjs     Windows 启动项读写（注册表 Run ×3 + 启动文件夹 ×2 + 禁用区）
  startup.ps1     注册表底层操作（.NET Registry API，UTF-8 JSON 输出）
src/
  index.html      三栏布局骨架
  app.js          应用逻辑（列表 / 详情 / 对话框 / 场景切换）
  glass/
    shaders.js    GLSL ES 3.00 着色器（移植自 Backdrop 的 AGSL 着色器）
    params.js     玻璃参数模型 + 预设
    engine.js     GlassEngine：场景 FBO + mip 模糊链 + 逐元素玻璃合成
  ui/
    switch.js     LiquidSwitch（移植自示例 LiquidToggle：磨砂白滑块 ⇄ 按压色散液态玻璃）
    modal.js      玻璃对话框
  styles/
    glass.css     框架基础样式（[data-glass] 保持透明，形状由 border-radius 决定）
    app.css       应用样式
```

## 液态玻璃框架用法

画布放在页面最底层，任意 DOM 元素加上 `data-glass` 即成为玻璃表面：位置取 DOM 矩形，圆角取 `computedStyle.borderRadius`，内容（文字/按钮）照常写在 DOM 里。

```html
<canvas id="glass-canvas"></canvas>          <!-- 固定全屏、z-index: 0、pointer-events: none -->
<aside class="panel" data-glass="panel"> ... </aside>
<button class="lg-btn" data-glass="button" data-interactive>添加</button>
```

```js
import { GlassEngine } from './glass/engine.js';
const engine = new GlassEngine(document.querySelector('#glass-canvas'), { dprCap: 2 });
engine.start();
await engine.setWallpaper(dataUrl);   // 背景：桌面壁纸 / 任意图片
engine.setSceneMode('aurora');        // 或内置流动极光场景
engine.setParams(el, { tint: 'rgba(48,209,88,0.3)', refraction: 30 }); // 运行时给单个表面调参
engine.refresh();                     // data-* 属性变动后手动刷新（默认有 MutationObserver）
```

### 预设 `data-glass="panel | pill | button | clear | none"`

### 属性（同时可作 `setParams` 的键）

| 属性 | 对应 Backdrop | 说明 |
| --- | --- | --- |
| `data-blur` | `blur(radius)` | 背景模糊半径（css px，mip 链 + 5 采样） |
| `data-refraction-height` / `data-refraction` | `lens(height, amount)` | 边缘折射带高度 / 边缘最大位移 |
| `data-depth` | `lens(depthEffect=true)` | 叠加向中心的深度弯曲 |
| `data-dispersion` | `lens(chromaticAberration=true)` | 7 采样色散（边缘彩虹） |
| `data-saturation` `data-brightness` `data-contrast` | `vibrancy()` / `colorControls()` | 默认饱和度 1.5 |
| `data-tint` | `onDrawSurface { drawRect }` | 玻璃表面染色（任意 CSS 颜色） |
| `data-spec` `data-ambient` `data-highlight-width` `data-highlight-falloff` `data-highlight-angle` | `HighlightStyle.Default / Ambient` | 高光描边（加色）+ 环境白边（SrcOver） |
| `data-inner-shadow` `-radius` `-x` `-y` | `InnerShadow` | 内阴影 |
| `data-shadow` `-radius` `-x` `-y` | `Shadow` | 外投影（在玻璃外由同一 quad 绘制） |
| `data-opacity` | `layer.alpha` | 整体透明度 |
| `data-interactive` | 按压弹簧 | 按下时折射增强、模糊融化、开启色散 + CSS `scale(1.05)` |

### 着色器映射（shaders.js）

- `sdRoundedRect / radiusAt / gradSdRoundedRect / circleMap`：与 Backdrop `Shaders.kt` 的 `RoundedRectSDF` 相同
- 折射：`insideDist < refractionHeight` 时 `d = circleMap(1 - insideDist / h) * amount`，沿 SDF 梯度采样 `css - d * grad`
- 色散：与 `RoundedRectRefractionWithDispersionShaderString` 相同的 7 个采样点与通道权重
- 高光：`intensity = pow(abs(dot(grad, normal(angle))), falloff)`，`Default` 走 Plus 加色，`Ambient` 只取 `step(0, d)` 一侧
- 外阴影：`exp(-(sd²)/(r²·0.30))²`

### 合成模型（engine.js）

- 场景先渲染到 layer 0（带 mip 链，模糊 = `textureLod` + 5 采样），随后每个 `[data-glass]` 元素按 DOM 顺序绘制：先把当前合成层 blit 到另一张 layer，再以该层为背景画玻璃，最后 `generateMipmap`——等价于 Backdrop 的 `LayerBackdrop` / `CombinedBackdrop`。因此**后声明的玻璃会折射/模糊先声明的玻璃**（例如开关滑块折射轨道、详情页按钮折射面板）。
- 写入 FBO 时顶点着色器用 `uFlipY = -1`（纹理第 0 行 = 屏幕顶部），最终合成到画布时 `uFlipY = +1`。
- 画布在 DOM 之下，所以玻璃表面本身不要再设 CSS 背景色（保持透明，只写布局和 `border-radius`）；DOM 文字/图标正常叠在玻璃之上。
- 需要模糊 DOM 内容（如模态框盖住后面的文字）时，玻璃采样不到 DOM 层，用 CSS `backdrop-filter` 磨砂即可（见 `app.css` 的 `.modal-panel`）。

## 自启动管理

扫描的启动位置：

| 来源 id | 位置 |
| --- | --- |
| `hkcu-run` | `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` |
| `hklm-run` | `HKLM\Software\Microsoft\Windows\CurrentVersion\Run` |
| `hklm-run32` | `HKLM\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Run` |
| `startup-user` | `%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup` |
| `startup-common` | `%ProgramData%\Microsoft\Windows\Start Menu\Programs\Startup` |

- **禁用**：注册表值连同元数据（原位置 / 类型）以 base64url token 为名移入 `HKCU\Software\LiquidGlassStartup\Disabled`；启动文件夹的文件移入 `%APPDATA%\LiquidGlassStartup\Disabled\<folderId>__<filename>`。启用即原路还原。
- **移除**：注册表值删除；启动文件夹文件 `shell.trashItem` 进回收站。
- **添加**：写入 HKCU Run（`REG_SZ`）。
- 修改 HKLM 或公共启动文件夹需要管理员权限，失败时返回中文提示。

`window.lg`（preload.cjs）API：`startup.list / setEnabled / remove / add / openLocation / icon`、`scene.getWallpaper / pickImage`、`window.minimize / toggleMaximize / close / onState`、`system.info`。所有 invoke 统一返回 `{ ok, data | error }`。
