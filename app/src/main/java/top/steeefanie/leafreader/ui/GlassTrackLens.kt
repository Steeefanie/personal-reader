package top.steeefanie.leafreader.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import kotlin.math.abs

/** The position and press springs run only while the control is changing. */
internal class GlassTrackMotion(
    private val view: View,
    initial: Float,
    private val swellWhileTravelling: Boolean = false,
) {
    private var slide = SpringState(initial, 0f)
    private var press = SpringState(0f, 0f)
    private var target = initial
    private var held = false
    private var travelDp = 0f
    private var previousFrame = 0L
    private var pointerFrame = 0L
    private var pointerSpeed = 0f
    private var running = false
    private val callback = Choreographer.FrameCallback(::frame)

    val position get() = slide.position
    val amount get() = press.position.coerceIn(0f, 1f)
    val swell get() = press.position.coerceIn(-.12f, 1.15f)
    var stretch = 0f
        private set

    fun move(to: Float, held: Boolean, travelDp: Float, follow: Boolean = false) {
        target = to
        this.held = held
        this.travelDp = travelDp
        if (!view.isAttachedToWindow || !view.glassMotionEnabled()) {
            snap(to, held)
            return
        }
        if (follow) {
            val time = SystemClock.uptimeMillis()
            val span = time - pointerFrame
            if (span in 1..65) pointerSpeed = (to - slide.position) * (1_000f / span)
            pointerFrame = time
            slide = SpringState(to, 0f)
            view.postInvalidateOnAnimation()
        } else {
            pointerSpeed = 0f
            pointerFrame = 0L
        }
        if (!running) {
            running = true
            Choreographer.getInstance().postFrameCallback(callback)
        }
    }

    fun snap(to: Float, held: Boolean = false) {
        if (running) Choreographer.getInstance().removeFrameCallback(callback)
        previousFrame = 0L
        pointerFrame = 0L
        pointerSpeed = 0f
        running = false
        target = to
        this.held = held
        slide = SpringState(to, 0f)
        press = SpringState(if (held) 1f else 0f, 0f)
        stretch = 0f
        view.invalidate()
    }

    private fun frame(now: Long) {
        val seconds = if (previousFrame == 0L) 1f / 60f else ((now - previousFrame) / 1e9f).coerceAtMost(.05f)
        previousFrame = now
        val travelling = swellWhileTravelling && abs(slide.position - target) > .08f
        val pressTarget = if (held || travelling) 1f else 0f
        val rate = if (swellWhileTravelling) (if (held) 40f else 15f) else (if (held) 30f else 24f)
        slide = advanceGlassSpring(slide, target, rate, if (held) 1f else .7f, seconds)
        press = advanceGlassSpring(press, pressTarget, 16f, .6f, seconds)
        val speed = if (SystemClock.uptimeMillis() - pointerFrame <= 42L) pointerSpeed else slide.velocity
        val velocityStretch = (speed * travelDp * .00024f).coerceIn(-.075f, .075f)
        stretch += (velocityStretch - stretch) * (seconds * 18f).coerceAtMost(1f)
        // Settle sub-pixel size changes without shortening the thumb's travel.
        val pressSettled = abs(press.position - pressTarget) < .006f && abs(press.velocity) < .09f
        if (slide.restingAt(target) && pressSettled && abs(stretch) < .001f) {
            snap(target, held)
        } else {
            view.invalidate()
            Choreographer.getInstance().postFrameCallback(callback)
        }
    }

    private fun SpringState.restingAt(target: Float) = abs(position - target) < .002f && abs(velocity) < .03f
}

/** A local optical scene consisting of the control's own rail and fill. */
internal class GlassTrackLens(
    private val density: Float,
    private val bendDp: Float,
    private val trackCompression: Float = 0f,
    private val slider: Boolean = false,
) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val inner = Path()
    private val core = RectF()
    private val rimMatrix = Matrix()
    private val rim = LinearGradient(0f, 0f, 1f, 1f,
        intArrayOf(0xC8FFFFFF.toInt(), 0x06FFFFFF, 0x60081733), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
    private val darkRim = LinearGradient(0f, 0f, 1f, 1f,
        intArrayOf(0x84FFFFFF.toInt(), 0x12FFFFFF, 0x78030712), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
    private val sliderTint by lazy { sliderTint(0x99A2B7, 0xFFFFFF, 0x50, 0x52) }
    private val darkSliderTint by lazy { sliderTint(0x8093B7, 0xB8C9E5, 0x46, 0x22) }
    private val sliderRim by lazy {
        LinearGradient(0f, 0f, .72f, 1f,
            intArrayOf(0x401D2C48, 0x22C3C9D3, 0xA8FFFFFF.toInt()), floatArrayOf(0f, .39f, 1f), Shader.TileMode.CLAMP)
    }
    private var optical: OpticalRail? = null
    private var shaderFailed = false

    fun draw(canvas: Canvas, rail: RectF, pill: RectF, base: Int, accent: Int, fillEnd: Float, clear: Float, dark: Boolean) {
        if (rail.isEmpty || pill.isEmpty) return
        // A narrow slider scales down the whole lens, including its shadow.
        val scale = if (slider) rail.height() / PhoneSliderGeometry.RAIL_DP else density
        // The glass softens the blue and gives the neutral rail more depth where it crosses the lens.
        val lensBase = if (slider) ColorUtils.blendARGB(base, if (dark) 0xFF151821.toInt() else 0xFF697184.toInt(),
            (if (dark) .13f else .27f) * clear) else base
        val lensAccent = if (slider) ColorUtils.blendARGB(accent, if (dark) 0xFFA4C9FF.toInt() else 0xFFD9E6F8.toInt(),
            (if (dark) .21f else .36f) * clear) else accent
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && !shaderFailed) {
            try {
                val shader = optical ?: OpticalRail().also { optical = it }
                shader.draw(canvas, rail, pill, base, accent, lensBase, lensAccent, fillEnd,
                    clear, scale, bendDp, trackCompression, dark, slider)
                return
            } catch (failure: RuntimeException) {
                shaderFailed = true
                optical = null
                GlassFallback.TRACK.report(failure)
            }
        }
        if (slider) drawSliderCanvas(canvas, rail, pill, base, accent, lensBase, lensAccent, fillEnd, clear, dark, scale)
        else drawCanvas(canvas, rail, pill, base, accent, fillEnd, clear, dark)
    }

    private fun sliderTint(top: Int, bottom: Int, topAlpha: Int, bottomAlpha: Int) = LinearGradient(
        0f, 0f, 0f, 1f,
        intArrayOf(0x10000000 or top, (topAlpha shl 24) or top, (topAlpha shl 24) or top,
            top, bottom, (bottomAlpha shl 24) or bottom, (bottomAlpha shl 24) or bottom,
            ((bottomAlpha * .7f).toInt() shl 24) or bottom),
        floatArrayOf(0f, .13f, .28f, .39f, .60f, .75f, .84f, 1f), Shader.TileMode.CLAMP,
    )

    @Suppress("DEPRECATION")
    private fun drawSliderCanvas(canvas: Canvas, rail: RectF, pill: RectF, base: Int, accent: Int,
                                 lensBase: Int, lensAccent: Int, fillEnd: Float, clear: Float, dark: Boolean, scale: Float) {
        val tuning = GlassTuning.current
        val radius = pill.height() * .5f
        clip.rewind()
        clip.addRoundRect(pill, radius, radius, Path.Direction.CW)
        val outside = canvas.save()
        canvas.clipPath(clip, Region.Op.DIFFERENCE)
        drawRail(canvas, rail, base, accent, fillEnd)
        paint.color = Color.WHITE
        paint.setShadowLayer((2f + 3.5f * clear) * scale, 0f, (1f + 2.1f * clear) * scale,
            Color.argb(tunedGlassAlpha(31, tuning.shadow), 0, 0, 0))
        canvas.drawRoundRect(pill, radius, radius, paint)
        paint.clearShadowLayer()
        canvas.restoreToCount(outside)

        if (clear > 0f) {
            val inside = canvas.save()
            canvas.clipPath(clip)
            val bevel = minOf(radius * .42f, bendDp * scale)
            core.set(pill)
            core.inset(bevel, bevel)
            inner.rewind()
            inner.addRoundRect(core, radius - bevel, radius - bevel, Path.Direction.CW)
            val edge = canvas.save()
            canvas.clipPath(inner, Region.Op.DIFFERENCE)
            canvas.scale(1f + .035f * clear * tuning.refraction, 1f + .065f * clear * tuning.refraction,
                pill.centerX(), pill.centerY())
            drawRail(canvas, rail, lensBase, lensAccent, fillEnd)
            canvas.restoreToCount(edge)
            canvas.clipPath(inner)
            drawRail(canvas, rail, lensBase, lensAccent, fillEnd)
            canvas.restoreToCount(inside)
        }

        paint.color = Color.WHITE
        paint.alpha = (255 * (1f - clear)).toInt()
        canvas.drawRoundRect(pill, radius, radius, paint)
        if (clear <= 0f) return

        rimMatrix.setScale(pill.width(), pill.height())
        rimMatrix.postTranslate(pill.left, pill.top)
        val reflection = if (dark) darkSliderTint else sliderTint
        reflection.setLocalMatrix(rimMatrix)
        paint.shader = reflection
        paint.alpha = (255 * clear).toInt()
        canvas.drawRoundRect(pill, radius, radius, paint)
        sliderRim.setLocalMatrix(rimMatrix)
        paint.shader = sliderRim
        paint.alpha = tunedGlassAlpha(((if (dark) 158 else 190) * clear).toInt(), tuning.edgeLight)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .8f * scale
        canvas.drawRoundRect(pill, radius, radius, paint)
        paint.style = Paint.Style.FILL
        paint.shader = null
    }

    @Suppress("DEPRECATION")
    private fun drawCanvas(canvas: Canvas, rail: RectF, pill: RectF, base: Int, accent: Int, fillEnd: Float, clear: Float, dark: Boolean) {
        val tuning = GlassTuning.current
        val radius = pill.height() * .5f
        canvas.withSave {
            clip.rewind()
            clip.addRoundRect(pill, radius, radius, Path.Direction.CW)
            clipPath(clip, Region.Op.DIFFERENCE)
            drawRail(this, rail, base, accent, fillEnd)
        }

        paint.color = Color.WHITE
        paint.alpha = if (clear <= 0f) 255 else 16
        paint.setShadowLayer(density * (2f + 2f * clear), 0f, density * (1f + clear),
            Color.argb(tunedGlassAlpha(52, tuning.shadow), 0, 0, 0))
        canvas.drawRoundRect(pill, radius, radius, paint)
        paint.clearShadowLayer()
        if (clear <= 0f) return

        val inside = canvas.save()
        canvas.clipPath(clip)
        val bevel = minOf(radius * .44f, bendDp * density)
        val compression = 1f / (1f + trackCompression * clear * tuning.refraction)
        val transmission = 1f - trackCompression * .76f * clear * tuning.refraction
        core.set(pill)
        core.inset(bevel, bevel)
        inner.rewind()
        inner.addRoundRect(core, radius - bevel, radius - bevel, Path.Direction.CW)
        val sample = canvas.save()
        canvas.clipPath(inner, Region.Op.DIFFERENCE)
        canvas.scale(1f + .06f * clear * tuning.refraction,
            (1f + .095f * clear * tuning.refraction) * compression, pill.centerX(), pill.centerY())
        drawRail(canvas, rail, base, accent, fillEnd, transmission)
        canvas.restoreToCount(sample)
        canvas.withClip(inner) {
            scale(1f, compression, pill.centerX(), pill.centerY())
            drawRail(this, rail, base, accent, fillEnd, transmission)
        }

        paint.color = Color.argb((255 * (1f - (if (dark) .975f else .95f) * clear)).toInt(), 255, 255, 255)
        canvas.drawRoundRect(pill, radius, radius, paint)
        rimMatrix.setScale(pill.width(), pill.height())
        rimMatrix.postTranslate(pill.left, pill.top)
        val reflection = if (dark) darkRim else rim
        reflection.setLocalMatrix(rimMatrix)
        paint.shader = reflection
        paint.alpha = tunedGlassAlpha((220 * clear).toInt(), tuning.edgeLight)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        canvas.drawRoundRect(pill, radius, radius, paint)
        paint.style = Paint.Style.FILL
        paint.shader = null
        canvas.restoreToCount(inside)
    }

    private fun drawRail(canvas: Canvas, rail: RectF, base: Int, accent: Int, fillEnd: Float, transmission: Float = 1f) {
        val r = rail.height() * .5f
        paint.color = base
        paint.alpha = (255 * transmission).toInt()
        canvas.drawRoundRect(rail, r, r, paint)
        if (fillEnd <= rail.left) return
        paint.color = accent
        canvas.drawRoundRect(rail.left, rail.top, fillEnd.coerceIn(minOf(rail.left + 2f * r, rail.right), rail.right),
            rail.bottom, r, r, paint)
    }

    @RequiresApi(33)
    private class OpticalRail {
        private val material = RuntimeShader(SOURCE)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = material }

        fun draw(canvas: Canvas, rail: RectF, pill: RectF, base: Int, accent: Int, lensBase: Int, lensAccent: Int,
                 fillEnd: Float, clear: Float, density: Float, bendDp: Float, trackCompression: Float,
                 dark: Boolean, slider: Boolean) {
            val tuning = GlassTuning.current
            material.setFloatUniform("rail", rail.left, rail.right, rail.centerY(), rail.height() * .5f)
            material.setFloatUniform("pill", pill.centerX(), pill.centerY(), pill.width() * .5f, pill.height() * .5f)
            material.setColorUniform("baseColor", base)
            material.setColorUniform("accent", accent)
            material.setColorUniform("lensBaseColor", lensBase)
            material.setColorUniform("lensAccent", lensAccent)
            material.setFloatUniform("fillEnd", fillEnd)
            material.setFloatUniform("clear", clear)
            material.setFloatUniform("density", density)
            material.setFloatUniform("bend", bendDp * density * tuning.refraction)
            material.setFloatUniform("trackCompression", trackCompression * tuning.refraction)
            material.setFloatUniform("lighting", tuning.edgeLight, tuning.shadow)
            material.setFloatUniform("darkness", if (dark) 1f else 0f)
            material.setFloatUniform("slider", if (slider) 1f else 0f)
            // Use the same displaced capsule for the draw bounds and the shader's falloff.
            val reach = (3f + (if (slider) 6f else 4f) * clear) * density
            val offsetY = (1f + (if (slider) 2.1f else 1.9f) * clear) * density
            material.setFloatUniform("shadow", reach, offsetY)
            canvas.drawRect(minOf(rail.left, pill.left - reach) - 1f,
                minOf(rail.top, pill.top + offsetY - reach) - 1f,
                maxOf(rail.right, pill.right + reach) + 1f,
                maxOf(rail.bottom, pill.bottom + offsetY + reach) + 1f, paint)
        }

        companion object {
            private const val SOURCE = """
                layout(color) uniform half4 baseColor;
                layout(color) uniform half4 accent;
                layout(color) uniform half4 lensBaseColor;
                layout(color) uniform half4 lensAccent;
                uniform float4 rail;
                uniform float4 pill;
                uniform float fillEnd;
                uniform float clear;
                uniform float density;
                uniform float bend;
                uniform float trackCompression;
                uniform float darkness;
                uniform float slider;
                uniform float2 lighting;
                uniform float2 shadow;

                float capsule(float2 point, float4 shape) {
                    float r = min(shape.z, shape.w);
                    float2 q = abs(point - shape.xy) - shape.zw + float2(r);
                    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
                }

                half coverage(float distance) {
                    return half(1.0 - smoothstep(-0.8, 0.8, distance));
                }

                half4 over(half4 front, half4 back) {
                    return front + back * (1.0 - front.a);
                }

                half4 trackAt(float2 point, half4 base, half4 fillColor) {
                    float width = (rail.y - rail.x) * 0.5;
                    float4 track = float4(rail.x + width, rail.z, width, rail.w);
                    half edge = coverage(capsule(point, track));
                    if (fillEnd <= rail.x) return base * edge;
                    float fill = clamp(fillEnd - rail.x, min(2.0 * rail.w, width * 2.0), width * 2.0) * 0.5;
                    half fillCoverage = coverage(capsule(point, float4(rail.x + fill, rail.z, fill, rail.w)));
                    return mix(base, fillColor, fillCoverage) * edge;
                }

                half4 sliderGlass(half4 railLight, float2 point, float2 normal, float depth) {
                    float y = (point.y - pill.y) / (pill.w * 2.0) + 0.5;
                    float topWindow = mix(0.2, 1.0, smoothstep(0.0, 0.13, y)) * (1.0 - smoothstep(0.28, 0.39, y));
                    float bottomWindow = smoothstep(0.60, 0.75, y) * (1.0 - 0.3 * smoothstep(0.84, 1.0, y));
                    half top = half(clear * mix(0.31, 0.27, darkness) * topWindow);
                    half bottom = half(clear * mix(0.32, 0.13, darkness) * bottomWindow);
                    half3 topTint = mix(half3(0.60, 0.64, 0.72), half3(0.50, 0.58, 0.72), darkness);
                    half3 bottomTint = mix(half3(1.0), half3(0.72, 0.79, 0.90), darkness);
                    half4 glass = mix(railLight, half4(1.0), half(1.0 - clear));
                    glass = over(half4(topTint * top, top), glass);
                    glass = over(half4(bottomTint * bottom, bottom), glass);
                    float edge = exp(-depth / (0.63 * density));
                    half rim = half(clear * edge * (0.10 + 0.37 * max(dot(normal, float2(0.58, 0.82)), 0.0)) * lighting.x);
                    half seam = half(clear * edge * 0.18 * max(dot(normal, float2(-0.48, -0.88)), 0.0) * lighting.x);
                    glass = over(half4(half3(0.12, 0.16, 0.25) * seam, seam), glass);
                    return over(half4(rim), glass);
                }

                half4 main(float2 point) {
                    half4 under = trackAt(point, baseColor, accent);
                    float outer = capsule(point - float2(0.0, shadow.y), pill);
                    float shadeOpacity = mix(0.11 + 0.05 * clear, 0.12, slider);
                    half shade = half(shadeOpacity * (1.0 - smoothstep(-density, shadow.x, outer)) * lighting.y);
                    under = over(half4(0.0, 0.0, 0.0, shade), under);
                    float distance = capsule(point, pill);
                    if (distance >= 0.8) return under;
                    half edge = coverage(distance);
                    if (clear <= 0.0) return mix(under, half4(1.0), edge);

                    float2 u = float2(0.75, 0.0);
                    float2 v = u.yx;
                    float2 normal = float2(capsule(point + u, pill) - capsule(point - u, pill),
                        capsule(point + v, pill) - capsule(point - v, pill));
                    normal /= max(length(normal), 0.001);
                    float depth = max(-distance, 0.0);
                    float bevel = min(pill.w * 0.54, 8.0 * density);
                    float curve = 1.0 - smoothstep(0.0, bevel, depth);
                    float curveSlope = curve * curve * smoothstep(0.0, 1.1 * density, depth);
                    float2 displacement = normal * (bend * curveSlope * clear);
                    // The track stays the same size outside the optical footprint.
                    float2 ray = point + float2(0.0, (point.y - rail.z) * trackCompression * clear);
                    half4 green = trackAt(ray - displacement, lensBaseColor, lensAccent);
                    if (slider > 0.5) return mix(under, sliderGlass(green, point, normal, depth), edge);
                    half4 red = trackAt(ray - displacement * 1.06, lensBaseColor, lensAccent);
                    half4 blue = trackAt(ray - displacement * 0.94, lensBaseColor, lensAccent);
                    // Keep a single coverage mask. Splitting alpha at a clear edge creates false colors.
                    half4 refracted = green;
                    refracted.r = mix(green.r, red.r, 0.35 * min(red.a, green.a));
                    refracted.b = mix(green.b, blue.b, 0.35 * min(blue.a, green.a));
                    refracted *= half(1.0 - trackCompression * 0.76 * clear);
                    half4 glass = mix(refracted, half4(1.0), half(1.0 - mix(0.95, 0.975, darkness) * clear));

                    float facing = dot(normal, float2(-0.57, -0.82));
                    float rim = exp(-depth / (1.1 * density));
                    float inner = exp(-abs(depth / density - 1.8) * 0.86);
                    float lower = max(normal.y, 0.0);
                    half bright = half(min(clear * (rim * (0.15 + mix(0.65, 0.41, darkness) * max(facing, 0.0)) + 0.035 * inner * lower) * lighting.x, 1.0));
                    half dark = half(clear * (0.075 + 0.21 * max(-facing, 0.0)) * inner * lighting.x);
                    glass = over(half4(0.032 * dark, 0.065 * dark, 0.13 * dark, dark), glass);
                    glass = over(half4(bright), glass);
                    return mix(under, glass, edge);
                }
            """
        }
    }
}
