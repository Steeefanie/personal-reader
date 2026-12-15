package top.steeefanie.leafreader.ui

import android.animation.ValueAnimator
import android.graphics.RectF
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal fun View.glassMotionEnabled(): Boolean {
    if (Build.VERSION.SDK_INT >= 26) {
        if (!ValueAnimator.areAnimatorsEnabled()) return false
    } else if (Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) {
        return false
    }
    return context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true &&
        context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
}

/** Analytic damped spring from the Liquid Glass UI engine. */
internal fun advanceGlassSpring(
    state: SpringState, target: Float, omega: Float, damping: Float, seconds: Float,
): SpringState {
    val rate = omega * 1.5f
    val displacement = state.position - target
    if (damping >= 1f) {
        val b = state.velocity + rate * displacement
        val e = exp(-rate * seconds)
        return SpringState(target + (displacement + b * seconds) * e,
            (state.velocity - rate * b * seconds) * e)
    }
    val frequency = rate * sqrt(1f - damping * damping)
    val drag = rate * damping
    val b = (state.velocity + drag * displacement) / frequency
    val angle = frequency * seconds
    val e = exp(-drag * seconds)
    val x = e * (displacement * cos(angle) + b * sin(angle))
    return SpringState(target + x, e * frequency * (b * cos(angle) - displacement * sin(angle)) - drag * x)
}

/** Elastic visual feedback. The original Android child remains the touch and focus target. */
internal class GlassPress(
    private val host: View,
    private val pull: Boolean,
    private val redraw: () -> Unit,
) {
    private val density = host.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(host.context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var press = SpringState(0f, 0f)
    private var x = SpringState(0f, 0f)
    private var y = SpringState(0f, 0f)
    private var held = false
    private var axisLocked = false
    private var previous = 0L
    var moving = false
        private set
    val amount: Float get() = press.position.coerceIn(0f, 1f)
    var lightX = 0f
        private set
    var lightY = 0f
        private set
    private val frame = Choreographer.FrameCallback(::animate)

    fun handle(event: MotionEvent, handled: Boolean) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!handled || !host.glassMotionEnabled()) return
                downX = event.x
                downY = event.y
                lightX = downX
                lightY = downY
                held = true
                axisLocked = false
                start()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!held) return
                lightX = event.x.coerceIn(0f, host.width.toFloat())
                lightY = event.y.coerceIn(0f, host.height.toFloat())
                val dx = event.x - downX
                val dy = event.y - downY
                if (!axisLocked && maxOf(abs(dx), abs(dy)) > slop) {
                    if (abs(dy) > abs(dx)) {
                        release()
                        return
                    }
                    axisLocked = true
                }
                if (!pull) {
                    redraw()
                    return
                }
                val longer = maxOf(host.width, host.height) / density
                val reachDp = if (longer <= 72f) 4f + .15f * longer else (3f + .04f * longer).coerceAtMost(10f)
                val reach = reachDp * density
                val distance = hypot(dx, dy)
                val f = .55f / (1f + .55f * distance / reach)
                targetX = dx * f
                targetY = dy * f
                start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> release()
        }
    }

    fun bounds(out: RectF) {
        val w = host.width.toFloat()
        val h = host.height.toFloat()
        val swell = 1f + press.position.coerceIn(-.12f, 1f) * minOf(.08f, 12f * density / maxOf(1f, w, h))
        val stretch = (abs(x.position) / maxOf(w, 1f) * .5f).coerceAtMost(.12f)
        val hw = w / 2f * (swell + stretch)
        val hh = h / 2f * (swell - stretch / 2f)
        out.set(w / 2f + x.position - hw, h / 2f + y.position - hh,
            w / 2f + x.position + hw, h / 2f + y.position + hh)
    }

    fun reset() {
        Choreographer.getInstance().removeFrameCallback(frame)
        held = false
        moving = false
        previous = 0
        targetX = 0f
        targetY = 0f
        press = SpringState(0f, 0f)
        x = press
        y = press
    }

    private fun release() {
        if (!held) return
        held = false
        targetX = 0f
        targetY = 0f
        start()
    }

    private fun start() {
        if (moving) return
        moving = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun animate(now: Long) {
        val time = if (previous == 0L) 1f / 60f else ((now - previous) / 1e9f).coerceAtMost(.05f)
        previous = now
        val target = if (held) 1f else 0f
        press = advanceGlassSpring(press, target, 16f, .6f, time)
        val rate = if (held) 24f else 16f
        val damping = if (held) 1f else .62f
        x = advanceGlassSpring(x, targetX, rate, damping, time)
        y = advanceGlassSpring(y, targetY, rate, damping, time)
        redraw()
        if (abs(press.position - target) < .003f && abs(press.velocity) < .04f &&
            abs(x.position - targetX) + abs(y.position - targetY) < .2f * density &&
            abs(x.velocity) + abs(y.velocity) < density) {
            moving = false
            previous = 0
            press = SpringState(target, 0f)
            x = SpringState(targetX, 0f)
            y = SpringState(targetY, 0f)
        } else {
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }
}

/** Morph the visible glass only. The native popup window retains focus, insets and back handling. */
internal class GlassReveal(private val surface: LiquidGlassLayout, private val anchor: View?) {
    private val from = RectF()
    private val bounds = RectF()
    private val xy = IntArray(2)
    private val anchorXY = IntArray(2)
    private var reach = SpringState(0f, 0f)
    private var size = reach
    private var crossReach = reach
    private var crossSize = reach
    private var target = 0f
    private var frameTime = 0L
    private var started = false
    private var onClosed: (() -> Unit)? = null
    private var anchorAlpha: Float? = null
    private var preDraw: ViewTreeObserver.OnPreDrawListener? = null
    private val frame = Choreographer.FrameCallback(::animate)

    fun open() {
        onClosed = null
        if (!surface.glassMotionEnabled()) {
            hideAnchor()
            surface.setMorph(null)
            return
        }
        if (started) {
            start(1f)
            return
        }
        surface.alpha = 0f
        val listener = ViewTreeObserver.OnPreDrawListener {
            if (!surface.isLaidOut) return@OnPreDrawListener true
            removePreDraw()
            // Commit the backdrop and origin on the first frame using the laid-out popup.
            readOrigin()
            hideAnchor()
            surface.alpha = 1f
            started = true
            update()
            start(1f)
            true
        }
        preDraw = listener
        surface.viewTreeObserver.addOnPreDrawListener(listener)
    }

    fun close(finish: () -> Unit) {
        removePreDraw()
        if (!surface.isAttachedToWindow || !started || !surface.glassMotionEnabled()) {
            dispose()
            finish()
        } else {
            onClosed = finish
            start(0f)
        }
    }

    fun dispose() {
        removePreDraw()
        Choreographer.getInstance().removeFrameCallback(frame)
        frameTime = 0L
        onClosed = null
        anchorAlpha?.let { anchor?.alpha = it }
        anchorAlpha = null
    }

    private fun hideAnchor() {
        if (anchorAlpha == null) anchorAlpha = anchor?.alpha
        anchor?.alpha = 0f
    }

    private fun removePreDraw() {
        preDraw?.let { if (surface.viewTreeObserver.isAlive) surface.viewTreeObserver.removeOnPreDrawListener(it) }
        preDraw = null
    }

    private fun start(goal: Float) {
        target = goal
        Choreographer.getInstance().removeFrameCallback(frame)
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun animate(now: Long) {
        if (!surface.isAttachedToWindow) {
            val finish = onClosed
            dispose()
            finish?.invoke()
            return
        }
        val seconds = if (frameTime == 0L) 1f / 60f else ((now - frameTime) / 1e9f).coerceIn(0f, .05f)
        frameTime = now
        if (target == 1f) {
            reach = advanceGlassSpring(reach, target, 20f, .53f, seconds)
            size = advanceGlassSpring(size, target, 17f, .72f, seconds)
            crossReach = advanceGlassSpring(crossReach, target, 19f, .66f, seconds)
            crossSize = advanceGlassSpring(crossSize, target, 16f, .73f, seconds)
        } else {
            reach = advanceGlassSpring(reach, target, 24f, .95f, seconds)
            size = advanceGlassSpring(size, target, 24f, .95f, seconds)
            crossReach = advanceGlassSpring(crossReach, target, 24f, .95f, seconds)
            crossSize = advanceGlassSpring(crossSize, target, 24f, .95f, seconds)
        }
        if (settled(reach) && settled(size) && settled(crossReach) && settled(crossSize)) {
            reach = SpringState(target, 0f)
            size = reach
            crossReach = reach
            crossSize = reach
            frameTime = 0L
            if (target == 1f) surface.setMorph(null)
            else onClosed?.also { onClosed = null }?.invoke()
            return
        }
        update()
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun settled(spring: SpringState) = abs(spring.position - target) < .004f && abs(spring.velocity) < .06f

    private fun readOrigin() {
        val w = surface.width.toFloat()
        val h = surface.height.toFloat()
        val actual = anchor?.takeIf { it.isAttachedToWindow && it.width > 0 }
        if (actual != null) {
            surface.getLocationOnScreen(xy)
            actual.getLocationOnScreen(anchorXY)
            val left = (anchorXY[0] - xy[0]).toFloat()
            val top = (anchorXY[1] - xy[1]).toFloat()
            if (actual is LiquidGlassLayout) {
                actual.revealOrigin(from)
                from.offset(left, top)
            } else from.set(left, top, left + actual.width, top + actual.height)
        } else {
            from.set(w * .04f, h * .04f, w * .96f, h * .96f)
        }
    }

    private fun update() {
        val w = surface.width.toFloat()
        val h = surface.height.toFloat()
        if (anchor == null) {
            val insetX = w * .04f * (1f - reach.position)
            val insetY = h * .04f * (1f - reach.position)
            bounds.set(insetX, insetY, w - insetX, h - insetY)
            val alpha = (reach.position * 3f).coerceIn(0f, 1f)
            surface.alpha = alpha
            surface.setMorph(bounds, surface.revealRadius, alpha)
            return
        }
        val originX = from.centerX()
        val originY = from.centerY()
        val vertical = abs(h / 2f - originY) >= abs(w / 2f - originX)
        // The far edge leads in the opening direction. Size and cross-axis movement lag it.
        val width = lerp(from.width(), w, if (vertical) crossSize.position else size.position).coerceAtLeast(1f)
        val height = lerp(from.height(), h, if (vertical) size.position else crossSize.position).coerceAtLeast(1f)
        if (vertical) {
            val opensDown = h / 2f >= originY
            val edge = if (opensDown) lerp(from.bottom, h, reach.position) else lerp(from.top, 0f, reach.position)
            val top = if (opensDown) edge - height else edge
            val center = lerp(originX, w / 2f, crossReach.position)
            bounds.set(center - width / 2f, top, center + width / 2f, top + height)
        } else {
            val opensRight = w / 2f >= originX
            val edge = if (opensRight) lerp(from.right, w, reach.position) else lerp(from.left, 0f, reach.position)
            val left = if (opensRight) edge - width else edge
            val center = lerp(originY, h / 2f, crossReach.position)
            bounds.set(left, center - height / 2f, left + width, center + height / 2f)
        }
        val progress = size.position.coerceIn(0f, 1f)
        val radius = lerp(minOf(from.width(), from.height()) / 2f, surface.revealRadius, progress)
        val alpha = ((progress - .27f) / .60f).coerceIn(0f, 1f)
        val zoom = 1f + .18f * (1f - alpha)
        val light = (1f - reach.position.coerceIn(0f, 1f)) * if (target == 1f) .64f else .17f
        surface.setMorph(bounds, radius, alpha, zoom, light, originX, originY)
    }

    private fun lerp(from: Float, to: Float, t: Float) = from + (to - from) * t
}
