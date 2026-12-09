package top.steeefanie.leafreader.drive

import android.content.SharedPreferences
import androidx.room.withTransaction
import org.json.JSONArray
import top.steeefanie.leafreader.storage.ReaderDatabase

data class BookDeletionTarget(val fileId: String, val version: String)
internal data class PendingBookDeletion(val target: BookDeletionTarget, val keepLocal: Boolean)

/** Retains the confirmed target until the server's result can be reconciled locally. */
internal class PendingBookDeletions(private val preferences: SharedPreferences) {
    private fun key(owner: String, hash: String) = "pending_delete:$owner:$hash"

    fun get(owner: String, hash: String): PendingBookDeletion? = preferences.getString(key(owner, hash), null)?.let {
        val values = JSONArray(it)
        PendingBookDeletion(BookDeletionTarget(values.getString(0), values.getString(1)), values.getBoolean(2))
    }

    fun save(owner: String, hash: String, pending: PendingBookDeletion) {
        val value = JSONArray().put(pending.target.fileId).put(pending.target.version).put(pending.keepLocal).toString()
        check(preferences.edit().putString(key(owner, hash), value).commit()) { "无法保存云端删除待办" }
    }

    fun complete(owner: String, hash: String) {
        check(preferences.edit().remove(key(owner, hash)).commit()) { "无法更新云端删除待办" }
    }
}

/** Preserve offline history and stop automatic uploads until an explicit cloud restore. */
suspend fun recordBookDeletion(db: ReaderDatabase, owner: String, hash: String, time: Long) {
    db.withTransaction {
        db.drive().putDeletion(DeletedCloudBook(owner, hash, time))
        db.drive().putLocalOnly(LocalOnlyBook(owner, hash))
        db.drive().stopDeletedSync(owner, hash)
        db.drive().removeConflicts(owner, hash)
        db.drive().markBookDeleted(owner, hash)
    }
}
