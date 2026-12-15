package top.steeefanie.leafreader.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.TextView

internal fun View.enablePhoneScrollFeather(lengthDp: Int = 16) {
    isVerticalFadingEdgeEnabled = true
    setFadingEdgeLength(context.dp(lengthDp))
}

internal fun Context.phoneFadingLabel(value: String, size: Float = PaperText.BODY): TextView =
    PhoneFadingLabel(this).apply {
        text = value
        textSize = size
        setTextColor(palette.ink)
        includeFontPadding = false
        setLineSpacing(dp(3).toFloat(), 1f)
        isSingleLine = true
        ellipsize = null
    }

/** Keep the full title in TextView while fading only glyphs that overflow its content bounds. */
private class PhoneFadingLabel(context: Context) : androidx.appcompat.widget.AppCompatTextView(context) {
    private var requestedGravity = Gravity.NO_GRAVITY
    private val fadeLength = context.dp(24).toFloat()
    private val fade = LinearGradient(0f, 0f, 1f, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
    private val matrix = Matrix()
    private val mask = Paint().apply {
        shader = fade
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    override fun setGravity(gravity: Int) {
        super.setGravity(gravity)
        requestedGravity = this.gravity
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val horizontal = Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK
        if (requestedGravity and horizontal != Gravity.CENTER_HORIZONTAL) return
        val lineWidth = layout?.getLineWidth(0) ?: return
        val available = measuredWidth - compoundPaddingLeft - compoundPaddingRight
        val alignment = if (lineWidth > available) (requestedGravity and horizontal.inv()) or Gravity.START else requestedGravity
        if (gravity != alignment) {
            super.setGravity(alignment)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val textLayout = layout
        val left = (scrollX + compoundPaddingLeft).toFloat()
        val right = (scrollX + width - compoundPaddingRight).toFloat()
        val available = right - left
        if (textLayout == null || available <= 0f || textLayout.getLineWidth(0) <= available) {
            super.onDraw(canvas)
            return
        }
        val length = minOf(fadeLength, available * .35f)
        val rtl = textLayout.getParagraphDirection(0) < 0
        val edge = if (rtl) left else right
        val inner = if (rtl) edge + length else edge - length
        matrix.setScale(edge - inner, 1f)
        matrix.postTranslate(inner, 0f)
        fade.setLocalMatrix(matrix)
        val top = scrollY.toFloat()
        val bottom = top + height
        val layer = canvas.saveLayer(left, top, right, bottom, null)
        super.onDraw(canvas)
        canvas.drawRect(minOf(inner, edge), top, maxOf(inner, edge), bottom, mask)
        canvas.restoreToCount(layer)
    }
}
