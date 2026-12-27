package top.steeefanie.leafreader.drive

import org.junit.Assert.*
import org.junit.Test

class GlassDriveTest {
    private val book = RemoteEntry("a", "one", "root", "file", "river.PDF", hash = "file-hash")
    private val folder = book.copy(id = "folder", name = "散文", kind = "directory", hash = "")

    @Test fun directoryIsScopedAndHidesReaderData() {
        val rows = listOf(book, folder, book.copy(deleted = true), book.copy(ownerKey = "b"),
            folder.copy(name = ".reader"), book.copy(name = "book.JsOn"), book.copy(format = "JSON"))
        assertEquals(listOf(book, folder), visibleBooks(rows, "a"))
        assertTrue(visibleBooks(rows, null).isEmpty())
    }

    @Test fun offlineSupportsFilesAndRespectsExplicitType() {
        fun allowed(entry: RemoteEntry) = availableOffline(entry, emptySet(), emptyMap())
        assertTrue(allowed(book))
        assertTrue(allowed(book.copy(format = "EPUB", name = "RIVER")))
        assertFalse(allowed(folder))
        assertFalse(allowed(book.copy(format = "zip")))
        assertFalse(allowed(book.copy(name = "RIVER")))
        assertFalse(availableOffline(book, setOf(book.hash), emptyMap()))
    }

    @Test fun duplicateTasksExcludedAndFailedTasksCanRetry() {
        DownloadPhase.entries.forEach { phase ->
            assertEquals(phase == DownloadPhase.FAILED, availableOffline(book, emptySet(),
                mapOf(book.id to BookDownload(book, phase))))
        }
    }

    @Test fun failureMessagesStayLocalAndDoNotExposeServerErrors() {
        assertFalse(driveMessage(IllegalStateException("private exception text")).contains("private exception text"))
        assertTrue(driveMessage(IllegalArgumentException()).contains("HTTPS"))
    }
}
