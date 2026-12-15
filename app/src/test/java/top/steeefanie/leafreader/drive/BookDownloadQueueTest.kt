package top.steeefanie.leafreader.drive

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class BookDownloadQueueTest {
    @Test fun keepsTwoActiveAndPromotesInOrderAfterCancellation() = runBlocking {
        val queue = BookDownloadQueue(this)
        val started = mutableListOf<String>()
        val finishFourth = CompletableDeferred<Unit>()
        val key1 = DownloadKey(0, "profile", "1")
        val key2 = key1.copy(fileId = "2")
        val key3 = key1.copy(fileId = "3")
        val key4 = key1.copy(fileId = "4")
        val key5 = key1.copy(fileId = "5")
        fun add(key: DownloadKey) = queue.enqueue(key, entry(key.fileId), {}) {
            started.add(key.fileId)
            if (key == key4) finishFourth.await() else awaitCancellation()
        }

        try {
            for (key in listOf(key1, key1, key2, key3, key4, key5)) add(key)
            yield()
            assertEquals(listOf("1", "2"), started)
            assertEquals(DownloadPhase.QUEUED, queue.downloads.value.getValue(key3).phase)
            assertEquals(2, queue.downloads.value.getValue(key5).ahead)
            queue.cancel(key3)
            queue.cancel(key1)
            awaitPhase(queue, key4, DownloadPhase.ACTIVE)
            yield()
            assertEquals(listOf("1", "2", "4"), started)
            assertFalse(queue.downloads.value.containsKey(key3))
            finishFourth.complete(Unit)
            awaitPhase(queue, key5, DownloadPhase.ACTIVE)
            yield()
            assertEquals(listOf("1", "2", "4", "5"), started)
        } finally {
            queue.discardBefore(Long.MAX_VALUE)
        }
    }

    @Test fun failuresCanRetryAndAnOldAccountCannotEnqueueAgain() = runBlocking {
        val queue = BookDownloadQueue(this)
        val key = DownloadKey(0, "profile", "file")
        queue.enqueue(key, entry(key.fileId), {}) { error("test failure") }
        awaitPhase(queue, key, DownloadPhase.FAILED)
        queue.enqueue(key, entry(key.fileId), {}) { awaitCancellation() }
        awaitPhase(queue, key, DownloadPhase.ACTIVE)
        queue.discardBefore(1)
        withTimeout(3000) { queue.downloads.first { it.isEmpty() } }
        queue.enqueue(key, entry(key.fileId), {}) { error("stale job ran") }
        assertTrue(queue.downloads.value.isEmpty())
    }

    private suspend fun awaitPhase(queue: BookDownloadQueue, key: DownloadKey, phase: DownloadPhase) {
        withTimeout(3000) { queue.downloads.first { it[key]?.phase == phase } }
    }

    private fun entry(id: String) = RemoteEntry("owner", id, "root", "file", "Book $id", format = "epub")
}
