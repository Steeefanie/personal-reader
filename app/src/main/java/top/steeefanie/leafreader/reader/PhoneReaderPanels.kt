package top.steeefanie.leafreader.reader

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.widget.FrameLayout.LayoutParams as Frame
import android.widget.LinearLayout.LayoutParams as Row
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.storage.Bookmark
import top.steeefanie.leafreader.ui.*

/** Reading overlays share one inset policy, with a separate window for IME and back handling. */
internal class PhoneReaderPanels(
    private val host: ReaderActivity,
    private val source: View,
    private val showingChanged: (Boolean) -> Unit,
) {
    private var current: Panel? = null
    val visibleSheet: View? get() = current?.takeIf { it.kind == Kind.PAGE && it.dialog.isShowing }?.page
    private var refreshMarks: (() -> Unit)? = null
    fun bookmarksChanged() = refreshMarks?.invoke()
    fun close() { current?.closeImmediately() }
    fun updateColors() { current?.updateColors() }

    private enum class Kind { MENU, PAGE }

    private inner class Panel(val kind: Kind, anchor: View? = null) {
        private var closing = false
        private var afterDismiss: (() -> Unit)? = null
        private val overlayDialog = object : Dialog(host, R.style.ReaderSheetWindow) {
            override fun dismiss() {
                if (closing || !isShowing) return
                closing = true
                when {
                    host.isFinishing || host.isDestroyed -> dismissNow()
                    slide != null -> slide.close(::dismissNow)
                    reveal != null -> reveal.close(::dismissNow)
                    else -> dismissNow()
                }
            }

            fun dismissNow() {
                slide?.dispose()
                reveal?.dispose()
                super.dismiss()
            }

            override fun onWindowFocusChanged(hasFocus: Boolean) {
                super.onWindowFocusChanged(hasFocus)
                if (hasFocus) updateColors()
            }

            override fun dispatchTouchEvent(event: MotionEvent) = closing || super.dispatchTouchEvent(event)
        }
        val dialog: Dialog get() = overlayDialog
        val win = checkNotNull(dialog.window)
        val root = FrameLayout(host).apply { clipChildren = false; clipToPadding = false }
        private val bounds = FrameLayout(host).apply { clipChildren = false; clipToPadding = false }
        val page = host.column()
        var scrollTarget: View? = null
        private val body = FrameLayout(host).apply { clipChildren = false; clipToPadding = false }
        private val scrim = if (kind == Kind.PAGE) View(host).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(0x47000000)
        } else null
        private val slide = scrim?.let { PhonePanelSlide(root, body, it) }
        private val glass = if (kind == Kind.PAGE) null else LiquidGlassLayout(
            host, cornerDp = 26, material = GlassMaterial.MENU,
        ).also { it.source = this@PhoneReaderPanels.source }
        private val reveal = glass?.let { GlassReveal(it, anchor) }
        var onClose: () -> Unit = {}

        init {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            win.configurePhoneWindow()
            win.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            win.setWindowAnimations(0)
            win.setLayout(-1, -1)
            root.setOnClickListener { dialog.dismiss() }
            body.isClickable = true
            val gap = host.dp(18)
            val frame = Frame(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            scrim?.let { root.addView(it, Frame(-1, -1)) }
            if (kind == Kind.PAGE) {
                frame.height = -1
                frame.topMargin = host.dp(14)
                page.clipChildren = false
                page.clipToPadding = false
                body.addView(PhoneScrollStage(host) { scrollTarget?.takeIf { it.isShown } }.apply {
                    addView(page, Frame(-1, -1))
                }, Frame(-1, -1))
            } else {
                val scroller = ScrollView(host).apply {
                    isVerticalScrollBarEnabled = false
                    addView(page, Frame(-1, -2))
                }
                checkNotNull(glass).addView(scroller, Frame(-1, -2))
                body.addView(glass, Frame(-1, -2))
                frame.setMargins(gap, gap, gap, host.dp(12))
                frame.gravity = Gravity.BOTTOM or Gravity.END
            }
            bounds.addView(body, frame)
            root.addView(bounds, Frame(-1, -1))
            bounds.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (kind != Kind.PAGE) {
                    val max = host.dp(228)
                    val width = minOf(max, v.width - v.paddingLeft - v.paddingRight - gap * 2)
                    if (width > 0 && width != frame.width) {
                        frame.width = width
                        body.layoutParams = frame
                    }
                }
            }
            ViewCompat.setOnApplyWindowInsetsListener(bounds) { v, insets ->
                val bars = insets.phoneControlInsets(host.phoneStatusBarVisible)
                val bottom = maxOf(bars.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
                if (kind == Kind.PAGE) {
                    v.setPadding(0, bars.top, 0, 0)
                    page.setPadding(bars.left, 0, bars.right, bottom)
                } else v.setPadding(bars.left, bars.top, bars.right, bottom)
                insets
            }
            dialog.setContentView(root)
            dialog.setOnDismissListener {
                if (current === this) current = null
                showingChanged(false)
                onClose()
                afterDismiss?.invoke()
                afterDismiss = null
            }
        }

        fun show() {
            current = this
            showingChanged(true)
            updateColors()
            dialog.show()
            ViewCompat.requestApplyInsets(root)
            slide?.open()
            reveal?.open()
        }

        fun updateColors() {
            win.applyPhoneSystemBars(host.palette, host.phoneStatusBarVisible)
            if (kind == Kind.PAGE) page.background = host.phoneSheetBackground(host.palette.card)
            ViewCompat.requestApplyInsets(root)
            glass?.invalidateBackdrop()
            glass?.invalidate()
        }

        fun closeImmediately() {
            closing = true
            afterDismiss = null
            overlayDialog.dismissNow()
        }

        fun finishThen(action: () -> Unit) {
            if (closing) return
            afterDismiss = action
            dialog.dismiss()
        }

        fun closeButton() = host.phonePanelButton { dialog.dismiss() }
    }

    data class Action(val icon: Glyph, val name: String, val click: () -> Unit)

    fun menu(actions: List<Action>, anchor: View?) = with(host) {
        val panel = Panel(Kind.MENU, anchor)
        panel.page.apply {
            pad(8, 9)
            actions.forEach { action ->
                val item = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    pad(14, 8)
                    isFocusable = true
                    background = phoneRipple(radius = 18)
                    contentDescription = action.name
                    addView(ImageView(context).apply {
                        setImageDrawable(PaperIcon(action.icon, palette.ink))
                    }, Row(dp(22), dp(22)))
                    addView(label(action.name, 16f), Row(0, -2, 1f).apply { marginStart = dp(12) })
                    setOnClickListener { panel.finishThen(action.click) }
                }
                addView(item, Row(-1, -2))
            }
        }
        panel.show()
    }

    data class Chapter(val name: String, val depth: Int, val page: Int?)

    fun contents(
        title: String, counter: String, chapters: List<Chapter>, active: Int, startInMarks: Boolean,
        pdf: Boolean, bookmarks: () -> List<Bookmark>, jumpChapter: (Int) -> Unit,
        jumpBookmark: (Bookmark) -> Unit, edit: (Bookmark) -> Unit,
    ) = with(host) {
        val panel = Panel(Kind.PAGE)
        val colors = palette
        val content = panel.page
        content.addView(phonePanelHeader(column().apply {
            gravity = Gravity.CENTER
            addView(phoneFadingLabel(title, 16f).strong().apply {
                gravity = Gravity.CENTER
            })
            if (counter.isNotBlank()) addView(label(counter, 12f).apply {
                gravity = Gravity.CENTER
                setTextColor(colors.secondary)
            })
        }, panel.closeButton()), Row(-1, -2))
        var marks = startInMarks
        val list = ListView(host).apply {
            divider = null
            selector = phoneRipple(radius = 18)
            clipToPadding = false
            pad(8, 8)
            enablePhoneScrollFeather()
        }
        panel.scrollTarget = list
        val empty = label("", 16f).apply { gravity = Gravity.CENTER; pad(24, 24); setTextColor(colors.secondary) }
        val adapter = object : BaseAdapter() {
            override fun getCount() = if (marks) bookmarks().size else chapters.size
            override fun getItem(position: Int): Any = if (marks) bookmarks()[position] else chapters[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                val line = convert as? LinearLayout ?: row().apply {
                    minimumHeight = dp(50)
                    addView(phoneFadingLabel("", 16f), Row(0, -2, 1f))
                    addView(label("", 14f).apply { setTextColor(colors.secondary) }, Row(-2, -2).apply { marginStart = dp(10) })
                }
                val chapter = if (marks) null else chapters[position]
                val chosen = !marks && position == active
                val caption = line.getChildAt(0) as TextView
                caption.text = chapter?.name ?: TextBookmarks.display(bookmarks()[position])
                caption.setTextColor(if (marks || chosen || chapter?.depth == 0) colors.ink else colors.secondary)
                caption.setTypeface(null, if (chapter?.depth == 0 && chapters.getOrNull(position + 1)?.depth == 1)
                    android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                (line.getChildAt(1) as TextView).text = chapter?.page?.let { host.getString(R.string.toc_page_number, it) }.orEmpty()
                line.setPadding(dp(14 + (chapter?.depth ?: 0).coerceAtMost(5) * 12), dp(11), dp(14), dp(11))
                line.background = if (chosen) paperBackground(colors.selected, radius = 17) else null
                return line
            }
        }
        fun refresh(reset: Boolean) {
            empty.text = when {
                !marks -> "本书没有目录"
                pdf -> "暂无书签\n点击阅读页右上角添加本页书签"
                else -> "暂无书签\n长按正文选字后添加书签"
            }
            adapter.notifyDataSetChanged()
            if (reset) list.setSelection(if (!marks) (active - 2).coerceAtLeast(0) else 0)
        }
        content.addView(phonePanelSegments(listOf("章节", "书签"), if (marks) 1 else 0) { index ->
            marks = index == 1
            refresh(true)
        })
        content.addView(FrameLayout(host).apply {
            addView(list, Frame(-1, -1))
            addView(empty, Frame(-1, -1))
        }, Row(-1, 0, 1f))
        list.emptyView = empty
        list.adapter = adapter
        list.setOnItemClickListener { _, _, index, _ ->
            if (marks) bookmarks().getOrNull(index)?.let { mark -> panel.finishThen { jumpBookmark(mark) } }
            else panel.finishThen { jumpChapter(index) }
        }
        list.setOnItemLongClickListener { _, _, index, _ ->
            if (marks) bookmarks().getOrNull(index)?.let(edit)
            marks
        }
        refreshMarks = { if (marks) refresh(false) }
        panel.onClose = { refreshMarks = null }
        refresh(true)
        panel.show()
    }

    fun searchResultsAdapter(): ArrayAdapter<String> = object : ArrayAdapter<String>(host, android.R.layout.simple_list_item_1) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            ((convertView as? TextView) ?: host.phoneFadingLabel("", PaperText.DETAIL).apply {
                minHeight = host.dp(48)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                pad(16, 9)
            }).apply { text = getItem(position) }
    }

    fun search(
        lastQuery: String,
        adapter: ArrayAdapter<String>,
        submit: (String, TextView) -> Unit,
        jump: (Int) -> Unit,
        cancel: () -> Unit,
    ) = with(host) {
        val panel = Panel(Kind.PAGE)
        val content = panel.page
        content.isFocusableInTouchMode = true
        val status = label("输入关键词搜索本书", 14f).apply { pad(22, 8); setTextColor(palette.secondary) }
        val field = phonePanelSearchField("在此书中搜索", "搜索正文").apply {
            setText(lastQuery)
            setSelection(text.length)
        }
        fun submitQuery() {
            val query = field.text.toString().trim()
            if (query.isBlank()) return
            val hadFocus = field.hasFocus()
            content.requestFocus()
            WindowInsetsControllerCompat(panel.win, field).hide(WindowInsetsCompat.Type.ime())
            if (hadFocus) (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(field.windowToken, 0)
            submit(query, status)
        }
        content.addView(phonePanelHeader(label("搜索书籍", 17f).strong().apply {
            gravity = Gravity.CENTER
        }, panel.closeButton()), Row(-1, -2))
        content.addView(status)
        val results = ListView(host).apply {
            divider = null
            selector = phoneRipple(radius = 18)
            enablePhoneScrollFeather()
            this.adapter = adapter
            setOnItemClickListener { _, _, index, _ -> panel.finishThen { jump(index) } }
        }
        panel.scrollTarget = results
        content.addView(results, Row(-1, 0, 1f))
        content.addView(phonePanelSearchBox(field, submit = ::submitQuery))
        field.setOnEditorActionListener { _, action, event ->
            when {
                action == EditorInfo.IME_ACTION_SEARCH -> { submitQuery(); true }
                event?.keyCode == KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) submitQuery()
                    true
                }
                else -> false
            }
        }
        panel.win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        panel.onClose = cancel
        content.requestFocus()
        panel.show()
        if (lastQuery.isNotBlank()) submitQuery() else {
            field.requestFocus()
            field.post { if (panel.dialog.isShowing) WindowInsetsControllerCompat(panel.win, field).show(WindowInsetsCompat.Type.ime()) }
        }
    }
}
