package top.steeefanie.leafreader.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfReadingOffsetTest {
    @Test fun noScrollRangeSavesThePageStart() {
        for (offset in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0f, pdfReadingOffset(offset), 0f)
        }
    }

    @Test fun zoomedAndMultipageOffsetsKeepTheirPosition() {
        for (offset in listOf(0f, .37f, 1f)) assertEquals(offset, pdfReadingOffset(offset), 0f)
        assertEquals(0f, pdfReadingOffset(-.01f), 0f)
        assertEquals(1f, pdfReadingOffset(1.01f), 0f)
    }
}
