package top.steeefanie.leafreader.ui

import org.junit.Assert.*
import org.junit.Test
import top.steeefanie.leafreader.storage.*

class AppearanceEditorTest {
    private val defaults = ReadingAppearance(ReadingTheme.ORIGINAL, ReadingSettings(fontSize = 20.0))

    @Test fun defaultsUndoRestoresTheOpeningValueAndNeverWritesABook() {
        val saved = mutableListOf<ReadingAppearance>()
        val editor = AppearanceEditor(defaults, null) { value, overrides ->
            assertNull(overrides)
            saved += value
        }
        assertEquals("撤回", editor.resetLabel)
        assertFalse(editor.canReset)
        val changed = defaults.copy(settings = defaults.settings.copy(margins = .5))
        editor.select(changed)
        assertTrue(editor.canReset)
        editor.reset()
        assertEquals(listOf(changed, defaults), saved)
        assertFalse(editor.canReset)
    }

    @Test fun resetClearsExplicitValuesEvenWhenTheyMatchTheCurrentDefaults() {
        val book = BookReadingAppearance(defaults, BookAppearanceOverrides(fontSize = 20.0))
        val saved = mutableListOf<BookAppearanceOverrides>()
        val editor = AppearanceEditor(book.effective, book) { _, overrides -> saved += checkNotNull(overrides) }
        assertEquals("跟随默认", editor.resetLabel)
        assertTrue(editor.canReset)
        editor.reset()
        editor.reset()
        assertEquals(listOf(BookAppearanceOverrides.Empty), saved)
        assertFalse(editor.canReset)
        editor.select(defaults.copy(settings = defaults.settings.copy(font = "test-font", fontWeight = 1.5)))
        assertEquals(BookAppearanceOverrides(font = "test-font", fontWeight = 1.5), saved.last())
        assertTrue(editor.canReset)
    }
}
