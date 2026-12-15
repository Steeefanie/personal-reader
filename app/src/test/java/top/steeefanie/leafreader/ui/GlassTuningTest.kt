package top.steeefanie.leafreader.ui

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class GlassTuningTest {
    @After
    fun reset() = GlassTuning.apply(emptyMap())

    @Test
    fun defaultsPreserveTheExistingMaterial() {
        GlassTuning.apply(emptyMap())
        assertEquals(GlassTuningValues(153, 1f, 1f, 1f, 1f, 1f, 10.25f), GlassTuning.current)
    }

    @Test
    fun settingsClampAndUseTheDocumentedUnits() {
        GlassTuning.apply(mapOf(
            "clearTintAlpha" to Int.MAX_VALUE,
            "refractionPercent" to Int.MAX_VALUE,
            "edgeLightPercent" to Int.MIN_VALUE,
            "shadowPercent" to 140,
            "pressLightPercent" to 25,
            "frostOpacityPercent" to 200,
            "frostBlurQuarterDp" to 19,
        ))
        assertEquals(GlassTuningValues(255, 2f, 0f, 1.4f, .25f, 1.5f, 4.75f), GlassTuning.current)
        assertEquals(0, tunedGlassAlpha(220, 0f))
        assertEquals(220, tunedGlassAlpha(220, 1f))
        assertEquals(255, tunedGlassAlpha(220, 2f))
    }

    @Test
    fun eachUpdateRestoresOmittedSettings() {
        GlassTuning.apply(mapOf("clearTintAlpha" to 0, "frostBlurQuarterDp" to 100, "refractionPercent" to 0))
        GlassTuning.apply(mapOf("shadowPercent" to Int.MIN_VALUE, "unrecognized" to 42))
        assertEquals(GlassTuningValues(shadow = 0f), GlassTuning.current)
    }
}
