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
}
