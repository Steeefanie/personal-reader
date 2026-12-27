package top.steeefanie.leafreader.ui

import android.graphics.Typeface
import android.util.LruCache
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.reader.epub.ChapterLayout
import top.steeefanie.leafreader.reader.epub.EpubChapterParser
import top.steeefanie.leafreader.reader.epub.EpubTypesetter
import top.steeefanie.leafreader.reader.epub.NativeEpubView
import top.steeefanie.leafreader.storage.ReadingAppearance
import top.steeefanie.leafreader.storage.ReadingSettings
import top.steeefanie.leafreader.storage.ReadingTheme

internal class AppearanceSample(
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
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength((resources.displayMetrics.density * 27).toInt())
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
        setBackgroundColor(theme.paper)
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
