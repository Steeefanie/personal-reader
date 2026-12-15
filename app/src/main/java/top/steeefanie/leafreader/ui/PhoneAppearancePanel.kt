package top.steeefanie.leafreader.ui

import android.graphics.Typeface
import android.util.LruCache
import top.steeefanie.leafreader.reader.epub.ChapterLayout
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.reader.epub.EpubChapterParser
import top.steeefanie.leafreader.reader.epub.EpubTypesetter
import top.steeefanie.leafreader.reader.epub.NativeEpubView
import top.steeefanie.leafreader.storage.BookAppearanceOverrides
import top.steeefanie.leafreader.storage.BookReadingAppearance
import top.steeefanie.leafreader.storage.ReadingAppearance
import top.steeefanie.leafreader.storage.ReadingSettings
import top.steeefanie.leafreader.storage.ReadingTheme

internal fun AppCompatActivity.showPhoneAppearance(
    title: String,
    initial: ReadingAppearance,
    book: BookReadingAppearance? = null,
    typography: Boolean = true,
    save: (ReadingAppearance, BookAppearanceOverrides?) -> Unit,
): PaperPanel {
    val content = column().apply { pad(16, 8) }
    val cards = mutableMapOf<ReadingTheme, TextView>()
    val editor = AppearanceEditor(initial, book, save)
    val sample = AppearanceSample(this, initial).also {
        content.addView(it, LinearLayout.LayoutParams(-1, dp(154), 1f).apply { bottomMargin = dp(12) })
    }
    var controls: PhoneTypographyControls? = null
    lateinit var undo: PhonePanelButton
    var panel: PaperPanel? = null

    var displayedTheme: ReadingTheme? = null
    fun refresh() {
        val current = editor.current
        undo.isEnabled = editor.canReset
        sample.render(current)
        if (current.theme == displayedTheme) return
        displayedTheme = current.theme
        panel?.recolorSheet()
        controls?.recolor()
        cards.forEach { (theme, card) ->
            val chosen = theme == current.theme
            card.isSelected = chosen
            val stroke = if (chosen) theme.ink else ColorUtils.setAlphaComponent(theme.ink, 42)
            card.background = phoneRipple(radius = 12, content = paperBackground(theme.paper, radius = 12).apply {
                setStroke(dp(if (chosen) 2 else 1), stroke)
            })
        }
    }

    fun select(next: ReadingAppearance) {
        if (editor.current == next) return
        editor.select(next)
        controls?.show(editor.current.settings)
        refresh()
    }

    undo = phonePanelUndo(editor.resetLabel) {
        editor.reset()
        controls?.show(editor.current.settings)
        refresh()
    }
    ReadingTheme.entries.chunked(3).forEach { group ->
        content.addView(row().apply {
            isBaselineAligned = false
            group.forEachIndexed { index, theme ->
                val card = label(theme.title, 14f).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    pad(4, 4)
                    setTextColor(theme.ink)
                    isFocusable = true
                    contentDescription = (if (theme.dark) "深色" else "浅色") + theme.title
                    setOnClickListener { select(editor.current.copy(theme = theme)) }
                }
                cards[theme] = card
                addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index != 0) marginStart = dp(8) })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }
    if (typography) {
        controls = PhoneTypographyControls(this, initial.settings) { select(editor.current.copy(settings = it)) }.apply {
            previewChanged = { settings -> sample.render(editor.current.copy(settings = settings)) }
        }
        content.addView(controls, LinearLayout.LayoutParams(-1, -2))
    }
    refresh()
    return PaperPanel.Builder(this).setTitle(title).setHeaderAction(undo)
        .setNestedScroller(sample)
        .setView(ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        })
        .fullScreen()
        .show().also { panel = it }
}

private class AppearanceSample(
    private val host: AppCompatActivity,
    initial: ReadingAppearance,
) : ScrollView(host) {
    private var appearance = initial
    private var face = Typeface.DEFAULT
    private var font: Pair<String, Double>? = null
    private var pendingFont: Pair<String, Double>? = null
    private var loading: Job? = null
    // Reuse the short sample when the thumb travels back over a previous stop.
    private val samples = LruCache<ReadingSettings, ChapterLayout>(12)
    private var layoutDirty = true
    private val page = NativeEpubView(host, interactive = false).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = TextView::class.java.name
                info.text = chapter.fullText
            }
        }
    }
    private val pageBounds = object : FrameLayout(host) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            if (width > 0 && (layoutDirty || page.chapterLayout?.width != width)) {
                layoutDirty = false
                val settings = appearance.settings
                val layout = samples.get(settings)?.takeIf { it.width == width } ?: EpubTypesetter.layoutContinuous(
                    chapter, width, resources.displayMetrics.density, settings, face,
                ).also { samples.put(settings, it) }
                page.updateContent(layout, 0, face, emptyList()) { null }
            }
            val height = resolveSize(page.chapterLayout?.height ?: 0, heightMeasureSpec)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        }
    }.apply { addView(page, FrameLayout.LayoutParams(-1, -1)) }

    init {
        contentDescription = "正文预览"
        clipToOutline = true
        scrollBarStyle = SCROLLBARS_INSIDE_OVERLAY
        isVerticalScrollBarEnabled = true
        addView(pageBounds, FrameLayout.LayoutParams(-1, -2))
        applyTheme(initial.theme)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        loadTypeface(appearance.settings)
    }

    override fun onDetachedFromWindow() {
        loading?.cancel()
        loading = null
        pendingFont = null
        super.onDetachedFromWindow()
    }

    fun render(next: ReadingAppearance) {
        val previous = appearance
        appearance = next
        if (previous.theme != next.theme) applyTheme(next.theme)
        val before = previous.settings
        val after = next.settings
        if (before.fontSize != after.fontSize || before.lineHeight != after.lineHeight ||
            before.paragraphSpacing != after.paragraphSpacing || before.margins != after.margins) {
            requestPageLayout()
        }
        if (isAttachedToWindow) loadTypeface(after)
    }

    private fun requestPageLayout() {
        layoutDirty = true
        pageBounds.requestLayout()
    }

    private fun applyTheme(theme: ReadingTheme) {
        background = host.paperBackground(theme.paper, radius = 14)
        page.applyPaper(theme)
    }

    private fun loadTypeface(settings: ReadingSettings) {
        val next = settings.font to settings.fontWeight
        if (pendingFont == next) return
        loading?.cancel()
        pendingFont = null
        if (font == next) return
        pendingFont = next
        loading = host.lifecycleScope.launch {
            val catalog = (host.application as ReaderApplication).fonts
            val typeface = catalog.readingTypeface(next.first, next.second)
            if (pendingFont != next || !isAttachedToWindow) return@launch
            pendingFont = null
            font = next
            if (face != typeface) {
                face = typeface
                samples.evictAll()
                requestPageLayout()
            }
        }
    }

    private companion object {
        val chapter by lazy {
            EpubChapterParser.parse(
                "<html><body><p>然后，亏你打倒了怪物，我才能觉醒成为贤者……谢谢你，时之勇者。</p>" +
                    "<p>林克……你长大了呢。</p></body></html>"
            )
        }
    }
}
