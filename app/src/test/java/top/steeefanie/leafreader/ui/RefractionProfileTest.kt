package top.steeefanie.leafreader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RefractionProfileTest {
    @Test fun profileFadesIntoTheFlatInteriorAndCapsPanelDisplacement() {
        val profile = RefractionProfile(250f, 320f)
        assertEquals(37f, profile.bevel, .001f)
        assertEquals(profile.maximum, RefractionProfile(500f, 640f).maximum, .001f)
        assertEquals(27f, RefractionProfile(292f, 56f).bevel, .001f)
        assertTrue(profile.maximum > 0f)
        assertEquals(0f, profile.at(profile.bevel), .001f)
        for (i in 0 until 148) {
            val difference = profile.at(i * .25f) - profile.at((i + 1) * .25f)
            assertTrue(difference in 0f..(.25f * 2.7f + .0001f))
        }
    }

    @Test fun lensDistanceUsesTheSameBevelAcrossStraightEdgesAndRoundsCorners() {
        assertEquals(-5f, roundedDistance(0f, -23f, 150f, 28f, 28f), .001f)
        assertEquals(-5f, roundedDistance(145f, 0f, 150f, 28f, 28f), .001f)
        assertEquals(roundedDistance(145f, 20f, 150f, 28f, 28f),
            roundedDistance(-145f, -20f, 150f, 28f, 28f), .001f)
    }
}
