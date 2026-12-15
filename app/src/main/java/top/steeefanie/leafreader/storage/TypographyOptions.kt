package top.steeefanie.leafreader.storage

/** Discrete typography stops for native EPUB layout. */
object TypographyOptions {
    val sizes = listOf(16.0,17.0,18.0,19.0,20.0,22.0,24.0,27.0,30.0,33.0,36.0)
    val lines = listOf(1.2, 1.4, 1.6, 1.8, 2.0)
    val paragraphs = listOf(0.0, .125, .25, .5, .75)
    val margins = listOf(.25, .5, .75, 1.0, 1.25)
    val defaultLine = lines[2]
    val defaultParagraph = paragraphs[2]
    val defaultMargin = margins[2]

    fun nearest(values: List<Double>, value: Double, default: Double): Double {
        if (!value.isFinite() || values.isEmpty()) return default
        val bounded = value.coerceIn(values.first(), values.last())
        return values.minBy { kotlin.math.abs(it - bounded) }
    }

    fun normalize(settings: ReadingSettings): ReadingSettings = settings.copy(
        fontSize = nearest(sizes, settings.fontSize, 22.0),
        lineHeight = nearest(lines, settings.lineHeight, defaultLine),
        paragraphSpacing = nearest(paragraphs, settings.paragraphSpacing, defaultParagraph),
        margins = nearest(margins, settings.margins, defaultMargin),
        fontWeight = settings.fontWeight.takeIf(Double::isFinite)?.coerceIn(.0025, 2.5) ?: 1.0,
    )
}
