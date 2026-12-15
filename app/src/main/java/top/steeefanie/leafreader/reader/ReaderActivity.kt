@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package top.steeefanie.leafreader.reader

import android.os.Bundle
import android.view.*
import android.view.KeyEvent
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import top.steeefanie.leafreader.ui.PaperPanel as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.annotation.RequiresApi
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.room.withTransaction
import com.github.barteksc.pdfviewer.PDFView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.text.PDFTextStripper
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
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.storage.*
import top.steeefanie.leafreader.ui.*
import java.util.UUID
import kotlin.math.abs
import top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment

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
    private lateinit var chrome: FrameLayout
    private var phoneControls: PhoneReaderControls? = null
    private var bookBackdrop: PhoneReaderBackdrop? = null
    private var panels: PhoneReaderPanels? = null
    private var readingTheme = ReadingTheme.ORIGINAL
    private var bookAppearance: BookReadingAppearance? = null
    private var appearancePanel: AlertDialog? = null
    private lateinit var chromeTitle: TextView
    private lateinit var topBookmarkButton: ImageButton
    private lateinit var moreButton: ImageButton
    private lateinit var formatTool: LinearLayout
    private lateinit var toolbarDivider:View
    private lateinit var location: TextView
    private lateinit var footerPage: TextView
    private var pageCounter = ""
    private lateinit var bookmarksPanel: LinearLayout
    private lateinit var bookmarksList: LinearLayout
    private lateinit var readingRoot: FrameLayout
    private var chapterPage=0
    private var chapterPages=0
    private var pdfPages=0
    private var activeBookmark:Bookmark?=null
    private lateinit var container: FragmentContainerView
    private var searchJob: Job? = null
    private var openDialogs = 0
        set(value) {
            field = value.coerceAtLeast(0)
            updateToolbarDivider()
            if (field == 0) checkRemoteAfterLayout()
        }
    private data class RemoteTarget(val progress: Progress, val locator: Locator)
    private var pendingRemote: RemoteTarget? = null
    private var progressSession: Repository.ReadingSession? = null
    private var dismissedAt: String? = null
    private val showingMarks get() = ::bookmarksPanel.isInitialized && bookmarksPanel.isVisible
    private val dialogVisible get() = openDialogs > 0
    private var restoringPdf = false
    private var readyToSave = false
    private var dragging = false
    private var selectionGesture=false
    private var pdfTouchX: Float? = null
    private var pdfTouchY = 0f
    private var ownerKey = "local"
    private var textBookmarks:TextBookmarkController?=null
    private var bookmarkSnapshot=emptyList<Bookmark>()
    private lateinit var returnToOrigin:View
    private var ignoreJumpHistory=false
    private var manualTurnFrom:String?=null
    private fun positionKey(locator:Locator)=listOf(locator.href.toString(),locator.locations.progression,locator.locations.position).joinToString("|")


    override fun onCreate(savedInstanceState: Bundle?) {
        // Reader factories depend on an asynchronously opened publication. Rebuild the fragment
        // from persisted Locator instead of restoring a factory-less Fragment after process death.
        super.onCreate(null)
        if (!BuildConfig.PHONE_EDITION) WindowCompat.setDecorFitsSystemWindows(window, false)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (textBookmarks?.isSelecting == true || textBookmarks?.hasPopup == true) {
                    textBookmarks?.finishSelection()
                    return
                }
                if (chrome.isVisible) {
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
        if (BuildConfig.PHONE_EDITION) bookColors = UiColors.forBook(readingTheme)
        val root = if (BuildConfig.PHONE_EDITION) object : FrameLayout(this) {
            @RequiresApi(26)
            override fun onDescendantInvalidated(child: View, target: View) {
                super.onDescendantInvalidated(child, target)
                if (child === bookBackdrop) phoneControls?.invalidateGlass()
            }
        } else FrameLayout(this)
        readingRoot = root
        root.setBackgroundColor(palette.page)
        container = FragmentContainerView(this).apply {
            id = R.id.reader_container
            // Keep focus across touch input. Otherwise Android can consume the first
            // PageDown / D-pad event to select a focus target before dispatchKeyEvent.
            isFocusableInTouchMode = true
            requestFocus()
        }
        val backdrop = if (BuildConfig.PHONE_EDITION) {
            PhoneReaderBackdrop(this).also {
                bookBackdrop = it
                it.addView(container, FrameLayout.LayoutParams(-1, -1))
            }
        } else container
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        if (!BuildConfig.PHONE_EDITION) {
            footerPage = label("", PaperText.DETAIL).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(palette.page)
                setTextColor(palette.secondary)
                contentDescription = "阅读页码"
                visibility = View.GONE
            }
            root.addView(footerPage, FrameLayout.LayoutParams(-1, dp(24), Gravity.BOTTOM))
        }
        if (BuildConfig.PHONE_EDITION) {
            panels = PhoneReaderPanels(this, backdrop) { opened ->
                openDialogs += if (opened) 1 else -1
            }
            val controls = PhoneReaderControls(this, backdrop, ::finish, {
                if (state.book?.format == "pdf") toggleCurrentBookmark() else contents(startInMarks = true)
            }, ::more, ::returnFromJump)
            phoneControls = controls
            chrome = controls
            returnToOrigin = controls.returnButton
            controls.recolor()
        } else {
            chrome = FrameLayout(this)
            buildEinkChrome()
            returnToOrigin = button("返回原处", action = ::returnFromJump).apply {
                textSize = PaperText.DETAIL
                minHeight = dp(32)
                minimumHeight = dp(32)
                pad(12, 4)
                background = paperBackground(android.graphics.Color.WHITE, Paper.INK, 18)
                contentDescription = "返回原处"
            }
        }
        root.addView(chrome, FrameLayout.LayoutParams(-1, -1))
        returnToOrigin.visibility = if (state.jumpOrigin == null) View.GONE else View.VISIBLE
        if (!BuildConfig.PHONE_EDITION) {
            root.addView(returnToOrigin, FrameLayout.LayoutParams(-2, dp(36), Gravity.TOP or Gravity.START).apply {
                leftMargin = dp(16)
                topMargin = dp(68)
            })
        }
        installRoot(root, readingViewport = BuildConfig.PHONE_EDITION)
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
                AlertDialog.Builder(this@ReaderActivity).setTitle("无法阅读")
                    .setMessage(e.message ?: "文件无法打开")
                    .setPositiveButton("返回书库") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            }
        }
    }

    private fun buildEinkChrome() {
        val topBar=column()
        topBar.addView(row().apply{
            pad(16,6);minimumHeight=dp(60)
            chromeTitle=label("正在打开…",PaperText.BODY).strong().apply{contentDescription="阅读书名";maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END}
            addView(chromeTitle,LinearLayout.LayoutParams(-2,-2).apply{rightMargin=dp(16)})
            location=label("",PaperText.BODY).apply{contentDescription="阅读章节与进度";setTextColor(Paper.secondary);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END}
            addView(location,LinearLayout.LayoutParams(0,-2,1f).apply{rightMargin=dp(8)})
            topBookmarkButton=iconButton(Glyph.BOOKMARK,"添加书签"){toggleCurrentBookmark()}.apply{visibility=View.GONE}
            addView(topBookmarkButton)
            moreButton=iconButton(Glyph.MORE,"更多阅读操作"){more()}.apply{visibility=View.GONE}
            addView(moreButton)
            addOnLayoutChangeListener { view,left,_,right,_,_,_,_,_ ->
                val buttons=(if(topBookmarkButton.isVisible)dp(48) else 0)+(if(moreButton.isVisible)dp(48) else 0)
                val available=(right-left-view.paddingLeft-view.paddingRight-buttons-dp(24)).coerceAtLeast(0)
                val limit=available/2
                if(chromeTitle.maxWidth!=limit)chromeTitle.maxWidth=limit
            }
        });topBar.addView(rule(0))
        chrome.addView(topBar,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        val bottom=column()
        bookmarksList=column()
        bookmarksPanel=column().apply {
            visibility=View.GONE
            addView(rule(0))
            addView(row().apply {
                pad(16,10)
                addView(label("书签",PaperText.BODY).strong(),LinearLayout.LayoutParams(0,-2,1f))
            })
            addView(rule(0))
            val maxPanel=(resources.displayMetrics.heightPixels*.4f).toInt()
            val scroll=object:ScrollView(this@ReaderActivity){
                override fun onMeasure(w:Int,h:Int)=super.onMeasure(w,MeasureSpec.makeMeasureSpec(maxPanel,MeasureSpec.AT_MOST))
            }.apply{addView(bookmarksList)}
            addView(scroll,LinearLayout.LayoutParams(-1,-2))
        }
        bottom.addView(bookmarksPanel)
        bottom.addView(rule(0))
        bottom.addView(row().apply{
            pad(8,0)
            fun tool(glyph:Glyph,title:String,action:()->Unit){
                addView(column().apply{
                    if(glyph==Glyph.TYPE)formatTool=this
                    gravity=Gravity.CENTER;background=touchBackground();isFocusable=true;contentDescription=title
                    addView(ImageView(context).apply{setImageDrawable(PaperIcon(glyph))},LinearLayout.LayoutParams(dp(28),dp(28)))
                    setOnClickListener {
                        if (navigator != null && readyToSave) action()
                        else message("正在加载页面，请稍后再试")
                    }
                },LinearLayout.LayoutParams(0,dp(Paper.BOTTOM_BAR_HEIGHT),1f))
            }
            addView(readerBackButton("返回书库"){finish()})
            toolbarDivider=View(context).apply { setBackgroundColor(Paper.INK);contentDescription="阅读工具栏分隔线" }
            addView(toolbarDivider,LinearLayout.LayoutParams(dp(1),dp(22)))
            tool(Glyph.TOC,"目录"){hideBookmarks();contents()}
            tool(Glyph.SEARCH,"搜索"){hideBookmarks();searchPrompt()}
            tool(Glyph.TYPE,"排版") {
                hideBookmarks()
                if (state.book?.format == "pdf") jumpPage() else settingsDialog(topBar)
            }
            tool(Glyph.BOOKMARK,"书签"){toggleBookmarksPanel()}
        },LinearLayout.LayoutParams(-1,dp(Paper.BOTTOM_BAR_HEIGHT)))
        chrome.addView(bottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        topBar.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
            val params=returnToOrigin.layoutParams as FrameLayout.LayoutParams
            val margin=topBar.bottom+dp(8)
            if(params.topMargin!=margin){params.topMargin=margin;returnToOrigin.layoutParams=params}
        }
    }

    private fun applyTheme(theme: ReadingTheme) {
        readingTheme = theme
        bookColors = UiColors.forBook(theme)
        val colors = palette
        readingRoot.setBackgroundColor(colors.page)
        bookBackdrop?.paperColor = colors.page
        applyPhoneSystemBars()
        panels?.updateColors()
        (navigator?.publicationView as? top.steeefanie.leafreader.reader.epub.NativeEpubView)?.applyPaper(theme)
        findPdf(container)?.setBackgroundColor(colors.page)
        phoneControls?.recolor()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (BuildConfig.PHONE_EDITION && ::readingRoot.isInitialized) applyTheme(readingTheme)
    }

    private fun createNavigator() {
        if (BuildConfig.PHONE_EDITION) {
            phoneControls?.updateBookmark(book.format == "pdf", false)
        } else {
            chromeTitle.text = book.title
            moreButton.visibility = if (book.format == "pdf") View.VISIBLE else View.GONE
            topBookmarkButton.visibility = moreButton.visibility
            formatTool.contentDescription = if (book.format == "pdf") "页码" else "排版"
        }
        if(book.format=="epub")textBookmarks=TextBookmarkController(this,lifecycleScope,
            { navigator as? top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment },{ hideChrome() },::addTextBookmark,::removeTextBookmark)
        val initial = state.initialProgress?.locator?.let { Locator.fromJSON(JSONObject(it)) }
        val fragment: Fragment = if (book.format == "epub") {
            top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment().apply {
                publication = this@ReaderActivity.publication
                initialLocator = initial
                submit(state.preferences)
                typefaceLoader = { settings -> app.fonts.readingTypeface(settings.font, settings.fontWeight) }
                onPageLoaded = { readyToSave = true; checkRemoteAfterLayout() }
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
                if (BuildConfig.PHONE_EDITION) pdf.setBackgroundColor(palette.page)
                pdf.post {
                    if (isDestroyed) return@post
                    if (progress != null) {
                        restorePdfViewport(pdf, progress, initial)
                    }
                    readyToSave = true;pdfPages=pdf.pageCount;updatePageCounter(navigator?.currentLocator?.value)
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
        if (BuildConfig.PHONE_EDITION) applyTheme(readingTheme)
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
                    if (BuildConfig.PHONE_EDITION) panels?.bookmarksChanged()
                    else if (bookmarksPanel.isVisible) fillBookmarks()
                }
            }
        }
        chrome.visibility = View.GONE
    }

    private fun applyEpubSettings() {
        val epub = navigator as? top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment ?: return
        manualTurnFrom = null
        epub.submit(state.preferences)
    }

    private fun showLocation(locator: Locator) {
        updatePageCounter(locator)
        if (BuildConfig.PHONE_EDITION || !chrome.isVisible) return
        val progress = top.steeefanie.leafreader.library.ProgressLabels.formatLocation(
            book.format, locator.locations.position, locator.locations.totalProgression, publication.metadata.numberOfPages ?: 0
        )
        location.text = if (book.format == "pdf" || locator.title.isNullOrBlank()) progress else "${locator.title} · $progress"
    }
    private fun updatePageCounter(locator:Locator?){
        val pdf = state.book?.format == "pdf"
        val pages = if (pdf) {
            val total = pdfPages.takeIf { it > 0 } ?: state.publication?.metadata?.numberOfPages ?: 0
            if (total > 0) (locator?.locations?.position ?: 1) to total else null
        } else (navigator as? NativeEpubNavigatorFragment)?.screenPages
        pageCounter = pages?.let { (page, total) -> "$page / $total" }.orEmpty()
        if (!BuildConfig.PHONE_EDITION && footerPage.text.toString() != pageCounter) footerPage.text = pageCounter
        if (!chrome.isVisible) return
        phoneControls?.updatePage(state.book?.title.orEmpty(),
            if (!pdf && chapterPages > 0) (chapterPages - chapterPage).coerceAtLeast(0) else null,
            pages?.first, pages?.second)
    }
    private fun applyReadingDisplay(){
        val settings=state.preferences
        if (BuildConfig.PHONE_EDITION) {
            // installRoot allocates the safe insets once. The tools overlay that viewport.
            applyPhoneSystemBars()
            panels?.updateColors()
            ViewCompat.requestApplyInsets(readingRoot)
            return
        }
        val epub=state.book?.format=="epub"
        val height=maxOf(dp(24),footerPage.lineHeight+dp(4))
        updateFooterVisibility()
        footerPage.layoutParams=(footerPage.layoutParams as FrameLayout.LayoutParams).apply{this.height=height}
        container.layoutParams=(container.layoutParams as FrameLayout.LayoutParams).apply{
            bottomMargin=if(settings.showPageNumbers)height else dp(if(epub)0 else 12)
            // EPUB adds its own vertical padding during pagination. PDF uses the viewport margins.
            topMargin=dp(when {
                settings.showStatusBar -> if(epub)0 else 4
                epub -> 8
                else -> 14
            })
        }
        val control = WindowInsetsControllerCompat(window, readingRoot)
        control.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (settings.showStatusBar) control.show(WindowInsetsCompat.Type.statusBars())
        else control.hide(WindowInsetsCompat.Type.statusBars())
        ViewCompat.requestApplyInsets(readingRoot)
    }
    private suspend fun loadBookSettings(): ReadingSettings {
        val appearance = app.settings.readBookAppearance(book.hash)
        bookAppearance = appearance
        val effective = appearance.effective
        if (BuildConfig.PHONE_EDITION && effective.theme != readingTheme) applyTheme(effective.theme)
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
                if (!BuildConfig.PHONE_EDITION ||
                    latest.copy(showPageNumbers = previous.showPageNumbers, touchTurnPage = previous.touchTurnPage) != previous
                ) applyEpubSettings()
            }
        }
    }
    private fun updateToolbarDivider() {
        if(::toolbarDivider.isInitialized)toolbarDivider.visibility=
            if(dialogVisible || showingMarks)View.INVISIBLE else View.VISIBLE
    }
    private fun hideChrome() {
        setChromeVisible(false)
        hideBookmarks()
        updateToolbarDivider()
    }
    private fun toggleChrome() {
        if (chrome.isVisible) hideChrome() else setChromeVisible(true)
    }
    private fun setChromeVisible(visible: Boolean) {
        chrome.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) navigator?.currentLocator?.value?.let {
            showLocation(it)
            refreshBookmarkState(it)
        }
        bookBackdrop?.showShades = visible
        if (!BuildConfig.PHONE_EDITION) updateFooterVisibility()
    }
    private fun updateFooterVisibility() {
        footerPage.visibility = if (state.preferences.showPageNumbers) View.VISIBLE else View.GONE
    }
    private fun turn(forward: Boolean): Boolean {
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
                    if (showingMarks) pageScroll(bookmarksPanel, forward) else turn(forward)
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
        if (state.preferences.touchTurnPage && state.book?.format == "pdf" && !dialogVisible && !chrome.isVisible) {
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
        if (isFinishing || isDestroyed || !readyToSave || dialogVisible || showingMarks ||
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
        showDialog(AlertDialog.Builder(this).setTitle("云端阅读位置已更新")
            .setMessage("是否跳转到云端位置？当前页面保持不变，继续阅读会保存新的本地进度。")
            .setPositiveButton("跳转") { _, _ ->
                val latest = pendingRemote ?: return@setPositiveButton
                pendingRemote = null
                // A chapter jump can still be loading if the user immediately leaves the reader.
                dismissedAt = if (pdf == null) saveAnchor(current) else null
                if (performJump { navigator?.go(latest.locator, false) == true }) {
                    if (pdf != null) postPdfViewport(pdf, latest.progress, latest.locator)
                } else {
                    dismissedAt = saveAnchor(current)
                    message("无法跳转到云端位置")
                }
            }
            .setNegativeButton("继续当前阅读") { _, _ ->
                pendingRemote = null
                dismissedAt = null
                saveProgress()
            }
            .setOnCancelListener {
                // Back/outside dismissal alone is not a decision to overwrite a newer position.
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
        currentPoint()?.let { state.jumpOrigin=it;returnToOrigin.visibility=View.VISIBLE }
    }
    private fun clearJumpOrigin() { state.jumpOrigin=null;returnToOrigin.visibility=View.GONE }
    private fun performJump(action:()->Boolean):Boolean {
        manualTurnFrom=null
        val origin=currentPoint() ?: return false
        textBookmarks?.finishSelection();hideChrome()
        ignoreJumpHistory=true
        val accepted=try { action() } finally { ignoreJumpHistory=false }
        if(accepted){state.jumpOrigin=origin;returnToOrigin.visibility=View.VISIBLE}
        return accepted
    }
    private fun jumpTo(locator:Locator) { performJump { navigator?.go(locator,false) ?: false } }
    private fun jumpToBookmark(bookmark: Bookmark) {
        val locator = runCatching { Locator.fromJSON(JSONObject(bookmark.locator)) }.getOrNull()
        if (locator == null) message("无法跳转到该书签") else jumpTo(locator)
    }
    private fun returnFromJump() {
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
    override fun onPause() { state.saveJob?.cancel(); saveProgress(closing = true); super.onPause() }
    override fun onDestroy() { appearancePanel?.dismiss();panels?.close();searchJob?.cancel();textBookmarks?.close(); navigator?.removeInputListener(input); navigator = null; super.onDestroy() }

    private fun contents(startInMarks: Boolean = false) {
        val nav = navigator ?: return
        if (!readyToSave) { message("正在加载页面，请稍后再试"); return }
        val entries = mutableListOf<Link>()
        val chapters = mutableListOf<PhoneReaderPanels.Chapter>()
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
                chapters += PhoneReaderPanels.Chapter(link.title ?: "章节", depth, page?.takeIf { it > 0 })
                flatten(link.children, depth + 1)
            }
        }
        flatten(publication.tableOfContents, 0)
        val current = if (nav is NativeEpubNavigatorFragment) nav.currentContentsIndex(entries) else {
            val page = nav.currentLocator.value.locations.position ?: 1
            chapters.indices.filter { (chapters[it].page ?: Int.MAX_VALUE) <= page }
                .maxByOrNull { chapters[it].page ?: 0 } ?: -1
        }
        fun jumpChapter(index: Int) {
            if (!performJump { nav.go(entries[index], false) }) message("无法跳转到该目录位置")
        }
        if (BuildConfig.PHONE_EDITION) {
            hideChrome()
            panels?.contents(book.title, pageCounter,
                chapters, current, startInMarks, pdf, { bookmarkSnapshot }, ::jumpChapter,
                ::jumpToBookmark, ::bookmarkActions)
            return
        }
        if (entries.isEmpty()) { message("本书没有目录"); return }
        val labels = chapters.map { "  ".repeat(it.depth.coerceAtMost(8)) + it.name }
        showDialog(AlertDialog.Builder(this).setTitle("目录").fullScreen()
            .setSingleChoiceItems(labels.toTypedArray(), current) { dialog, index ->
                dialog.dismiss()
                jumpChapter(index)
            })
    }

    private fun more() {
        if (navigator == null) return
        if (BuildConfig.PHONE_EDITION) {
            panels?.menu(buildList {
                add(PhoneReaderPanels.Action(Glyph.BOOK, "目录") { contents() })
                add(PhoneReaderPanels.Action(Glyph.SEARCH, "搜索书籍", ::searchPrompt))
                add(PhoneReaderPanels.Action(Glyph.TYPE, "主题与设置", ::themePanel))
                if (book.format == "pdf") {
                    add(PhoneReaderPanels.Action(Glyph.TOC, "跳转页码") { hideChrome(); jumpPage() })
                    add(PhoneReaderPanels.Action(Glyph.FIT_WIDTH, "适合宽度") { hideChrome(); setPdfFit(true) })
                    add(PhoneReaderPanels.Action(Glyph.FIT_PAGE, "整页显示") { hideChrome(); setPdfFit(false) })
                }
            }, phoneControls?.menuAnchor)
            return
        }
        if (book.format == "epub") { message("暂无更多操作"); return }
        showDialog(AlertDialog.Builder(this).setTitle("阅读操作").setItems(arrayOf("跳转页码", "适合宽度", "整页显示")) { _, index ->
            when (index) {
                0 -> jumpPage()
                1 -> setPdfFit(true)
                2 -> setPdfFit(false)
            }
        })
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
        if (state.book?.format != "pdf" || !chrome.isVisible) return
        val current=locator ?: return
        activeBookmark=bookmarkSnapshot.firstOrNull { isOnCurrentPage(it,current) }
        val filled=activeBookmark!=null
        if (BuildConfig.PHONE_EDITION) {
            phoneControls?.updateBookmark(true, filled)
            return
        }
        topBookmarkButton.setImageDrawable(PaperIcon(Glyph.BOOKMARK,filled=filled))
        topBookmarkButton.contentDescription=if(filled)"取消本页书签" else "添加本页书签"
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
    private fun removeTextBookmark(bookmark:Bookmark) {
        lifecycleScope.launch {
            try { app.repository.saveBookmark(bookmark.copy(deleted=true,updatedAt=System.currentTimeMillis()),ownerKey) }
            catch(cancel:CancellationException){throw cancel}
            catch(_:Exception){message("书签删除失败")}
        }
    }
    private fun toggleCurrentBookmark() {
        if(state.book?.format!="pdf")return
        val locator = navigator?.currentLocator?.value ?: return
        lifecycleScope.launch {
            try {
                val existing = activeBookmark
                if (existing != null) app.repository.saveBookmark(existing.copy(deleted = true, updatedAt = System.currentTimeMillis()), ownerKey)
                else app.repository.saveBookmark(Bookmark(book.hash, UUID.randomUUID().toString(), book.format,
                    locator.title ?: "本页书签", locator.toJSON().toString(), System.currentTimeMillis()), ownerKey)
                refreshBookmarkState(locator)
                if (showingMarks) fillBookmarks()
            } catch (e: Exception) { message("书签保存失败") }
        }
    }
    private fun hideBookmarks() {
        if (!showingMarks) return
        bookmarksPanel.visibility = View.GONE
        updateToolbarDivider()
        checkRemoteAfterLayout()
    }
    private fun toggleBookmarksPanel() {
        if (showingMarks) return hideBookmarks()
        fillBookmarks(); bookmarksPanel.visibility = View.VISIBLE;updateToolbarDivider()
    }
    private fun fillBookmarks() {
        if (BuildConfig.PHONE_EDITION) { panels?.bookmarksChanged(); return }
        bookmarksList.removeAllViews()
        if(bookmarkSnapshot.isEmpty()) {
            bookmarksList.addView(label(if(book.format=="pdf")"暂无书签，点右上角添加本页书签" else "暂无书签，长按正文选字后添加",PaperText.DETAIL).apply { pad(16,16);setTextColor(Paper.secondary) })
            return
        }
        bookmarkSnapshot.forEach { bookmark ->
            val title=TextBookmarks.display(bookmark)
            bookmarksList.addView(row().apply {
                pad(20,12);minimumHeight=dp(52);background=touchBackground();isFocusable=true;contentDescription=title
                addView(label(title,PaperText.BODY).apply { maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END },LinearLayout.LayoutParams(0,-2,1f))
                setOnClickListener { jumpToBookmark(bookmark) }
                setOnLongClickListener { bookmarkActions(bookmark);true }
            },LinearLayout.LayoutParams(-1,-2))
            bookmarksList.addView(rule())
        }
    }
    private fun bookmarkActions(bookmark: Bookmark) {
        showDialog(AlertDialog.Builder(this).setTitle(bookmark.label).setItems(arrayOf("修改名称", "删除书签")) { _, action ->
            if (action == 0) {
                val field = EditText(this).apply { applyInputColors(); if (BuildConfig.PHONE_EDITION) background=phoneControlSurface(22);textSize=PaperText.BODY;minHeight=dp(48);setText(bookmark.label); filters = arrayOf(android.text.InputFilter.LengthFilter(1024)) }
                showDialog(AlertDialog.Builder(this).setTitle("书签名称").setView(field.apply { pad(20, 12) })
                    .setPositiveButton("保存") { _, _ -> lifecycleScope.launch { app.repository.saveBookmark(bookmark.copy(label = field.text.toString().ifBlank { bookmark.label }, updatedAt = System.currentTimeMillis()), ownerKey); fillBookmarks() } }
                    .setNegativeButton("取消", null))
            } else lifecycleScope.launch { app.repository.saveBookmark(bookmark.copy(deleted = true, updatedAt = System.currentTimeMillis()), ownerKey); fillBookmarks(); refreshBookmarkState() }
        })
    }
    private fun jumpPage() {
        val field = EditText(this).apply { applyInputColors(); if (BuildConfig.PHONE_EDITION) { background=phoneControlSurface(22);pad(16,8) };textSize=PaperText.BODY;minHeight=dp(48);inputType = android.text.InputType.TYPE_CLASS_NUMBER; hint = "输入页码" }
        showDialog(AlertDialog.Builder(this).setTitle("跳转页码").setView(field).setPositiveButton("跳转") { _, _ ->
            val page = field.text.toString().toIntOrNull()
            lifecycleScope.launch {
                val positions = publication.positions()
                if (page == null || page !in 1..positions.size) message("页码超出范围，共 ${positions.size} 页")
                else jumpTo(positions[page - 1])
            }
        }.setNegativeButton("取消", null))
    }
    private fun setPdfFit(width: Boolean) {
        val pdf = findPdf(container) ?: return
        if (width) pdf.fitToWidth(pdf.currentPage) else {
            pdf.resetZoom()
            pdf.jumpTo(pdf.currentPage, false)
        }
        saveProgress()
    }


    private fun themePanel() {
        hideChrome()
        val appearance = bookAppearance ?: return
        openDialogs++
        appearancePanel = showPhoneAppearance("主题与设置", appearance.effective, appearance,
            typography = book.format == "epub", save = ::saveBookAppearance).also { dialog ->
            dialog.setOnDismissListener {
                appearancePanel = null
                openDialogs--
            }
        }
    }

    private fun saveBookAppearance(value: ReadingAppearance, overrides: BookAppearanceOverrides?) {
        val hash = book.hash
        val next = checkNotNull(overrides)
        bookAppearance = checkNotNull(bookAppearance).copy(overrides = next)
        if (BuildConfig.PHONE_EDITION && readingTheme != value.theme) applyTheme(value.theme)
        if (state.preferences != value.settings) {
            val previous = state.preferences
            state.preferences = value.settings
            if (!BuildConfig.PHONE_EDITION && (previous.showPageNumbers != value.settings.showPageNumbers ||
                previous.showStatusBar != value.settings.showStatusBar)) applyReadingDisplay()
            applyEpubSettings()
        }
        app.applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { app.settings.saveBookAppearance(hash, next) }
            catch (_: java.io.IOException) {
                withContext(Dispatchers.Main) { if (!isDestroyed) message("阅读设置保存失败") }
            }
        }
    }

    private fun settingsDialog(topBar: View) {
        val appearance = bookAppearance ?: return
        openDialogs++
        val panel = showTypography(appearance.effective, appearance, ::saveBookAppearance)
        appearancePanel = panel
        val restoreTop = topBar.isVisible
        val restoreJump = returnToOrigin.isVisible
        if (restoreTop) topBar.visibility = View.INVISIBLE
        if (restoreJump) returnToOrigin.visibility = View.INVISIBLE
        panel.setOnDismissListener {
            appearancePanel = null
            if (restoreTop) topBar.visibility = View.VISIBLE
            if (restoreJump && state.jumpOrigin != null) returnToOrigin.visibility = View.VISIBLE
            openDialogs--
        }
    }

    /** Query field at top and scrollable results below. A selected result jumps and closes. */
    private fun searchPrompt() {
        if (navigator == null) return
        val results = mutableListOf<Pair<String, Locator>>()
        if (BuildConfig.PHONE_EDITION) {
            val phonePanels = panels ?: return
            val adapter = phonePanels.searchResultsAdapter()
            hideChrome()
            phonePanels.search(state.lastSearch, adapter, { query, status ->
                state.lastSearch = query
                results.clear()
                adapter.clear()
                search(query, results, adapter, status)
            }, { index -> results.getOrNull(index)?.let { jumpTo(it.second) } }, { searchJob?.cancel() })
            return
        }
        val adapter = paperTextAdapter<String>()
        val status = label(if (state.lastSearch.isBlank()) "输入关键词后点右上角搜索" else "",PaperText.DETAIL).apply { pad(20, 8); setTextColor(Paper.secondary) }
        val field = EditText(this).apply {
            hint = "搜索正文"; isSingleLine = true; textSize=PaperText.BODY; minHeight = dp(44); pad(12, 6)
            background = if (BuildConfig.PHONE_EDITION) phoneControlSurface(22)
                else paperBackground(android.graphics.Color.WHITE, android.graphics.Color.GRAY)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setText(state.lastSearch)
        }
        val list = ListView(this).apply {
            this.adapter = adapter
            if (BuildConfig.PHONE_EDITION) divider = null
            else { divider = contentDivider(); dividerHeight = dp(1) }
        }
        val content = column().apply {
            addView(row().apply {
                pad(16, 10)
                addView(field, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            })
            addView(status)
            addView(rule())
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        lateinit var dialog: AlertDialog
        fun run() {
            val query = field.text.toString().trim()
            if (query.isEmpty()) return
            state.lastSearch = query
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(field.windowToken, 0)
            field.clearFocus()
            results.clear(); adapter.clear()
            search(query, results, adapter, status)
        }
        val go = iconButton(Glyph.SEARCH, "开始搜索") { run() }
        dialog = AlertDialog.Builder(this).setTitle("搜索")
            .apply { if(BuildConfig.PHONE_EDITION) expandBody() else fullScreen() }
            .hideHeaderRule().setHeaderAction(go).setView(content).create()
        field.setOnEditorActionListener { _, action, event ->
            when {
                action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH -> { run(); true }
                event?.keyCode == KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) run()
                    true
                }
                else -> false
            }
        }
        list.setOnItemClickListener { _, _, index, _ -> results.getOrNull(index)?.let { jumpTo(it.second) }; dialog.dismiss(); hideChrome() }
        openDialogs++
        dialog.setOnDismissListener { openDialogs--; searchJob?.cancel() }
        dialog.show()
        if (state.lastSearch.isNotBlank()) run() else field.requestFocus()
    }
    private fun search(query: String, results: MutableList<Pair<String, Locator>>, adapter: ArrayAdapter<String>, status: TextView) {
        searchJob?.cancel()
        status.text = getString(R.string.reading_search_query, query)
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
                                    withContext(Dispatchers.Main) { results += "第 $page 页 · $snippet" to positions[page - 1]; adapter.add(results.last().first) }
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
                                results += text to locator; adapter.add(text)
                            }
                            status.text = getString(R.string.reading_search_progress, results.size)
                            if (results.size >= 500) break
                        }
                    } finally { iterator.close() }
                }
                status.text = if (results.isEmpty()) (if (book.format == "pdf") "未找到结果（扫描 PDF 没有文本层）" else "未找到“$query”")
                    else "共 ${results.size} 条${if (results.size >= 500) "（已达上限）" else ""}"
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { status.text = e.message ?: "搜索失败" }
        }
    }
    private fun showDialog(builder: AlertDialog.Builder) {
        openDialogs++
        builder.underlyingSheet = panels?.visibleSheet
        builder.create().apply { setOnDismissListener { openDialogs-- }; show() }
    }
    private fun findPdf(view: View): PDFView? {
        if (view is PDFView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findPdf(view.getChildAt(i))?.let { return it }
        return null
    }
}
