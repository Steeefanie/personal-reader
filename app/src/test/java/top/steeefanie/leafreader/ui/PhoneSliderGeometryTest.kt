package top.steeefanie.leafreader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSliderGeometryTest {
    @Test fun nominalSizesAndPressLeadMatchTheReference() {
        val geometry = PhoneSliderGeometry(240f, 50f, 1f)
        assertEquals(10f, geometry.railRadius * 2f, .01f)
        assertEquals(132f / 68f, geometry.halfWidth(0f, 0f) / geometry.halfHeight(0f, 0f), .01f)
        assertEquals(245f / 120f, geometry.halfWidth(1f, 0f) / geometry.halfHeight(1f, 0f), .01f)
        assertEquals(76.5625f, geometry.halfWidth(1f, 0f) * 2f, .01f)
        assertEquals(37.5f, geometry.halfHeight(1f, 0f) * 2f, .01f)
        val thumb = geometry.thumbCenter(.5f, 1f, geometry.halfWidth(1f, 0f))
        assertEquals(6.875f, geometry.fillEnd(.5f) - thumb, .01f)
        assertEquals(1.04f, geometry.halfWidth(1f, .12f) / geometry.halfWidth(1f, 0f), .001f)
    }

    @Test fun constrainingTheLensPreservesItsAspectAndTheRailEndStops() {
        for ((width, height) in listOf(240f to 50f, 90f to 50f, 160f to 32f)) {
            val geometry = PhoneSliderGeometry(width, height, 1f)
            val halfWidth = geometry.halfWidth(1f, 0f)
            val halfHeight = geometry.halfHeight(1f, 0f)
            assertEquals(245f / 120f, halfWidth / halfHeight, .01f)
            assertTrue(halfHeight * 2f <= height * .75f + .01f)
            for (end in listOf(0f, 1f)) {
                val center = geometry.thumbCenter(end, 1f, halfWidth)
                assertTrue(center - halfWidth > 0f)
                assertTrue(center + halfWidth < width)
                assertEquals(end, geometry.fractionAt(geometry.center(end)), .001f)
            }
            assertEquals(geometry.railLeft, geometry.fillEnd(0f), .001f)
            assertEquals(geometry.railRight, geometry.fillEnd(1f), .001f)
        }
    }

    @Test fun everyStopMovesTheHeldLensEvenOnANarrowRail() {
        for (width in listOf(90f, 240f)) {
            val geometry = PhoneSliderGeometry(width, 50f, 1f)
            val halfWidth = geometry.halfWidth(1f, .04f)
            val centers = (0..10).map { geometry.thumbCenter(it / 10f, 1f, halfWidth) }
            assertTrue(centers.zipWithNext().all { (left, right) -> right - left > .5f })
        }
    }

    @Test fun pressedShadowFitsAtBothStopsThroughTheWholeDragAndRelease() {
        for (density in listOf(1f, 1.5f, 2.625f, 3.5f)) {
            for (widthDp in listOf(60, 90, 110, 160, 240)) {
                val width = (widthDp * density).toInt().toFloat()
                val geometry = PhoneSliderGeometry(width, (50 * density).toInt().toFloat(), density)
                for (step in 0..10) {
                    val press = step / 10f
                    val half = geometry.halfWidth(press, .075f)
                    val shadow = (3f + 6f * press) * geometry.railRadius / 5f
                    val start = geometry.thumbCenter(-.1f, press, half)
                    val end = geometry.thumbCenter(1.1f, press, half)
                    assertTrue(start - half > shadow)
                    assertTrue(width - end - half > shadow)
                    assertTrue(end > start)
                }
            }
        }
    }
}
