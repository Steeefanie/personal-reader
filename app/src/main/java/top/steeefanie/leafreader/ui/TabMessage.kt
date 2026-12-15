package top.steeefanie.leafreader.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.ReaderApplication

internal class TabMessage @JvmOverloads constructor(context: Context, backdrop: View? = null) : FrameLayout(context) {
    private val message = context.label("", PaperText.DETAIL).apply {
        setPadding(context.dp(18), context.dp(10), context.dp(18), context.dp(10))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val hide = Runnable { visibility = GONE }
    private var serial = 0

    init {
        id = R.id.tab_message
        visibility = GONE
        if (BuildConfig.PHONE_EDITION) {
            allowGlassOverflow()
            addView(LiquidGlassLayout(context, cornerDp = 22, material = GlassMaterial.MENU).apply {
                source = backdrop
                addView(message, LayoutParams(-2, -2))
            }, LayoutParams(-2, -2))
        } else {
            message.background = context.paperBackground(Color.WHITE, Paper.INK, 12)
            addView(message, LayoutParams(-2, -2))
        }
    }

    fun show(text: String, timed: Boolean): () -> Unit {
        val token = ++serial
        removeCallbacks(hide)
        visibility = VISIBLE
        message.text = text
        if (timed) postDelayed(hide, 3000)
        return { if (token == serial) hide.run() }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hide)
        super.onDetachedFromWindow()
    }
}

internal fun FrameLayout.addTabMessage(backdrop: View? = null, clearance: Int = 12): TabMessage =
    TabMessage(context, backdrop).also {
        addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            marginStart = context.dp(20)
            marginEnd = context.dp(20)
            bottomMargin = context.dp(clearance)
        })
    }

internal fun AppCompatActivity.observeDownloadMessages() {
    val app = application as ReaderApplication
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            app.drive.completedDownloads.collect { entry ->
                if (entry.ownerKey == app.repository.owner.value) message("${entry.name} 已下载完成")
            }
        }
    }
}
