@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package top.steeefanie.leafreader.reader

import android.os.Bundle
import android.view.*
import android.view.KeyEvent
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.doOnAttach
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.github.barteksc.pdfviewer.PDFView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject
import org.readium.adapter.pdfium.navigator.*
import org.readium.r2.navigator.OverflowableNavigator
import org.readium.r2.navigator.epub.*
import org.readium.r2.navigator.input.*
import org.readium.r2.navigator.input.DragEvent
import org.readium.r2.navigator.pdf.PdfNavigatorFactory
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.navigator.preferences.*
import org.readium.r2.shared.publication.*
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.publication.services.search.search
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment
import top.steeefanie.leafreader.storage.*
import top.steeefanie.leafreader.ui.*

// PDFView divides by the scrollable length, which is zero on a fit-width single page.
internal fun pdfReadingOffset(offset: Float): Float =
    if (offset.isFinite()) offset.coerceIn(0f, 1f) else 0f

private val PDFView.readingOffset: Float
    get() = pdfReadingOffset(positionOffset)

class ReaderActivity : PaperActivity() {
    private val app get() = application as ReaderApplication
    private val state: ReaderState by viewModels()
    override val phoneStatusBarVisible: Boolean get() = state.preferences.showStatusBar
    private val book get() = checkNotNull(state.book)
    private val publication get() = checkNotNull(state.publication)
    private var navigator: OverflowableNavigator? = null

    internal enum class Panel { Chapters, Bookmarks, Search, Appearance, Jump }
    internal data class Chapter(val name: String, val depth: Int, val page: Int?, val link: Link)
    internal var panel by mutableStateOf<Panel?>(null)
        private set
    internal var chromeVisible by mutableStateOf(false)
        private set
    internal var readingTheme by mutableStateOf(ReadingTheme.ORIGINAL)
        private set
    internal var bookAppearance by mutableStateOf<BookReadingAppearance?>(null)
        private set
    internal var titleText by mutableStateOf("")
    internal var chapterText by mutableStateOf("")
    internal var pdfMode by mutableStateOf(false)
    internal var pageNumber by mutableIntStateOf(0)
    internal var totalPages by mutableIntStateOf(0)
    internal var chapterRemaining by mutableStateOf<Int?>(null)
    internal var loading by mutableStateOf(true)
    internal var notice by mutableStateOf<Prompt?>(null)
    internal var transient by mutableStateOf<String?>(null)
    internal var returnVisible by mutableStateOf(false)
    internal var chapters by mutableStateOf<List<Chapter>>(emptyList())
    internal var currentChapter by mutableIntStateOf(-1)
    internal var searchText by mutableStateOf("")
    internal var searchStatus by mutableStateOf("")
    internal val results = mutableStateListOf<Pair<String, Locator>>()
    internal var statusBar by mutableStateOf(true)
    internal var marked by mutableStateOf(false)
    internal val pageCounter get() = if (totalPages == 0) "" else "$pageNumber / $totalPages"
    private var chapterPage = 0
    private var chapterPages = 0
    private var pdfPages = 0
    private var activeBookmark: Bookmark? = null
    private lateinit var container: FragmentContainerView
    private var searchJob: Job? = null
    private var toastJob: Job? = null
    private val readingRoot get() = container
    private val dialogVisible get() = panel != null || notice != null
    internal fun message(text: String) {
        toastJob?.cancel()
        transient = text
        toastJob = lifecycleScope.launch { delay(2300); transient = null }
    }

    private data class RemoteTarget(val progress: Progress, val locator: Locator)
    private var pendingRemote: RemoteTarget? = null
    private var progressSession: Repository.ReadingSession? = null
    private var dismissedAt: String? = null
    private var restoringPdf = false
    private var readyToSave = false
    private var dragging = false
    private var selectionGesture=false
    private var pdfTouchX: Float? = null
    private var pdfTouchY = 0f
    private var ownerKey = "local"
    private var textBookmarks by mutableStateOf<TextBookmarkController?>(null)

    internal var bookmarkSnapshot by mutableStateOf(emptyList<Bookmark>())
    internal val selectionPopup get() = textBookmarks?.popup
    private var ignoreJumpHistory=false
    private var manualTurnFrom:String?=null
    private fun positionKey(locator:Locator)=listOf(locator.href.toString(),locator.locations.progression,locator.locations.position).joinToString("|")

    override fun onCreate(savedInstanceState: Bundle?) {
        // Reader factories depend on an asynchronously opened publication. Rebuild the fragment
        // from persisted Locator instead of restoring a factory-less Fragment after process death.
        super.onCreate(null)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (textBookmarks?.isSelecting == true || textBookmarks?.hasPopup == true) {
                    textBookmarks?.finishSelection()
                    return
                }
                if (chromeVisible) {
                    hideChrome()
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
        ownerKey = intent.getStringExtra("ownerKey") ?: app.repository.owner.value
        savedInstanceState?.getString("jumpOrigin")?.let { json ->
            runCatching {
                val value=JSONObject(json)
                state.jumpOrigin=Progress(value.getString("hash"),value.getString("format"),value.getJSONObject("locator").toString(),
                    1L,value.optDouble("pdfOffset",0.0).toFloat(),value.optDouble("pdfZoom",1.0).toFloat())
            }
        }

        bookColors = UiColors.forBook(readingTheme)
        container = FragmentContainerView(this).apply {
            id = R.id.reader_container
            isFocusableInTouchMode = true
        }
        returnVisible = state.jumpOrigin != null
        setContent { BookScreen(container) }
        lifecycleScope.launch {
            try {
                val hash = intent.getStringExtra("bookHash") ?: error("未指定书籍")
                state.book = app.repository.book(hash, ownerKey) ?: error("此空间没有该书籍，请重新导入或下载")
                // Subscribe before opening the book can trigger a sync, even if layout is still loading.
                lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    app.drive.remoteChanges.collect { change ->
                        if (change.owner != ownerKey || change.hash != hash || change.progress.format != book.format) return@collect
                        val target = runCatching { Locator.fromJSON(JSONObject(change.progress.locator)) }.getOrNull() ?: return@collect
                        state.saveJob?.cancel()
                        progressSession = Repository.ReadingSession(change.progress)
                        pendingRemote = RemoteTarget(change.progress, target)
                        checkRemoteAfterLayout()
                    }
                }
                state.initialProgress = app.repository.progress(hash, ownerKey)
                if (ownerKey != "local" && progressSession == null) progressSession = Repository.ReadingSession(state.initialProgress)
                state.preferences = loadBookSettings()
                applyReadingDisplay()
                if (state.publication == null) state.publication = withContext(Dispatchers.IO) { app.engine.open(app.repository.file(book)) }
                createNavigator()
                lifecycleScope.launch(Dispatchers.IO) {
                    app.repository.ensureBookState(hash, ownerKey)
                    app.database.drive().touch(ownerKey, hash, System.currentTimeMillis())
                }
                app.drive.bookOpened(ownerKey, hash)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                loading = false
                notice = Prompt("无法阅读", e.message ?: "文件无法打开", cancel = "返回书库", onCancel = { finish() })
            }
        }
    }

    private fun applyTheme(theme: ReadingTheme) {
        readingTheme = theme
        bookColors = UiColors.forBook(theme)
        applyPhoneSystemBars()
        (navigator?.publicationView as? top.steeefanie.leafreader.reader.epub.NativeEpubView)?.applyPaper(theme)
        findPdf(container)?.setBackgroundColor(theme.paper)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::container.isInitialized) applyTheme(readingTheme)
    }

    private suspend fun createNavigator() {
        // Attach the native publication to a real FragmentContainerView before committing the navigator.
        if (!container.isAttachedToWindow) suspendCancellableCoroutine<Unit> { waiting ->
            container.doOnAttach { if (waiting.isActive) waiting.resume(Unit) }
        }
        container.requestFocus()
        pdfMode = book.format == "pdf"
        titleText = book.title
        if(book.format=="epub")textBookmarks=TextBookmarkController(this,lifecycleScope,
            { navigator as? top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment },{ hideChrome() },::addTextBookmark,::removeTextBookmark)
        val initial = state.initialProgress?.locator?.let { Locator.fromJSON(JSONObject(it)) }
        val fragment: Fragment = if (book.format == "epub") {
            top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment().apply {
                publication = this@ReaderActivity.publication
                initialLocator = initial
                submit(state.preferences)
                typefaceLoader = { settings -> app.fonts.readingTypeface(settings.font, settings.fontWeight) }
                onPageLoaded = { readyToSave = true; loading = false; checkRemoteAfterLayout() }
                onPageChanged = { pageIndex, totalPages, locator ->
                    chapterPage = pageIndex + 1; chapterPages = totalPages; showLocation(locator)
                }
                onSwipeTurn = { forward -> if (state.preferences.touchTurnPage) turn(forward) }
                onInternalLink = {
                    // Only a real in-book link activation starts native history.
                    if (!ignoreJumpHistory && readyToSave) { manualTurnFrom = null; rememberJumpOrigin() }
                }
                onExternalLink = { url ->
                    val uri = url.toUri()
                    if (uri.scheme !in setOf("http", "https")) message("仅支持打开网页链接")
                    else try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                    catch (_: android.content.ActivityNotFoundException) { message("没有可打开链接的浏览器") }
                }
            }
        } else {
            val factory = PdfNavigatorFactory(publication, EinkPdfEngineProvider(app.repository.file(book), loaded = { pdf ->
                val progress = state.initialProgress
                pdf.setBackgroundColor(palette.page)
                pdf.post {
                    if (isDestroyed) return@post
                    if (progress != null) {
                        restorePdfViewport(pdf, progress, initial)
                    }
                    readyToSave = true; loading = false;pdfPages=pdf.pageCount;updatePageCounter(navigator?.currentLocator?.value)
                    checkRemoteAfterLayout()
                }
            }, failed = { message("PDF 加载失败：${it.message.orEmpty()}") }, edgeTurn = { forward ->
                if (readyToSave && state.preferences.touchTurnPage && !dialogVisible && !restoringPdf) {
                    turn(forward)
                    true
                } else false
            }))
                .createFragmentFactory(initial, PdfiumPreferences(fit = Fit.CONTAIN, pageSpacing = 0.0, scrollAxis = Axis.HORIZONTAL))
            supportFragmentManager.fragmentFactory = factory
            factory.instantiate(classLoader, PdfNavigatorFragment::class.java.name)
        }
        supportFragmentManager.beginTransaction().replace(container.id, fragment, "navigator").commitNow()
        navigator = fragment as OverflowableNavigator
        applyTheme(readingTheme)
        navigator?.addInputListener(input)
        textBookmarks?.attach()
        lifecycleScope.launch {
            navigator!!.currentLocator.collect { locator ->
                if (book.format == "pdf") showLocation(locator)
                if(manualTurnFrom!=null && positionKey(locator)!=manualTurnFrom) {
                    clearJumpOrigin();manualTurnFrom=null
                }
                refreshBookmarkState(locator)
                state.saveJob?.cancel()
                state.saveJob = lifecycleScope.launch { delay(1200); saveProgress() }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.repository.observeBookmarks(book.hash,ownerKey).collectLatest { marks ->
                    bookmarkSnapshot=marks.filterNot { it.deleted }.sortedByDescending { it.updatedAt }
                    textBookmarks?.render(bookmarkSnapshot)
                    refreshBookmarkState()
                }
            }
        }
        chromeVisible = false
    }

    private fun applyEpubSettings() {
        val epub = navigator as? top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment ?: return
        manualTurnFrom = null
        epub.submit(state.preferences)
    }

    private fun showLocation(locator: Locator) {
        chapterText = locator.title.orEmpty()
        updatePageCounter(locator)
    }
    private fun updatePageCounter(locator:Locator?){
        val pdf = state.book?.format == "pdf"
        val pages = if (pdf) {
            val total = pdfPages.takeIf { it > 0 } ?: state.publication?.metadata?.numberOfPages ?: 0
            if (total > 0) (locator?.locations?.position ?: 1) to total else null
        } else (navigator as? NativeEpubNavigatorFragment)?.screenPages
        pageNumber = pages?.first ?: chapterPage
        totalPages = pages?.second ?: chapterPages
        chapterRemaining = if (!pdf && chapterPages > 0) (chapterPages - chapterPage).coerceAtLeast(0) else null
    }
    private fun applyReadingDisplay() {
        statusBar = phoneStatusBarVisible
        applyPhoneSystemBars()
        ViewCompat.requestApplyInsets(container)
    }

    private suspend fun loadBookSettings(): ReadingSettings {
        val appearance = app.settings.readBookAppearance(book.hash)
        bookAppearance = appearance
        val effective = appearance.effective
        if (effective.theme != readingTheme) applyTheme(effective.theme)
        return effective.settings
    }

    override fun onResume(){
        super.onResume()
        checkRemoteAfterLayout()
        if(navigator!=null)lifecycleScope.launch {
            val latest = loadBookSettings()
            val previous = state.preferences
            if (latest != previous) {
                state.preferences = latest
                applyReadingDisplay()
                if (latest.copy(showPageNumbers = previous.showPageNumbers, touchTurnPage = previous.touchTurnPage) != previous
                ) applyEpubSettings()
            }
        }
    }

    internal fun hideChrome() { chromeVisible = false }
    private fun toggleChrome() {
        chromeVisible = !chromeVisible
        if (chromeVisible) navigator?.currentLocator?.value?.let {
            if (pdfMode && chapters.isEmpty() && publication.tableOfContents.isNotEmpty()) prepareContents()
            showLocation(it)
            refreshBookmarkState(it)
        }
    }
    internal fun turn(forward: Boolean): Boolean {
        if(textBookmarks?.isSelecting==true)return false
        textBookmarks?.dismissPopup();hideChrome()
        val current=navigator?.currentLocator?.value ?: return false
        manualTurnFrom = if (state.jumpOrigin != null) positionKey(current) else null
        val accepted=if(forward)navigator?.goForward(false) ?: false else navigator?.goBackward(false) ?: false
        if(!accepted){manualTurnFrom=null}
        return accepted
    }
    private val input = object : InputListener {
        override fun onTap(event: TapEvent): Boolean {
            if (dialogVisible) return false
            if(selectionGesture || textBookmarks?.consumesDismissalTap()==true)return true
            if(textBookmarks?.isSelecting==true)return true
            if(textBookmarks?.hasPopup==true){textBookmarks?.dismissPopup();return true}
            val width = navigator?.publicationView?.width?.toFloat() ?: return false
            return when {
                event.point.x < width * .28f -> {
                    if (state.preferences.touchTurnPage) turn(false)
                    else { toggleChrome() }
                    true
                }
                event.point.x > width * .72f -> {
                    if (state.preferences.touchTurnPage) turn(true)
                    else { toggleChrome() }
                    true
                }
                else -> { toggleChrome(); true }
            }
        }
        override fun onDrag(event: DragEvent): Boolean {
            if(selectionGesture || textBookmarks?.isSelecting==true){dragging=false;return true}
            // Readium emits End even for an unmoved tap. Consuming it suppresses the click.
            if (book.format != "epub" || (event.type == DragEvent.Type.End && !dragging)) return false
            if (event.type == DragEvent.Type.Start) dragging = true
            if (event.type == DragEvent.Type.End && dragging) {
                dragging = false
                if (state.preferences.touchTurnPage && abs(event.offset.x) > dp(48) && abs(event.offset.x) > abs(event.offset.y)) turn(event.offset.x < 0)
            }
            return true
        }
    }
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (!dialogVisible && textBookmarks?.isSelecting!=true && currentFocus !is EditText && navigator != null) {
            val forward = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_PAGE_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> true
                android.view.KeyEvent.KEYCODE_PAGE_UP, android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_VOLUME_UP -> false
                else -> null
            }
            if (forward != null) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    turn(forward)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if(event.actionMasked==android.view.MotionEvent.ACTION_DOWN) {
            // Keep the entire gesture blocked even if Android ends selection midway through it.
            selectionGesture=textBookmarks?.isSelecting==true || textBookmarks?.hasPopup==true || textBookmarks?.consumesDismissalTap()==true
        }
        if (state.preferences.touchTurnPage && state.book?.format == "pdf" && !dialogVisible && !chromeVisible) {
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    pdfTouchX = event.x; pdfTouchY = event.y
                }
                android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_CANCEL -> pdfTouchX = null
                android.view.MotionEvent.ACTION_UP -> {
                    val start = pdfTouchX; pdfTouchX = null
                    val zoom = findPdf(container)?.zoom ?: 1f
                    if (start != null && zoom <= 1.01f && abs(event.x - start) > dp(48) && abs(event.x - start) > abs(event.y - pdfTouchY)) {
                        turn(event.x < start)
                        return true
                    }
                }
            }
        }
        return try {
            super.dispatchTouchEvent(event)
        } finally {
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP ||
                event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) selectionGesture = false
        }
    }

    private fun saveAnchor(locator: Locator): String {
        val epub = navigator as? NativeEpubNavigatorFragment
        if (epub != null) return "epub:" + epub.navigationRevision
        val pdf = findPdf(container)
        return listOf(positionKey(locator), pdf?.zoom, pdf?.readingOffset).joinToString("|")
    }

    private fun checkRemoteAfterLayout() {
        if (pendingRemote != null) readingRoot.post { offerRemoteProgress() }
    }

    /** A directory, search or typography panel must not silently consume a remote update. */
    private fun offerRemoteProgress() {
        val remote = pendingRemote ?: return
        if (isFinishing || isDestroyed || !readyToSave || dialogVisible ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val current = navigator?.currentLocator?.value ?: return
        val pdf = if (book.format == "pdf") findPdf(container) else null
        val here = (current.locations.otherLocations["nativeBodyOffset"] as? Number)?.toInt()
        val there = (remote.locator.locations.otherLocations["nativeBodyOffset"] as? Number)?.toInt()
        val same = when {
            pdf != null -> current.locations.position == remote.locator.locations.position &&
                abs(pdf.zoom - remote.progress.pdfZoom) < .001f && abs(pdf.readingOffset - remote.progress.pdfOffset) < .001f
            here != null && there != null -> current.href == remote.locator.href && here == there
            else -> current.toJSON().toString() == remote.locator.toJSON().toString()
        }
        if (same) {
            pendingRemote = null
            return
        }
        notice = Prompt(
            "云端阅读位置已更新", "是否跳转到云端位置？选择继续阅读会保存当前的本地进度。",
            actions = listOf(Option("跳转到云端位置") jump@{
                val latest = pendingRemote ?: return@jump
                pendingRemote = null
                dismissedAt = if (pdf == null) saveAnchor(current) else null
                if (performJump { navigator?.go(latest.locator, false) == true }) {
                    if (pdf != null) postPdfViewport(pdf, latest.progress, latest.locator)
                } else {
                    dismissedAt = saveAnchor(current)
                    message("无法跳转到云端位置")
                }
            }, Option("继续当前阅读") {
                pendingRemote = null
                dismissedAt = null
                saveProgress()
            }), onCancel = {
                dismissedAt = navigator?.currentLocator?.value?.let(::saveAnchor)
                pendingRemote = null
            })
    }

    private fun restorePdfViewport(pdf: PDFView, progress: Progress, locator: Locator?) {
        pdf.zoomTo(progress.pdfZoom)
        pdf.setPositionOffset(progress.pdfOffset.coerceIn(0f, 1f), false)
        // The locator's page wins if the viewport changed since the last read.
        val expected = ((locator?.locations?.position ?: 1) - 1).coerceIn(0, (pdf.pageCount - 1).coerceAtLeast(0))
        if (pdf.currentPage != expected) pdf.jumpTo(expected, false)
    }

    private fun postPdfViewport(pdf: PDFView, progress: Progress, locator: Locator) {
        restoringPdf = true
        pdf.post {
            try { if (!isDestroyed) restorePdfViewport(pdf, progress, locator) }
            finally { restoringPdf = false }
        }
    }

    private fun currentPoint():Progress? {
        val locator=navigator?.currentLocator?.value ?: return null
        val pdf=findPdf(container)
        return Progress(book.hash,book.format,locator.toJSON().toString(),1L,pdf?.readingOffset ?: 0f,pdf?.zoom ?: 1f)
    }
    private fun rememberJumpOrigin() {
        currentPoint()?.let { state.jumpOrigin=it;returnVisible = true }
    }
    private fun clearJumpOrigin() { state.jumpOrigin=null;returnVisible = false }
    private fun performJump(action:()->Boolean):Boolean {
        manualTurnFrom=null
        val origin=currentPoint() ?: return false
        textBookmarks?.finishSelection();hideChrome()
        ignoreJumpHistory=true
        val accepted=try { action() } finally { ignoreJumpHistory=false }
        if(accepted){state.jumpOrigin=origin;returnVisible = true}
        return accepted
    }
    internal fun jumpTo(locator:Locator) { performJump { navigator?.go(locator,false) ?: false } }
    internal fun jumpToBookmark(bookmark: Bookmark) {
        val locator = runCatching { Locator.fromJSON(JSONObject(bookmark.locator)) }.getOrNull()
        if (locator == null) message("无法跳转到该书签") else jumpTo(locator)
    }
    internal fun returnFromJump() {
        val origin=state.jumpOrigin ?: return
        val locator=runCatching { Locator.fromJSON(JSONObject(origin.locator)) }.getOrNull() ?: return
        manualTurnFrom=null;ignoreJumpHistory=true
        val accepted=try { navigator?.go(locator,false)==true } finally { ignoreJumpHistory=false }
        if(accepted) {
            clearJumpOrigin()
            if (book.format == "pdf") findPdf(container)?.let { postPdfViewport(it, origin, locator) }
        }
    }
    override fun onSaveInstanceState(outState:Bundle) {
        state.jumpOrigin?.let { origin -> outState.putString("jumpOrigin",JSONObject().apply {
            put("hash",origin.hash);put("format",origin.format);put("locator",JSONObject(origin.locator))
            put("pdfOffset",origin.pdfOffset);put("pdfZoom",origin.pdfZoom)
        }.toString()) }
        super.onSaveInstanceState(outState)
    }
    private fun saveProgress(closing: Boolean = false) {
        val locator = navigator?.currentLocator?.value
        if (!readyToSave || restoringPdf || state.book == null || locator == null ||
            pendingRemote != null || (dismissedAt != null && dismissedAt == saveAnchor(locator))) {
            if (closing && state.book != null) app.drive.bookClosed(ownerKey)
            return
        }
        dismissedAt = null
        val pdf = findPdf(container)
        val progress = Progress(book.hash, book.format, locator.toJSON().toString(), System.currentTimeMillis(),
            pdf?.readingOffset ?: 0f, pdf?.zoom ?: 1f)
        // Capture the session before dispatching: a remote change replaces it on the UI thread.
        val session = progressSession
        app.applicationScope.launch {
            try {
                app.repository.saveProgress(progress, ownerKey, flushFile = closing, session = session)
                if (closing) app.drive.bookClosed(ownerKey)
            } catch (e: Exception) { withContext(Dispatchers.Main) { message("进度保存失败，请检查剩余空间") } }
        }
    }
    override fun onPause() {
        state.saveJob?.cancel(); saveProgress(closing = true); super.onPause()
    }
    override fun onDestroy() {
        searchJob?.cancel()
        textBookmarks?.close()
        navigator?.removeInputListener(input)
        navigator = null
        super.onDestroy()
    }

    internal fun closePanel() {
        if (panel == Panel.Search) searchJob?.cancel()
        panel = null
        checkRemoteAfterLayout()
    }
    internal fun dismissNotice() {
        notice = null
        checkRemoteAfterLayout()
    }
    internal fun openPanel(kind: Panel) {
        if (!readyToSave || navigator == null) { message("正在加载页面，请稍后再试"); return }
        if (kind == Panel.Chapters || kind == Panel.Bookmarks) prepareContents()
        if (kind == Panel.Search) {
            searchText = state.lastSearch
            searchStatus = ""
            results.clear()
            if (searchText.isNotBlank()) startSearch(searchText)
        }
        hideChrome()
        panel = kind
    }
    private fun prepareContents() {
        val nav = navigator ?: return
        val entries = mutableListOf<Link>()
        val list = mutableListOf<Chapter>()
        val pdf = book.format == "pdf"
        fun flatten(items: List<Link>, depth: Int) {
            items.forEach { link ->
                val page = if (!pdf) null else publication.locatorFromLink(link)?.locations?.let { loc ->
                    loc.fragments.firstNotNullOfOrNull {
                        it.takeIf { value -> value.startsWith("page=") }
                            ?.substringAfter('=')?.substringBefore('&')?.toIntOrNull()
                    } ?: loc.position
                }
                entries += link
                list += Chapter(link.title ?: "章节", depth, page?.takeIf { it > 0 }, link)
                flatten(link.children, depth + 1)
            }
        }

        flatten(publication.tableOfContents, 0)
        chapters = list
        currentChapter = if (nav is NativeEpubNavigatorFragment) nav.currentContentsIndex(entries) else {
            val page = nav.currentLocator.value.locations.position ?: 1
            chapters.indices.filter { (chapters[it].page ?: Int.MAX_VALUE) <= page }
                .maxByOrNull { chapters[it].page ?: 0 } ?: -1
        }
    }
    internal fun goChapter(chapter: Chapter) {
        if (!performJump { navigator?.go(chapter.link, false) == true }) message("无法跳转到该目录位置")
    }
    private fun progressionOf(locator:String):Pair<String,Double?>? = runCatching {
        val json=JSONObject(locator)
        json.getString("href") to json.optJSONObject("locations")?.let{ if(it.has("progression")) it.getDouble("progression") else null }
    }.getOrNull()
    /** A bookmark belongs to the visible screen when it points inside the current page's progression span. */
    private fun isOnCurrentPage(mark:Bookmark, current:Locator):Boolean {
        if (book.format == "pdf") {
            val page = runCatching { JSONObject(mark.locator).optJSONObject("locations")?.optInt("position") }.getOrNull()
            return page != null && page == current.locations.position
        }
        val (href, p) = progressionOf(mark.locator) ?: return false
        if (href != current.href.toString()) return false
        val cp = current.locations.progression ?: return p == null
        val span = if (chapterPages > 0) 1.0 / chapterPages else 0.002
        return p != null && p >= cp - span * .5 && p < cp + span * .5
    }
    private fun refreshBookmarkState(locator:Locator? = navigator?.currentLocator?.value) {
        if (state.book?.format != "pdf" || !chromeVisible) return
        val current=locator ?: return
        activeBookmark=bookmarkSnapshot.firstOrNull { isOnCurrentPage(it,current) }

        marked = activeBookmark != null
    }
    private fun addTextBookmark(locator:Locator) {
        val quote=locator.text.highlight?.trim()?.takeIf { it.isNotBlank() } ?: return
        lifecycleScope.launch {
            try {
                val mark=Bookmark(book.hash,UUID.randomUUID().toString(),book.format,quote.take(1024),locator.toJSON().toString(),System.currentTimeMillis())
                app.repository.saveBookmark(mark,ownerKey)
            } catch(cancel:CancellationException){throw cancel}
            catch(_:Exception){message("书签保存失败，请检查剩余空间")}
        }
    }
    internal fun removeTextBookmark(bookmark:Bookmark) {
        lifecycleScope.launch {
            try { app.repository.saveBookmark(bookmark.copy(deleted=true,updatedAt=System.currentTimeMillis()),ownerKey) }
            catch(cancel:CancellationException){throw cancel}
            catch(_:Exception){message("书签删除失败")}
        }
    }
    internal fun toggleCurrentBookmark() {
        if(state.book?.format!="pdf")return
        val locator = navigator?.currentLocator?.value ?: return
        lifecycleScope.launch {
            try {
                val existing = activeBookmark
                if (existing != null) app.repository.saveBookmark(existing.copy(deleted = true, updatedAt = System.currentTimeMillis()), ownerKey)
                else app.repository.saveBookmark(Bookmark(book.hash, UUID.randomUUID().toString(), book.format,
                    locator.title ?: "本页书签", locator.toJSON().toString(), System.currentTimeMillis()), ownerKey)
                refreshBookmarkState(locator)

            } catch (e: Exception) { message("书签保存失败") }
        }
    }

    internal fun rename(mark: Bookmark, name: String) {
        lifecycleScope.launch {
            attempt({ message("书签保存失败") }) {
                app.repository.saveBookmark(mark.copy(label = name.trim().take(1024).ifBlank { mark.label },
                    updatedAt = System.currentTimeMillis()), ownerKey)
            }
        }
    }

    internal fun jumpPage(page: Int) {
        lifecycleScope.launch {
            attempt({ message("无法跳转到该页") }) {
                val positions = publication.positions()
                if (page !in 1..positions.size) message("页码超出范围，共 "+positions.size+" 页")
                else jumpTo(positions[page - 1])
            }
        }
    }
    internal fun setPdfFit(width: Boolean) {
        val pdf = findPdf(container) ?: return
        if (width) pdf.fitToWidth(pdf.currentPage) else {
            pdf.resetZoom()
            pdf.jumpTo(pdf.currentPage, false)
        }
        saveProgress()
    }

    internal fun saveBookAppearance(value: ReadingAppearance, overrides: BookAppearanceOverrides?) {
        val hash = book.hash
        val next = checkNotNull(overrides)
        bookAppearance = checkNotNull(bookAppearance).copy(overrides = next)
        if (readingTheme != value.theme) applyTheme(value.theme)
        if (state.preferences != value.settings) {
            state.preferences = value.settings
            applyEpubSettings()
        }
        app.applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { app.settings.saveBookAppearance(hash, next) }
            catch (_: java.io.IOException) {
                withContext(Dispatchers.Main) { if (!isDestroyed) message("阅读设置保存失败") }
            }
        }
    }

    internal fun startSearch(value: String) {
        searchJob?.cancel()
        results.clear()
        val query = value.trim()
        state.lastSearch = query
        if (query.isBlank()) { searchStatus = ""; return }
        searchStatus = getString(R.string.reading_search_query, query)
        searchJob = lifecycleScope.launch {
            try {
                if (book.format == "pdf") {
                    withContext(Dispatchers.IO) {
                        PDFBoxResourceLoader.init(applicationContext)
                        val memory = MemoryUsageSetting.setupMixed(8L * 1024 * 1024).apply { tempDir = cacheDir }
                        PDDocument.load(app.repository.file(book), memory).use { document ->
                            val positions = publication.positions()
                            val stripper = PDFTextStripper()
                            for (page in 1..document.numberOfPages) {
                                ensureActive()
                                stripper.startPage = page; stripper.endPage = page
                                val text = stripper.getText(document)
                                val index = text.indexOf(query, ignoreCase = true)
                                if (index >= 0 && page <= positions.size) {
                                    val snippet = text.substring((index - 30).coerceAtLeast(0), (index + query.length + 80).coerceAtMost(text.length)).replace('\n', ' ').trim()
                                    withContext(Dispatchers.Main) { results += "第 $page 页 · $snippet" to positions[page - 1] }
                                }
                            }
                        }
                    }
                } else {
                    val iterator = publication.search(query) ?: error("此书无法搜索正文")
                    try {
                        while (isActive) {
                            val batch = withContext(Dispatchers.IO) { iterator.next() }
                            if (batch.isFailure) error("读取章节失败，搜索未完成")
                            val locators = batch.getOrNull()?.locators ?: break
                            for (locator in locators) {
                                val snippet = (locator.text.before.orEmpty().takeLast(24) + locator.text.highlight.orEmpty() + locator.text.after.orEmpty().take(60))
                                    .replace(Regex("\\s+"), " ").trim()
                                val text = listOfNotNull(locator.title?.takeIf { it.isNotBlank() }, snippet.ifBlank { null }).joinToString(" · ").ifBlank { "搜索结果" }
                                results += text to locator
                            }
                            searchStatus = getString(R.string.reading_search_progress, results.size)
                            if (results.size >= 500) break
                        }
                    } finally { iterator.close() }
                }
                searchStatus = if (results.isEmpty()) (if (book.format == "pdf") "未找到结果（扫描 PDF 没有文本层）" else "未找到“$query”")
                    else "共 ${results.size} 条${if (results.size >= 500) "（已达上限）" else ""}"
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { searchStatus = e.message ?: "搜索失败" }
        }
    }
    private fun findPdf(view: View): PDFView? {
        if (view is PDFView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findPdf(view.getChildAt(i))?.let { return it }
        return null
    }
}
