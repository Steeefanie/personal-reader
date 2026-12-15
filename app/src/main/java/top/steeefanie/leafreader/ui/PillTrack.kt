package top.steeefanie.leafreader.ui

/** Option centers and slider dimensions along the track's direction of travel. */
internal class PillTrack(private val span: Int, private val rim: Int, val centers: FloatArray, private val optionLength: Int? = null) {
    constructor(width: Int, rim: Int, contentInset: Int, options: Int) : this(
        width, rim, FloatArray(options) {
            val step = ((width - 2 * contentInset).coerceAtLeast(0)) / options.toFloat()
            contentInset + (it + .5f) * step
        },
    )
    val halfSliderLength = optionLength?.div(2f)
        ?: minOf(centers.first() - rim, span - rim - centers.last()).coerceAtLeast(0f)
    val motionScale = (centers.last() - centers.first()).coerceAtLeast(1f)

    fun center(visualIndex: Int) = centers[visualIndex]

    fun clamp(x: Float) = x.coerceIn(centers.first(), centers.last())

    fun nearest(x: Float): Int = centers.indices.minBy { kotlin.math.abs(center(it) - x) }

    companion object {
        // Repeated layout passes must not interrupt a gesture or allocate another centers array.
        inline fun forLayout(
            previous: PillTrack?, span: Int, rim: Int, count: Int, optionLength: Int?, centerAt: (Int) -> Float,
        ): PillTrack {
            if (previous != null && previous.span == span && previous.rim == rim &&
                previous.optionLength == optionLength && previous.centers.size == count &&
                previous.centers.indices.all { previous.center(it) == centerAt(it) }) return previous
            return PillTrack(span, rim, FloatArray(count) { centerAt(it) }, optionLength)
        }
    }
}

internal class SelectionLensSize(var width: Float = 0f, var height: Float = 0f)

internal fun selectionLensSize(
    axisSize: Float, crossSize: Float, rim: Int, lift: Float, vertical: Boolean,
    result: SelectionLensSize = SelectionLensSize(),
): SelectionLensSize {
    val restingCross = (crossSize - 2f * rim).coerceAtLeast(0f)
    if (vertical) {
        result.width = restingCross + 4.5f * rim * lift
        result.height = axisSize * (1f + .08f * lift)
    } else {
        // On wide panels keep the overhang inside the side gutter, including the two inset rims.
        val growth = minOf(axisSize * .12f, 10f * rim)
        result.width = axisSize + growth * lift
        result.height = restingCross * (1f + .35f * lift)
    }
    return result
}

/** Reserve the raised lens and the full 12dp shader pad on screens without a gesture bar. */
internal fun navigationShadowGap(height: Int, density: Float): Int {
    val raised = selectionLensSize(0f, height.toFloat(), (density * 4).toInt(), 1f, vertical = false)
    return kotlin.math.ceil((raised.height - height).coerceAtLeast(0f) / 2 + 12f * density).toInt()
}

internal const val EARLY_SELECTION_PROGRESS = .82f

internal fun selectionReady(position: Float, origin: Float, target: Float): Boolean =
    kotlin.math.abs(position - target) <= kotlin.math.abs(target - origin) * (1f - EARLY_SELECTION_PROGRESS)
