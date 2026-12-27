package top.steeefanie.leafreader.ui

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.roundToInt
import top.steeefanie.leafreader.R

// Public surface used by the unmodified native EPUB page renderer.
object Paper { val line = Color.rgb(212, 212, 212) }
fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

open class PaperActivity : AppCompatActivity() {
    internal var bookColors: UiColors? = null
    internal open val phoneStatusBarVisible: Boolean get() = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.configurePhoneWindow()
        applyPhoneSystemBars()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.book_enter, R.anim.shelf_exit)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.shelf_enter, R.anim.book_exit)
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        applyPhoneSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyPhoneSystemBars()
    }

    internal fun applyPhoneSystemBars() = window.applyPhoneSystemBars(palette, phoneStatusBarVisible)
}
