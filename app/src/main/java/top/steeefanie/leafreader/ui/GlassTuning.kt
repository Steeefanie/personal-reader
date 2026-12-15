package top.steeefanie.leafreader.ui

import androidx.annotation.MainThread
import kotlin.math.roundToInt

internal const val DEFAULT_FROST_BLUR_QUARTERS = 41

internal data class GlassTuningValues(
    val clearTintAlpha: Int = CLEAR_GLASS_TINT_ALPHA,
    val refraction: Float = 1f,
    val edgeLight: Float = 1f,
    val shadow: Float = 1f,
    val pressLight: Float = 1f,
    val frostOpacity: Float = 1f,
    val frostBlurDp: Float = DEFAULT_FROST_BLUR_QUARTERS / 4f,
)

/** Process-local material controls. Apply and render on the UI thread. */
internal object GlassTuning {
    @get:MainThread
    var current = GlassTuningValues()
        private set

    @MainThread
    fun apply(values: Map<String, Int>) {
        fun value(key: String, fallback: Int, max: Int) = (values[key] ?: fallback).coerceIn(0, max)

        current = GlassTuningValues(
            clearTintAlpha = value("clearTintAlpha", CLEAR_GLASS_TINT_ALPHA, 255),
            refraction = value("refractionPercent", 100, 200) / 100f,
            edgeLight = value("edgeLightPercent", 100, 200) / 100f,
            shadow = value("shadowPercent", 100, 200) / 100f,
            pressLight = value("pressLightPercent", 100, 200) / 100f,
            frostOpacity = value("frostOpacityPercent", 100, 150) / 100f,
            frostBlurDp = value("frostBlurQuarterDp", DEFAULT_FROST_BLUR_QUARTERS, 100) / 4f,
        )
    }
}

internal fun tunedGlassAlpha(alpha: Int, strength: Float): Int = (alpha * strength).roundToInt().coerceIn(0, 255)
