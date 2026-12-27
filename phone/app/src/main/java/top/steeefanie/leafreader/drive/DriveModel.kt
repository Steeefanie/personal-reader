package top.steeefanie.leafreader.drive

import android.os.Bundle
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import top.steeefanie.leafreader.library.LibraryActivity
import top.steeefanie.leafreader.library.Removal
import top.steeefanie.leafreader.ui.*

internal fun visibleBooks(rows: List<RemoteEntry>, owner: String?) = rows.filter {
    it.ownerKey == owner && !it.deleted && it.name != ".reader" &&
        !it.name.endsWith(".json", true) && !it.format.equals("json", true)
}

internal fun availableOffline(entry: RemoteEntry, local: Set<String>, jobs: Map<String, BookDownload>): Boolean =
    entry.kind == "file" && entry.format.ifBlank { entry.name.substringAfterLast('.', "") }.lowercase() in setOf("epub","pdf") &&
        entry.hash !in local && jobs[entry.id]?.phase.let { it == null || it == DownloadPhase.FAILED }

internal fun driveMessage(e: Throwable): String = when (e) {
    is DriveException -> if (e.status == 404) "云盘地址有误或未提供阅读器接口" else "云盘请求未完成（${e.status}）"
    is IllegalArgumentException -> "请使用有效的 HTTPS 云盘根地址"
    else -> "连接失败，请检查网络和云盘服务。已保留本地书籍和同步队列。"
}

internal val DriveConnection.label: String get() = when (status) {
    "connected" -> "已授权"; "revoked" -> "已撤销"; "unbound" -> "已解绑"; else -> "需要重新绑定"
}

internal class DriveModel(val host: LibraryActivity) {
    val app = host.app
    private val scope = host.lifecycleScope
    var connection by mutableStateOf<DriveConnection?>(null)
        private set
    var pending by mutableIntStateOf(0)
        private set
    var rows by mutableStateOf<List<RemoteEntry>>(emptyList())
        private set
    var local by mutableStateOf<Set<String>>(emptySet())
        private set
    var transfers by mutableStateOf<Map<String, BookDownload>>(emptyMap())
        private set
    var path by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set
    private var owner: String? = null
    private var observeConnection: Job? = null
    private var load: Job? = null
    private var operation: Job? = null
    var running by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var selecting by mutableStateOf(false)
    var queue by mutableStateOf(false)
    var entryMenu by mutableStateOf<RemoteEntry?>(null)
    var scrollReset by mutableIntStateOf(0)
        private set

    fun restore(bundle: Bundle?) {
        owner = bundle?.getString("directoryOwner")
        val ids = bundle?.getStringArrayList("directoryIds").orEmpty()
        path = ids.zip(bundle?.getStringArrayList("directoryNames").orEmpty())
    }

    fun save(bundle: Bundle) {
        bundle.putStringArrayList("directoryIds", ArrayList(path.map { it.first }))
        bundle.putStringArrayList("directoryNames", ArrayList(path.map { it.second }))
        bundle.putString("directoryOwner", owner)
    }

    fun refreshConnection() {
        load?.cancel()
        load = scope.launch { attempt({ error = driveMessage(it) }) { reload() } }
    }

    suspend fun reload() {
        val current = app.drive.connection()
        val changed = connection?.id != current?.id
        connection = current
        if (current?.ownerKey != owner || (current != null && path.firstOrNull()?.first != current.rootId)) {
            owner = current?.ownerKey
            path = if (current == null) emptyList() else listOf(current.rootId to "我的书库")
            rows = emptyList()
            local = emptySet()
            transfers = emptyMap()
            selecting = false
            queue = false
            entryMenu = null
            error = null
        }
        if (changed || observeConnection == null) {
            observeConnection?.cancel()
            if (current != null) observeConnection = scope.launch {
                launch {
                    app.repository.dao.observeOwnedBooks(current.ownerKey).collect { books ->
                        local = books.mapTo(hashSetOf()) { it.hash }
                    }
                }
                launch {
                    app.drive.downloads.collect { map ->
                        transfers = map.filter { (key, job) ->
                            key == app.drive.downloadKey(current.id, key.fileId) && job.entry.ownerKey == current.ownerKey
                        }.mapKeys { it.key.fileId }
                    }
                }
            }
        }
        pending = app.drive.pending()
        val id = path.lastOrNull()?.first ?: return
        val list = app.drive.cachedDirectory(id)
        if (current?.ownerKey == owner && path.lastOrNull()?.first == id) rows = visibleBooks(list, owner)
    }

    private fun run(block: suspend () -> Unit) {
        if (operation?.isActive == true) return
        operation = scope.launch {
            running = true
            error = null
            try { attempt({ error = driveMessage(it) }) { block(); reload() } }
            finally { running = false }
        }
    }

    fun refresh() = run {
        app.drive.synchronize()
        app.drive.uploadPending()
        fetch()
    }

    private suspend fun fetch() {
        val id = path.lastOrNull()?.first ?: return
        val page = withContext(Dispatchers.IO) { app.drive.refreshDirectory(id) }
        if (path.lastOrNull()?.first == id) rows = visibleBooks(page.entries, owner)
    }

    fun goBack(): Boolean {
        if (selecting) { selecting = false; return true }
        if (path.size < 2) return false
        if (running) operation?.cancel()
        navigate(null)
        return true
    }

    private fun navigate(child: RemoteEntry?) = run {
        val current = path.lastOrNull() ?: return@run
        val user = owner ?: return@run
        if (child != null && (child.ownerKey != user || child.parentId != current.first)) return@run
        val next = if (child == null) path.dropLast(1) else path + (child.id to child.name)
        val id = next.lastOrNull()?.first ?: return@run
        val cached = app.drive.cachedDirectory(id)
        if (owner != user || path.lastOrNull() != current) return@run
        path = next
        rows = visibleBooks(cached, user)
        scrollReset++
        fetch()
    }

    fun candidates() = rows.filter { availableOffline(it, local, transfers) }

    fun open(entry: RemoteEntry) {
        if (entry.ownerKey != owner) return
        when {
            entry.kind == "directory" -> navigate(entry)
            entry.hash in local -> host.openBook(entry.hash, entry.ownerKey)
            availableOffline(entry, local, transfers) -> enqueue(listOf(entry))
            else -> if (transfers[entry.id] == null) host.message("此文件不是 EPUB 或 PDF")
        }
    }

    fun enqueue(entries: List<RemoteEntry>) {
        scope.launch {
            attempt({ error = driveMessage(it) }) {
                val tasks = entries.filter { it.ownerKey == owner && availableOffline(it, local, transfers) }
                if (tasks.isNotEmpty()) app.drive.enqueueDownloads(tasks, app.engine::validate)
            }
        }
    }

    fun cancel(entry: RemoteEntry) {
        val current = connection ?: return
        if (entry.ownerKey == current.ownerKey) app.drive.cancelDownload(app.drive.downloadKey(current.id, entry.id))
    }

    fun remove(entry: RemoteEntry, mode: Removal) {
        host.confirmRemoval(entry.name, mode) {
            run {
                check(app.repository.owner.value == entry.ownerKey)
                if (mode == Removal.Local) {
                    app.repository.book(entry.hash, entry.ownerKey)?.let { app.repository.remove(it, entry.ownerKey) }
                } else app.drive.deleteBook(entry.hash, entry.ownerKey, entry, keepLocal = mode == Removal.Cloud)
            }
        }
    }
}
