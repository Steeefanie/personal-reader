package top.steeefanie.leafreader.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

/** A native checkable row with a separately drawn track and knob. */
internal class GlassSettingSwitch(context: Context) : AppCompatCheckBox(context) {
    private val density = resources.displayMetrics.density
    private val unit = TRACK_HEIGHT_DP * density / 60f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val minimumFling = .11f * 1_000f * density
    private val track = RectF()
    private val knob = RectF()
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val lens = GlassTrackLens(density, 3.4f, trackCompression = .24f)
    // CompoundButton can call setChecked before the subclass is initialized.
    private val motion: GlassTrackMotion? = GlassTrackMotion(this, checkedPosition(), swellWhileTravelling = true)
    private var finger = MotionEvent.INVALID_POINTER_ID
    private var velocity: VelocityTracker? = null
    private var startX = 0f
    private var startY = 0f
    private var startPosition = 0f
    private var knobGesture = false
    private var dragPosition: Float? = null
    private var clickTarget: Boolean? = null

    init {
        val colors = context.palette
        buttonDrawable = null
        background = null
        isClickable = true
        isFocusable = true
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minHeight = context.dp(56)
        setPaddingRelative(context.dp(20), context.dp(8), context.dp(96), context.dp(8))
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(colors.secondary, colors.ink)))
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = accessibilityClassName
    }

    override fun setChecked(checked: Boolean) {
        val changed = checked != isChecked
        super.setChecked(checked)
        if (changed) moveKnob()
    }

    fun restoreChecked(checked: Boolean) {
        isChecked = checked
        motion?.snap(checkedPosition())
    }

    override fun toggle() {
        isChecked = clickTarget ?: !isChecked
    }

    override fun performClick(): Boolean {
        if (!isEnabled || !isClickable) return false
        // A keyboard or accessibility activation can arrive during a touch gesture.
        if (finger != MotionEvent.INVALID_POINTER_ID) finishGesture()
        val previous = isChecked
        return super.performClick() || isChecked != previous
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val motion = motion ?: return
        updateTrack()
        val position = motion.position.coerceIn(-.1f, 1.1f)
        val visual = if (isRtl()) 1f - position else position
        val centerX = track.left + (45f + 47f * visual) * unit
        val centerY = track.centerY()
        val amount = motion.swell.coerceAtMost(1f)
        val halfWidth = 40.5f * unit * (1f + .28f * amount)
        val halfHeight = 25.5f * unit * (1f + .35f * amount)
        // At rest the 81 × 51 knob has the same 4.5-unit spacing on all three sides.
        knob.set(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight)
        val colors = context.palette
        val trackColor = ColorUtils.blendARGB(colors.sliderEdge, colors.accent, position.coerceIn(0f, 1f))
        val save = if (isEnabled) canvas.save() else canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), 125)
        lens.draw(canvas, track, knob, trackColor, trackColor, track.left, motion.amount, colors.dark)
        if (isFocused && !isInTouchMode) {
            focusPaint.color = colors.accentText
            val gap = 4f * density
            val radius = track.height() * .5f + gap
            canvas.drawRoundRect(track.left - gap, track.top - gap, track.right + gap, track.bottom + gap,
                radius, radius, focusPaint)
        }
        canvas.restoreToCount(save)
    }

    private fun updateTrack() {
        val left = if (isRtl()) 20f * density else width - 20f * density - 137f * unit
        val middle = height * .5f
        track.set(left, middle - 30f * unit, left + 137f * unit, middle + 30f * unit)
    }

    private fun isRtl() = layoutDirection == LAYOUT_DIRECTION_RTL
    private fun direction() = if (isRtl()) -1f else 1f
    private fun checkedPosition() = if (isChecked) 1f else 0f
    private fun moveKnob() {
        motion?.move(dragPosition ?: checkedPosition(), knobGesture, 0f, follow = dragPosition != null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                finishGesture()
                finger = event.getPointerId(0)
                startX = event.x
                startY = event.y
                startPosition = motion?.position?.coerceIn(0f, 1f) ?: checkedPosition()
                updateTrack()
                val touchInset = 10f * density
                knobGesture = startX in (track.left - touchInset)..(track.right + touchInset)
                isPressed = true
                if (knobGesture) {
                    velocity = VelocityTracker.obtain().apply { addMovement(event) }
                    parent?.requestDisallowInterceptTouchEvent(true)
                    moveKnob()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                finishGesture()
                return true
            }
        }
        val pointer = event.findPointerIndex(finger)
        if (pointer < 0) return true
        val x = event.getX(pointer)
        val y = event.getY(pointer)
        val dx = x - startX
        velocity?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (dragPosition == null) {
                    val dy = y - startY
                    if (maxOf(abs(dx), abs(dy)) < slop) return true
                    if (!knobGesture || abs(dy) > abs(dx)) {
                        finishGesture()
                        return true
                    }
                }
                dragPosition = dragPositionFor(dx)
                moveKnob()
            }
            MotionEvent.ACTION_UP -> {
                val dragged = dragPosition != null
                val speed = velocity?.run {
                    computeCurrentVelocity(1_000)
                    getXVelocity(finger) * direction()
                } ?: 0f
                val release = dragPositionFor(dx)
                val target = when {
                    !dragged -> !isChecked
                    // A stationary final sample can make the velocity estimate reverse.
                    // Once the thumb has reached an end stop, its position wins.
                    release >= 1f -> true
                    release <= 0f -> false
                    abs(speed) >= minimumFling -> speed > 0f
                    else -> release > .5f
                }
                finishGesture()
                if (dragged || x in 0f..width.toFloat() && y in 0f..height.toFloat()) {
                    clickTarget = target
                    try {
                        performClick()
                    } finally {
                        clickTarget = null
                    }
                }
            }
        }
        return true
    }

    private fun dragPositionFor(dx: Float) = (startPosition + dx * direction() / (47f * unit)).coerceIn(0f, 1f)

    private fun finishGesture() {
        if (knobGesture) parent?.requestDisallowInterceptTouchEvent(false)
        finger = MotionEvent.INVALID_POINTER_ID
        velocity?.recycle()
        velocity = null
        dragPosition = null
        knobGesture = false
        isPressed = false
        moveKnob()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_SPACE || !isEnabled) return super.onKeyDown(keyCode, event)
        isPressed = true
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_SPACE || !isEnabled) return super.onKeyUp(keyCode, event)
        val activate = isPressed && !event.isCanceled
        isPressed = false
        if (activate) performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        finishGesture()
        motion?.snap(checkedPosition())
        super.onDetachedFromWindow()
    }

    private companion object {
        const val TRACK_HEIGHT_DP = 28f
    }
}
