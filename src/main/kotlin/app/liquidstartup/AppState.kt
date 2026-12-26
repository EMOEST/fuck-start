package app.liquidstartup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import app.liquidstartup.scene.decodeImage
import app.liquidstartup.settings.AppSettings
import app.liquidstartup.settings.SettingsStore
import app.liquidstartup.startup.ElevationCancelledException
import app.liquidstartup.startup.Kind
import app.liquidstartup.startup.LaunchArgs
import app.liquidstartup.startup.ListResult
import app.liquidstartup.startup.PendingOp
import app.liquidstartup.startup.SOURCE_LABELS
import app.liquidstartup.startup.StartupException
import app.liquidstartup.startup.StartupItem
import app.liquidstartup.startup.StartupRepository
import app.liquidstartup.startup.SystemInfo
import app.liquidstartup.startup.USER_SCOPE_SOURCES
import app.liquidstartup.startup.buildElevatePayload
import app.liquidstartup.startup.removeNeedsAdmin
import app.liquidstartup.startup.sourceLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Filter {
    data object All : Filter
    data object Enabled : Filter
    data object Disabled : Filter
    data class Source(val id: String) : Filter
}

data class ToastMsg(val id: Long, val text: String, val error: Boolean = false)

sealed interface DialogState {
    data class Add(val name: String = "", val command: String = "", val error: String? = null) : DialogState
    data class ConfirmRemove(val item: StartupItem) : DialogState
    data class Elevate(val op: PendingOp?, val message: String) : DialogState
    data object About : DialogState
}

data class Counts(val total: Int, val enabled: Int, val disabled: Int, val bySource: Map<String, Int>)

class AppState(private val scope: CoroutineScope, private val launch: LaunchArgs = LaunchArgs()) {

    var items by mutableStateOf<List<StartupItem>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    var filter by mutableStateOf<Filter>(Filter.All)
    var search by mutableStateOf("")
    var selectedId by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set
    var toasts by mutableStateOf<List<ToastMsg>>(emptyList()); private set
    var dialog by mutableStateOf<DialogState?>(null)
    var sidebarVisible by mutableStateOf(true)
    var sortBySource by mutableStateOf(false); private set
    var wallpaperBitmap by mutableStateOf<ImageBitmap?>(null); private set
    /** 应用设置（目前只有应用内壁纸）与设置面板开关 */
    var settings by mutableStateOf(AppSettings()); private set
    var settingsOpen by mutableStateOf(false); private set
    /** 设置项保存失败时的回滚计数（作为 LiquidToggle 的 revision，让开关弹回真实状态） */
    var settingsEpoch by mutableStateOf(0); private set
    /** 是否正在使用本地图片作为应用内壁纸（未设置时为跟随 Windows 桌面壁纸） */
    var customWallpaperActive by mutableStateOf(false); private set
    /** 失败回滚计数：变化时详情页重组并作为 revision 传给 LiquidToggle，强制滑块弹回真实状态 */
    var toggleEpoch by mutableStateOf(0); private set
    /** 最近一次 list 返回的系统信息（是否管理员、启动文件夹路径等） */
    var info by mutableStateOf(SystemInfo()); private set
    /** 提权新实例已启动，旧窗口应退出 */
    var exiting by mutableStateOf(false); private set
    /** 正在等待文件选择框返回 */
    var picking by mutableStateOf(false); private set
    /** 最近一次读取列表失败的原因（列表为空时在界面里持续显示，而不是只靠会消失的 toast） */
    var loadError by mutableStateOf<String?>(null); private set
    /** 启动欢迎层要显示的名字（自定义用户名非空时在 init 里设置）；null = 不显示 */
    var welcomeName by mutableStateOf<String?>(null); private set
    /** 点击欢迎层 → 立即进入丝滑退场 */
    var welcomeSkip by mutableStateOf(false); private set
    /** 仅用于 LG_DEMO=welcome 截图：保持欢迎层成型后的画面，不自动退场 */
    var welcomeHold by mutableStateOf(false); private set

    val userName: String = System.getProperty("user.name") ?: ""
    val hostName: String = System.getenv("COMPUTERNAME") ?: ""

    val icons = mutableStateMapOf<String, ImageBitmap>()
    private val iconRequested = HashSet<String>()
    private var toastSeq = 0L
    private var lastPickDir: String? = null
    private var lastImagePickDir: String? = null
    private var systemWallpaper: ImageBitmap? = null
    private var lastReloadNanos = 0L
    private var autoRefreshing = false
    /** 拖动壁纸透明度滑块前的设置快照（写盘失败时回滚用） */
    private var opacityBeforeEdit: AppSettings? = null
    /** 代际号：任何新一次 list 或变更操作都会 +1，过期 list 的结果直接被丢弃，避免乱序覆盖 */
    private var stateGen = 0L

    /** 开启了「隐藏系统任务」时，列表、计数与选中项都只按可见项计算（微软 / Windows 组件的计划任务不参与） */
    private val visibleItems: List<StartupItem>
        get() = if (settings.hideSystemTasks) items.filter { it.task?.isMicrosoftTask != true } else items

    /** 当前因「隐藏系统任务」被隐藏的条目数（用于空状态提示） */
    val hiddenSystemTaskCount: Int
        get() = if (settings.hideSystemTasks) items.count { it.task?.isMicrosoftTask == true } else 0

    val counts: Counts
        get() {
            var en = 0
            val by = HashMap<String, Int>()
            val list = visibleItems
            for (it in list) {
                if (it.enabled) en++
                by[it.source] = (by[it.source] ?: 0) + 1
            }
            return Counts(list.size, en, list.size - en, by)
        }

    val filteredItems: List<StartupItem>
        get() {
            val q = search.trim().lowercase()
            val list = visibleItems.filter { it ->
                val okFilter = when (val f = filter) {
                    Filter.All -> true
                    Filter.Enabled -> it.enabled
                    Filter.Disabled -> !it.enabled
                    is Filter.Source -> it.source == f.id
                }
                if (!okFilter) return@filter false
                if (q.isEmpty()) true else haystack(it).contains(q)
            }
            if (!sortBySource) return list
            val order = SOURCE_LABELS.keys.toList()
            return list.sortedWith(compareBy({ order.indexOf(it.source) }, { it.name.lowercase() }))
        }

    private fun haystack(it: StartupItem): String = buildString {
        append(it.name).append(' ').append(it.command).append(' ').append(it.location).append(' ').append(it.sourceLabel)
        it.task?.let { t ->
            append(' ').append(t.taskPath).append(' ').append(t.taskName).append(' ').append(t.author).append(' ').append(t.description)
        }
    }.lowercase()

    val selectedItem: StartupItem? get() = items.firstOrNull { it.id == selectedId }

    // ------------------------------------------------------------------ lifecycle

    suspend fun init() {
        settings = withContext(Dispatchers.IO) { SettingsStore.load() }
        // 自定义用户名已设置时，软件一打开就播放粒子欢迎语（背景材质/列表继续在后面加载）
        settings.ownerName.trim().takeIf { it.isNotEmpty() }?.let { welcomeName = it }
        if (!loadCustomWallpaperFromSettings()) {
            // 没有本地壁纸，或配置的本地文件已缺失/损坏：回退到系统桌面壁纸（系统壁纸按需加载，不阻塞自选壁纸用户）
            if (settings.wallpaper != "system") {
                settings = settings.copy(wallpaper = "system")
                withContext(Dispatchers.IO) {
                    SettingsStore.save(settings)
                    SettingsStore.clearCustomWallpapers()
                }
            }
            systemWallpaper = loadSystemWallpaper()
            wallpaperBitmap = systemWallpaper
            customWallpaperActive = false
        }
        reload(initial = true)
        handleLaunch()
    }

    private suspend fun loadSystemWallpaper(): ImageBitmap? {
        val path = runCatching { withContext(Dispatchers.IO) { StartupRepository.wallpaperPath() } }.getOrNull() ?: return null
        return withContext(Dispatchers.IO) { runCatching { decodeImage(File(path).readBytes()) }.getOrNull() }
    }

    /** 配置了本地壁纸且能读到时启用并返回 true；否则返回 false（由调用方回退桌面壁纸） */
    private suspend fun loadCustomWallpaperFromSettings(): Boolean {
        val customName = settings.customFileName ?: return false
        val bytes = withContext(Dispatchers.IO) { runCatching { SettingsStore.customFile(customName).readBytes() }.getOrNull() } ?: return false
        val bmp = withContext(Dispatchers.IO) { runCatching { decodeImage(bytes) }.getOrNull() } ?: return false
        wallpaperBitmap = bmp
        customWallpaperActive = true
        return true
    }

    private suspend fun reload(initial: Boolean = false, manual: Boolean = false) {
        val gen = ++stateGen
        try {
            val res = StartupRepository.list()
            if (gen != stateGen) return
            applyList(res)
            if (manual) toast("已刷新，共 ${visibleItems.size} 个启动项")
            if (initial && res.errors.isNotEmpty()) toast("部分启动项读取失败：" + res.errors.first(), error = true)
        } catch (e: Throwable) {
            if (gen != stateGen) return
            loaded = true
            loadError = e.message ?: e.toString()
            toast("读取启动项失败：${e.message ?: e}", error = true)
        }
    }

    private fun applyList(res: ListResult) {
        info = res.info ?: info
        items = res.items
        loaded = true
        loadError = null
        lastReloadNanos = System.nanoTime()
        ensureSelection()
        preloadIcons(items)
    }

    /** 提权后的新实例：核对身份、执行挂起操作 */
    private suspend fun handleLaunch() {
        val origin = launch.originUser
        val crossAccount = !origin.isNullOrBlank() && !origin.equals(info.user, ignoreCase = true)
        if (launch.elevatedRequested || launch.op != null) {
            if (info.elevated) {
                if (crossAccount) {
                    toast("当前以管理员账户 ${info.user} 运行，显示的是该账户的启动项", error = true)
                } else if (launch.op == null) {
                    toast("已以管理员身份运行")
                }
            }
        }
        val op = launch.op ?: return
        val id = launch.itemId ?: return
        val target = items.firstOrNull { it.id == id }
        if (target == null) {
            toast("启动项已不存在，可能已被其他程序修改", error = true)
            return
        }
        // 跨账户提权时新实例的 HKCU / %APPDATA% 属于管理员账户：个人启动项与旧版遗留项不能在这里操作
        if (crossAccount && (target.source in USER_SCOPE_SOURCES || target.legacy)) {
            toast("已切换为管理员账户，无法修改原用户的个人启动项", error = true)
            return
        }
        stateGen++
        busy = true
        try {
            when (op) {
                "toggle" -> {
                    val next = launch.enabled ?: !target.enabled
                    StartupRepository.setEnabled(target, next)
                    toast(if (next) "已启用「${target.name}」" else "已禁用「${target.name}」")
                }
                "remove" -> {
                    StartupRepository.remove(target)
                    toast("已移除「${target.name}」")
                }
            }
            reload()
        } catch (e: StartupException) {
            toast(e.message ?: "操作失败", error = true)
            toggleEpoch++
        } catch (e: Throwable) {
            toast(e.message ?: "操作失败", error = true)
            toggleEpoch++
        } finally {
            busy = false
        }
    }

    fun refresh(initial: Boolean = false, manual: Boolean = false) {
        if (busy) return
        scope.launch { reload(initial, manual) }
    }

    /** 窗口重新获得焦点时静默刷新（跳过忙碌/对话框/刚刷新过的情况） */
    fun onWindowActivated() {
        if (!loaded || busy || picking || exiting || dialog != null || autoRefreshing) return
        if (System.nanoTime() - lastReloadNanos < 1_500_000_000L) return
        autoRefreshing = true
        scope.launch {
            try {
                reload()
            } finally {
                autoRefreshing = false
            }
        }
    }

    fun toggleSort() {
        sortBySource = !sortBySource
        toast(if (sortBySource) "已按来源排序" else "已按名称排序")
    }

    fun chooseFilter(f: Filter) {
        filter = f
        ensureSelection()
    }

    fun changeSearch(q: String) {
        search = q
        ensureSelection()
    }

    fun ensureSelection() {
        val visible = filteredItems
        if (visible.none { it.id == selectedId }) selectedId = visible.firstOrNull()?.id
    }

    // ------------------------------------------------------------------ settings & wallpaper

    fun openSettings() {
        settingsOpen = true
    }

    fun closeSettings() {
        settingsOpen = false
    }

    /** 切换「隐藏系统任务」：写盘成功才生效；失败时 settingsEpoch++ 让开关弹回原状态 */
    fun setHideSystemTasks(hide: Boolean) {
        if (settings.hideSystemTasks == hide) return
        if (busy || picking) {
            settingsEpoch++
            return
        }
        scope.launch {
            val next = settings.copy(hideSystemTasks = hide)
            val saved = withContext(Dispatchers.IO) { SettingsStore.save(next) }
            if (saved) {
                settings = next
                ensureSelection()
                toast(if (hide) "已隐藏 Windows 系统任务" else "已显示全部启动项")
            } else {
                toast("保存设置失败，请检查磁盘空间或文件权限", error = true)
                settingsEpoch++
            }
        }
    }

    /** 只申请管理员权限（无挂起操作）：重启为管理员后只提示「已以管理员身份运行」 */
    fun requestElevateOnly() {
        if (busy) return
        if (info.elevated) {
            toast("当前已以管理员身份运行")
            return
        }
        if (dialog != null) {
            toast("请先关闭当前窗口后重试", error = true)
            return
        }
        dialog = DialogState.Elevate(null, "当前以普通权限运行，无法修改系统级启动项、公共启动文件夹和计划任务。")
    }

    // ------------------------------------------------------------------ welcome overlay

    /** 点击欢迎层：跳过等待，直接进入退场动画（丝滑散开） */
    fun skipWelcome() {
        welcomeSkip = true
    }

    /** 欢迎层动画播完（或退场结束）后移除 */
    fun dismissWelcome() {
        welcomeName = null
        welcomeSkip = false
        welcomeHold = false
    }

    /** LG_DEMO=welcome：直接展示欢迎层并停留在成型画面（不写设置） */
    fun previewWelcome(name: String) {
        welcomeHold = true
        welcomeSkip = false
        welcomeName = name
    }

    /** 保存自定义用户名（空 = 清除）：写盘成功才生效；侧栏「本机」显示「名字的电脑」，启动时显示「欢迎，名字」 */
    fun saveOwnerName(raw: String) {
        val name = raw.trim().take(16)
        if (name == settings.ownerName) return
        scope.launch {
            val next = settings.copy(ownerName = name)
            val saved = withContext(Dispatchers.IO) { SettingsStore.save(next) }
            if (saved) {
                settings = next
                toast(if (name.isEmpty()) "已清除自定义用户名" else "已保存用户名「$name」")
            } else {
                toast("保存设置失败，请检查磁盘空间或文件权限", error = true)
                settingsEpoch++
            }
        }
    }

    // ------------------------------------------------------------------ wallpaper opacity

    /**
     * 壁纸可见强度 0..1：设置里可自定义；未自定义时按壁纸模式取默认（本地壁纸 0.86 / 系统壁纸 0.22）。
     * 同时驱动底层材质（壁纸 alpha、压暗渐变）与三栏玻璃的 tint。
     */
    val wallpaperOpacity: Float
        get() = settings.effectiveWallpaperOpacity(customWallpaperActive)

    /** 拖动滑块开始：记下当前设置，便于写盘失败时回滚 */
    fun beginWallpaperOpacityEdit() {
        if (opacityBeforeEdit == null) opacityBeforeEdit = settings
    }

    /** 拖动中：只改内存里的设置实时预览（底层材质与玻璃 tint 跟着变） */
    fun previewWallpaperOpacity(v: Float) {
        if (opacityBeforeEdit == null) opacityBeforeEdit = settings
        settings = settings.copy(wallpaperOpacity = v.coerceIn(0f, 1f))
    }

    /** 松手（或点击轨道跳转）后写盘；失败回滚到拖动前的值并让滑块弹回（settingsEpoch++） */
    fun commitWallpaperOpacity() {
        val before = opacityBeforeEdit ?: return
        opacityBeforeEdit = null
        val target = settings
        if (target.wallpaperOpacity == before.wallpaperOpacity) return
        scope.launch {
            val saved = withContext(Dispatchers.IO) { SettingsStore.save(target) }
            if (!saved) {
                settings = before
                toast("保存设置失败，请检查磁盘空间或文件权限", error = true)
                settingsEpoch++
            }
        }
    }

    /**
     * 壁纸透明度 → 通透度 t（0..1）：s ≤ 0.22（系统壁纸默认）保持原来的深色基线；s = 1 完全通透
     * （壁纸清晰透出、三栏玻璃 tint 大幅降低，模糊/折射才看得出来）。
     */
    val glassTransparency: Float
        get() = ((wallpaperOpacity - 0.22f) / 0.78f).coerceIn(0f, 1f)

    /** 由壁纸透明度推算三栏玻璃 tint：t=0 为原来的深色基线，t=1 降到 translucentAlpha（很透，真实透出壁纸） */
    fun glassTint(base: Color, translucentAlpha: Float): Color {
        val t = glassTransparency
        return base.copy(alpha = base.alpha + (translucentAlpha - base.alpha) * t)
    }

    /** 设置面板里显示的百分比文本：0% 深色不透明 / 100% 壁纸完全透出 */
    val wallpaperOpacityPercent: Int
        get() = (wallpaperOpacity.coerceIn(0f, 1f) * 100f + 0.5f).toInt()

    val wallpaperSummary: String
        get() = if (customWallpaperActive) "本地图片 · ${settings.customFileName ?: ""}" else "跟随 Windows 桌面壁纸"

    fun pickWallpaper() {
        if (picking || busy) return
        picking = true
        scope.launch {
            try {
                val initDir = lastImagePickDir ?: File(System.getProperty("user.home"), "Pictures").takeIf { it.isDirectory }?.absolutePath
                val path = StartupRepository.pickImage(initDir) ?: return@launch
                lastImagePickDir = File(path).parent
                val source = File(path)
                val len = withContext(Dispatchers.IO) { source.length() }
                if (len <= 0L) throw StartupException("图片文件为空")
                if (len > 48L * 1024 * 1024) throw StartupException("图片太大（超过 48 MB），请换一张小一点的图片")
                val dims = withContext(Dispatchers.IO) { imageDimensions(source) }
                if (dims != null && dims.first.toLong() * dims.second > 40_000_000L) {
                    throw StartupException("图片分辨率过大（${dims.first}×${dims.second}），请换一张小一点的图片")
                }
                val bytes = withContext(Dispatchers.IO) { source.readBytes() }
                val bmp = withContext(Dispatchers.IO) { runCatching { decodeImage(bytes) }.getOrNull() }
                    ?: throw StartupException("无法读取该图片文件")
                val name = withContext(Dispatchers.IO) { SettingsStore.saveCustomWallpaper(bytes, source.extension) }
                val next = settings.copy(wallpaper = "custom:$name")
                val saved = withContext(Dispatchers.IO) { SettingsStore.save(next) }
                if (!saved) throw StartupException("保存设置失败，请检查磁盘空间或文件权限")
                settings = next
                wallpaperBitmap = bmp
                customWallpaperActive = true
                toast("已应用本地壁纸")
            } catch (e: Throwable) {
                toast(e.message ?: "选择图片失败", error = true)
            } finally {
                picking = false
            }
        }
    }

    fun restoreSystemWallpaper() {
        if (busy || picking || !customWallpaperActive) return
        scope.launch {
            val next = settings.copy(wallpaper = "system")
            val saved = withContext(Dispatchers.IO) { SettingsStore.save(next) }
            if (!saved) {
                toast("保存设置失败，无法切回桌面壁纸", error = true)
                return@launch
            }
            settings = next
            withContext(Dispatchers.IO) { SettingsStore.clearCustomWallpapers() }
            if (systemWallpaper == null) systemWallpaper = loadSystemWallpaper()
            wallpaperBitmap = systemWallpaper
            customWallpaperActive = false
            toast("已恢复跟随桌面壁纸")
        }
    }

    /** 读图片头拿尺寸（不解码像素），用于在读取/解码前拒绝超大分辨率图片；不支持的格式返回 null */
    private fun imageDimensions(f: File): Pair<Int, Int>? = runCatching {
        javax.imageio.ImageIO.createImageInputStream(f).use { stream ->
            if (stream == null) return@runCatching null
            val readers = javax.imageio.ImageIO.getImageReaders(stream)
            if (!readers.hasNext()) return@runCatching null
            val reader = readers.next()
            try {
                reader.input = stream
                reader.getWidth(0) to reader.getHeight(0)
            } finally {
                reader.dispose()
            }
        }
    }.getOrNull()

    // ------------------------------------------------------------------ actions

    fun toast(text: String, error: Boolean = false) {
        val id = ++toastSeq
        toasts = toasts + ToastMsg(id, text, error)
    }

    fun dismissToast(id: Long) {
        toasts = toasts.filter { it.id != id }
    }

    private fun requestElevate(op: PendingOp, item: StartupItem) {
        stateGen++
        toggleEpoch++
        if (dialog != null) {
            toast("该操作需要管理员权限，请先关闭当前窗口后重试", error = true)
            return
        }
        val verb = if (op is PendingOp.Remove) "移除" else "修改"
        val what = if (item.kind == Kind.Task) "计划任务" else "系统级启动项"
        dialog = DialogState.Elevate(op, "「${item.name}」是${what}，${verb}它需要管理员权限。")
    }

    fun toggle(item: StartupItem, next: Boolean) {
        if (busy) {
            // 上一个操作还在进行：让开关立即回到真实状态，而不是停在刚点下去的位置
            toggleEpoch++
            return
        }
        val fresh = items.firstOrNull { it.id == item.id } ?: item
        if (fresh.enabled == next) return
        stateGen++
        if (!info.elevated && fresh.adminRequired) {
            requestElevate(PendingOp.Toggle(fresh.id, next, fresh.name), fresh)
            return
        }
        busy = true
        scope.launch {
            try {
                StartupRepository.setEnabled(fresh, next)
                toast(if (next) "已启用「${fresh.name}」" else "已禁用「${fresh.name}」")
                reload()
            } catch (e: StartupException) {
                if (e.code == "NEED_ADMIN" && !info.elevated) {
                    requestElevate(PendingOp.Toggle(fresh.id, next, fresh.name), fresh)
                } else {
                    toast(e.message ?: "操作失败", error = true)
                    toggleEpoch++
                }
            } catch (e: Throwable) {
                toast(e.message ?: "操作失败", error = true)
                toggleEpoch++
            } finally {
                busy = false
            }
        }
    }

    fun confirmElevate() {
        val dlg = dialog as? DialogState.Elevate ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val originUser = info.user.ifBlank {
                    listOfNotNull(System.getenv("USERDOMAIN"), System.getenv("USERNAME")).joinToString("\\")
                }
                val payload = buildElevatePayload(dlg.op, originUser, ProcessHandle.current().pid(), System.getProperty("user.dir"))
                StartupRepository.elevate(payload)
                dialog = null
                exiting = true
            } catch (e: ElevationCancelledException) {
                dialog = null
                toast("已取消管理员授权")
                toggleEpoch++
            } catch (e: Throwable) {
                dialog = null
                toast(e.message ?: "无法以管理员身份启动", error = true)
                toggleEpoch++
            } finally {
                busy = false
            }
        }
    }

    fun submitAdd(name: String, command: String) {
        val n = name.trim()
        val c = command.trim()
        if (n.isEmpty() || c.isEmpty()) {
            dialog = DialogState.Add(name, command, "请填写名称和命令")
            return
        }
        if (busy) return
        stateGen++
        busy = true
        scope.launch {
            try {
                val id = StartupRepository.add(n, c)
                toast("已添加「$n」")
                dialog = null
                filter = Filter.All
                search = ""
                selectedId = id
                try {
                    val gen = ++stateGen
                    val res = StartupRepository.list()
                    if (gen == stateGen) {
                        applyList(res)
                        selectedId = id
                    }
                } catch (e2: Throwable) {
                    toast("已添加，但刷新列表失败：${e2.message ?: e2}", error = true)
                }
            } catch (e: Throwable) {
                dialog = DialogState.Add(name, command, e.message ?: "添加失败")
            } finally {
                busy = false
            }
        }
    }

    fun pickProgram() {
        if (picking || busy) return
        if (dialog !is DialogState.Add) return
        picking = true
        scope.launch {
            try {
                val path = StartupRepository.pickExecutable(lastPickDir)
                if (path != null) {
                    lastPickDir = File(path).parent
                    val command = StartupRepository.commandForPickedFile(path)
                    val suggested = File(path).nameWithoutExtension
                    val cur = dialog as? DialogState.Add ?: return@launch
                    dialog = cur.copy(name = cur.name.ifBlank { suggested }, command = command, error = null)
                }
            } catch (e: Throwable) {
                val cur = dialog as? DialogState.Add
                if (cur != null) dialog = cur.copy(error = e.message ?: "选择文件失败")
                else toast(e.message ?: "选择文件失败", error = true)
            } finally {
                picking = false
            }
        }
    }

    fun remove(item: StartupItem) {
        if (busy || item.kind == Kind.Task) return
        val fresh = items.firstOrNull { it.id == item.id } ?: item
        stateGen++
        if (!info.elevated && fresh.removeNeedsAdmin) {
            // 先关掉确认框再请求提权，否则 requestElevate 会因为「已有对话框打开」而拒绝
            dialog = null
            requestElevate(PendingOp.Remove(fresh.id, fresh.name), fresh)
            return
        }
        busy = true
        scope.launch {
            try {
                StartupRepository.remove(fresh)
                toast("已移除「${fresh.name}」")
                dialog = null
                if (selectedId == fresh.id) selectedId = null
                reload()
            } catch (e: StartupException) {
                if (e.code == "NEED_ADMIN" && !info.elevated) {
                    dialog = null
                    requestElevate(PendingOp.Remove(fresh.id, fresh.name), fresh)
                } else {
                    toast(e.message ?: "移除失败", error = true)
                }
            } catch (e: Throwable) {
                toast(e.message ?: "移除失败", error = true)
            } finally {
                busy = false
            }
        }
    }

    fun openLocation(item: StartupItem) {
        scope.launch {
            try {
                StartupRepository.openLocation(item)
            } catch (e: Throwable) {
                toast(e.message ?: "打开失败", error = true)
            }
        }
    }

    fun openStartupFolder() {
        scope.launch {
            try {
                StartupRepository.openStartupFolder()
            } catch (e: Throwable) {
                toast(e.message ?: "打开失败", error = true)
            }
        }
    }

    // ------------------------------------------------------------------ icons

    /** 一次 PowerShell 调用批量取回所有缺失图标（96×96），已请求过的路径不重复取；失败的路径会放回以便下次重试 */
    fun preloadIcons(list: List<StartupItem>) {
        val missing = list.map { it.exePath }.filter { it.isNotBlank() && !icons.containsKey(it) }
        val fresh = synchronized(iconRequested) { missing.filter { iconRequested.add(it) } }
        if (fresh.isEmpty()) return
        scope.launch {
            val loaded = runCatching { StartupRepository.loadIcons(fresh) }.getOrNull()
            if (loaded == null) {
                synchronized(iconRequested) { iconRequested.removeAll(fresh.toSet()) }
                return@launch
            }
            for ((path, bmp) in loaded) icons[path] = bmp
            val missingAgain = fresh.filter { it !in loaded.keys }.toSet()
            if (missingAgain.isNotEmpty()) {
                synchronized(iconRequested) { iconRequested.removeAll(missingAgain) }
            }
        }
    }

    fun requestIcon(item: StartupItem) {
        preloadIcons(listOf(item))
    }
}
