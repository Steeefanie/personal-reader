package top.steeefanie.leafreader.ui

import android.graphics.*
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser
import androidx.core.graphics.withTranslation

internal class PanelUndoIcon(ink: Int) : Drawable() {
    private val path = checkNotNull(PathParser.createPathFromPathData(
        "M9,5 L5,9 L9,13 M5,9 L14,9 C17.3,9 19,11 19,14 C19,17 17,19 14,19 L9,19"
    ))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        style = Paint.Style.STROKE
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun draw(canvas: Canvas) {
        canvas.withTranslation(bounds.left.toFloat(), bounds.top.toFloat()) {
            scale(bounds.width() / 24f, bounds.height() / 24f)
            drawPath(path, paint)
        }
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

private val navigationShapes = mapOf(
    Glyph.BOOK to "M7.8,4.5 L30,4.5 C26.5,7.3 26.5,11.2 30,14 L7.8,14 C3.9,14 1.6,12 1.6,9.25 C1.6,6.5 3.9,4.5 7.8,4.5 Z",
    Glyph.CLOUD to "M8.3,25 C4.6,25 2.4,22.8 2.4,19.7 C2.4,16.8 4.4,14.5 7.2,14.1 C7.4,8.9 10.7,5.8 15.3,5.8 C19.4,5.8 22.5,8.4 23.3,12.3 C27.2,12.4 29.7,14.8 29.7,18.6 C29.7,22.4 27.1,25 23.5,25 Z",
    Glyph.SETTINGS to "M12.935,5.580 L13.541,3.431 Q13.690,2.902 14.240,2.902 L17.760,2.902 Q18.310,2.902 18.459,3.431 L19.065,5.580 Q19.214,6.109 19.666,6.296 L20.269,6.546 Q20.722,6.734 21.201,6.465 L23.149,5.374 Q23.629,5.105 24.017,5.494 L26.506,7.983 Q26.895,8.371 26.626,8.851 L25.535,10.799 Q25.266,11.278 25.454,11.731 L25.704,12.334 Q25.891,12.786 26.420,12.935 L28.569,13.541 Q29.098,13.690 29.098,14.240 L29.098,17.760 Q29.098,18.310 28.569,18.459 L26.420,19.065 Q25.891,19.214 25.704,19.666 L25.454,20.269 Q25.266,20.722 25.535,21.201 L26.626,23.149 Q26.895,23.629 26.506,24.017 L24.017,26.506 Q23.629,26.895 23.149,26.626 L21.201,25.535 Q20.722,25.266 20.269,25.454 L19.666,25.704 Q19.214,25.891 19.065,26.420 L18.459,28.569 Q18.310,29.098 17.760,29.098 L14.240,29.098 Q13.690,29.098 13.541,28.569 L12.935,26.420 Q12.786,25.891 12.334,25.704 L11.731,25.454 Q11.278,25.266 10.799,25.535 L8.851,26.626 Q8.371,26.895 7.983,26.506 L5.494,24.017 Q5.105,23.629 5.374,23.149 L6.465,21.201 Q6.734,20.722 6.546,20.269 L6.296,19.666 Q6.109,19.214 5.580,19.065 L3.431,18.459 Q2.902,18.310 2.902,17.760 L2.902,14.240 Q2.902,13.690 3.431,13.541 L5.580,12.935 Q6.109,12.786 6.296,12.334 L6.546,11.731 Q6.734,11.278 6.465,10.799 L5.374,8.851 Q5.105,8.371 5.494,7.983 L7.983,5.494 Q8.371,5.105 8.851,5.374 L10.799,6.465 Q11.278,6.734 11.731,6.546 L12.334,6.296 Q12.786,6.109 12.935,5.580 Z",
)

/** The glyph only paints ink, leaving the underlying surface visible through its openings. */
class NavigationIcon(
    glyph: Glyph,
    selected: Boolean,
    foreground: Int = Paper.INK,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = foreground
        style = when {
            glyph == Glyph.BOOK -> Paint.Style.FILL
            selected -> Paint.Style.FILL_AND_STROKE
            else -> Paint.Style.STROKE
        }
        strokeWidth = 1.75f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val path = checkNotNull(PathParser.createPathFromPathData(navigationShapes.getValue(glyph))).apply {
        if (glyph == Glyph.BOOK) {
            val lower = Path()
            transform(Matrix().apply { setRotate(180f, 16f, 16f) }, lower)
            addPath(lower)
            if (!selected) {
                // Keep the stroke inside the silhouette so the pointed ends stay flat.
                val ring = Path()
                Paint(paint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3.5f
                }.getFillPath(this, ring)
                op(ring, Path.Op.INTERSECT)
            }
        }
        val box = RectF()
        computeBounds(box, true)
        offset(16f - box.centerX(), 16f - box.centerY())
        if (glyph == Glyph.SETTINGS) {
            // Wind against the clockwise gear. Allow for the inward half of the filled icon's stroke.
            val radius = 5.2f + if (selected) paint.strokeWidth / 2f else 0f
            addCircle(16f, 16f, radius, Path.Direction.CCW)
        }
    }

    override fun draw(canvas: Canvas) {
        canvas.withTranslation(bounds.left.toFloat(), bounds.top.toFloat()) {
            scale(bounds.width() / 32f, bounds.height() / 32f)
            drawPath(path, paint)
        }
    }

    override fun getIntrinsicWidth() = 32
    override fun getIntrinsicHeight() = 32
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
