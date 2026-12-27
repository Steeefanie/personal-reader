package top.steeefanie.leafreader.library

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.*
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.drive.*
import top.steeefanie.leafreader.reader.ReaderActivity
import top.steeefanie.leafreader.storage.*
import top.steeefanie.leafreader.ui.*

internal enum class Area { Library, Cloud, Settings, Search }

class LibraryActivity : PaperActivity() {
    internal val updates = top.steeefanie.leafreader.ui.PhoneUpdates(this)
    internal val app get() = application as ReaderApplication
    private val prefs by lazy { getSharedPreferences("library-ui", MODE_PRIVATE) }
    internal val cloud by lazy { DriveModel(this) }
    internal var dialog by mutableStateOf<Prompt?>(null)
    internal var status by mutableStateOf<String?>(null)
    internal var account by mutableStateOf(false)
    internal var appearance by mutableStateOf<ReadingAppearance?>(null)
    private var bookActions by mutableStateOf<Pair<LibraryItem, List<Option>>?>(null)
    private var tab by mutableStateOf(Area.Library)
    private var night by mutableIntStateOf(0)
    internal var sort by mutableIntStateOf(0)
        private set
    internal var grid by mutableStateOf(true)
        private set
    private var toast by mutableStateOf<String?>(null)
    private var toastJob: Job? = null

    private val importer = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) task("正在导入…") {
            val owner = app.repository.owner.value
            var added = 0
            var duplicate = 0
            val failures = mutableListOf<String>()
            uris.forEachIndexed { index, uri ->
                status = "正在导入 ${index + 1} / ${uris.size}"
                attempt({ failures += "第 ${index+1} 个文件无法导入" }) {
                    if (app.repository.importBook(uri, app.engine::validate, owner)) added++ else duplicate++
                }
            }
            dialog = Prompt("导入完成", "新增 $added 本，重复 $duplicate 本，失败 ${failures.size} 本。" +
                if (failures.isEmpty()) "" else "\n" + failures.take(6).joinToString("\n"))
        }
    }

    internal fun importBooks() {
        if (status == null) importer.launch(arrayOf("application/epub+zip", "application/pdf", "application/octet-stream"))
    }

    internal fun message(text: String) {
        toastJob?.cancel()
        toast = text
        toastJob = lifecycleScope.launch { delay(2450); toast = null }
    }

    internal fun task(label: String, block: suspend () -> Unit) {
        if (status != null) return
        status = label
        lifecycleScope.launch {
            try { attempt({ dialog = Prompt("操作未完成", it.message?.take(160) ?: "请稍后重试。") }) { block() } }
            finally { status = null }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getString("root")?.let { Area.valueOf(it) } ?: Area.Library
        sort = prefs.getInt("sort", 0).coerceIn(0, 2)
        grid = prefs.getString("layout", "grid") != "list"
        night = prefs.getInt("theme", 0).coerceIn(0, 2)
        cloud.restore(savedInstanceState)
        setContent {
            val dark = when (night) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
            SideEffect {
                if (bookColors?.dark != dark) {
                    bookColors = UiColors.forWindow(dark)
                    applyPhoneSystemBars()
                }
            }
            GlasmioTheme(isDark = dark) { Home() }
        }
    }

    override fun onResume() {
        super.onResume()
        cloud.refreshConnection()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("root", tab.name)
        cloud.save(outState)
        super.onSaveInstanceState(outState)
    }

    internal fun selectSort(value: Int) {
        sort = value
        prefs.edit { putInt("sort", value) }
    }
    internal fun selectGrid(value: Boolean) {
        grid = value
        prefs.edit { putString("layout", if (value) "grid" else "list") }
    }

    internal fun openBook(hash: String, owner: String) {
        if (status != null) return
        if (owner != app.repository.owner.value) { message("账号空间已切换，请重新打开"); return }
        startActivity(Intent(this, ReaderActivity::class.java)
            .putExtra("bookHash", hash).putExtra("ownerKey", owner))
        if (android.os.Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            overridePendingTransition(top.steeefanie.leafreader.R.anim.book_enter, top.steeefanie.leafreader.R.anim.shelf_exit)
        }
    }

    internal fun bookOptions(item: LibraryItem, owner: String) {
        if (status != null) return
        lifecycleScope.launch {
            attempt({ message("无法打开书籍操作") }) {
                val connection = app.drive.connection()
                if (owner != app.repository.owner.value) return@attempt
                val connected = connection?.ownerKey == owner && connection.status == "connected"
                val book = item.book
                val retry = if (connected) app.drive.pendingBookDeletion(owner, book.hash) else null
                fun remove(mode: Removal) {
                    confirmRemoval(book.title, mode) {
                        task("正在处理…") {
                            check(owner == app.repository.owner.value) { "当前账号空间已变化" }
                            when (mode) {
                                Removal.Delete, Removal.Local -> app.repository.remove(book, owner)
                                Removal.Cloud, Removal.Both -> if (retry != null)
                                    app.drive.deleteBook(book.hash, owner, expectedRetry = retry)
                                else app.drive.deleteBook(book.hash, owner, keepLocal = mode == Removal.Cloud)
                            }
                        }
                    }
                }
                fun deletion(mode: Removal) = Option(mode.label, "trash", true) { remove(mode) }
                val options = buildList {
                    add(Option("打开阅读", "book") { openBook(book.hash, owner) })
                    when {
                        !connected -> add(deletion(Removal.Delete))
                        retry != null -> {
                            add(deletion(Removal.Local))
                            add(Option("重试上次云端删除", "sync", true) { remove(if (retry.keepLocal) Removal.Cloud else Removal.Both) })
                        }
                        item.cloud == CloudMark.SYNCED -> {
                            add(deletion(Removal.Local)); add(deletion(Removal.Cloud)); add(deletion(Removal.Both))
                        }
                        else -> {
                            val keepLocal = item.cloud == CloudMark.PENDING
                            add(Option(if (keepLocal) "仅保留在本地" else "上传至云端", "cloud") {
                                task("正在保存…") {
                                    app.drive.setLocalOnly(owner, book.hash, keepLocal)
                                    message(if (keepLocal) "已设为仅保留在本地" else "将在下次刷新云盘时上传")
                                }
                            })
                            add(deletion(Removal.Delete))
                        }
                    }
                }
                bookActions = item to options
            }
        }
    }

    internal fun confirmRemoval(title: String, kind: Removal, confirmed: () -> Unit) {
        dialog = Prompt(kind.label + "？", "《$title》\n${kind.explanation}",
            listOf(Option(kind.confirm, dangerous = true, perform = confirmed)))
    }

    @Composable
    private fun Home() {
        val library by app.presentation.library.collectAsState(initial = LibrarySnapshot("local", emptyList()))
        var search by rememberSaveable { mutableStateOf(false) }
        var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
        val books = rememberLazyListState()
        val folders = rememberLazyListState()
        val settings = rememberLazyListState()
        val stack = mapOf(Area.Library to books, Area.Cloud to folders, Area.Settings to settings)
        val state = stack.getValue(tab)
        val scope = rememberCoroutineScope()
        val colors = ink
        val short = windowSize.height < 460.dp
        val largeHeaders = windowSize.height >= 535.dp
        val lastLayout = remember { mutableStateOf(largeHeaders) }
        // The large title occupies an extra lazy item. Keep a resting list anchored at the
        // top when it appears or disappears. Scrolled lists retain their normal keyed anchors.
        if (lastLayout.value != largeHeaders) {
            val atTop = stack.values.filter { it.firstVisibleItemIndex == 0 && it.firstVisibleItemScrollOffset == 0 }
            SideEffect {
                atTop.forEach { it.requestScrollToItem(0) }
                lastLayout.value = largeHeaders
            }
        }
        val bottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + if (short) 61.dp else 88.dp
        val compact = remember(state) { mutableStateOf(false) }
        LaunchedEffect(state) {
            snapshotFlow { Triple(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, state.isScrollInProgress) }
                .collect { (i, y, moving) ->
                    if (i == 0 && y < 60 || !state.canScrollBackward) compact.value = false
                    else if (moving && (i > 0 || y > 150)) compact.value = state.lastScrolledForward
                }
        }
        val collapse = animateFloatAsState(if (compact.value && !short) 1f else 0f,
            spring(dampingRatio = .87f, stiffness = 360f), label = "navigation size")
        val tabs = remember {
            listOf(
                GlasmioTabItem(Area.Library, label = "", symbol = SfSymbol.ReaderBooks, contentDescription = "书库"),
                GlasmioTabItem(Area.Cloud, label = "", symbol = SfSymbol.ReaderCloud, contentDescription = "云盘"),
                GlasmioTabItem(Area.Settings, label = "", symbol = SfSymbol.ReaderSettings, contentDescription = "设置"),
            )
        }
        val trailing = remember { GlasmioTabItem(Area.Search, "搜索", SfSymbol.Search, "搜索书籍") }
        var searchOrigin by remember { mutableStateOf<Rect?>(null) }
        val closeSearch = { search = false; field = TextFieldValue() }
        BackHandler(!search && (tab != Area.Library || cloud.selecting)) {
            if (tab != Area.Cloud || !cloud.goBack()) tab = Area.Library
        }
        GlasmioBackdropHost(modifier = Modifier.fillMaxSize().background(colors.groupedBackground),
            sampledContent = {
                // A slider or switch cannot sample the layer currently recording it. Give
                // controls their page fill, while the outer navigation captures the full scene.
                GlasmioBackdropHost(sampledColor = colors.groupedBackground, modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(tab, transitionSpec = {
                        // The navigation lens already conveys motion. Keep the page stationary.
                        fadeIn(tween(155)).togetherWith(fadeOut(tween(105)))
                    }, label = "library sections") { target ->
                        when (target) {
                            Area.Library -> ShelfPage(this@LibraryActivity, library, books, bottomPadding)
                            Area.Cloud -> DrivePage(cloud, folders, bottomPadding)
                            Area.Settings -> SettingsPage(this@LibraryActivity, settings, bottomPadding, night) { mode ->
                                night = mode
                                prefs.edit { putInt("theme", mode) }
                            }
                            Area.Search -> Unit
                        }
                    }
                }
            },
            overlayContent = {
                GlasmioFloatingSearch(active = search && tab == Area.Library, query = field, onQueryChange = { field = it },
                    onSearch = {}, onDismiss = closeSearch, placeholder = "搜索书名或作者", cancelLabel = "取消",
                    sourceBoundsInWindow = searchOrigin, handleBack = true, results = { padding ->
                        SearchResults(this@LibraryActivity, library, field.text, padding)
                    }) {
                    // Keep the rail, search anchor and collapsed controls on the same baseline.
                    val margin = if (short) 2.dp else 4.dp
                    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val bottomMargin = maxOf(margin, 6.dp - navInset)
                    androidx.compose.animation.AnimatedVisibility(!search,
                        Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                            .padding(start = 19.dp, end = 19.dp, top = margin, bottom = bottomMargin),
                        enter = fadeIn() + slideInVertically { it/2 }, exit = fadeOut() + slideOutVertically { it/2 }) {
                        ReaderNavigation(
                            tabs = tabs, search = trailing, active = tab, short = short,
                            collapse = collapse, onExpand = { compact.value = false },
                            onPick = { next ->
                                if (next == Area.Search) {
                                    if (tab == Area.Library) search = true
                                } else {
                                    compact.value = false
                                    tab = next
                                }
                            },
                            onReselect = { scope.launch { state.animateScrollToItem(0) } },
                            onSearchBounds = { searchOrigin = it },
                        )
                    }
                }
                val message = status ?: toast
                androidx.compose.animation.AnimatedVisibility(message != null,
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 98.dp),
                    enter = fadeIn() + scaleIn(initialScale = .92f), exit = fadeOut()) {
                    GlassStatus(message.orEmpty())
                }
                bookActions?.let { (item, actions) ->
                    Sheet("书籍操作", dismiss = { bookActions = null }, fit = true) { hide ->
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
                            .padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            BookRow(item, showMenu = false)
                            GlasmioGroupedList {
                                actions.forEachIndexed { i, action ->
                                    GlasmioListRow(title = action.label, titleColor = if (action.dangerous) ink.destructive else ink.content,
                                        leading = { Symbol(action.icon.orEmpty(), size = 21, color = if (action.dangerous) ink.destructive else ink.accent) },
                                        showTopSeparator = i > 0, showDisclosure = false,
                                        onClick = { hide(); action.perform() })
                                }
                            }
                        }
                    }
                }
                if (account) ConnectionSheet(cloud) { account = false }
                appearance?.let { initial ->
                    AppearanceSheet(initial, null, dismiss = { appearance = null }) { value, _ ->
                        app.applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try { app.settings.saveAppearance(value) }
                            catch (e: java.io.IOException) { withContext(Dispatchers.Main) { message("保存默认排版失败") } }
                        }
                    }
                }
                cloud.Overlays()
                Notice(dialog) { dialog = null }
            })
    }
}

@Composable
private fun ReaderNavigation(
    tabs: List<GlasmioTabItem<Area>>,
    search: GlasmioTabItem<Area>,
    active: Area,
    short: Boolean,
    collapse: State<Float>,
    onExpand: () -> Unit,
    onPick: (Area) -> Unit,
    onReselect: (Area) -> Unit,
    onSearchBounds: (Rect) -> Unit,
) {
    val style = if (short) GlasmioNavigationBarStyle.Horizontal else GlasmioNavigationBarStyle.Portrait
    // Horizontal Glasmio tabs wrap their content. Keep the detached search button
    // 8 dp from the rail after removing the three text advances.
    val maxBarWidth = if (short) (style.iconSize + 26.dp) * tabs.size + 8.dp + 8.dp + style.surfaceHeight else 462.dp
    val showSearch = active == Area.Library
    val items = remember(tabs, search, showSearch) { if (showSearch) tabs + search else tabs }
    val slots = remember { mutableStateMapOf<Area, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val expanded by remember(collapse) { derivedStateOf { collapse.value <= 0f } }
    BoxWithConstraints(Modifier.widthIn(max = maxBarWidth).fillMaxWidth().onGloballyPositioned { origin = it.positionInWindow() }) {
        val gap = 8.dp
        val railWidth = (maxWidth - style.surfaceHeight - gap).coerceAtLeast(1.dp)
        // Keep a single Glasmio rail mounted across all tabs. Only the search
        // control comes and goes, so the selection spring and glass survive.
        val shift = animateDpAsState(if (showSearch) 0.dp else (maxWidth - railWidth) / 2,
            tween(210, easing = FastOutSlowInEasing), label = "center tab rail")
        BottomNavigationContact(
            backdrop = LocalGlassBackdrop.current,
            modifier = Modifier.fillMaxWidth().then(if (expanded) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            Box(Modifier.fillMaxWidth().height(style.surfaceHeight)) {
                GlasmioNavigationBar(
                    items = tabs, selectedKey = active, style = style, compactSize = style.surfaceHeight,
                    onSelected = onPick, onReselect = onReselect, onExpand = onExpand, compactProgress = collapse,
                    modifier = Modifier.offset { IntOffset(shift.value.roundToPx(), 0) }
                        .width(railWidth).fillMaxHeight().zIndex(1f),
                    onItemBoundsChanged = { key, rect -> slots[key] = rect },
                )
                androidx.compose.animation.AnimatedVisibility(showSearch, Modifier.align(Alignment.CenterEnd).zIndex(2f),
                    enter = fadeIn(tween(155, 55)) + scaleIn(tween(180, 30), initialScale = .82f),
                    exit = fadeOut(tween(105)) + scaleOut(tween(130), targetScale = .82f)) {
                    // Only the rail width collapses. Keep both circles and their hit
                    // targets at the full bar height throughout the transition.
                    GlasmioFloatingSearchButton(
                        compactProgress = remember { mutableFloatStateOf(0f) },
                        onClick = { if (showSearch) onPick(Area.Search) },
                        contentDescription = search.contentDescription,
                        modifier = Modifier.size(style.surfaceHeight).onGloballyPositioned {
                            val rect = it.boundsInWindow()
                            slots[Area.Search] = rect
                            onSearchBounds(rect)
                        },
                    )
                }
            }
        }
        // Glasmio moves the active icon into a separate, semantics-free lens.
        // Describe its actual hit regions independently of that visual layer.
        // These nodes own no pointer input. The compact button keeps its native semantics.
        if (expanded) Layout(modifier = Modifier.matchParentSize(), content = {
            items.forEach { item ->
                Box(Modifier.semantics {
                    val tab = item.key != Area.Search
                    contentDescription = item.contentDescription
                    role = if (tab) Role.Tab else Role.Button
                    if (tab) selected = item.key == active
                    onClick {
                        if (item.key == active) onReselect(active) else onPick(item.key)
                        true
                    }
                })
            }
        }) { children, constraints ->
            val bounds = items.map { slots[it.key] ?: Rect.Zero }
            val targets = children.mapIndexed { index, child ->
                val rect = bounds[index]
                child.measure(Constraints.fixed(rect.width.roundToInt(), rect.height.roundToInt()))
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                targets.forEachIndexed { index, target ->
                    val at = bounds[index].topLeft - origin
                    target.place(at.x.roundToInt(), at.y.roundToInt())
                }
            }
        }
    }
}

internal enum class Removal(val label: String, val confirm: String, val explanation: String) {
    Delete("删除这本书", "删除", "移除本机书籍，保留阅读进度和书签。重新导入同一文件可恢复记录。"),
    Local("仅移除本地副本", "移除", "移除当前空间中的本机副本。云端文件、进度和书签继续保留，可重新下载。"),
    Cloud("仅移除云端副本", "移除", "删除云端文件、进度和书签。保留本机副本和阅读记录，之后仅保留在本地。"),
    Both("从本地和云端删除", "删除", "云端文件、进度和书签将一并删除。云端确认成功后再移除本机副本。此操作不可撤销。"),
}
