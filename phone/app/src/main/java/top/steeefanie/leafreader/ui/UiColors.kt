package top.steeefanie.leafreader.ui

import android.content.res.Configuration
import android.graphics.Color
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import top.steeefanie.leafreader.storage.ReadingTheme

/** A night reading theme can be active while the library uses a light appearance. */
internal data class UiColors(val dark: Boolean, val page: Int) {
    companion object {
        fun forBook(theme: ReadingTheme) = UiColors(theme.dark, theme.paper)
        fun forWindow(dark: Boolean) = UiColors(dark, if (dark) Color.BLACK else 0xFFF2F2F7.toInt())
    }
}

internal val PaperActivity.palette: UiColors
    get() = bookColors ?: UiColors.forWindow(
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    )

@Suppress("DEPRECATION")
internal fun Window.configurePhoneWindow() {
    WindowCompat.setDecorFitsSystemWindows(this, false)
    clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
    addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    attributes = attributes.apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
    setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
}

@Suppress("DEPRECATION")
internal fun Window.applyPhoneSystemBars(colors: UiColors, showStatusBar: Boolean) {
    statusBarColor = Color.TRANSPARENT
    navigationBarColor = Color.TRANSPARENT
    navigationBarDividerColor = Color.TRANSPARENT
    isStatusBarContrastEnforced = false
    isNavigationBarContrastEnforced = false
    WindowInsetsControllerCompat(this, decorView).apply {
        isAppearanceLightStatusBars = !colors.dark
        isAppearanceLightNavigationBars = !colors.dark
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        show(WindowInsetsCompat.Type.navigationBars())
        if (showStatusBar) show(WindowInsetsCompat.Type.statusBars()) else hide(WindowInsetsCompat.Type.statusBars())
    }
}
