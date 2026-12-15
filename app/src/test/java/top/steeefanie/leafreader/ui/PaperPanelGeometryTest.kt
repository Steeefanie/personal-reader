package top.steeefanie.leafreader.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PaperPanelGeometryTest {
    @Test fun reserveAtLeastAThirdOfEveryUsableHeightForTheBook() {
        for (height in 0..4096) {
            val visible = height - paperReadingPanelLimit(height)
            assertEquals("Height $height", (height + 2) / 3, visible)
        }
    }
}
