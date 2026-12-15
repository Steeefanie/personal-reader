package top.steeefanie.leafreader.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import kotlin.math.*

/** A device-wide shader failure can recur for every new view. Log the first of each kind. */
internal enum class GlassFallback(private val reason: String) {
    BACKDROP("Backdrop could not be sampled"),
    SURFACE("Shader unavailable on this device"),
    SELECTION_SURFACE("Selection surface shader unavailable on this device"),
    SELECTION("Selection shader unavailable on this device"),
    TRACK("Track lens shader unavailable on this device");

    private var reported = false

    fun report(failure: RuntimeException) {
        if (reported) return
        reported = true
        Log.w("LiquidGlass", reason, failure)
    }
}

internal enum class GlassMaterial(
    val blur: Float, val white: Int, val fallback: Int, val frosted: Boolean = false, val clear: Boolean = false,
) {
    CHROME(1.5f, CLEAR_GLASS_TINT_ALPHA, 246, clear = true),
    BUTTON(.7f, CLEAR_GLASS_TINT_ALPHA, 246, clear = true),
    LENS(.7f, 88, 246),
    MENU(DEFAULT_FROST_BLUR_QUARTERS / 4f, 153, 250, true),
    PANEL(DEFAULT_FROST_BLUR_QUARTERS / 4f, 164, 253, true),
    READER(DEFAULT_FROST_BLUR_QUARTERS / 4f, 153, 249, true),
    INLINE(0f, 0, 246),
}

internal class GlassLight(private val context: Context) {
    private val specular = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlight = Paint(Paint.ANTI_ALIAS_FLAG)
    private val face = RectF()
    private val rim = RectF()

    /** Flat controls use the panel rim. A diagonal reflection reads as a one-sided border on long fields. */
    fun drawControlRim(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
        face.set(left, top, right, bottom)
        drawSurface(canvas, face, radius, 0f, 0f, 0f, frosted = true)
    }

    fun drawSurface(canvas: Canvas, bounds: RectF, radius: Float, x: Float, y: Float, amount: Float,
                    frosted: Boolean = false, dark: Boolean = context.palette.dark, clear: Boolean = false) {
        if (bounds.isEmpty) return
        val tuning = GlassTuning.current
        val density = context.resources.displayMetrics.density
        specular.style = Paint.Style.STROKE
        specular.strokeWidth = density * when {
            frosted -> .5f
            clear -> .75f
            else -> 1.2f
        }
        val gloss = when {
            clear && dark -> 65
            clear -> 104
            dark -> 112
            else -> 176
        }
        val tail = if (clear && dark) 0x30FFFFFF else if (dark) 0x58FFFFFF else 0x31000000
        specular.shader = if (frosted) null else LinearGradient(
            bounds.left, bounds.top, bounds.right, bounds.bottom,
            intArrayOf(Color.argb(tunedGlassAlpha(gloss, tuning.edgeLight), 255, 255, 255),
                Color.argb(tunedGlassAlpha(8, tuning.edgeLight), 255, 255, 255),
                ColorUtils.setAlphaComponent(tail, tunedGlassAlpha(Color.alpha(tail), tuning.edgeLight))),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP,
        )
        if (frosted) specular.color = if (dark) Color.argb(tunedGlassAlpha(54, tuning.edgeLight), 255, 255, 255)
            else Color.argb(tunedGlassAlpha(25, tuning.edgeLight), 0, 0, 0)
        else specular.color = Color.WHITE
        rim.set(bounds)
        rim.inset(specular.strokeWidth / 2f, specular.strokeWidth / 2f)
        val rimRadius = (radius - specular.strokeWidth / 2f).coerceAtLeast(0f)
        canvas.drawRoundRect(rim, rimRadius, rimRadius, specular)
        if (amount <= .005f || tuning.pressLight == 0f) return
        val reach = (minOf(bounds.width(), bounds.height()) * .64f).coerceIn(12f * density, 35f * density)
        val glow = if (clear) {
            if (dark) 12 else 30
        } else 58
        highlight.shader = RadialGradient(x, y, reach,
            Color.argb((amount * glow * tuning.pressLight).roundToInt().coerceIn(0, 255), 255, 255, 255),
            0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(bounds, radius, radius, highlight)
    }
}

/** Its source is an app-owned content layer. Controls are drawn separately above the lens. */
@SuppressLint("ViewConstructor")
internal class LiquidGlassLayout(
    context: Context,
    private val cornerDp: Int? = null,
    private val material: GlassMaterial = GlassMaterial.CHROME,
    private val responsive: Boolean = false,
    private val pull: Boolean = false,
) : FrameLayout(context) {
    var source: View? = null
        set(value) {
            if (field === value) return
            field = value
            value?.let { GlassBackdrop.of(it).invalidate() }
            captureFailed = false
            lastRevision = -1
            invalidate()
        }

    private val power = context.getSystemService(PowerManager::class.java)
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private val density = resources.displayMetrics.density
    private val optics = GlassOptics(density, material.blur, adaptContrast = !material.clear)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectionShadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = GlassLight(context)
    private val shape = RectF()
    private val outlineBounds = RectF()
    private val clip = Path()
    private val peerBounds = RectF()
    private val glassLocation = IntArray(2)
    private val sourceLocation = IntArray(2)
    private val peerLocation = IntArray(2)
    private var gpu: GlassShader? = null
    private var selectionGpu: GlassShader? = null
    private var frameScene: GlassBackdrop? = null
    private var liveFrame: GlassDisplayList? = null
    private var frameOriginX = 0
    private var frameOriginY = 0
    private var hardwareFailed = false
    private var lastRevision = -1
    private var lastRefraction = 1f
    private var buttonContents: List<View> = emptyList()
    private var buttonTone: ClearGlassTone? = null
    private val press = GlassPress(this, pull, ::onShapeChanged)
    private var morphBounds: RectF? = null
    private var morphRadius = 0f
    private var contentAlpha = 1f
    private var contentScale = 1f
    private var morphLight = 0f
    private var morphLightX = 0f
    private var morphLightY = 0f
    var neighbor: LiquidGlassLayout? = null
    var ownsBridge: Boolean = false
    private var scrollObserver: ViewTreeObserver? = null
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { invalidateBackdrop() }
    private var captureFailed = false
    private var lastX = Int.MIN_VALUE
    private var lastY = Int.MIN_VALUE
    val revealRadius: Float get() =
        minOf(cornerDp?.times(density) ?: Float.MAX_VALUE, minOf(width, height) / 2f)

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        if (material != GlassMaterial.INLINE) {
            elevation = density * if (material == GlassMaterial.CHROME) 3f else 5f
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val radius = visualBounds(outlineBounds)
                    outline.setRoundRect(outlineBounds.left.roundToInt(), outlineBounds.top.roundToInt(),
                        outlineBounds.right.roundToInt(), outlineBounds.bottom.roundToInt(), radius)
                    val alpha = if (context.palette.dark) .42f else .25f
                    outline.alpha = (alpha * GlassTuning.current.shadow).coerceAtMost(1f)
                }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scrollObserver = viewTreeObserver.also { it.addOnScrollChangedListener(scrollListener) }
        lastRevision = -1
        invalidateBackdrop()
    }

    override fun onDetachedFromWindow() {
        scrollObserver?.takeIf { it.isAlive }?.removeOnScrollChangedListener(scrollListener)
        scrollObserver = null
        press.reset()
        gpu = null
        selectionGpu = null
        frameScene = null
        liveFrame = null
        optics.release()
        super.onDetachedFromWindow()
    }

    fun invalidateBackdrop() {
        val backdrop = source ?: return
        if (!GlassBackdrop.of(backdrop).invalidate()) return
        // Called on the UI thread, often during pre-draw. Do not queue the lens one vsync later.
        if (isShown) invalidate()
    }

    fun tintButtonContent(vararg views: View) {
        check(material == GlassMaterial.BUTTON)
        buttonContents = views.filter { it is ImageView || it is TextView }
        buttonTone = null
        updateButtonInk(ClearGlassTone.of(context.palette.dark))
        invalidate()
    }

    private fun updateButtonInk(tone: ClearGlassTone) {
        if (buttonContents.isEmpty() || buttonTone == tone) return
        buttonTone = tone
        val foreground = glassButtonForeground(tone)
        buttonContents.forEach {
            when (it) {
                is ImageView -> it.imageTintList = foreground
                is TextView -> it.setTextColor(foreground)
            }
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) invalidateBackdrop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lastRevision = -1
        invalidateOutline()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(event)
        if (responsive) press.handle(event, handled)
        return handled
    }

    private fun onShapeChanged() {
        invalidateOutline()
        invalidate()
        neighbor?.invalidate()
    }

    internal fun setMorph(
        bounds: RectF?, radius: Float = 0f, alpha: Float = 1f, scale: Float = 1f,
        light: Float = 0f, lightX: Float = 0f, lightY: Float = 0f,
    ) {
        morphBounds = bounds
        morphRadius = radius
        contentAlpha = alpha
        contentScale = scale
        morphLight = light
        morphLightX = lightX
        morphLightY = lightY
        invalidateOutline()
        invalidate()
    }

    private fun visualBounds(out: RectF): Float {
        val morph = morphBounds
        if (morph != null) {
            out.set(morph)
            return morphRadius.coerceAtMost(minOf(out.width(), out.height()) / 2f)
        }
        press.bounds(out)
        return minOf(cornerDp?.times(density) ?: Float.MAX_VALUE, minOf(out.width(), out.height()) / 2f)
    }

    fun revealOrigin(out: RectF) {
        visualBounds(out)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        frameScene = null
        liveFrame = null
        if (width == 0 || height == 0) return
        val radius = visualBounds(shape)
        if (radius <= 0f) return
        val colors = context.palette
        val dark = colors.dark
        val tone = ClearGlassTone.of(dark)
        val tuning = GlassTuning.current
        updateButtonInk(tone)
        val backdrop = source?.takeIf {
            it.isLaidOut && it.width > 0 && it.height > 0 && !captureFailed && power?.isPowerSaveMode != true &&
                accessibility?.isTouchExplorationEnabled != true
        }
        val stationary = morphBounds == null && !press.moving
        var live = false
        if (backdrop != null) {
            getLocationOnScreen(glassLocation)
            backdrop.getLocationOnScreen(sourceLocation)
            val x = glassLocation[0] - sourceLocation[0]
            val y = glassLocation[1] - sourceLocation[1]
            try {
                val scene = GlassBackdrop.of(backdrop)
                frameScene = scene
                frameOriginX = x
                frameOriginY = y
                val hardware = canvas.isHardwareAccelerated && !hardwareFailed
                if (Build.VERSION.SDK_INT >= 33 && hardware && material.clear && backdrop is GlassSceneLayout &&
                    backdrop.windowToken === windowToken) {
                    liveFrame = backdrop.displayList?.takeIf { it.node.hasDisplayList() }
                    if (liveFrame != null) {
                        if (Build.VERSION.SDK_INT >= 35) scene.observeMovement(backdrop)
                        if (drawShader(canvas, scene, x, y, radius, dark)) return
                        liveFrame = null
                    }
                }
                // Older devices, detached surfaces, frosted windows and hardware failures.
                if (scene.update(backdrop, colors.page, drawingTime) > 0) postInvalidateOnAnimation()
                if (material.frosted) scene.prepareFrost(tuning.frostBlurDp * density)
                if (Build.VERSION.SDK_INT >= 33 && hardware && !hardwareFailed) {
                    if (drawShader(canvas, scene, x, y, radius, dark)) return
                }
                val saved = canvas.save()
                try {
                    clip.rewind()
                    clip.addRoundRect(shape, radius, radius, Path.Direction.CW)
                    canvas.clipPath(clip)
                    if (material.frosted || !stationary) {
                        // Keep world coordinates fixed as the glass moves above the snapshot.
                        scene.draw(canvas, x.toFloat(), y.toFloat(), material.frosted)
                    } else {
                        val revision = scene.revision
                        if (revision != lastRevision || x != lastX || y != lastY || tuning.refraction != lastRefraction) {
                            optics.capture(scene, x, y, width, height, radius, colors, tuning.refraction)
                            lastRevision = revision
                            lastRefraction = tuning.refraction
                            lastX = x
                            lastY = y
                        }
                        optics.draw(canvas)
                    }
                    live = true
                } finally {
                    canvas.restoreToCount(saved)
                }
            } catch (failure: RuntimeException) {
                GlassFallback.BACKDROP.report(failure)
                captureFailed = true
                frameScene = null
                optics.release()
            }
        }
        // Retain the sampled paper hue, adding neutral contrast for text and icons.
        if (live) {
            val base = neutral(dark)
            val contrast = if (material.frosted || !stationary) 0 else optics.contrastLift
            val opacity = tunedGlassAlpha(base + (255 - base) * contrast / 255,
                if (material.frosted) tuning.frostOpacity else 1f)
            val tint = when {
                material.clear -> tone.tint
                !dark -> Color.WHITE
                material.frosted -> 0xFF101012.toInt()
                else -> 0xFF303033.toInt()
            }
            fill.color = ColorUtils.setAlphaComponent(tint, opacity)
        } else if (material == GlassMaterial.INLINE) {
            fill.color = colors.control
        } else if (material.clear) {
            fill.color = glassButtonBase(colors)
        } else {
            fill.color = if (colors.dark) 0xFF29292C.toInt()
                else Color.rgb(material.fallback, material.fallback, material.fallback)
        }
        canvas.drawRoundRect(shape, radius, radius, fill)
        light.drawSurface(canvas, shape, radius, lightX, lightY, lightAmount, material.frosted, dark, material.clear)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (contentAlpha <= 0f) return
        val radius = visualBounds(shape)
        if (radius <= 0f) return
        canvas.withSave {
            // Selection bars draw their own paths and can swell beyond the resting capsule.
            if (morphBounds != null || getChildAt(0) !is PhoneSelectionBar) {
                clip.rewind()
                clip.addRoundRect(shape, radius, radius, Path.Direction.CW)
                canvas.clipPath(clip)
            }
            if (contentAlpha < 1f) {
                canvas.saveLayerAlpha(shape, (contentAlpha * 255).roundToInt())
            }
            if (contentScale != 1f) canvas.scale(contentScale, contentScale, this@LiquidGlassLayout.width / 2f, this@LiquidGlassLayout.height / 2f)
            if (morphBounds == null && responsive) {
                canvas.translate(shape.centerX() - this@LiquidGlassLayout.width / 2f, shape.centerY() - this@LiquidGlassLayout.height / 2f)
            }
            super.dispatchDraw(canvas)
        }
    }

    private fun neutral(dark: Boolean) = when {
        material.clear -> GlassTuning.current.clearTintAlpha
        !dark -> material.white
        else -> when (material) {
            GlassMaterial.LENS -> 108
            GlassMaterial.MENU -> 152
            GlassMaterial.PANEL -> 206
            GlassMaterial.READER -> 150
            else -> 0
        }
    }

    private val lightX get() = if (morphBounds == null) press.lightX else morphLightX
    private val lightY get() = if (morphBounds == null) press.lightY else morphLightY
    private val lightAmount get() = if (morphBounds == null) press.amount else morphLight

    fun drawSelectionGlass(
        child: PhoneSelectionBar, canvas: Canvas, bounds: RectF, radius: Float, lift: Float,
    ): Boolean {
        val scene = frameScene ?: return false
        val shiftX = if (morphBounds == null && responsive) shape.centerX() - width / 2f else 0f
        val shiftY = if (morphBounds == null && responsive) shape.centerY() - height / 2f else 0f
        val x = frameOriginX + child.left + child.translationX + shiftX
        val y = frameOriginY + child.top + child.translationY + shiftY
        val colors = context.palette
        val tint = if (colors.dark) Color.rgb(48, 48, 51) else Color.WHITE
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && !hardwareFailed) {
            try {
                val renderer = selectionGpu ?: GlassShader().also { selectionGpu = it }
                renderer.draw(canvas, scene, x, y, bounds, radius, GlassMaterial.LENS, density,
                    if (colors.dark) .44f else .32f, colors.dark, bounds.centerX(), bounds.centerY(), lift * .52f,
                    live = liveFrame, paper = colors.page)
                return true
            } catch (failure: RuntimeException) {
                GlassFallback.SELECTION_SURFACE.report(failure)
                selectionGpu = null
                hardwareFailed = true
                if (liveFrame != null) {
                    invalidate()
                    return false
                }
            }
        }
        drawSelectionShadow(canvas, bounds, radius, lift, colors.dark)
        val saved = canvas.save()
        try {
            clip.rewind()
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip)
            val magnification = 1f + .055f * lift * GlassTuning.current.refraction
            canvas.scale(magnification, magnification, bounds.centerX(), bounds.centerY())
            scene.draw(canvas, x, y)
        } finally {
            canvas.restoreToCount(saved)
        }
        fill.color = ColorUtils.setAlphaComponent(tint, if (colors.dark) 112 else 82)
        canvas.drawRoundRect(bounds, radius, radius, fill)
        light.drawSurface(canvas, bounds, radius, bounds.centerX(), bounds.centerY(), lift * .52f)
        return true
    }

    @Suppress("DEPRECATION")
    private fun drawSelectionShadow(canvas: Canvas, bounds: RectF, radius: Float, lift: Float, dark: Boolean) {
        val opacity = (lift * (if (dark) 75 else 46) * GlassTuning.current.shadow).roundToInt()
        if (opacity == 0) return
        canvas.withSave {
            clip.rewind()
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip, Region.Op.DIFFERENCE)
            selectionShadow.color = Color.argb(opacity / 4, 0, 0, 0)
            selectionShadow.setShadowLayer(3.5f * density, 0f, (1f + lift) * density, Color.argb(opacity, 0, 0, 0))
            canvas.drawRoundRect(bounds, radius, radius, selectionShadow)
            selectionShadow.clearShadowLayer()
        }
    }

    @androidx.annotation.RequiresApi(33)
    private fun drawShader(
        canvas: Canvas, scene: GlassBackdrop, x: Int, y: Int, radius: Float, dark: Boolean,
    ): Boolean = try {
        val renderer = gpu ?: GlassShader().also { gpu = it }
        val peer = neighbor?.takeIf { it.isShown && it.isLaidOut && it.source === source }
        var peerRadius = 0f
        if (peer != null) {
            peerRadius = peer.visualBounds(peerBounds)
            peer.getLocationOnScreen(peerLocation)
            peerBounds.offset((peerLocation[0] - glassLocation[0]).toFloat(),
                (peerLocation[1] - glassLocation[1]).toFloat())
        }
        val near = peer != null && shape.left < peerBounds.right + density * 6 &&
            shape.right > peerBounds.left - density * 6 && shape.top < peerBounds.bottom + density * 6 &&
            shape.bottom > peerBounds.top - density * 6
        renderer.draw(canvas, scene, x.toFloat(), y.toFloat(), shape, radius, material, density,
            neutral(dark) / 255f, dark, lightX, lightY, lightAmount, peerBounds.takeIf { near },
            peerRadius, ownsBridge, live = liveFrame, paper = context.palette.page)
        true
    } catch (failure: RuntimeException) {
        GlassFallback.SURFACE.report(failure)
        hardwareFailed = true
        gpu = null
        false
    }
}

/** High enough for the small lenses, with a fixed memory budget for larger panels. */
private class GlassOptics(private val density: Float, private val blurDp: Float, private val adaptContrast: Boolean) {
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = Rect()
    private var scene: Bitmap? = null
    private var lens: Bitmap? = null
    private var captureCanvas: Canvas? = null
    private var sourcePixels = IntArray(0)
    private var blurPixels = IntArray(0)
    private var outputPixels = IntArray(0)
    private var sampling = IntArray(0)
    private var opacity = IntArray(0)
    private var blurRadii = IntArray(0)
    private var pad = 0
    private var scale = 0f
    private var samplingRefraction = 1f
    var contrastLift = 0
        private set
    fun capture(
        shared: GlassBackdrop, x: Int, y: Int, w: Int, h: Int, radius: Float, colors: UiColors, refraction: Float,
    ) {
        if (scene == null || bounds.width() != w || bounds.height() != h || samplingRefraction != refraction) {
            setup(w, h, radius, refraction)
        }
        val image = checkNotNull(scene)
        val target = checkNotNull(lens)
        checkNotNull(captureCanvas).apply {
            drawColor(colors.page)
            val saved = save()
            try {
                scale(scale, scale)
                translate(pad / scale, pad / scale)
                shared.draw(this, x.toFloat(), y.toFloat())
            } finally {
                restoreToCount(saved)
            }
        }
        image.getPixels(sourcePixels, 0, image.width, 0, 0, image.width, image.height)
        softenGlass(sourcePixels, blurPixels, image.width, image.height, blurRadii)
        for (i in outputPixels.indices) {
            val alpha = opacity[i]
            val index = i * 2
            outputPixels[i] = if (alpha == 0) Color.TRANSPARENT
                else (alpha shl 24) or (sample(sampling[index], sampling[index + 1], image.width) and 0xFFFFFF)
        }
        target.setPixels(outputPixels, 0, target.width, 0, 0, target.width, target.height)
        if (adaptContrast) contrastLift = neutralLift(target.width, target.height, colors.dark)
    }

    fun draw(canvas: Canvas) {
        lens?.let { canvas.drawBitmap(it, null, bounds, imagePaint) }
    }

    fun release() {
        scene = null
        lens = null
        captureCanvas = null
        sourcePixels = IntArray(0)
        blurPixels = IntArray(0)
        outputPixels = IntArray(0)
        sampling = IntArray(0)
        opacity = IntArray(0)
    }

    private fun setup(w: Int, h: Int, radius: Float, refraction: Float) {
        samplingRefraction = refraction
        bounds.set(0, 0, w, h)
        scale = minOf(.33f, sqrt(40_000f / (w.toFloat() * h)))
        val outW = ceil(w * scale).toInt()
        val outH = ceil(h * scale).toInt()
        val profile = RefractionProfile(w / density, h / density)
        pad = ceil((blurDp * 3) * density * scale).toInt() + 2
        val srcW = outW + pad * 2
        val srcH = outH + pad * 2
        scene = createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).also { captureCanvas = Canvas(it) }
        lens = createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        sourcePixels = IntArray(srcW * srcH)
        blurPixels = IntArray(sourcePixels.size)
        outputPixels = IntArray(outW * outH)
        sampling = IntArray(outputPixels.size * 2)
        opacity = IntArray(outputPixels.size)
        blurRadii = gaussianBoxRadii(blurDp * density * scale)
        val halfW = w / (2 * density)
        val halfH = h / (2 * density)
        val curve = radius / density
        val normalCurve = minOf(curve + profile.bevel, minOf(halfW, halfH) - .5f).coerceAtLeast(0f)
        val sampleDensity = density * scale
        var offset = 0
        for (row in 0 until outH) for (column in 0 until outW) {
            val px = (column + .5f) * w / outW
            val py = (row + .5f) * h / outH
            val x = px / density - halfW
            val y = py / density - halfH
            val depth = -roundedDistance(x, y, halfW, halfH, curve)
            // Limit the slope of the displacement so sampled outlines never fold back on themselves.
            val shift = if (depth >= 0) profile.at(depth) * .32f * refraction else 0f
            val nx = if (shift != 0f) roundedDistance(x + .5f, y, halfW, halfH, normalCurve) -
                roundedDistance(x - .5f, y, halfW, halfH, normalCurve) else 0f
            val ny = if (shift != 0f) roundedDistance(x, y + .5f, halfW, halfH, normalCurve) -
                roundedDistance(x, y - .5f, halfW, halfH, normalCurve) else 0f
            val length = hypot(nx, ny).coerceAtLeast(.001f)
            val edgeCoverage = ((depth + .5f) / 1.15f).coerceIn(0f, 1f)
            opacity[row * outW + column] = (255f * edgeCoverage).roundToInt()
            val magnitude = shift * sampleDensity
            val sx = pad - .5f + px * scale - nx * magnitude / length
            val sy = pad - .5f + py * scale - ny * magnitude / length
            sampling[offset++] = (sx * 16).roundToInt().coerceIn(0, (srcW - 2) * 16)
            sampling[offset++] = (sy * 16).roundToInt().coerceIn(0, (srcH - 2) * 16)
        }
    }

    private fun sample(x: Int, y: Int, width: Int): Int {
        val i = (y shr 4) * width + (x shr 4)
        val top = mix(sourcePixels[i], sourcePixels[i + 1], x and 15)
        val bottom = mix(sourcePixels[i + width], sourcePixels[i + width + 1], x and 15)
        return mix(top, bottom, y and 15)
    }

    private fun mix(a: Int, b: Int, fraction: Int): Int {
        val inverse = 16 - fraction
        val rb = ((a and 0xFF00FF) * inverse + (b and 0xFF00FF) * fraction) shr 4
        val g = ((a and 0x00FF00) * inverse + (b and 0x00FF00) * fraction) shr 4
        return Color.BLACK or (rb and 0xFF00FF) or (g and 0x00FF00)
    }

    private fun neutralLift(w: Int, h: Int, dark: Boolean): Int {
        var low = 0
        var total = 0
        for (y in h / 4 until h * 3 / 4 step 5) for (x in w / 8 until w * 7 / 8 step 5) {
            val color = outputPixels[y * w + x]
            val luminance = Color.red(color) * 3 + Color.green(color) * 6 + Color.blue(color)
            if (if (dark) luminance > 1250 else luminance < 1150) low++
            total++
        }
        return if (total == 0) 0 else (low * 2f / total).coerceAtMost(1f).times(if (dark) 178f else 126f).roundToInt()
    }
}

internal fun gaussianBoxRadii(sigma: Float): IntArray {
    val idealWidth = sqrt(4f * sigma * sigma + 1f)
    val narrower = floor(idealWidth).toInt().let { if (it % 2 == 0) it - 1 else it }.coerceAtLeast(1)
    val wider = narrower + 2
    val narrowCount = ((12f * sigma * sigma - 3f * narrower * narrower - 12f * narrower - 9f) /
        (-4f * narrower - 4f)).roundToInt().coerceIn(0, 3)
    return IntArray(3) { ((if (it < narrowCount) narrower else wider) - 1) / 2 }
}

/** The same smooth, slope-limited Snell profile as private-drive's glass-map. */
internal class RefractionProfile(widthDp: Float, heightDp: Float) {
    val bevel = (floor(minOf(widthDp, heightDp) / 2f) - 1f).coerceIn(1f, 37f)
    private val step = .25f
    private val values = FloatArray(ceil(bevel / step).toInt() + 1).also { table ->
        for (i in table.lastIndex - 1 downTo 0) {
            val x = (i * step / bevel).coerceIn(0f, 1f)
            val x0 = (x - .001f).coerceAtLeast(0f)
            val x1 = (x + .001f).coerceAtMost(1f)
            val alpha = atan((height(x1) - height(x0)) / (x1 - x0))
            val beta = asin((sin(alpha) / 1.5f).coerceIn(-1f, 1f))
            val displacement = (59f + bevel * sqrt(1f - (1f - x).pow(2))) * tan(alpha - beta)
            table[i] = displacement.coerceIn(table[i + 1], table[i + 1] + 2.7f * step)
        }
    }
    val maximum get() = values[0]

    fun at(depth: Float): Float {
        if (depth >= bevel) return 0f
        val index = depth.coerceAtLeast(0f) / step
        val left = index.toInt()
        return values[left] + (values[left + 1] - values[left]) * (index - left)
    }

    private fun height(x: Float) = (1f - (1f - x).pow(4)).coerceAtLeast(0f).pow(.25f)
}

internal fun roundedDistance(x: Float, y: Float, halfW: Float, halfH: Float, radius: Float): Float {
    val qx = abs(x) - (halfW - radius)
    val qy = abs(y) - (halfH - radius)
    return minOf(maxOf(qx, qy), 0f) + hypot(qx.coerceAtLeast(0f), qy.coerceAtLeast(0f)) - radius
}
