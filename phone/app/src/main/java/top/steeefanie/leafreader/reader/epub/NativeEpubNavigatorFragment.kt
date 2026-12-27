@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)
package top.steeefanie.leafreader.reader.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.readium.r2.navigator.OverflowableNavigator
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.Axis
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import top.steeefanie.leafreader.storage.Bookmark
import top.steeefanie.leafreader.storage.ReadingSettings

/** Left-to-right horizontal pagination; our own type instead of Readium's internal SimpleOverflow. */
private object PagedOverflow : OverflowableNavigator.Overflow {
    override val readingProgression: ReadingProgression get() = ReadingProgression.LTR
    override val scroll: Boolean get() = false
    override val axis: Axis get() = Axis.HORIZONTAL
}

/** Native Canvas EPUB navigator with limited HTML/CSS support and Readium-compatible locators. */
class NativeEpubNavigatorFragment : Fragment(), OverflowableNavigator {
    lateinit var publication: Publication
    var initialLocator: Locator? = null
    var settings: ReadingSettings = ReadingSettings()
        private set
    var typefaceLoader: suspend (ReadingSettings) -> Typeface = { Typeface.DEFAULT }
    var onPageChanged: ((Int, Int, Locator) -> Unit)? = null
    internal var screenPages: Pair<Int, Int>? = null
        private set
    var onPageLoaded: (() -> Unit)? = null
    var onSwipeTurn: ((Boolean) -> Unit)? = null
    var onInternalLink: (() -> Unit)? = null
    var onExternalLink: ((String) -> Unit)? = null
    var onSelection: ((JSONObject?, RectF?) -> Unit)? = null
    var onBookmarkTap: ((Bookmark, RectF) -> Unit)? = null

    private sealed class Target {
        object First : Target()
        object Last : Target()
        data class Offset(val value: Int) : Target()
        data class Progression(val value: Double) : Target()
        data class Anchor(val id: String) : Target()
        data class Highlight(val text: String, val before: String?) : Target()
    }

    private lateinit var pageView: NativeEpubView
    private val listeners = mutableListOf<InputListener>()
    private val locatorFlow by lazy { MutableStateFlow(initialLocator ?: placeholder()) }
    private val overflowFlow = MutableStateFlow<OverflowableNavigator.Overflow>(PagedOverflow)
    private val chapters = LruCache<Int, ParsedChapter>(4)
    private val images = HashMap<String, Bitmap>()
    private var chapterIndex = -1
    private var layout: ChapterLayout? = null
    // A single alternate layout makes the common A → B → A adjustment reversible without
    // repaginating twice. Never retain another chapter, bitmap or unbounded text layout.
    private data class LayoutKey(val style: ReadingSettings, val face: Typeface, val density: Float)
    private var layoutKey: LayoutKey? = null
    private var alternate: Pair<LayoutKey, ChapterLayout>? = null
    private var page = 0
    private var typeface: Typeface = Typeface.DEFAULT
    private var pageIndexData: EpubPageIndex? = null
    private var marks: List<Bookmark> = emptyList()
    private var resolved: List<ResolvedBookmarkRange> = emptyList()
    private var job: Job? = null
    private var typographyJob: Job? = null
    private var loadedFont: Pair<String, Double>? = null
    private suspend fun ensureTypeface(style: ReadingSettings) {
        val key = style.font to style.fontWeight
        if (key != loadedFont) {
            typeface = typefaceLoader(style)
            loadedFont = key
        }
    }
    private data class PageRequest(val chapter: Int, val target: Target, val navigation: Boolean)
    private var pendingTarget: PageRequest? = null
    // Reflow and late position metadata can change the locator without moving the reader.
    var navigationRevision = 0L
        private set
    // Preserve one text position across repeated reflows instead of rounding back to each new page start.
    private var currentAnchor: Target? = null
    private var started = false
    private var loadedOnce = false
    private var laidW = 0
    private var laidH = 0
    private val tocTitles by lazy {
        val map = HashMap<String, String>()
        fun walk(items: List<Link>) { items.forEach { l -> l.title?.takeIf { it.isNotBlank() }?.let { map.putIfAbsent(stripFragment(l.href.toString()), it) }; walk(l.children) } }
        walk(publication.tableOfContents); map
    }

    override val currentLocator: StateFlow<Locator> get() = locatorFlow
    override val overflow: StateFlow<OverflowableNavigator.Overflow> get() = overflowFlow
    override val publicationView: View get() = pageView
    val pageCount: Int get() = layout?.pages?.size ?: 0
    val pageIndex: Int get() = page

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        pageView = NativeEpubView(requireContext()).apply {
            onTapPoint = { p -> listeners.any { it.onTap(TapEvent(p)) } }
            onSwipeTurn = { forward -> this@NativeEpubNavigatorFragment.onSwipeTurn?.invoke(forward) }
            onLinkActivated = ::activateLink
            onSelectionChanged = { json, rect -> onSelection?.invoke(json?.also { j -> j.optJSONObject("readerTextRange")?.put("engine", "native") }, rect) }
            onBookmarkActivated = { mark, rect -> onBookmarkTap?.invoke(mark, rect) }
            addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (v.width <= 0 || v.height <= 0) return@addOnLayoutChangeListener
                if (!started) { started = true; start() }
                else if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) relayout()
            }
        }
        return pageView
    }

    private fun start() {
        val initial = initialLocator
        viewLifecycleOwner.lifecycleScope.launch {
            ensureTypeface(settings)
            if (initial == null || !go(initial, false)) show(0, Target.First)
            launch(Dispatchers.IO) loadIndex@ {
                val index = runCatching {
                    val positions = publication.positionsByReadingOrder()
                    if (positions.size == publication.readingOrder.size) {
                        EpubPageIndex(IntArray(positions.size) { positions[it].size.coerceAtLeast(1) })
                    } else null
                }.getOrNull() ?: return@loadIndex
                withContext(Dispatchers.Main) {
                    pageIndexData = index
                    if (layout != null) emit()
                }
            }
        }
    }

    fun submit(value: ReadingSettings) {
        settings = value
        if (!started) return
        typographyJob?.cancel()
        typographyJob = viewLifecycleOwner.lifecycleScope.launch { ensureTypeface(value); relayout() }
    }

    fun setBookmarks(value: List<Bookmark>) { marks = value; resolveMarks(); if (::pageView.isInitialized) pageView.updateBookmarks(resolved) }
    fun clearSelection() { if (::pageView.isInitialized) pageView.clearSelection(true) }
    val hasSelection: Boolean get() = ::pageView.isInitialized && pageView.hasSelection

    private fun relayout() {
        pageIndexData?.invalidateLayout()
        val request = pendingTarget ?: layout?.pages?.getOrNull(page)?.let {
            PageRequest(chapterIndex, currentAnchor ?: Target.Offset(it.bodyStart), navigation = false)
        }
        request?.let { show(it.chapter, it.target, force = true) }
    }

    override fun go(locator: Locator, animated: Boolean): Boolean {
        val index = indexOf(locator.href)
        if (index < 0) return false
        val loc = locator.locations
        val offset = (loc.otherLocations["nativeBodyOffset"] as? Number)?.toInt()
        val fragment = locator.href.fragment ?: loc.fragments.firstOrNull().orEmpty()
        val highlight = locator.text.highlight?.takeIf { it.isNotBlank() }
        val target = when {
            offset != null -> Target.Offset(offset)
            highlight != null -> Target.Highlight(highlight, locator.text.before)
            fragment.isNotBlank() -> Target.Anchor(fragment)
            loc.progression != null -> Target.Progression(loc.progression!!)
            else -> Target.First
        }
        show(index, target); return true
    }

    override fun go(link: Link, animated: Boolean): Boolean {
        val url = link.url()
        val index = indexOf(url)
        if (index < 0) return false
        show(index, url.fragment?.let { Target.Anchor(it) } ?: Target.First)
        return true
    }

    fun currentContentsIndex(entries: List<Link>): Int {
        val current = layout ?: return -1
        var bestIndex = -1
        var bestChapter = -1
        var bestBlock = -1
        var bestOffset = -1
        entries.forEachIndexed { index, link ->
            val url = link.url()
            val chapter = indexOf(url)
            if (chapter < 0 || chapter > chapterIndex || chapter < bestChapter) return@forEachIndexed
            val anchor = if (chapter == chapterIndex && url.fragment != null) {
                val target = current.chapter.anchors[url.fragment] ?: return@forEachIndexed
                if ((pageForAnchor(current, target) ?: return@forEachIndexed) > page) return@forEachIndexed
                target
            } else null
            val block = anchor?.blockIndex ?: -1
            val offset = anchor?.offset ?: -1
            if (chapter < chapterIndex || chapter > bestChapter || block > bestBlock || (block == bestBlock && offset > bestOffset)) {
                bestIndex = index; bestChapter = chapter; bestBlock = block; bestOffset = offset
            }
        }
        return bestIndex
    }

    override fun goForward(animated: Boolean): Boolean {
        val current = layout ?: return false
        if (page < current.pages.size - 1) { page++; navigationRevision++; currentAnchor = null; render(); emit(); return true }
        if (chapterIndex < publication.readingOrder.size - 1) { show(chapterIndex + 1, Target.First); return true }
        return false
    }

    override fun goBackward(animated: Boolean): Boolean {
        if (layout == null) return false
        if (page > 0) { page--; navigationRevision++; currentAnchor = null; render(); emit(); return true }
        if (chapterIndex > 0) { show(chapterIndex - 1, Target.Last); return true }
        return false
    }

    override suspend fun firstVisibleElementLocator(): Locator? = currentLocator.value
    override fun addInputListener(listener: InputListener) { listeners += listener }
    override fun removeInputListener(listener: InputListener) { listeners -= listener }

    private fun show(index: Int, target: Target, force: Boolean = false) {
        if (!started || !::pageView.isInitialized) return
        // Resizing may restart an in-flight chapter jump. Carry that intent to completion.
        val request = PageRequest(index, target, navigation = !force || pendingTarget?.navigation == true)
        pendingTarget = request
        job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch {
            val w = pageView.width; val h = pageView.height
            if (w <= 0 || h <= 0) return@launch
            val previousChapter = chapterIndex
            val needLayout = force || index != chapterIndex || layout == null || w != laidW || h != laidH
            if (needLayout) {
                val chapter = chapters.get(index) ?: withContext(Dispatchers.IO) { load(index) }
                val density = resources.displayMetrics.density
                val face = typeface; val s = settings
                val key = LayoutKey(s, face, density)
                val cached = alternate?.takeIf { (style, candidate) ->
                    style == key && candidate.chapter === chapter && candidate.width == w && candidate.height == h
                }
                val result = cached?.second ?: withContext(Dispatchers.Default) {
                    EpubTypesetter.layout(chapter, w, h, density, s, face) { href -> images[imageKey(index, href)]?.let { it.width to it.height } }
                }
                val old = layout
                val previousKey = layoutKey
                alternate = if (previousKey != null && old != null && old.chapter === chapter &&
                    old.width == w && old.height == h && chapter.fullText.length <= 16_000 && chapter.blocks.size <= 500
                ) previousKey to old else null
                layoutKey = key
                if (index != chapterIndex) pageView.clearSelection(true)
                chapterIndex = index; layout = result; laidW = w; laidH = h
                if (old?.chapter !== chapter) resolveMarks()
            }
            val nextPage = pageFor(layout!!, target)
            if (request.navigation && loadedOnce && (index != previousChapter || nextPage != page)) navigationRevision++
            page = nextPage
            currentAnchor = when (target) {
                is Target.Anchor, is Target.Offset -> target
                else -> null
            }
            pendingTarget = null
            render(); emit()
            if (!loadedOnce) { loadedOnce = true; onPageLoaded?.invoke() }
        }
    }

    private suspend fun load(index: Int): ParsedChapter {
        val link = publication.readingOrder[index]
        val bytes = publication.get(link)?.read()?.getOrNull() ?: ByteArray(0)
        val parsed = EpubChapterParser.parse(decode(bytes), titleOf(index))
        // Images are decoded once per chapter, grayscale-friendly RGB_565 and bounded to screen size.
        val base = link.url()
        val maxSide = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        parsed.blocks.filter { it.kind == BlockKind.IMAGE }.forEach { block ->
            val href = block.imageHref ?: return@forEach
            val key = imageKey(index, href)
            if (images.containsKey(key)) return@forEach
            runCatching {
                val cleanHref = href.substringBefore('#').substringBefore('?')
                val url = (Url(cleanHref) ?: Url(cleanHref.replace(" ", "%20")))?.let { base.resolve(it) } ?: return@runCatching
                val data = publication.get(url)?.read()?.getOrNull() ?: return@runCatching
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
                BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
                    ?.let { synchronized(images) { images[key] = it } }
            }
        }
        // Keep only images of cached chapters to bound memory and recycle evicted bitmaps.
        synchronized(images) {
            val evicted = images.keys.filter { k ->
                k.substringBefore('|').toIntOrNull()?.let { it != index && chapters.get(it) == null } == true
            }
            evicted.forEach { k -> images.remove(k)?.let { if (!it.isRecycled) it.recycle() } }
        }
        chapters.put(index, parsed)
        return parsed
    }

    private fun decode(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.ISO_8859_1)
        val charset = Regex("encoding=[\"']([A-Za-z0-9_-]+)[\"']").find(head)?.groupValues?.get(1)
            ?: Regex("charset=[\"']?([A-Za-z0-9_-]+)").find(head)?.groupValues?.get(1)
        return runCatching { String(bytes, charset(charset ?: "UTF-8")) }.getOrElse { String(bytes, Charsets.UTF_8) }
    }

    private fun imageKey(index: Int, href: String) = "$index|$href"
    private fun render() { layout?.let { pageView.updateContent(it, page, typeface, resolved) { key -> images[imageKey(chapterIndex, key)] } } }

    private fun pageFor(layout: ChapterLayout, target: Target): Int {
        val pages = layout.pages
        val last = (pages.size - 1).coerceAtLeast(0)
        fun byOffset(offset: Int): Int = pages.indexOfLast { it.bodyStart <= offset }.coerceIn(0, last)
        return when (target) {
            Target.First -> 0
            Target.Last -> last
            is Target.Offset -> byOffset(target.value)
            is Target.Progression -> (target.value.coerceIn(0.0, 1.0) * pages.size).toInt().coerceIn(0, last)
            is Target.Anchor -> {
                val anchor = layout.chapter.anchors[target.id] ?: layout.chapter.anchors[Uri.decode(target.id)]
                anchor?.let { pageForAnchor(layout, it) } ?: 0
            }
            is Target.Highlight -> findText(layout.chapter.fullText, target.text, target.before)?.let(::byOffset) ?: 0
        }
    }

    private fun pageForAnchor(layout: ChapterLayout, anchor: EpubAnchor): Int? =
        layout.pages.indexOfFirst { page ->
            page.lines.any { line ->
                line.blockIndex > anchor.blockIndex || (line.blockIndex == anchor.blockIndex &&
                    (line.blockEndOffset > anchor.offset || line.blockStartOffset == line.blockEndOffset))
            }
        }.takeIf { it >= 0 }

    private fun findText(full: String, text: String, before: String?, near: Int = -1): Int? {
        val needle = text.trim()
        if (needle.isEmpty()) return null
        fun search(ignoreCase: Boolean): Int? {
            var best: Int? = null; var bestScore = Int.MIN_VALUE
            var at = full.indexOf(needle, ignoreCase = ignoreCase)
            while (at >= 0) {
                val prefix = before.orEmpty().trimEnd()
                var score = 0
                if (prefix.isNotEmpty()) {
                    var i = 0
                    while (i < prefix.length && at - 1 - i >= 0 && full[at - 1 - i].equals(prefix[prefix.length - 1 - i], ignoreCase = ignoreCase)) i++
                    score += i * 10
                }
                if (near >= 0) score -= kotlin.math.abs(at - near) / 50
                if (score > bestScore) { bestScore = score; best = at }
                at = full.indexOf(needle, at + 1, ignoreCase = ignoreCase)
            }
            return best
        }
        return search(ignoreCase = false) ?: search(ignoreCase = true)
    }

    private fun resolveMarks() {
        val current = layout?.chapter ?: run { resolved = emptyList(); return }
        val href = stripFragment(publication.readingOrder.getOrNull(chapterIndex)?.url()?.toString().orEmpty())
        resolved = marks.mapNotNull { mark ->
            runCatching {
                val root = JSONObject(mark.locator)
                if (!sameHref(stripFragment(root.optString("href")), href)) return@runCatching null
                val text = root.optJSONObject("text") ?: return@runCatching null
                val quote = text.optString("highlight").trim().ifBlank { return@runCatching null }
                val range = root.optJSONObject("locations")?.optJSONObject("readerTextRange") ?: return@runCatching null
                val s = range.optInt("bodyStart", -1); val e = range.optInt("bodyEnd", -1)
                val full = current.fullText
                val start = if (range.optString("engine") == "native" && s >= 0 && e <= full.length && e > s && full.substring(s, e).trim() == quote) s + full.substring(s, e).indexOf(quote)
                    else findText(full, quote, text.optString("before"), s) ?: return@runCatching null
                ResolvedBookmarkRange(mark, start, start + quote.length)
            }.getOrNull()
        }
    }

    private fun emit() {
        val current = layout ?: return
        val link = publication.readingOrder[chapterIndex]
        val pages = current.pages.size
        val p = current.pages.getOrNull(page) ?: current.pages.firstOrNull() ?: return
        val progression = if (pages <= 1) 0.0 else page.toDouble() / pages
        val position = pageIndexData?.position(chapterIndex, progression)
        val total = pageIndexData?.progression(chapterIndex, progression)
        screenPages = pageIndexData?.screenPages(chapterIndex, page, pages)
        val full = current.chapter.fullText
        val snippet = full.substring(p.bodyStart.coerceIn(0, full.length), (p.bodyStart + 60).coerceIn(0, full.length)).takeIf { it.isNotBlank() }
        val locator = Locator(
            href = link.url(),
            mediaType = link.mediaType ?: MediaType.XHTML,
            title = titleOf(chapterIndex).ifBlank { null },
            locations = Locator.Locations(progression = progression, position = position, totalProgression = total,
                otherLocations = mapOf("nativeBodyOffset" to p.bodyStart)),
            text = Locator.Text(highlight = snippet)
        )
        onPageChanged?.invoke(page, pages, locator)
        locatorFlow.value = locator
    }

    private fun activateLink(href: String) {
        val lower = href.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mailto:")) { onExternalLink?.invoke(href); return }
        val base = publication.readingOrder.getOrNull(chapterIndex)?.url() ?: return
        val target = Url(href)?.let { base.resolve(it) } ?: return
        val index = indexOf(target)
        if (index < 0) return
        onInternalLink?.invoke()
        show(index, target.fragment?.let { Target.Anchor(it) } ?: Target.First)
    }

    private fun indexOf(url: Url): Int {
        val wanted = resourcePath(url) ?: return -1
        exactSpinePaths[wanted]?.let { return it }
        return spinePaths.indices.singleOrNull { i -> spinePaths[i]?.let { sameHref(it, wanted) } == true } ?: -1
    }

    private val spinePaths by lazy { publication.readingOrder.map { resourcePath(it.url()) } }
    private val exactSpinePaths by lazy {
        buildMap { spinePaths.forEachIndexed { i, path -> if (path != null) putIfAbsent(path, i) } }
    }
    private fun resourcePath(url: Url): String? = url.normalize().path?.trimStart('/')

    private fun sameHref(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val x = a.trimStart('/'); val y = b.trimStart('/')
        return x == y || x.endsWith("/$y") || y.endsWith("/$x")
    }

    private fun stripFragment(href: String) = href.substringBefore('#')
    private fun titleOf(index: Int): String {
        val link = publication.readingOrder.getOrNull(index) ?: return ""
        return link.title?.takeIf { it.isNotBlank() } ?: tocTitles[stripFragment(link.href.toString())]
            ?: tocTitles.entries.firstOrNull { sameHref(it.key, stripFragment(link.href.toString())) }?.value
            ?: chapters.get(index)?.title.orEmpty()
    }

    /** Return a location for the toolbar without opening a chapter or moving the navigator. */
    internal fun previewScreenPage(number: Int): Pair<Locator, Boolean>? {
        val target = if (pageIndexData != null) pageIndexData?.targetForPage(number) ?: return null else {
            // While the publication index is loading the existing counter is chapter-local.
            val count = layout?.pages?.size ?: return null
            if (number !in 1..count) return null
            EpubPageIndex.Target(chapterIndex, (number - .5) / count, false)
        }
        val link = publication.readingOrder.getOrNull(target.chapter) ?: return null
        return Locator(
            href = link.url(), mediaType = link.mediaType ?: MediaType.XHTML,
            title = titleOf(target.chapter).ifBlank { "第 ${target.chapter + 1} 节" },
            locations = Locator.Locations(progression = target.progression),
        ) to target.estimated
    }

    private fun placeholder(): Locator {
        val link = publication.readingOrder.first()
        return Locator(href = link.url(), mediaType = link.mediaType ?: MediaType.XHTML, locations = Locator.Locations(progression = 0.0))
    }

    override fun onDestroyView() {
        job?.cancel()
        pendingTarget = null
        currentAnchor = null
        started = false
        loadedOnce = false
        laidW = 0
        laidH = 0
        layout = null
        layoutKey = null
        alternate = null
        screenPages = null
        pageIndexData = null
        synchronized(images) { images.values.forEach { if (!it.isRecycled) it.recycle() }; images.clear() }
        super.onDestroyView()
    }
}
