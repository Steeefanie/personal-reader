// Glasmio 0.1.7, Copyright 2026 NEORUAA, Apache-2.0. Adapted to local vector-only rendering.
package io.github.neoruaa.glasmio.icons

import androidx.annotation.RestrictTo
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.isUnspecified
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt
import io.github.neoruaa.glasmio.ui.GlasmioNavigationBarStyle
import top.steeefanie.leafreader.ui.Glyph
import top.steeefanie.leafreader.ui.NavigationIcon

/** Code points are resolved by the SF Symbols CLI using exact-name matching. */
@Immutable
enum class SfSymbol(
    val systemName: String,
    val codePoint: Int,
    val autoMirrored: Boolean = false,
) {
    House("house", 0x10039E),
    HouseFilled("house.fill", 0x10039F),
    MusicHouse("music.house", 0x1004BC),
    MusicHouseFilled("music.house.fill", 0x1004BD),
    SquareStack("square.stack", 0x10040B),
    SquareStackFilled("square.stack.fill", 0x10040C),
    Layers("square.3.layers.3d", 0x100BF0),
    InfoCircle("info.circle", 0x100174),
    Sparkles("sparkles", 0x1001BF),
    MusicNote("music.note", 0x10046A),
    MusicNoteSquareStackFilled("music.note.square.stack.fill", 0x10343A),
    RadioWaves("dot.radiowaves.left.and.right", 0x100319),
    RadioFilled("radio.fill", 0x100A95),
    Safari("safari", 0x1003AC),
    SafariFilled("safari.fill", 0x1003AD),
    MusicNoteList("music.note.list", 0x10046C),
    Microphone("mic", 0x1002B0),
    Heart("heart", 0x1002B4),
    Star("star", 0x1002C2),
    StarFilled("star.fill", 0x1002C3),
    Download("arrow.down.circle", 0x100078),
    DownloadFilled("arrow.down.circle.fill", 0x100079),
    Cloud("icloud", 0x10030B),
    CloudFilled("icloud.fill", 0x10030C),
    Clock("clock", 0x10042B),
    ClockFilled("clock.fill", 0x10042C),
    ArrowClockwise("arrow.clockwise", 0x100148),
    Warning("exclamationmark.triangle", 0x1001FE),
    Search("magnifyingglass", 0x1002AB),
    Settings("gear", 0x10035F),
    Gearshape("gearshape", 0x1008CB),
    PersonFilled("person.fill", 0x10026A),
    Waveform("waveform", 0x10066B),
    PlayFilled("play.fill", 0x100284),
    PauseFilled("pause.fill", 0x100286),
    ForwardFilled("forward.fill", 0x10028C),
    BackwardFilled("backward.fill", 0x10028A),
    Ellipsis("ellipsis", 0x100360),
    Close("xmark", 0x100184),
    ChevronBack("chevron.left", 0x100189, autoMirrored = true),

    // Reader-only symbols. No font glyphs are used for these tab items.
    ReaderBooks("leafreader.nav.books", 0),
    ReaderCloud("leafreader.nav.cloud", 0),
    ReaderSettings("leafreader.nav.settings", 0),
}

val LocalSfToolbarSymbols = staticCompositionLocalOf { false }

/** Inherits an animated weight for symbols without an explicit weight. */
@get:RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
val LocalSfIconVariableWeight = compositionLocalOf<Float?> { null }

@get:RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
val LocalOptionTrailingIconInset = staticCompositionLocalOf { 0.dp }

/**
 * Give the three reader glyphs the entire tab slot. Glasmio 0.1.7 places a Text
 * sibling even for an empty label. A full slot leaves that sibling zero space.
 * Keep its original modifiers so the tint, bounds and selection lens stay live.
 */
private fun Modifier.readerTabSlot(horizontal: Boolean): Modifier = Modifier.layout { measurable, constraints ->
    val icon = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else icon.width
    val height = if (constraints.hasBoundedHeight) constraints.maxHeight else icon.height
    // Portrait adds animated padding above the square glyph. Horizontal uses
    // 8 dp start and 12 dp end insets around its row, even without a label.
    val x = (width - icon.width) / 2 + if (horizontal) 2.dp.roundToPx() else 0
    val y = (height + minOf(icon.width, icon.height)) / 2 - icon.height
    layout(width, height) { icon.placeRelative(x, y) }
}.then(this)

/**
 * Renders an SF symbol with [size] as its layout slot and [fontSize] as its typographic size.
 * [inkHeight] normalizes measured glyph height before optional slot fitting.
 * Disable [fitGlyphToBounds] to preserve native glyph metrics, including ink outside the slot.
 * Toolbar symbols skip slot fitting; vector fallbacks use the layout slot.
 */
@Composable
fun SfIcon(
    symbol: SfSymbol,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalGlasmioIconTint.current(),
    size: Dp = 24.dp,
    fontSize: TextUnit = TextUnit.Unspecified,
    weight: FontWeight? = null,
    mirrored: Boolean = false,
    fontFeatureSettings: String = "'ss16' 1",
    fitGlyphToBounds: Boolean = true,
    inkHeight: Dp? = null,
) {
    val tabGlyph = when (symbol) {
        SfSymbol.ReaderBooks -> Glyph.BOOK
        SfSymbol.ReaderCloud -> Glyph.CLOUD
        SfSymbol.ReaderSettings -> Glyph.SETTINGS
        else -> null
    }
    if (tabGlyph != null) {
        // PhoneChrome uses the solid shape for every tab. Glasmio handles tint and motion.
        val glyph = remember(tabGlyph, tint) { NavigationIcon(tabGlyph, selected = true, foreground = tint.toArgb()) }
        val label = contentDescription
        val semantics = if (label == null) Modifier else Modifier.clearAndSetSemantics { this.contentDescription = label }
        val horizontal = size == GlasmioNavigationBarStyle.Horizontal.iconSize
        Canvas(modifier.readerTabSlot(horizontal).size(size).then(semantics)) {
            drawIntoCanvas { target ->
                glyph.setBounds(0, 0, this.size.width.roundToInt(), this.size.height.roundToInt())
                glyph.draw(target.nativeCanvas)
            }
        }
        return
    }
    SfIconContent(
        symbol.systemName, symbol.codePoint, contentDescription,
        Modifier.offset(x = -LocalOptionTrailingIconInset.current).then(modifier), tint, size, fontSize,
        weight, mirrored && symbol.autoMirrored, fontFeatureSettings, fitGlyphToBounds, inkHeight,
    )
}

/** String-name overload of [SfIcon], with the same layout and glyph-fitting behavior. */
@Composable
fun SfIcon(
    systemName: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalGlasmioIconTint.current(),
    size: Dp = 24.dp,
    fontSize: TextUnit = TextUnit.Unspecified,
    weight: FontWeight? = null,
    mirrored: Boolean = false,
    fontFeatureSettings: String = "'ss16' 1",
    fitGlyphToBounds: Boolean = true,
    inkHeight: Dp? = null,
) {
    val fontCodePoint = null
    SfIconContent(
        systemName, fontCodePoint, contentDescription,
        Modifier.offset(x = -LocalOptionTrailingIconInset.current).then(modifier), tint, size,
        fontSize, weight, mirrored, fontFeatureSettings, fitGlyphToBounds, inkHeight,
    )
}

/** Draws the selection mark with its visible stroke at the start of the icon slot. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
@Composable
fun SfLeadingCheckmark(size: Dp, weight: FontWeight, tint: Color, modifier: Modifier = Modifier) {
    SfIconContent(
        systemName = "checkmark",
        codePoint = null,
        contentDescription = null,
        modifier = modifier,
        tint = tint,
        size = size,
        fontSize = TextUnit.Unspecified,
        weight = weight,
        mirrored = false,
        features = "'ss16' 1",
        fitGlyphToBounds = true,
        inkHeight = null,
        alignInkToStart = true,
    )
}

internal fun DrawScope.symbolInkCenterX(inkWidth: Float, alignInkToStart: Boolean): Float = when {
    !alignInkToStart -> center.x
    layoutDirection == LayoutDirection.Ltr -> inkWidth / 2f
    else -> size.width - inkWidth / 2f
}

private fun resolveSymbolFontSize(size: Dp, fontSize: TextUnit, toolbar: Boolean): TextUnit {
    if (!fontSize.isUnspecified) return fontSize
    // UIKit's navigation bar uses Body (17 pt), Medium, Large in its standard icon slot.
    // Scale the point size together with intentionally smaller/larger layout slots.
    return (size.value * if (toolbar) 17f / 24f else 1f).sp
}

@Composable
private fun SfIconContent(
    systemName: String,
    codePoint: Int?,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
    size: Dp,
    fontSize: TextUnit,
    weight: FontWeight?,
    mirrored: Boolean,
    features: String,
    fitGlyphToBounds: Boolean,
    inkHeight: Dp?,
    alignInkToStart: Boolean = false,
) {
    val mirror = mirrored && LocalLayoutDirection.current == LayoutDirection.Rtl
    val icon = LocalGlasmioIconResolver.current.resolve(systemName) ?: MaterialGlasmioIconResolver.resolve(systemName)
    GlasmioResolvedIcon(icon, contentDescription, modifier, tint, size, mirror, alignInkToStart)
}
