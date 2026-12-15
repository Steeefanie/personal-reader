package top.steeefanie.leafreader.drive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class DownloadPhase { QUEUED, ACTIVE, CANCELLING, FAILED }

internal data class BookDownload(
    val entry: RemoteEntry,
    val phase: DownloadPhase = DownloadPhase.QUEUED,
    val bytes: Long = 0,
    val total: Long = entry.size,
    val ahead: Int = 0,
)

internal data class DownloadKey(val generation: Long, val connectionId: String, val fileId: String)

internal class BookDownloadQueue(private val scope: CoroutineScope) {
    private class Task(
        var state: BookDownload,
        val transfer: suspend ((Long, Long) -> Unit) -> Unit,
        val completed: () -> Unit,
        var job: Job? = null,
    )

    private val lock = Any()
    private var minimumGeneration = Long.MIN_VALUE
    private val tasks = linkedMapOf<DownloadKey, Task>()
    private val state = MutableStateFlow<Map<DownloadKey, BookDownload>>(emptyMap())
    val downloads = state.asStateFlow()

    fun enqueue(
        key: DownloadKey,
        entry: RemoteEntry,
        completed: () -> Unit,
        transfer: suspend ((Long, Long) -> Unit) -> Unit,
    ) = synchronized(lock) {
        val existing = tasks[key]?.state?.phase
        if (key.generation < minimumGeneration || existing != null && existing != DownloadPhase.FAILED) return@synchronized
        tasks.remove(key)
        tasks[key] = Task(BookDownload(entry), transfer, completed)
        advance()
    }

    fun cancel(key: DownloadKey) {
        val job = synchronized(lock) {
            val task = tasks[key] ?: return
            val active = task.job
            if (active == null) tasks.remove(key)
            else task.state = task.state.copy(phase = DownloadPhase.CANCELLING)
            publish()
            active
        }
        job?.cancel()
    }

    fun discardBefore(generation: Long) {
        val jobs = synchronized(lock) {
            minimumGeneration = maxOf(minimumGeneration, generation)
            val old = tasks.filterKeys { it.generation < generation }
            old.forEach { (key, task) ->
                if (task.job == null) tasks.remove(key)
                else task.state = task.state.copy(phase = DownloadPhase.CANCELLING)
            }
            publish()
            old.values.mapNotNull { it.job }
        }
        jobs.forEach { it.cancel() }
    }

    private fun advance() {
        var available = 2 - tasks.values.count { it.job != null }
        val jobs = mutableListOf<Job>()
        val callbacks = mutableListOf<() -> Unit>()
        for ((key, task) in tasks) {
            if (available <= 0) break
            if (task.state.phase != DownloadPhase.QUEUED) continue
            task.state = task.state.copy(phase = DownloadPhase.ACTIVE)
            var failed = false
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    task.transfer { bytes, total ->
                        synchronized(lock) {
                            if (task.state.phase == DownloadPhase.ACTIVE) {
                                task.state = task.state.copy(bytes = bytes, total = total)
                                publish()
                            }
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failed = true
                }
            }
            task.job = job
            jobs += job
            available--
            callbacks += { job.invokeOnCompletion { error ->
                synchronized(lock) {
                    task.job = null
                    if (!failed || error is CancellationException || task.state.phase == DownloadPhase.CANCELLING) {
                        tasks.remove(key)
                    } else {
                        task.state = task.state.copy(phase = DownloadPhase.FAILED, bytes = 0)
                    }
                    advance()
                }
                if (error == null && !failed) task.completed()
            } }
        }
        publish()
        callbacks.forEach { it() }
        jobs.forEach { it.start() }
    }

    private fun publish() {
        var ahead = 0
        state.value = tasks.mapValues { (_, task) ->
            if (task.state.phase == DownloadPhase.QUEUED) task.state.copy(ahead = ahead++) else task.state
        }
    }
}
