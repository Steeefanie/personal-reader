package top.steeefanie.leafreader.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import kotlin.math.ceil
import kotlin.math.floor

/** The layout owns input and clipping of children. Only the surface samples the scene. */
@RequiresApi(33)
internal class GlassShader {
    private val shader = RuntimeShader(SOURCE)
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = this@GlassShader.shader }
    private var lastBitmap: Bitmap? = null
    private var crop: RenderNode? = null

    fun draw(
        canvas: Canvas, scene: GlassBackdrop, x: Float, y: Float, bounds: RectF, radius: Float,
        material: GlassMaterial, density: Float, neutral: Float, dark: Boolean,
        lightX: Float, lightY: Float, lightAmount: Float, neighbor: RectF? = null,
        neighborRadius: Float = 0f, ownsBridge: Boolean = false,
        live: GlassDisplayList? = null, paper: Int = Color.WHITE,
    ) {
        if (live == null) {
            val bitmap = checkNotNull(scene.bitmap(material.frosted))
            if (bitmap !== lastBitmap) {
                val texture = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                texture.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
                shader.setInputShader("scene", texture)
                lastBitmap = bitmap
            }
            shader.setFloatUniform("sceneOrigin", x, y)
            shader.setFloatUniform("sceneScale", scene.scale(material.frosted))
            shader.setFloatUniform("cropOffset", 0f, 0f)
        }
        shader.setFloatUniform("box", bounds.centerX(), bounds.centerY(), bounds.width() / 2, bounds.height() / 2)
        shader.setFloatUniform("r", radius)
        shader.setFloatUniform("px", density)
        shader.setFloatUniform("frosted", if (material.frosted) 1f else 0f)
        shader.setFloatUniform("lens", if (material == GlassMaterial.LENS) 1f else 0f)
        shader.setFloatUniform("clearMaterial", if (material.clear) 1f else 0f)
        val tint = ClearGlassTone.of(dark).tint
        shader.setFloatUniform("clearTint", Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f)
        shader.setFloatUniform("neutral", neutral)
        shader.setFloatUniform("darkness", if (dark) 1f else 0f)
        shader.setFloatUniform("light", lightX, lightY, lightAmount)
        val tuning = GlassTuning.current
        shader.setFloatUniform("optics", tuning.refraction, tuning.edgeLight, tuning.shadow, tuning.pressLight)
        shader.setFloatUniform("frostOpacity", tuning.frostOpacity)
        shader.setFloatUniform("join", if (neighbor != null) density * 6 else 0f)
        shader.setFloatUniform("ownsBridge", if (ownsBridge) 1f else 0f)
        if (neighbor != null) {
            shader.setFloatUniform("peer", neighbor.centerX(), neighbor.centerY(),
                neighbor.width() / 2, neighbor.height() / 2)
            shader.setFloatUniform("peerRadius", neighborRadius)
        }
        val pad = density * when {
            material == GlassMaterial.LENS -> 12f
            ownsBridge && neighbor != null -> 7f
            else -> 1.5f
        }
        if (live == null) {
            canvas.drawRect(bounds.left - pad, bounds.top - pad, bounds.right + pad, bounds.bottom + pad, brush)
            return
        }
        // Only allocate an effect layer around this lens, including its displaced rays and shadow.
        val gutter = maxOf(pad, density * 7f)
        val left = floor(bounds.left - gutter).toInt()
        val top = floor(bounds.top - gutter).toInt()
        val node = crop ?: RenderNode("Glass crop").also { crop = it }
        node.setPosition(left, top, ceil(bounds.right + gutter).toInt(), ceil(bounds.bottom + gutter).toInt())
        val tile = node.beginRecording()
        try {
            tile.drawColor(paper)
            tile.translate(-x - left, -y - top)
            tile.drawRenderNode(live.node)
        } finally {
            node.endRecording()
        }
        shader.setFloatUniform("sceneOrigin", -left.toFloat(), -top.toFloat())
        shader.setFloatUniform("sceneScale", 1f)
        shader.setFloatUniform("cropOffset", left.toFloat(), top.toFloat())
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "scene"))
        canvas.drawRenderNode(node)
    }

    companion object {
        // Rounded-box refraction and smooth union follow Liquid Glass UI's engine. Tone and light
        // direction are local material choices. Keep the center undistorted and cap edge displacement.
        internal val SOURCE = """
            uniform shader scene;
            uniform float2 sceneOrigin;
            uniform float2 cropOffset;
            uniform float sceneScale;
            uniform float4 box;
            uniform float4 peer;
            uniform float r;
            uniform float peerRadius;
            uniform float join;
            uniform float ownsBridge;
            uniform float px;
            uniform float frosted;
            uniform float lens;
            uniform float clearMaterial;
            uniform float3 clearTint;
            uniform float neutral;
            uniform float darkness;
            uniform float3 light;
            uniform float4 optics;
            uniform float frostOpacity;

            float roundedBox(float2 p, float4 b, float rad) {
                float2 q = abs(p - b.xy) - b.zw + float2(rad);
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rad;
            }

            float glass(float2 p) {
                float a = roundedBox(p, box, r);
                if (join <= 0.0) return a;
                float b = roundedBox(p, peer, peerRadius);
                float k = max(join, 0.01);
                float h = max(k - abs(a - b), 0.0) / k;
                return min(a, b) - h * h * k * 0.25;
            }

            half3 sampleScene(float2 p) {
                return scene.eval((sceneOrigin + p) * sceneScale).rgb;
            }

            half4 main(float2 localPoint) {
                float2 p = localPoint + cropOffset;
                float a = roundedBox(p, box, r);
                float d = glass(p);
                float aa = 0.8;
                float mask = 1.0 - smoothstep(-aa, aa, d);
                float lift = lens * clamp(light.z / 0.52, 0.0, 1.0);
                float shadow = 0.0;
                if (lift > 0.0) {
                    float footprint = roundedBox(p - float2(0.0, (1.0 + lift) * px), box, r);
                    float gap = max(footprint, 0.0) / (3.1 * px);
                    shadow = lift * mix(0.21, 0.34, darkness) * exp(-0.5 * gap * gap);
                    shadow *= (1.0 - smoothstep(6.0 * px, 9.5 * px, footprint)) * optics.z;
                }
                if (join > 0.0) {
                    float b = roundedBox(p, peer, peerRadius);
                    // One surface owns the space between the pair. If their shapes
                    // overlap, the leading surface also owns the overlap.
                    if (ownsBridge < 0.5) {
                        if (a > 0.0 || b <= 0.0) return half4(0);
                        mask = 1.0 - smoothstep(-aa, aa, a);
                        if (b < join) mask = min(1.0, mask + (1.0 - smoothstep(0.0, join, b)));
                    } else if (a > 0.8 && b <= 0.0) {
                        return half4(0);
                    }
                }
                if (mask <= 0.0) return half4(0.0, 0.0, 0.0, half(shadow));
                float2 n = float2(glass(p + float2(1, 0)) - glass(p - float2(1, 0)),
                    glass(p + float2(0, 1)) - glass(p - float2(0, 1)));
                n /= max(length(n), 0.001);
                float band = frosted > 0.5 ? 6.0 * px : clamp(min(box.z, box.w) * 0.48, 5.0 * px, 12.0 * px);
                float distanceInside = max(-d, 0.0);
                float bevel = 1.0 - smoothstep(0.0, band, distanceInside);
                float bend = bevel * bevel * smoothstep(0.0, 1.25 * px, distanceInside) * min(band * 0.43, 5.0 * px);
                float2 q = mix(p, box.xy, 0.055 * lens * optics.x) - n * bend * optics.x;
                half3 color = sampleScene(q);
                float luma = dot(float3(color), float3(0.213, 0.715, 0.072));
                float contrast = darkness > 0.5
                    ? smoothstep(0.32, 0.76, luma) : 1.0 - smoothstep(0.12, 0.49, luma);
                float tone = mix(1.0, mix(0.19, 0.04, frosted), darkness);
                if (clearMaterial > 0.5) {
                    color = mix(color, half3(clearTint), half(neutral));
                } else {
                    float coating = neutral + (1.0 - neutral) * contrast * 0.42;
                    if (frosted > 0.5) coating = min(coating * frostOpacity, 1.0);
                    color = mix(color, half3(tone), half(coating));
                }
                float edge = exp(-max(-d, 0.0) / mix(1.2 * px, 0.5 * px, frosted));
                float angle = dot(n, float2(-0.55, -0.835));
                float edgeLight = pow(max(angle, 0.0), 3.0) + 0.38 * pow(max(-angle, 0.0), 4.0);
                if (frosted > 0.5) {
                    color = mix(color, half3(darkness), half(edge * mix(0.08, 0.28, darkness) * optics.y));
                } else if (lift > 0.0) {
                    float inside = max(-d, 0.0) / px;
                    float facing = max(angle, 0.0);
                    float away = max(-angle, 0.0);
                    float shadedRim = exp(-abs(inside - 0.88) * 1.35);
                    float contrastRim = lift * shadedRim * (0.075 + 0.22 * away);
                    color = mix(color, half3(0.12, 0.15, 0.22), half(contrastRim * mix(1.0, 0.45, darkness) * optics.y));
                    half3 reflected = sampleScene(p + n * (4.0 * px));
                    color = mix(color, reflected, half(lift * shadedRim * 0.24 * optics.y));
                    float glint = lift * exp(-inside / 0.55) * (0.08 + 0.64 * facing);
                    color = mix(color, half3(1.0), half(min(glint * mix(1.0, 0.62, darkness) * optics.y, 1.0)));
                } else {
                    half3 mirror = sampleScene(p + n * (5.0 * px));
                    color = mix(color, mirror, half(edge * mix(0.41, 0.17, clearMaterial) * optics.y));
                    float interiorShade = bevel * (1.0 - edge) * (0.028 + 0.06 * max(-angle, 0.0));
                    color = mix(color, half3(0.14, 0.18, 0.25), half(interiorShade * (1.0 - darkness * 0.55) * optics.y));
                    float gloss = mix(mix(0.62, 0.48, darkness), mix(0.39, 0.29, darkness), clearMaterial);
                    color = mix(color, half3(1.0), half(min(edge * edgeLight * gloss * optics.y, 1.0)));
                }
                float lightReach = clamp(min(box.z, box.w) * 1.25, 10.0 * px, 34.0 * px);
                float local = 1.0 - smoothstep(0.0, lightReach, distance(p, light.xy));
                float glow = local * light.z * mix(0.10 + 0.34 * edge,
                    mix(0.08, 0.03, darkness) + 0.20 * edge, clearMaterial);
                color = mix(color, half3(1.0), half(min(glow * optics.w, 1.0)));
                return half4(color * half(mask), half(mask + shadow * (1.0 - mask)));
            }
        """.trimIndent()
    }
}

@RequiresApi(33)
internal class GlassSelectionProjection {
    private val node = RenderNode("Glass selection")
    private val shader = RuntimeShader("""
        uniform shader ink;
        layout(color) uniform half4 accent;
        uniform float4 lens;
        uniform float radius;
        uniform float lift;

        float distanceToRim(float2 p) {
            float2 q = abs(p - lens.xy) - lens.zw + float2(radius);
            return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
        }

        half4 main(float2 p) {
            float depth = -distanceToRim(p);
            if (depth <= -0.8) return ink.eval(p);
            float2 normal = float2(distanceToRim(p + float2(1, 0)) - distanceToRim(p - float2(1, 0)),
                distanceToRim(p + float2(0, 1)) - distanceToRim(p - float2(0, 1)));
            normal /= max(length(normal), 0.001);
            float rim = 1.0 - smoothstep(0.0, radius * 0.6, depth);
            float interior = smoothstep(0.0, max(1.0, radius * 0.38), depth);
            float2 zoom = mix(p, lens.xy, lift * 0.10);
            float2 ray = zoom - normal * rim * min(radius * 0.19, 12.0) * lift;
            // Evaluate coverage at the output pixel, independently of the refracted source.
            half4 glyph = ink.eval(mix(p, ray, interior));
            half coverage = half(smoothstep(-0.8, 0.8, depth));
            return half4(mix(glyph.rgb, accent.rgb * glyph.a, coverage), glyph.a);
        }
    """.trimIndent())

    fun draw(
        canvas: Canvas, width: Int, height: Int, bounds: RectF, radius: Float, lift: Float, accent: Int,
        drawOptions: (Canvas) -> Unit,
    ) {
        val left = minOf(0, floor(bounds.left).toInt()) - 1
        val top = minOf(0, floor(bounds.top).toInt()) - 1
        val right = maxOf(width, ceil(bounds.right).toInt()) + 1
        val bottom = maxOf(height, ceil(bounds.bottom).toInt()) + 1
        node.setPosition(left, top, right, bottom)
        val recording = node.beginRecording()
        try {
            recording.translate(-left.toFloat(), -top.toFloat())
            drawOptions(recording)
        } finally {
            node.endRecording()
        }
        shader.setFloatUniform("lens", bounds.centerX() - left, bounds.centerY() - top,
            bounds.width() / 2, bounds.height() / 2)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("lift", lift)
        shader.setColorUniform("accent", accent)
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "ink"))
        canvas.drawRenderNode(node)
    }
}
