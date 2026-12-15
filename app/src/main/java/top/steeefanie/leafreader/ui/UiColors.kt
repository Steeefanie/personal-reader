package top.steeefanie.leafreader.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.storage.ReadingTheme

/** Resolved per window so a dark book and a light library can coexist. */
internal data class UiColors(
    val dark: Boolean,
    val page: Int,
    val card: Int,
    val ink: Int,
    val secondary: Int,
    private val accentOverride: Int? = null,
) {
    val accent = accentOverride ?: if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()
    val accentText = if (accentOverride != null) ColorUtils.blendARGB(accent, ink, .30f)
        else if (dark) 0xFF70B7FF.toInt() else 0xFF005BC5.toInt()
    val selected = if (dark) 0x32FFFFFF else 0x12000000
    val sliderEdge = if (dark) 0xFF56565B.toInt() else 0xFFD3D3D3.toInt()
    val control = if (dark) 0x21FFFFFF else 0x10000000
    val ripple = if (dark) 0x28FFFFFF else 0x16000000

    companion object {
        val light = UiColors(false, 0xFFF5F5F5.toInt(), Color.WHITE, 0xFF222222.toInt(), 0xFF555555.toInt())
        val night = UiColors(true, Color.BLACK, 0xFF1C1C1E.toInt(), 0xFFF5F5F7.toInt(), 0xFFB2B2B8.toInt())
        val eink = light.copy(page = Color.WHITE, ink = Color.BLACK)
        fun forBook(theme: ReadingTheme): UiColors {
            val base = forWindow(theme.dark)
            return base.copy(page = theme.paper, ink = theme.ink,
                secondary = ColorUtils.blendARGB(theme.paper, theme.ink, .73f))
        }

        fun forWindow(dark: Boolean): UiColors = if (dark) night else light
    }

    fun withTuning(): UiColors = PhoneTuning.accentColor?.let { copy(accentOverride = it) } ?: this
}

internal val Context.palette: UiColors
    get() {
        if (!BuildConfig.PHONE_EDITION) return UiColors.eink
        var current: Context = this
        while (current is ContextWrapper) {
            if (current is PaperActivity) {
                current.bookColors?.let { return it.withTuning() }
                break
            }
            current = current.baseContext ?: break
        }
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return UiColors.forWindow(dark).withTuning()
    }

internal fun EditText.applyInputColors() {
    if (!BuildConfig.PHONE_EDITION) return
    val colors = context.palette
    setTextColor(colors.ink)
    setHintTextColor(colors.secondary)
    highlightColor = colors.selected
}

@Suppress("DEPRECATION")
internal fun Window.configurePhoneWindow() {
    WindowCompat.setDecorFitsSystemWindows(this, false)
    clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
    addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    if (Build.VERSION.SDK_INT >= 28) {
        attributes = attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
    setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
}

@Suppress("DEPRECATION")
internal fun Window.applyPhoneSystemBars(colors: UiColors, showStatusBar: Boolean) {
    statusBarColor = Color.TRANSPARENT
    navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= 28) navigationBarDividerColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= 29) {
        isStatusBarContrastEnforced = false
        isNavigationBarContrastEnforced = false
    }
    WindowInsetsControllerCompat(this, decorView).apply {
        isAppearanceLightStatusBars = !colors.dark
        isAppearanceLightNavigationBars = !colors.dark
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        show(WindowInsetsCompat.Type.navigationBars())
        if (showStatusBar) show(WindowInsetsCompat.Type.statusBars()) else hide(WindowInsetsCompat.Type.statusBars())
    }
}

/** Preserve the reading viewport when the optional status bar is briefly revealed. */
internal fun WindowInsetsCompat.phoneContentInsets(showStatusBar: Boolean): Insets {
    val topBars = WindowInsetsCompat.Type.captionBar() or
        if (showStatusBar) WindowInsetsCompat.Type.statusBars() else 0
    val display = getInsetsIgnoringVisibility(topBars or WindowInsetsCompat.Type.displayCutout())
    val gestures = if (Build.VERSION.SDK_INT >= 29)
        getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()) else Insets.NONE
    return Insets.max(display, gestures)
}

/** Keep controls outside the visible system navigation and the display's reserved areas. */
internal fun WindowInsetsCompat.phoneControlInsets(showStatusBar: Boolean): Insets =
    Insets.max(phoneContentInsets(showStatusBar), getInsets(WindowInsetsCompat.Type.navigationBars()))
