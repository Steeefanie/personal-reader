// Glasmio 0.1.7, Copyright 2026 NEORUAA, Apache-2.0. Adapted to local vector-only rendering.
package io.github.neoruaa.glasmio.icons

import android.graphics.Typeface
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Resolves semantic system names without requiring a bundled font or a resource ID. */
fun interface GlasmioIconResolver {
    fun resolve(systemName: String): ImageVector?
}

/** Optional host-owned symbol font. The library never ships or loads an Apple font. */
val LocalGlasmioSymbolTypeface = staticCompositionLocalOf<Typeface?> { null }
val LocalGlasmioIconResolver = staticCompositionLocalOf<GlasmioIconResolver> { MaterialGlasmioIconResolver }
/** Evaluated at each icon call site so nested theme and row locals remain visible. */
val LocalGlasmioIconTint = staticCompositionLocalOf<@Composable () -> Color> {
    { LocalContentColor.current }
}

object MaterialGlasmioIconResolver : GlasmioIconResolver {
    override fun resolve(systemName: String) = top.steeefanie.leafreader.ui.ReaderIcons.resolve(systemName)
}

@Composable
fun GlasmioIconProvider(
    resolver: GlasmioIconResolver = MaterialGlasmioIconResolver,
    symbolTypeface: Typeface? = null,
    defaultTint: @Composable () -> Color = { LocalContentColor.current },
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalGlasmioIconResolver provides resolver,
        LocalGlasmioSymbolTypeface provides symbolTypeface,
        LocalGlasmioIconTint provides defaultTint,
        content = content,
    )
}

@Composable
internal fun GlasmioResolvedIcon(
    vector: ImageVector,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
    size: Dp,
    mirrored: Boolean,
    alignInkToStart: Boolean,
) {
    val ink = if (alignInkToStart) remember(vector) {
        // The fallback checkmark is a single filled path with padding in its viewport.
        val path = vector.root.singleOrNull() as? VectorPath
        path?.let { PathParser().addPathNodes(it.pathData).toPath().getBounds() }
    } else null
    val inkAlignment = if (ink != null) Modifier.drawWithContent {
        val aspect = vector.defaultWidth.value / vector.defaultHeight.value
        val drawnWidth = minOf(this.size.width, this.size.height * aspect)
        val scale = drawnWidth / vector.viewportWidth
        val inkCenter = center.x + (ink.center.x - vector.viewportWidth / 2f) * scale
        translate(left = symbolInkCenterX(ink.width * scale, alignInkToStart) - inkCenter) {
            this@drawWithContent.drawContent()
        }
    } else Modifier
    Icon(vector, contentDescription,
        modifier.size(size).then(inkAlignment)
            .then(if (mirrored && !vector.autoMirror) Modifier.scale(-1f, 1f) else Modifier), tint)
}

@Composable
fun GlasmioIcon(
    systemName: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalGlasmioIconTint.current(),
    size: Dp = 24.dp,
) = SfIcon(systemName, contentDescription, modifier, tint, size)
