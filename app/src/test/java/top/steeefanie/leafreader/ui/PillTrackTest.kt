package top.steeefanie.leafreader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PillTrackTest {
    @Test fun repeatedLayoutReusesTheTrackUntilTheCentersOrSizeChange() {
        val centers = floatArrayOf(50f, 150f, 250f)
        fun layout(previous: PillTrack?, span: Int = 300, height: Int? = null) =
            PillTrack.forLayout(previous, span, 4, centers.size, height) { centers[it] }
        val original = layout(null)
        assertSame(original, layout(original))
        assertEquals(45f, layout(original, span = 299).halfSliderLength, 0f)
        assertEquals(24f, layout(original, height = 48).halfSliderLength, 0f)
        centers[1] = 151f
        val changed = layout(original)
        assertNotSame(original, changed)
        assertEquals(151f, changed.center(1), 0f)
        assertEquals(150f, original.center(1), 0f)
    }

    @Test fun navigationShadowFitsTheScreenAtAllTunableHeights() {
        for (density in listOf(1f, 1.75f, 2.625f, 3.5f)) for (dp in 48..80) {
            val height = (dp * density).toInt()
            val raised = selectionLensSize(80 * density, height.toFloat(), (4 * density).toInt(), 1f, false)
            val room = navigationShadowGap(height, density) + (height - raised.height) / 2
            assertTrue(room >= 11.5f * density)
        }
    }

    @Test fun endSlidersShareTheVerticalRimAndTheCenterSliderKeepsTheirWidth() {
        // A 1.5x device rounds 11dp of content padding independently of the 4dp rim.
        val track = PillTrack(width = 581, rim = 6, contentInset = 16, options = 3)
        assertEquals(6f, track.center(0) - track.halfSliderLength, .001f)
        assertEquals(575f, track.center(2) + track.halfSliderLength, .001f)
        assertEquals(290.5f, track.center(1), .001f)
        assertEquals(track.center(1) - track.center(0), track.center(2) - track.center(1), .001f)
    }

    @Test fun draggingBeyondTheEndsStaysWithinTheRimAndSelectsTheNearestOption() {
        val track = PillTrack(width = 320, rim = 4, contentInset = 11, options = 3)
        assertEquals(track.center(0), track.clamp(-10f), .001f)
        assertEquals(track.center(2), track.clamp(400f), .001f)
        assertEquals(1, track.nearest(172f))
        assertEquals(2, track.nearest(315f))
    }

    @Test fun releaseSpeedAndSpringStayInsideRimAndConvergeAtBothRefreshRates() {
        val track = PillTrack(320, 4, 11, 3)
        for (hz in listOf(60, 120)) {
            val target = track.center(1)
            var state = SpringState(track.center(0), 840f)
            var peak = state.position
            repeat(hz) {
                state = stepSelectionSpring(state.position, state.velocity, target, 1f / hz, track, false)
                assertEquals(track.clamp(state.position), state.position, .001f)
                peak = maxOf(peak, state.position)
            }
            assertTrue(peak > target + 1)
            assertEquals(target, state.position, .08f)
        }
    }

    @Test fun verticalMenuSwellExtendsSlightlyPastTheSidesAtCommonDensities() {
        for (density in listOf(1f, 1.5f, 2.625f, 4f)) {
            val rim = (4 * density).toInt()
            val optionHeight = (48 * density).toInt()
            val menuWidth = (168 * density).toInt().toFloat()
            val menuHeight = 3 * optionHeight + 2 * rim
            val centers = FloatArray(3) { rim + (it + .5f) * optionHeight }
            val track = PillTrack(menuHeight, rim, centers, optionLength = optionHeight)
            val rest = selectionLensSize(2f * track.halfSliderLength, menuWidth, rim, 0f, vertical = true)
            val peak = selectionLensSize(2f * track.halfSliderLength, menuWidth, rim, 1f, vertical = true)
            assertEquals(menuWidth - 2f * rim, rest.width, .001f)
            assertEquals(optionHeight.toFloat(), rest.height, .001f)
            assertTrue(peak.width / density in 176f..180f)
            assertTrue((peak.width - menuWidth) / (2f * density) in 4f..6f)
            assertTrue(peak.height / density in 50f..52f)
            assertTrue(centers.first() - peak.height / 2f > 0f)
            assertTrue(centers.last() + peak.height / 2f < menuHeight)
        }
    }

    @Test fun horizontalTrackingKeepsItsRaisedSwellOutsideTheTrack() {
        val size = selectionLensSize(94f, 56f, 4, 1f, vertical = false)
        assertEquals(94f * 1.12f, size.width, .001f)
        assertEquals(48f * 1.35f, size.height, .001f)
        assertTrue(size.height > 56f)
    }

    @Test fun landscapePanelSegmentsStayInsideTheSideGutters() {
        for (density in listOf(1f, 1.5f, 2.625f, 4f)) {
            val gutter = (18 * density).toInt()
            val rim = (4 * density).toInt()
            val width = (1024 * density).toInt() - 2 * gutter
            val track = PillTrack(width, rim, rim, 2)
            val size = selectionLensSize(track.halfSliderLength * 2f, 44 * density, rim, 1f, vertical = false)
            assertTrue(size.width > track.halfSliderLength * 2f)
            assertTrue(track.center(0) - size.width / 2f > -gutter)
            assertTrue(track.center(1) + size.width / 2f < width + gutter)
        }
    }

    @Test fun confirmedSelectionCanStartNearTheDestinationInEitherDirection() {
        for ((start, target) in listOf(20f to 220f, 220f to 20f)) {
            assertFalse(selectionReady(start + .80f * (target - start), start, target))
            assertTrue(selectionReady(start + .84f * (target - start), start, target))
            assertTrue(selectionReady(target, start, target))
            assertFalse(selectionReady(target + .2f * (target - start), start, target))
        }
    }

    @Test fun resumedMotionScalesToTheNewTrackAndAdvancesFromItsCapturedState() {
        val track = PillTrack(320, 4, 11, 3)
        val target = track.center(2)
        val motion = SelectionMotion(SpringState(-.17f, 1.5f), SpringState(.84f, -.5f), 0L)
        val initial = motion.axisAt(track, target, 0f)
        assertEquals(target - .17f * track.motionScale, initial.position, .001f)
        assertEquals(1.5f * track.motionScale, initial.velocity, .001f)
        assertEquals(motion.lift.position, motion.liftAt(0f).position, .001f)
        assertEquals(motion.lift.velocity, motion.liftAt(0f).velocity, .001f)
        val elapsed = checkNotNull(motion.elapsedSince(32_000_000L))
        val continued = motion.axisAt(track, target, elapsed)
        assertEquals(stepSelectionSpring(initial.position, initial.velocity, target, elapsed, track, false), continued)
        assertTrue(continued.position > initial.position && continued.position <= target)
        assertTrue(motion.liftAt(elapsed).position < motion.lift.position)
        assertNull(motion.elapsedSince(501_000_000L))
        assertNull(motion.elapsedSince(-1L))
    }
}
