package top.steeefanie.leafreader.ui

import android.app.Activity
import android.content.Intent

/** Carries only the latest in-process tab animation to its matching Activity launch. */
internal object PhoneSectionMotion {
    private const val EXTRA = "top.steeefanie.leafreader.SECTION_MOTION"

    private data class Launch(val id: Long, val task: Int, val target: String, val motion: SelectionMotion)

    private var pending: Launch? = null

    fun prepare(source: Activity, intent: Intent, motion: SelectionMotion?) {
        pending = motion?.let {
            val id = it.capturedAt
            intent.putExtra(EXTRA, id)
            Launch(id, source.taskId, checkNotNull(intent.component).className, it)
        }
    }

    fun take(target: Activity, intent: Intent): SelectionMotion? {
        val launch = pending ?: return null
        if (launch.id != intent.getLongExtra(EXTRA, 0L) || launch.task != target.taskId ||
            launch.target != target.javaClass.name) return null
        pending = null
        return launch.motion.takeIf { it.elapsedSince(System.nanoTime()) != null }
    }
}
