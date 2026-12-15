package top.steeefanie.leafreader.ui

import top.steeefanie.leafreader.storage.BookAppearanceOverrides
import top.steeefanie.leafreader.storage.BookReadingAppearance
import top.steeefanie.leafreader.storage.ReadingAppearance

/** Both editions edit the same sparse per-book choices. Only the defaults screen has undo. */
internal class AppearanceEditor(
    private val initial: ReadingAppearance,
    private val book: BookReadingAppearance?,
    private val save: (ReadingAppearance, BookAppearanceOverrides?) -> Unit,
) {
    var current = initial
        private set
    private var overrides = book?.overrides
    val resetLabel get() = if (book == null) "撤回" else "跟随默认"
    val canReset get() = if (book == null) current != initial else overrides != BookAppearanceOverrides.Empty

    fun select(next: ReadingAppearance) {
        if (next == current) return
        overrides = overrides?.updated(current, next)
        current = next
        save(current, overrides)
    }

    fun reset() {
        if (!canReset) return
        // A book can explicitly pin a value equal to today's default. Remove that choice too.
        current = book?.defaults ?: initial
        overrides = if (book == null) null else BookAppearanceOverrides.Empty
        save(current, overrides)
    }
}
