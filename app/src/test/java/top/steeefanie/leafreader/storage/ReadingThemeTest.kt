package top.steeefanie.leafreader.storage

import org.junit.Assert.*
import org.junit.Test

class ReadingThemeTest {
    @Test fun stableChoiceIncludesTone() {
        val themes = ReadingTheme.entries
        assertEquals(6, themes.map { it.key }.toSet().size)
        assertEquals(6, themes.map { it.paper }.toSet().size)
        assertEquals(listOf("原始", "纸张", "平静"), themes.take(3).map { it.title })
        assertEquals(themes.take(3).map { it.title }, themes.drop(3).map { it.title })
        assertTrue(themes.take(3).none { it.dark })
        assertTrue(themes.drop(3).all { it.dark })
        themes.forEach { assertSame(it, ReadingTheme.fromKey(it.key)) }
    }

    @Test fun upgradeAndUnrecognizedChoiceUseOriginal() {
        assertSame(ReadingTheme.ORIGINAL, ReadingTheme.fromKey(null))
        assertSame(ReadingTheme.ORIGINAL, ReadingTheme.fromKey("unknown"))
    }

    @Test fun paperAndTextHaveOppositeLuminance() {
        fun lightness(rgb: Int) = ((rgb shr 16 and 255) * 3 + (rgb shr 8 and 255) * 6 + (rgb and 255)) / 10
        ReadingTheme.entries.forEach {
            assertEquals(it.dark, lightness(it.paper) < 128)
            assertTrue(kotlin.math.abs(lightness(it.ink) - lightness(it.paper)) >= 145)
        }
    }
}
