package top.steeefanie.leafreader.ui

import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearGlassToneTest {
    @Test fun chromeAndButtonsUseTheHostToneOverLightAndDarkContent() {
        for (material in listOf(GlassMaterial.CHROME, GlassMaterial.BUTTON)) {
            assertTrue(material.clear)
            assertEquals(153, material.white)
        }
        assertEquals(ClearGlassTone.LIGHT, ClearGlassTone.of(UiColors.light.dark))
        assertEquals(ClearGlassTone.DARK, ClearGlassTone.of(UiColors.night.dark))
        for (tone in ClearGlassTone.entries) {
            val overBlack = coatedLuminance(tone.tint, 0)
            val overWhite = coatedLuminance(tone.tint, 255)
            assertTrue("The scene remains visible through $tone", overWhite - overBlack > .12)
            val ink = lightness(srgb(tone.ink, 16), srgb(tone.ink, 8), srgb(tone.ink, 0))
            for (surface in listOf(overBlack, overWhite)) {
                val contrast = (maxOf(ink, surface) + .05) / (minOf(ink, surface) + .05)
                assertTrue("Foreground contrast for $tone was $contrast", contrast >= 4.5)
            }
        }
    }

    private fun coatedLuminance(tint: Int, scene: Int): Double {
        val opacity = CLEAR_GLASS_TINT_ALPHA / 255.0
        fun coat(shift: Int) = srgb(tint, shift) * opacity + scene / 255.0 * (1.0 - opacity)
        return lightness(coat(16), coat(8), coat(0))
    }

    private fun srgb(color: Int, shift: Int) = (color ushr shift and 255) / 255.0

    private fun lightness(red: Double, green: Double, blue: Double): Double {
        fun linear(value: Double) = if (value <= .04045) value / 12.92 else ((value + .055) / 1.055).pow(2.4)
        return .2126 * linear(red) + .7152 * linear(green) + .0722 * linear(blue)
    }
}
