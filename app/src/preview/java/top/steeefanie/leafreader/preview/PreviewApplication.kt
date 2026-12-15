package top.steeefanie.leafreader.preview

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.drive.DriveActivity
import top.steeefanie.leafreader.library.LibraryActivity
import top.steeefanie.leafreader.reader.ReaderActivity
import top.steeefanie.leafreader.ui.*
import java.util.WeakHashMap

class PreviewApplication : ReaderApplication(), android.app.Application.ActivityLifecycleCallbacks {
    private val prefs by lazy { getSharedPreferences("studio", MODE_PRIVATE) }
    private val layoutKeys = setOf("gridColumns", "cardRadius", "titleSize", "horizontalInset", "accentColor", "navigationHeight")
    private var layout = emptyMap<String, Int>()
    private var revision = 0
    private val revisions = WeakHashMap<Activity, Int>()
    private var current: AppCompatActivity? = null
    private var dark = false

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
        applyState(prefs.getString("state", "").orEmpty())
        applicationScope.launch { seedPreviewLibrary() }
    }

    fun applyState(state: String) {
        if (!BuildConfig.PHONE_EDITION) return
        val values = state.split(',').mapNotNull {
            val value = it.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
            it.substringBefore(':') to value
        }.toMap()
        val nextLayout = values.filterKeys { it in layoutKeys }
        val rebuild = layout != nextLayout
        if (rebuild) revision++
        layout = nextLayout
        PhoneTuning.apply(nextLayout)
        GlassTuning.apply(values)
        val night = values["night"] == 1
        if (night != dark || AppCompatDelegate.getDefaultNightMode() == AppCompatDelegate.MODE_NIGHT_UNSPECIFIED) {
            dark = night
            AppCompatDelegate.setDefaultNightMode(if (night) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)
            // The reader handles uiMode itself. Layout changes still need a fresh toolbar.
            if (rebuild) (current as? ReaderActivity)?.let(::refreshLayout)
        } else if (rebuild) {
            current?.let(::refreshLayout)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            // Dialogs and popup windows have separate roots. Keep the open sheet and scroll position.
            WindowInspector.getGlobalWindowViews().forEach(::redraw)
        } else current?.window?.decorView?.let(::redraw)
        prefs.edit().putString("state", state).apply()
    }

    private fun redraw(view: View) {
        if (view is LiquidGlassLayout) view.invalidateBackdrop()
        view.invalidateOutline()
        view.invalidate()
        if (view is ViewGroup) for (index in 0 until view.childCount) redraw(view.getChildAt(index))
    }

    private fun refreshLayout(activity: Activity) {
        if (revisions[activity] != revision && !activity.isFinishing && !activity.isDestroyed) {
            revisions[activity] = revision
            activity.recreate()
        }
    }

    fun navigate(page: String): Boolean {
        val activity = current ?: return false
        val target = when (page) {
            "library" -> LibraryActivity::class.java
            "drive" -> DriveActivity::class.java
            "settings" -> SettingsActivity::class.java
            "reader" -> {
                if (activity is ReaderActivity) return true
                activity.lifecycleScope.launch {
                    val sample = database.dao().ownedBooks("local").firstOrNull()
                    if (sample == null) {
                        activity.message("暂无图书，请等示例书导入完成或从书库添加")
                        return@launch
                    }
                    activity.startActivity(Intent(activity, ReaderActivity::class.java)
                        .putExtra("bookHash", sample.hash).putExtra("ownerKey", "local")
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                return true
            }
            else -> return false
        }
        if (activity.javaClass != target) activity.openSection(target)
        return true
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        revisions[activity] = revision
        if (activity is LibraryActivity && activity.isTaskRoot) {
            // Back at the preview root must not expose the other edition or the launcher.
            activity.onBackPressedDispatcher.addCallback(activity) { }
        }
    }
    override fun onActivityResumed(activity: Activity) {
        current = activity as? AppCompatActivity
        if (revisions[activity] != revision) activity.window.decorView.post {
            if (current === activity) refreshLayout(activity)
        }
    }
    override fun onActivityPaused(activity: Activity) { if (current === activity) current = null }
    override fun onActivityDestroyed(activity: Activity) { revisions.remove(activity) }
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, out: Bundle) {}
}

class PreviewReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PreviewApplication
        val state = intent.getStringExtra("state")
        val page = intent.getStringExtra("page")
        val ok = when {
            state != null && state.length <= 1024 -> { app.applyState(state); true }
            page != null -> app.navigate(page)
            else -> false
        }
        if (isOrderedBroadcast) resultCode = if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED
    }
}
