package top.steeefanie.leafreader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassCaptureTimingTest {
    @Test fun captureUsesTheNextVsyncAt12090And60Hz() {
        for ((rate, vsync) in listOf(120f to 8_333_333L, 90f to 11_111_111L, 60f to 16_666_666L)) {
            assertEquals(vsync, glassVsyncPeriodNs(rate))
            for (modern in listOf(true, false)) {
                val gap = glassCaptureIntervalNs(rate, 2_000_000L, modern)
                assertTrue(gap in (vsync - 1_500_000L)..vsync)
            }
        }
        assertEquals(glassVsyncPeriodNs(60f), glassVsyncPeriodNs(Float.NaN))
    }

    @Test fun captureYieldsWholeVsyncsAsTheWorkExceedsItsBudget() {
        val frame = glassVsyncPeriodNs(120f)
        assertTrue(glassCaptureIntervalNs(120f, 3_000_000L, true) < frame)
        assertTrue(glassCaptureIntervalNs(120f, 3_000_000L, false) in frame until frame * 2)
        assertTrue(glassCaptureIntervalNs(120f, 5_000_000L, true) in frame until frame * 2)
        assertTrue(glassCaptureIntervalNs(120f, 7_000_000L, true) in (frame * 2) until frame * 3)
    }
}
