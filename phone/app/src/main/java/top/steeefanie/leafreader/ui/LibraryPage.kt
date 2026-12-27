package top.steeefanie.leafreader.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import io.github.neoruaa.glasmio.glass.LocalGlassBackdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*

private val titleHeight = 54.dp
private val titleGap = 7.dp
// Shared placement offset, excluded from the lazy list's measured title height.
private val headerShift = 18.dp
private val useLargeTitle: Boolean @Composable get() = windowSize.height >= 535.dp

// The three primary tabs share the shelf's title, content edges and scroll transition.
// The height passed to the list is the usable space below the title for a centered empty state.
@Composable
internal fun LibraryPage(
    title: String,
    listState: LazyListState,
    bottomPadding: Dp,
    onNavigateBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.(Dp) -> Unit,
) {
    val horizontalContentPadding = if (windowSize.width >= 600.dp) 27.dp else 19.dp
    val large = useLargeTitle
    if (onNavigateBack != null) {
        // A folder has a leading back button and can have a long name.
        GlasmioPinnedListPage(
            title = title, listState = listState, bottomPadding = bottomPadding,
            showsLargeTitle = large, horizontalContentPadding = horizontalContentPadding,
            largeTitleHorizontalPadding = 0.dp, verticalArrangement = Arrangement.Top,
            onNavigateBack = onNavigateBack, navigateBackContentDescription = "返回上级目录",
            actions = actions,
        ) { content(0.dp) }
        return
    }
    val collapse = rememberGlasmioHeaderCollapseState(listState, enterBreakpoint = 20.dp, exitBreakpoint = 8.dp)
    val edge = rememberGlasmioHeaderScrollEdgeState(listState)
    // Keep the list, scroll-edge blur and indicator in their original viewport.
    // Only the toolbar and the large title move into the space below the title.
    val drop = if (large) titleGap else 4.dp
    val headerInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)
    val safeTop = headerInsets.asPaddingValues().calculateTopPadding()
    val insets = PaddingValues(top = safeTop + 72.dp, bottom = bottomPadding + 24.dp)
    val backdrop = rememberLayerBackdrop()
    CompositionLocalProvider(LocalContentColor provides ink.content) {
        Box(Modifier.fillMaxSize()) {
            GlasmioPageBody(contentPadding = insets, scrollBarState = listState,
                topBarBlurProgress = { edge.value }, backdrop = backdrop, showScrollBar = true) {
                val top = if (large) safeTop else insets.calculateTopPadding()
                val headingHeight = if (large) titleHeight + titleGap else 0.dp
                val bodyHeight = (windowSize.height - top - headingHeight - insets.calculateBottomPadding())
                    .coerceAtLeast(0.dp)
                LazyColumn(
                    modifier = Modifier.fillMaxSize(), state = listState,
                    flingBehavior = rememberGlasmioFlingBehavior(),
                    contentPadding = PaddingValues(start = horizontalContentPadding, end = horizontalContentPadding,
                        top = top, bottom = insets.calculateBottomPadding()),
                ) {
                    if (large) item("library-title") {
                        // Reserve the two actions on the trailing side and align with their 54 dp row.
                        Box(Modifier.fillMaxWidth().padding(end = 108.dp, top = titleGap)
                            .offset(y = headerShift).heightIn(min = titleHeight)
                            .graphicsLayer {
                                val progress = collapse.value.coerceIn(0f, 1f)
                                // Hold the title below the status bar until the compact title takes over.
                                val atTitle = listState.firstVisibleItemIndex == 0
                                translationY = if (atTitle) listState.firstVisibleItemScrollOffset.toFloat() else 0f
                                alpha = if (atTitle) 1f - progress else 0f
                                scaleX = 1f - .04f * progress
                                scaleY = scaleX
                            }, contentAlignment = Alignment.CenterStart) {
                            Text(title, style = IosTypography.largeTitle, color = ink.content,
                                fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        }
                    }
                    content(bodyHeight)
                }
            }
            CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
                GlasmioTopBar(title = title, actions = actions,
                    modifier = Modifier.fillMaxWidth().windowInsetsPadding(headerInsets)
                        .padding(top = drop).padding(top = headerShift).align(Alignment.TopCenter),
                    collapseProgressProvider = { if (large) collapse.value else 1f })
            }
        }
    }
}

// Keep the first heading aligned across tabs. Settings use the same title box and
// lower inset for every group, independently of the larger gap above the book covers.
@Composable
internal fun LibrarySection(
    title: String,
    first: Boolean = false,
    grouped: Boolean = false,
    maxLines: Int = 1,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val spacing = when {
        grouped -> PaddingValues(top = when {
            !first -> 11.dp
            useLargeTitle -> 26.dp
            else -> 0.dp
        }, bottom = 3.dp)
        !first -> PaddingValues(top = 16.dp, bottom = 8.dp)
        useLargeTitle -> PaddingValues(vertical = 26.dp)
        else -> PaddingValues(bottom = 10.dp)
    }
    Row(Modifier.fillMaxWidth().padding(spacing).heightIn(min = if (first || grouped) 34.dp else 24.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink.content,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
        trailing()
    }
}
