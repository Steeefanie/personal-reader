package top.steeefanie.leafreader.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PdfTurnEdgeTest {
    @Test fun centerAndBothBoundariesBelongToTheViewer() {
        for (x in listOf(280f, 500f, 720f)) assertNull(pdfTurnEdge(x, 1000))
        assertEquals(false, pdfTurnEdge(279f, 1000))
        assertEquals(true, pdfTurnEdge(721f, 1000))
    }

    @Test fun outsideOrUnmeasuredViewIsNeverATurn() {
        assertNull(pdfTurnEdge(-1f, 720))
        assertNull(pdfTurnEdge(720f, 720))
        assertNull(pdfTurnEdge(10f, 0))
    }
}
