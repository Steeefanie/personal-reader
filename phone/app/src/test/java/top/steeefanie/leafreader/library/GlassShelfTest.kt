package top.steeefanie.leafreader.library

import org.junit.Assert.*
import org.junit.Test
import top.steeefanie.leafreader.storage.Book

class GlassShelfTest {
    private fun row(title: String, imported: Long, read: Long, author: String? = null) =
        LibraryItem(Book(title, title, "epub", "$title.epub", imported, read),
            author?.let { BookMetadata(title, author) }, null)

    private val titles = listOf(row("Ash", 3, 0, "林一"), row("岛屿", 7, 2),
        row("bay", 4, 8, "The Press"), row("Green", 8, 2, "林一"))
    private fun results(sort: Int, q: String = "") = shelfItems(titles, sort, q).map { it.book.title }

    @Test fun mostRecentReadThenImported() =
        assertEquals(listOf("bay", "Green", "岛屿", "Ash"), results(0))

    @Test fun titleIsCaseInsensitive() =
        assertEquals(listOf("Ash", "bay", "Green", "岛屿"), results(1))

    @Test fun importIsDescendingAndNonDestructive() {
        assertEquals(listOf("Green", "岛屿", "bay", "Ash"), results(2))
        assertEquals("Ash", titles.first().book.title)
    }

    @Test fun searchTrimmedNameOrAuthor() {
        assertEquals(listOf("bay"), results(0, "  PRESS "))
        assertEquals(listOf("Green", "Ash"), results(2, " 林一"))
        assertEquals(listOf("岛屿"), results(0, "岛"))
        assertEquals(listOf("Green"), results(0, "gRE"))
    }

    @Test fun emptyAndFallbackSort() {
        assertEquals(results(0), results(-1, "  "))
        assertTrue(results(1, "未知作者").isEmpty())
        assertTrue(shelfItems(emptyList(), 0).isEmpty())
    }
}
