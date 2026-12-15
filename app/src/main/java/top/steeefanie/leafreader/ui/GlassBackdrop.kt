package top.steeefanie.leafreader.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.sqrt

/** Record the content once. Chrome in this window replays the same display list, never itself. */
internal open class GlassSceneLayout(context: Context) : FrameLayout(context) {
    var displayList: GlassDisplayList? = null
        private set

    protected open fun drawScene(canvas: Canvas) = super.dispatchDraw(canvas)

    final override fun dispatchDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated || width == 0 || height == 0) {
            drawScene(canvas)
            return
        }
        val frame = displayList ?: GlassDisplayList().also { displayList = it }
        frame.node.setPosition(0, 0, width, height)
        val recording = frame.node.beginRecording()
        try {
            drawScene(recording)
        } finally {
            frame.node.endRecording()
        }
        canvas.drawRenderNode(frame.node)
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 33) displayList?.node?.discardDisplayList()
        displayList = null
        super.onDetachedFromWindow()
    }
}

@RequiresApi(33)
internal class GlassDisplayList {
    val node = RenderNode("Glass content")
}

/** One bounded snapshot per content layer. Chrome must be a sibling or in a separate window. */
internal class GlassBackdrop private constructor() {
    companion object {
        private val sources = WeakHashMap<View, GlassBackdrop>()

        fun of(view: View): GlassBackdrop = sources.getOrPut(view) { GlassBackdrop() }
    }

    private val bounds = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var captureCanvas: Canvas? = null
    private var lastCaptureNs = 0L
    private var lastMotionTime = 0L
    private var lastDrawingTime = 0L
    private var captureCostNs = 0L
    private var refreshDisplay = -1
    private var refreshMode = -1
    private var requestedRate = 0f
    private var color = 0
    private var dirty = true
    private var capturing = false
    var revision = 0
        private set
    private var clearBitmap: Bitmap? = null
    private var clearScale = 1f
    private var frostBitmap: Bitmap? = null
    private var frostScale = 1f
    private var frostRevision = -1
    private var frostSigma = 0f
    private var pixels = IntArray(0)
    private var scratch = IntArray(0)

    fun bitmap(frosted: Boolean): Bitmap? = if (frosted && frostSigma > 0f) frostBitmap else clearBitmap
    fun scale(frosted: Boolean): Float = if (frosted && frostSigma > 0f) frostScale else clearScale

    fun invalidate(): Boolean {
        if (capturing) return false
        dirty = true
        return true
    }

    fun update(source: View, paper: Int, drawingTime: Long = if (source.isAttachedToWindow) source.drawingTime else 0L): Long {
        val width = source.width
        val height = source.height
        check(width > 0 && height > 0)
        val area = width.toFloat() * height
        // Match the software optic's resolution on older Android versions. A sharper
        // snapshot there would be downsampled again without restoring any detail.
        val factor = if (Build.VERSION.SDK_INT >= 33) minOf(.65f, sqrt(220_000f / area))
            else minOf(.33f, sqrt(115_000f / area))
        val w = ceil(width * factor).toInt()
        val h = ceil(height * factor).toInt()
        val resized = clearBitmap?.let { it.width != w || it.height != h } ?: true
        val geometryChanged = resized || paper != color || factor != clearScale
        if (!geometryChanged && !dirty) return 0
        // A popup can keep drawing after its source window has gone idle. The consumer's
        // clock must advance for a deferred refresh to finish.
        if (!resized && drawingTime != 0L && drawingTime == lastDrawingTime) return 1
        val age = if (drawingTime > 0L && lastDrawingTime > 0L)
            (drawingTime - lastDrawingTime) * 1_000_000L else SystemClock.elapsedRealtimeNanos() - lastCaptureNs
        val display = source.display
        val rate = display?.refreshRate ?: 60f
        if (!geometryChanged && age >= 0L && age < glassCaptureIntervalNs(rate, captureCostNs, Build.VERSION.SDK_INT >= 33)) return 1
        if (Build.VERSION.SDK_INT >= 35 && display != null && source.isHardwareAccelerated &&
            drawingTime != 0L && lastDrawingTime != 0L && age in 1..(glassVsyncPeriodNs(rate) * 3)) {
            requestMovingRefresh(source, display)
        }
        if (resized) {
            clearBitmap = createBitmap(w, h, Bitmap.Config.ARGB_8888)
            captureCanvas = Canvas(checkNotNull(clearBitmap))
        }
        clearScale = factor
        val target = checkNotNull(captureCanvas)
        val start = SystemClock.elapsedRealtimeNanos()
        target.drawColor(paper)
        val save = target.save()
        capturing = true
        try {
            target.scale(clearScale, clearScale)
            // Explicit View.draw uses local coordinates. The caller provides a stationary parent
            // of the scroll view, so window insets and the scroll offset are each accounted for once.
            source.draw(target)
        } finally {
            capturing = false
            target.restoreToCount(save)
        }
        color = paper
        lastCaptureNs = start
        lastDrawingTime = drawingTime
        val cost = (SystemClock.elapsedRealtimeNanos() - start).coerceAtLeast(0)
        captureCostNs = if (captureCostNs == 0L) cost else (captureCostNs * 3 + cost) / 4
        dirty = false
        revision++
        return 0
    }

    // Hardware replay bypasses update(), but moving content should still vote for high refresh.
    @RequiresApi(35)
    fun observeMovement(source: View) {
        val stamp = source.drawingTime
        if (stamp == lastMotionTime) return
        val previous = lastMotionTime
        lastMotionTime = stamp
        val display = source.display ?: return
        if (previous > 0L && (stamp - previous) * 1_000_000L in 1..(glassVsyncPeriodNs(display.refreshRate) * 3)) {
            requestMovingRefresh(source, display)
        }
    }

    @RequiresApi(35)
    private fun requestMovingRefresh(source: View, display: Display) {
        if (source.requestedFrameRate != View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT) return
        val mode = display.mode
        if (refreshDisplay != display.displayId || refreshMode != mode.modeId) {
            refreshDisplay = display.displayId
            refreshMode = mode.modeId
            requestedRate = display.supportedModes.asSequence()
                .filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
                .map { it.refreshRate }.filter { it in 60.5f..120.5f }.maxOrNull() ?: 0f
        }
        // Android applies this vote while the source is being invalidated. No idle redraws are needed.
        if (requestedRate > 0f && requestedRate + 1f >= display.refreshRate) source.setRequestedFrameRate(requestedRate)
    }

    fun prepareFrost(sigma: Float) {
        if (frostRevision == revision && frostSigma == sigma) return
        if (sigma <= 0f) {
            frostRevision = revision
            frostSigma = 0f
            return
        }
        val image = checkNotNull(clearBitmap)
        // Frost from the same frame as the clear lens, at a lower fixed pixel budget.
        val factor = minOf(1f, sqrt(65_536f / (image.width.toFloat() * image.height)), .32f / clearScale)
        frostScale = factor * clearScale
        val width = ceil(image.width * factor).toInt()
        val height = ceil(image.height * factor).toInt()
        if (frostBitmap?.let { it.width == width && it.height == height } != true) {
            frostBitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
            pixels = IntArray(width * height)
            scratch = IntArray(pixels.size)
        }
        val target = checkNotNull(frostBitmap)
        bounds.set(0f, 0f, image.width * factor, image.height * factor)
        Canvas(target).apply {
            drawColor(color)
            drawBitmap(image, null, bounds, paint)
        }
        target.getPixels(pixels, 0, width, 0, 0, width, height)
        softenGlass(pixels, scratch, width, height, gaussianBoxRadii(sigma * frostScale))
        target.setPixels(pixels, 0, width, 0, 0, width, height)
        frostRevision = revision
        frostSigma = sigma
    }

    fun draw(target: Canvas, x: Float, y: Float, frosted: Boolean = false) {
        val image = bitmap(frosted) ?: return
        val factor = scale(frosted)
        bounds.set(-x, -y, image.width / factor - x, image.height / factor - y)
        target.drawBitmap(image, null, bounds, paint)
    }
}

internal fun glassVsyncPeriodNs(refreshRate: Float): Long {
    val rate = refreshRate.takeIf { it in 30f..240f } ?: 60f
    return (1_000_000_000.0 / rate).toLong()
}

/** Reserve UI time for drawing the scene and software lenses after the snapshot. */
internal fun glassCaptureIntervalNs(refreshRate: Float, captureCostNs: Long, modern: Boolean): Long {
    val frame = glassVsyncPeriodNs(refreshRate)
    val budget = frame * if (modern) .50f else .32f
    val frames = when {
        captureCostNs > frame * .80f -> 3
        captureCostNs > budget -> 2
        else -> 1
    }
    // Drawing timestamps are rounded to milliseconds, and handheld display modes can vary slightly.
    return frame * frames - minOf(1_500_000L, frame / 5)
}

internal fun softenGlass(pixels: IntArray, scratch: IntArray, width: Int, height: Int, radii: IntArray) {
    for (radius in radii) {
        if (radius == 0) continue
        blurGlassAxis(pixels, scratch, height, width, width, 1, radius)
        blurGlassAxis(scratch, pixels, width, height, 1, width, radius)
    }
}

private fun blurGlassAxis(
    input: IntArray, output: IntArray, lines: Int, length: Int, startStride: Int, step: Int, radius: Int,
) {
    val divisor = 2 * radius + 1
    val last = length - 1
    for (line in 0 until lines) {
        val start = line * startStride
        var redBlue = 0
        var green = 0
        for (i in -radius..radius) {
            val pixel = input[start + i.coerceIn(0, last) * step]
            redBlue += pixel and 0xFF00FF
            green += pixel and 0x00FF00
        }
        var destination = start
        for (i in 0 until length) {
            val red = (redBlue ushr 16) / divisor
            val blue = (redBlue and 0xFFFF) / divisor
            output[destination] = Color.BLACK or (red shl 16) or (green / divisor and 0xFF00) or blue
            destination += step
            val out = input[start + (i - radius).coerceAtLeast(0) * step]
            val into = input[start + (i + radius + 1).coerceAtMost(last) * step]
            redBlue += (into and 0xFF00FF) - (out and 0xFF00FF)
            green += (into and 0x00FF00) - (out and 0x00FF00)
        }
    }
}
