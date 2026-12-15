package top.steeefanie.leafreader.ui

import android.content.Context
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatImageButton

internal class PhonePanelButton(
    context: Context,
    description: String,
    private val undo: Boolean,
    private val onSheet: Boolean,
    action: () -> Unit,
) : AppCompatImageButton(context) {
    init {
        contentDescription = description
        scaleType = ImageView.ScaleType.FIT_CENTER
        minimumWidth = context.dp(48)
        minimumHeight = context.dp(48)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48))
        setOnClickListener { action() }
        recolor()
    }

    fun recolor() {
        // An opaque sheet covers the book. Only a floating control can see the paper.
        val current = context.palette
        val colors = if (onSheet) UiColors.forWindow(current.dark).withTuning() else current
        setImageDrawable(if (undo) PanelUndoIcon(colors.ink) else PaperIcon(Glyph.CLOSE, colors.ink))
        background = InsetDrawable(context.phoneGlassButtonBackground(radius = 22, colors = colors), context.dp(3))
        pad(12, 12)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else .36f
    }
}

internal fun Context.phonePanelButton(description: String = "关闭", onSheet: Boolean = true, action: () -> Unit) =
    PhonePanelButton(this, description, undo = false, onSheet, action)

internal fun Context.phonePanelUndo(description: String = "撤回", action: () -> Unit) =
    PhonePanelButton(this, description, undo = true, onSheet = true, action).apply { isEnabled = false }

internal fun Context.phoneSheetBackground(color: Int) = paperBackground(color, radius = 30).apply {
    val radius = dp(30).toFloat()
    cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
}

internal fun Context.phonePanelHeader(heading: View, close: View, action: View? = null) =
    FrameLayout(this).apply {
        allowGlassOverflow()
        setPadding(0, dp(10), 0, dp(6))
        addView(heading, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            marginStart = dp(66)
            marginEnd = dp(66)
        })
        val size = dp(48)
        addView(close, FrameLayout.LayoutParams(size, size, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(12)
        })
        if (action != null) {
            addView(action, FrameLayout.LayoutParams(size, size, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = dp(12)
            })
        }
    }
