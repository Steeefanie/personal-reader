package top.steeefanie.leafreader.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import top.steeefanie.leafreader.BuildConfig

internal const val CLEAR_GLASS_TINT_ALPHA = 153

/** Resolve both colors from the host surface so scrolling content only affects refraction. */
internal enum class ClearGlassTone(val tint: Int, val ink: Int) {
    LIGHT(Color.WHITE, 0xFF151519.toInt()),
    DARK(0xFF08080C.toInt(), 0xFFF7F7FA.toInt());

    companion object {
        fun of(darkSurface: Boolean): ClearGlassTone = if (darkSurface) DARK else LIGHT
    }
}

/** For controls on a flat page, use the same light and shade without capturing their own pixels. */
internal fun Context.phoneGlassButtonBackground(
    radius: Int = 24, primary: Boolean = false, destructive: Boolean = false,
    colors: UiColors = palette,
): Drawable {
    val neutral = glassButtonBase(colors)
    val accent = if (destructive) glassDangerInk(colors.dark) else colors.accent
    val base = if (primary || destructive) ColorUtils.blendARGB(neutral, accent, if (colors.dark) .23f else .13f) else neutral
    fun surface(color: Int, stroke: Int?, depth: Float) = object : GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(ColorUtils.blendARGB(color, Color.WHITE, depth), color,
            ColorUtils.blendARGB(color, Color.BLACK, depth * .58f)).map {
                ColorUtils.setAlphaComponent(it, 216)
            }.toIntArray(),
    ) {
        private val light = if (stroke == null) GlassLight(this@phoneGlassButtonBackground) else null
        private val rounding = dp(radius).toFloat()

        init {
            cornerRadius = rounding
            if (stroke != null) setStroke((resources.displayMetrics.density * .5f).toInt().coerceAtLeast(1), stroke)
        }

        override fun draw(canvas: Canvas) {
            super.draw(canvas)
            light?.drawControlRim(canvas, bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), bounds.bottom.toFloat(), rounding)
        }
    }
    val selected = ColorUtils.blendARGB(base, accent, if (colors.dark) .11f else .085f)
    val gloss = if (colors.dark) .045f else .035f
    val faces = StateListDrawable().apply {
        addState(intArrayOf(-android.R.attr.state_enabled), surface(neutral, null, gloss * .5f))
        addState(intArrayOf(android.R.attr.state_focused), surface(selected, ColorUtils.setAlphaComponent(accent, 140), gloss))
        addState(intArrayOf(android.R.attr.state_selected), surface(selected, ColorUtils.setAlphaComponent(accent, 100), gloss))
        addState(intArrayOf(), surface(base, null, gloss))
    }
    val press = if (colors.dark) 0x3DFFFFFF else 0x23000000
    return RippleDrawable(ColorStateList.valueOf(press), faces, paperBackground(Color.WHITE, radius = radius))
}

internal fun glassButtonBase(colors: UiColors): Int = ColorUtils.blendARGB(colors.card, colors.page, if (colors.dark) .30f else .36f)

private fun glassDangerInk(dark: Boolean) = if (dark) 0xFFFFABA3.toInt() else 0xFF942A21.toInt()

internal fun glassButtonForeground(tone: ClearGlassTone): ColorStateList {
    val ink = tone.ink
    return ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(ColorUtils.setAlphaComponent(ink, 122), ink))
}

internal fun TextView.applyPhoneGlassButtonStyle(primary: Boolean = false, destructive: Boolean = false) {
    if (!BuildConfig.PHONE_EDITION) return
    val colors = context.palette
    val ink = when {
        destructive -> glassDangerInk(colors.dark)
        primary -> colors.accentText
        else -> colors.ink
    }
    backgroundTintList = null
    background = context.phoneGlassButtonBackground(primary = primary, destructive = destructive)
    setTextColor(ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_selected), intArrayOf()),
        intArrayOf(ColorUtils.blendARGB(ink, glassButtonBase(colors), .54f),
            if (destructive) ink else colors.accentText, ink),
    ))
    typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 600, false)
        else Typeface.create("sans-serif-medium", Typeface.NORMAL)
    elevation = context.resources.displayMetrics.density * 1.5f
}
