package top.steeefanie.leafreader.drive

import android.content.SharedPreferences

/** Only advance durable sync state after Android confirms the write. KTX edit returns Unit. */
internal inline fun SharedPreferences.commitOrThrow(message: String, changes: SharedPreferences.Editor.() -> Unit) {
    val editor = edit()
    editor.changes()
    check(editor.commit()) { message }
}
