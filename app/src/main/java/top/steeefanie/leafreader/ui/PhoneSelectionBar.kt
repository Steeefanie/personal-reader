package top.steeefanie.leafreader.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Region
import android.os.Build
import android.view.Choreographer
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isEmpty
import kotlin.math.abs

/** The group owns touch gestures. Options remain focusable buttons for keyboard and accessibility. */
@SuppressLint("ViewConstructor")
internal class PhoneSelectionBar(
    context: Context,
    horizontalInset: Int,
    initialSelection: Int,
    private val vertical: Boolean = false,
    private val commitCurrent: Boolean = false,
    private val commitEarly: Boolean = false,
    private val onSelected: PhoneSelectionBar.(Int) -> Unit,
) : LinearLayout(context) {
    private val rim = context.dp(4)
    private val inset = context.dp(horizontalInset)
    private val threshold = ViewConfiguration.get(context).scaledTouchSlop
    private val light = GlassLight(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.palette.selected }
    private val coveredInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }
    private val density = resources.displayMetrics.density
    private val lensBounds = RectF()
    private val lensSize = SelectionLensSize()
    private val lensPath = Path()
    private var projection: GlassSelectionProjection? = null
    private var projectionFailed = false
    private var lift = SpringState.REST
    private var heldForLens = false
    private val raiseLens = Runnable {
        if (finger != MotionEvent.INVALID_POINTER_ID && !rejected) {
            track?.let {
                target = it.clamp(downAxis)
                position = target
                velocity = 0f
            }
            heldForLens = true
            startFrames()
        }
    }
    private var track: PillTrack? = null
    private var selected = initialSelection
    private var finger = MotionEvent.INVALID_POINTER_ID
    private var downAxis = 0f
    private var downCross = 0f
    private var grabOffset = 0f
    private var grabbedThumb = false
    private var dragging = false
    private var rejected = false
    private var pressedOption: View? = null
    private var velocityTracker: VelocityTracker? = null
    private var position = 0f
    private var velocity = 0f
    private var target = 0f
    private var catchesUp = false
    private var bottomGestureInset = 0
    private var pending: Int? = null
    private var running = false
    private var frameTime = 0L
    private val frame = Choreographer.FrameCallback { animate(it) }

    init {
        orientation = if (vertical) VERTICAL else HORIZONTAL
        isBaselineAligned = false
        clipChildren = false
        clipToPadding = false
        setPaddingRelative(if (vertical) rim else inset, rim, if (vertical) rim else inset, rim)
    }

    fun addOption(view: View) {
        val index = childCount
        view.isSelected = index == selected
        view.isFocusable = true
        // The moving pill is the press feedback. A second ripple leaves the old option visible.
        view.background = null
        view.setOnClickListener { settleTo(index) }
        addView(view, if (vertical) LayoutParams(-1, context.dp(48)) else LayoutParams(0, -1, 1f))
    }

    fun restoreSelection(index: Int, motion: SelectionMotion? = null) {
        stopFrames()
        clearTouch()
        pending = null
        velocity = 0f
        lift = SpringState.REST
        getChildAt(selected)?.isSelected = false
        selected = index
        getChildAt(selected)?.isSelected = true
        isEnabled = true
        track?.let { geometry ->
            target = geometry.center(visualIndex(selected))
            position = target
            val now = System.nanoTime()
            val elapsed = motion?.elapsedSince(now)
            if (motion != null && elapsed != null && !noMotion()) {
                val axis = motion.axisAt(geometry, target, elapsed)
                position = axis.position
                velocity = axis.velocity
                lift = motion.liftAt(elapsed)
                startFrames(now)
            }
        }
        invalidate()
    }

    fun captureMotion(): SelectionMotion? {
        val geometry = track ?: return null
        if (position == target && velocity == 0f && lift == SpringState.REST) return null
        return SelectionMotion(
            SpringState((position - target) / geometry.motionScale, velocity / geometry.motionScale),
            lift,
            System.nanoTime(),
        )
    }

    fun blockSelection() {
        isEnabled = false
        if (pending != null || finger != MotionEvent.INVALID_POINTER_ID) {
            clearTouch()
            settleTo(selected, confirm = false)
        }
    }

    fun setBottomGestureInset(inset: Int) {
        // Reserve the system gesture strip for hit testing only. Icons and lens share the same center.
        bottomGestureInset = inset.coerceAtLeast(0)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (isEmpty()) return
        val span = if (vertical) height else width
        val geometry = PillTrack.forLayout(track, span, rim, childCount, if (vertical) getChildAt(0).height else null) { i ->
            val child = getChildAt(visualIndex(i))
            if (vertical) (child.top + child.bottom) / 2f else (child.left + child.right) / 2f
        }
        if (track === geometry) return
        stopFrames()
        pending = null
        clearTouch()
        lift = SpringState.REST
        track = geometry
        position = geometry.center(visualIndex(selected))
        velocity = 0f
        target = position
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val geometry = track
        if (geometry == null) {
            super.dispatchDraw(canvas)
            return
        }
        val raised = lift.position.coerceIn(0f, 1f)
        val crossSize = (if (vertical) width else height).toFloat()
        val size = selectionLensSize(2f * geometry.halfSliderLength, crossSize, rim, raised, vertical, lensSize)
        val centerX = if (vertical) width / 2f else position
        val centerY = if (vertical) position else height / 2f
        val left = centerX - size.width / 2f
        val right = centerX + size.width / 2f
        val top = centerY - size.height / 2f
        val bottom = centerY + size.height / 2f
        val radius = minOf(size.width, size.height) / 2f
        if (radius <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        lensBounds.set(left, top, right, bottom)
        val colors = context.palette
        val lifted = raised >= .02f
        val owner = parent as? LiquidGlassLayout
        if (!lifted) {
            fill.color = colors.selected
            canvas.drawRoundRect(lensBounds, radius, radius, fill)
        } else if (owner?.drawSelectionGlass(this, canvas, lensBounds, radius, raised) != true) {
            fill.color = androidx.core.graphics.ColorUtils.blendARGB(colors.selected, colors.control, raised)
            canvas.drawRoundRect(lensBounds, radius, radius, fill)
            light.drawSurface(canvas, lensBounds, radius, centerX, centerY, raised)
        }
        val accent = if (getChildAt(0) is TextView) colors.accentText else colors.accent
        val distortion = if (lifted) raised * GlassTuning.current.refraction else 0f
        if (distortion > 0f && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && !projectionFailed) {
            try {
                val renderer = projection ?: GlassSelectionProjection().also { projection = it }
                renderer.draw(canvas, width, height, lensBounds, radius, distortion, accent) { super.dispatchDraw(it) }
                return
            } catch (error: RuntimeException) {
                projection = null
                projectionFailed = true
                GlassFallback.SELECTION.report(error)
            }
        }
        // Keep the surface out of the ink layer. SRC_ATOP preserves glyph alpha, including holes.
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        if (distortion > 0f) drawMagnifiedOptions(canvas, radius, distortion)
        else super.dispatchDraw(canvas)
        coveredInk.color = accent
        canvas.drawRoundRect(lensBounds, radius, radius, coveredInk)
        canvas.restoreToCount(layer)
    }

    private fun drawMagnifiedOptions(canvas: Canvas, radius: Float, distortion: Float) {
        // Software draws complementary regions. Every pixel of foreground ink is painted once.
        lensPath.rewind()
        lensPath.addRoundRect(lensBounds, radius, radius, Path.Direction.CW)
        var saved = canvas.save()
        if (Build.VERSION.SDK_INT >= 26) canvas.clipOutPath(lensPath)
        else {
            @Suppress("DEPRECATION")
            canvas.clipPath(lensPath, Region.Op.DIFFERENCE)
        }
        super.dispatchDraw(canvas)
        canvas.restoreToCount(saved)
        saved = canvas.save()
        canvas.clipPath(lensPath)
        // Replace the icons under the lens with the optically enlarged pass. Drawing the
        // normal pass there as well would leave two glyph edges visible during the drag.
        val magnification = 1f + .095f * distortion
        canvas.scale(magnification, magnification, lensBounds.centerX(), lensBounds.centerY())
        super.dispatchDraw(canvas)
        canvas.restoreToCount(saved)
    }

    @SuppressLint("ClickableViewAccessibility") // Tap and drag commit through the item's accessible click.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val geometry = track ?: return super.dispatchTouchEvent(event)
        if (!isEnabled) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (bottomGestureInset > 0 && event.y >= height - bottomGestureInset) return false
            clearTouch()
            stopFrames()
            pending = null
            velocity = 0f
            finger = event.getPointerId(0)
            downAxis = axis(event, 0)
            downCross = cross(event, 0)
            grabbedThumb = abs(downAxis - position) <= geometry.halfSliderLength
            grabOffset = if (grabbedThumb) downAxis - position else 0f
            pressedOption = getChildAt(visualIndex(geometry.nearest(downAxis))).also { it.isPressed = true }
            velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
            // Decide which axis owns the touch before the enclosing RecyclerView can claim it.
            parent?.requestDisallowInterceptTouchEvent(true)
            if (!noMotion()) {
                if (grabbedThumb) {
                    heldForLens = true
                    startFrames()
                } else postDelayed(raiseLens, 67L)
            }
            return true
        }
        if (finger == MotionEvent.INVALID_POINTER_ID) return false
        val pointer = event.findPointerIndex(finger)
        if (pointer < 0 || event.actionMasked == MotionEvent.ACTION_CANCEL ||
            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            clearTouch()
            settleTo(selected, confirm = false)
            return true
        }
        velocityTracker?.addMovement(event)
        val coordinate = axis(event, pointer)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (rejected) return true
                if (!dragging) {
                    val along = abs(coordinate - downAxis)
                    val across = abs(cross(event, pointer) - downCross)
                    if (maxOf(along, across) < threshold) return true
                    pressedOption?.isPressed = false
                    if (across > along) {
                        rejected = true
                        heldForLens = false
                        removeCallbacks(raiseLens)
                        settleTo(selected, confirm = false)
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    dragging = true
                    removeCallbacks(raiseLens)
                    heldForLens = !noMotion()
                    pending = null
                    catchesUp = grabbedThumb || heldForLens && abs(position - coordinate) < 4f * density
                }
                target = geometry.clamp(coordinate - grabOffset)
                if (catchesUp || !heldForLens) {
                    position = target
                    catchesUp = true
                    if (heldForLens) startFrames()
                    invalidate()
                } else {
                    startFrames()
                }
            }
            MotionEvent.ACTION_UP -> {
                val release = if (dragging) coordinate - grabOffset else coordinate
                val option = if (rejected) null else getChildAt(visualIndex(geometry.nearest(release)))
                val releasedVelocity = velocityTracker?.let {
                    it.computeCurrentVelocity(1000, density * 2400)
                    val pixelVelocity = if (vertical) it.getYVelocity(finger) else it.getXVelocity(finger)
                    pixelVelocity * .35f
                } ?: 0f
                val wasDragging = dragging
                clearTouch()
                velocity = if (wasDragging) releasedVelocity else 0f
                if (option != null) option.performClick() else settleTo(selected, confirm = false)
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        stopFrames()
        clearTouch()
        pending = null
        projection = null
        super.onDetachedFromWindow()
    }

    private fun axis(event: MotionEvent, pointer: Int) = if (vertical) event.getY(pointer) else event.getX(pointer)
    private fun cross(event: MotionEvent, pointer: Int) = if (vertical) event.getX(pointer) else event.getY(pointer)
    private fun visualIndex(index: Int) =
        if (!vertical && layoutDirection == LAYOUT_DIRECTION_RTL) childCount - 1 - index else index

    private fun clearTouch() {
        heldForLens = false
        removeCallbacks(raiseLens)
        if (finger != MotionEvent.INVALID_POINTER_ID) parent?.requestDisallowInterceptTouchEvent(false)
        pressedOption?.isPressed = false
        pressedOption = null
        velocityTracker?.recycle()
        velocityTracker = null
        finger = MotionEvent.INVALID_POINTER_ID
        dragging = false
        rejected = false
    }

    private fun settleTo(index: Int, confirm: Boolean = true) {
        if (confirm && !isEnabled) return
        val geometry = track ?: return
        target = geometry.center(visualIndex(index))
        pending = index.takeIf { confirm && (index != selected || commitCurrent) }
        if (noMotion()) {
            finishSettle()
        } else {
            if (abs(position - target) >= .08f * density && lift.position < .01f) {
                lift = SpringState(0f, 15f)
            }
            startFrames()
            confirmEarly(geometry)
        }
    }

    private fun finishSettle() {
        stopFrames()
        position = target
        velocity = 0f
        lift = SpringState.REST
        invalidate()
        confirmSelection()
    }

    private fun confirmEarly(geometry: PillTrack) {
        if (commitEarly && pending != null && selectionReady(position, geometry.center(visualIndex(selected)), target)) {
            confirmSelection()
        }
    }

    private fun confirmSelection() {
        val index = pending.also { pending = null } ?: return
        if (index != selected) {
            getChildAt(selected).isSelected = false
            getChildAt(index).isSelected = true
            selected = index
        }
        onSelected(index)
    }

    private fun noMotion() = !glassMotionEnabled()

    private fun startFrames(now: Long = System.nanoTime()) {
        if (running) return
        running = true
        frameTime = now
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun stopFrames() {
        if (!running) return
        running = false
        frameTime = 0L
        Choreographer.getInstance().removeFrameCallback(frame)
    }

    private fun animate(now: Long) {
        val geometry = track ?: return
        val seconds = ((now - frameTime) / 1e9f).coerceIn(0f, .04f)
        frameTime = now
        if (!dragging || !catchesUp) {
            val spring = stepSelectionSpring(position, velocity, target, seconds, geometry, dragging)
            position = spring.position
            velocity = spring.velocity
        }
        val stillTravelling = abs(position - target) >= .75f * density || abs(velocity) >= 10f * density
        val liftTarget = if (heldForLens || (pending != null && stillTravelling)) 1f else 0f
        lift = advanceGlassSpring(lift, liftTarget, 16f, .72f, seconds)
        invalidate()
        if (dragging && abs(position - target) <= 4f * density) {
            catchesUp = true
            position = target
            velocity = 0f
        }
        val atTarget = !stillTravelling && abs(lift.position - liftTarget) < .013f && abs(lift.velocity) < .25f
        if (!heldForLens && atTarget) {
            finishSettle()
        } else if (heldForLens && atTarget) {
            position = target
            velocity = 0f
            lift = SpringState(liftTarget, 0f)
            stopFrames()
        } else {
            Choreographer.getInstance().postFrameCallback(frame)
            confirmEarly(geometry)
        }
    }
}

internal data class SpringState(val position: Float, val velocity: Float) {
    companion object {
        val REST = SpringState(0f, 0f)
    }
}

internal data class SelectionMotion(
    val relativeAxis: SpringState,
    val lift: SpringState,
    val capturedAt: Long,
) {
    fun elapsedSince(now: Long): Float? = ((now - capturedAt) / 1e9f).takeIf { it >= 0f && it <= .5f }

    fun axisAt(track: PillTrack, target: Float, elapsed: Float): SpringState {
        val travel = track.motionScale
        var axis = SpringState(track.clamp(target + relativeAxis.position * travel), relativeAxis.velocity * travel)
        var remaining = elapsed
        // Small steps preserve the track's edge response while the new window is being laid out.
        while (remaining > 0f) {
            val seconds = minOf(remaining, .04f)
            axis = stepSelectionSpring(axis.position, axis.velocity, target, seconds, track, false)
            remaining -= seconds
        }
        return axis
    }

    fun liftAt(elapsed: Float): SpringState = advanceGlassSpring(lift, 0f, 16f, .72f, elapsed)
}

internal fun stepSelectionSpring(
    position: Float, velocity: Float, target: Float, seconds: Float, track: PillTrack, catchUp: Boolean,
): SpringState {
    val result = advanceGlassSpring(SpringState(position, velocity), target,
        if (catchUp) 40f else 14f, if (catchUp) .999f else .75f, seconds)
    val clamped = track.clamp(result.position)
    val velocityAtEdge = if (catchUp) 0f else -.25f * result.velocity
    return SpringState(clamped, if (clamped == result.position) result.velocity else velocityAtEdge)
}
