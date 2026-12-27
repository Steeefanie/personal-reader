package top.steeefanie.leafreader.reader

import org.junit.Assert.assertEquals
import org.junit.Test
import top.steeefanie.leafreader.reader.epub.EpubPageIndex

class EpubPageIndexTest {
    @Test fun fixedPositionsStayIndependentOfMeasuredPages() {
        val index = EpubPageIndex(intArrayOf(3, 4, 1))
        assertEquals(6, index.position(1, .5))
        assertEquals(5.0 / 8, index.progression(1, .5), 1e-9)
        assertEquals(8, index.position(2, 1.0))
        assertEquals(1.0, index.progression(2, 1.0), 1e-9)
    }

    @Test fun estimateUsesMeasuredChaptersUntilLayoutChanges() {
        val index = EpubPageIndex(intArrayOf(3, 4, 1))
        assertEquals(1 to 16, index.screenPages(0, 0, 6))
        assertEquals(6 to 16, index.screenPages(0, 5, 6))
        assertEquals(7 to 11, index.screenPages(1, 0, 4))
        assertEquals(10 to 11, index.screenPages(1, 3, 4))
        assertEquals(5 to 12, index.screenPages(0, 4, 6))
        index.invalidateLayout()
        assertEquals(4 to 8, index.screenPages(1, 0, 4))
        assertEquals(7 to 16, index.screenPages(1, 0, 8))
    }

    @Test fun seekPreviewDoesNotChangePaginationAndRejectsInvalidPages() {
        val index = EpubPageIndex(intArrayOf(3, 4, 1))
        assertEquals(null, index.targetForPage(1))
        val before = index.screenPages(0, 2, 6)
        assertEquals(null, index.targetForPage(0))
        assertEquals(null, index.targetForPage(17))
        assertEquals(0.0, index.targetForPage(1)!!.progression, 0.0)
        assertEquals(1, index.targetForPage(7)!!.chapter)
        assertEquals(true, index.targetForPage(7)!!.estimated)
        assertEquals(2, index.targetForPage(16)!!.chapter)
        assertEquals(1.0, index.targetForPage(16)!!.progression, 0.0)
        assertEquals(before, index.screenPages(0, 2, 6))
        index.invalidateLayout()
        assertEquals(null, index.targetForPage(2))
    }

    @Test fun everyMeasuredScreenRoundTripsThroughTheNavigatorFraction() {
        val pages = listOf(1, 7, 15, 3, 98, 1)
        val index = EpubPageIndex(intArrayOf(1, 5, 6, 1, 50, 8))
        pages.forEachIndexed { i, count -> index.screenPages(i, 0, count) }
        for (i in pages.indices) repeat(pages[i]) { local ->
            val (screen, total) = index.screenPages(i, local, pages[i])
            assertEquals(pages.sum(), total)
            val preview = index.targetForPage(screen)!!
            assertEquals(i, preview.chapter)
            assertEquals(false, preview.estimated)
            assertEquals(local, (preview.progression * pages[i]).toInt().coerceIn(0, pages[i] - 1))
        }
    }

    @Test fun previewRecomputesAfterRotationAndLateChapterMeasurement() {
        val index = EpubPageIndex(intArrayOf(3, 4, 1))
        index.screenPages(0, 0, 6)
        index.screenPages(1, 0, 4)
        assertEquals(2, index.targetForPage(11)!!.chapter)
        assertEquals(true, index.targetForPage(11)!!.estimated)
        index.invalidateLayout()
        index.screenPages(1, 0, 8)
        assertEquals(0, index.targetForPage(6)!!.chapter)
        assertEquals(true, index.targetForPage(6)!!.estimated)
        assertEquals(1, index.targetForPage(7)!!.chapter)
        assertEquals(false, index.targetForPage(7)!!.estimated)
    }
}
