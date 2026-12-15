package top.steeefanie.leafreader.reader.epub

import kotlin.math.roundToInt

/** Readium positions are fixed. Screen page counts depend on typography and viewport size. */
internal class EpubPageIndex(private val counts: IntArray) {
    private val prefix = IntArray(counts.size + 1)
    private val measured = IntArray(counts.size)
    private var activeChapter = -1
    private var before = 0
    private var total = 0

    init {
        for (i in counts.indices) prefix[i + 1] = prefix[i] + counts[i]
    }

    fun position(chapter: Int, progress: Double): Int =
        prefix[chapter] + (progress * counts[chapter]).toInt().coerceIn(0, counts[chapter] - 1) + 1

    fun progression(chapter: Int, progress: Double): Double =
        ((prefix[chapter] + progress * counts[chapter]) / prefix.last()).coerceIn(0.0, 1.0)

    fun invalidateLayout() {
        activeChapter = -1
        measured.fill(0)
    }

    /** Only rescale unmeasured chapters when the active chapter or layout changes. */
    fun screenPages(chapter: Int, pageIndex: Int, pageCount: Int): Pair<Int, Int> {
        if (activeChapter != chapter || measured[chapter] != pageCount) {
            activeChapter = chapter
            measured[chapter] = pageCount
            val ratio = pageCount.toDouble() / counts[chapter]
            total = 0
            for (i in counts.indices) {
                if (i == chapter) before = total
                total += if (measured[i] > 0) measured[i] else (counts[i] * ratio).roundToInt().coerceAtLeast(1)
            }
        }
        return before + pageIndex + 1 to total
    }
}
