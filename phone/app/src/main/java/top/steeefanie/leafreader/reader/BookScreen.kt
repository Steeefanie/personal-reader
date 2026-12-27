@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, org.readium.r2.shared.ExperimentalReadiumApi::class)

package top.steeefanie.leafreader.reader

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.core.graphics.ColorUtils
import top.steeefanie.leafreader.R
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentContainerView
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import kotlinx.coroutines.delay
import top.steeefanie.leafreader.reader.ReaderActivity.Panel
import top.steeefanie.leafreader.ui.*

// Sample smoothstep from the clear page towards the controls. Both ends have
// zero slope, so a line of text never crosses a hard opacity boundary.
private fun edgeRamp(color: Color, bottom: Boolean, span: Float): Brush =
    Brush.verticalGradient(List(49) { i ->
        val distance = (if (bottom) i else 48 - i) / 48f
        val t = (distance / span).coerceIn(0f, 1f)
        color.copy(alpha = t * t * (3f - 2f * t))
    })

@Composable
private fun BoxScope.PageFeather(paper: Color, height: Dp, bottom: Boolean, reveal: State<Float>) {
    // Ease the blur and paper together, including on devices where the
    // platform falls back to a uniform blur. DstIn uses only the brush alpha.
    val shade = remember(paper, bottom) { edgeRamp(paper, bottom, if (bottom) .52f else .58f) }
    Box(Modifier.align(if (bottom) Alignment.BottomCenter else Alignment.TopCenter)
        .fillMaxWidth().height(height)
        .graphicsLayer {
            // Limit DstIn to the page overlay. Reader controls are separate siblings.
            compositingStrategy = CompositingStrategy.Offscreen
            alpha = reveal.value
        }
        .drawWithContent {
            drawContent()
            drawRect(shade, blendMode = BlendMode.DstIn)
            drawRect(shade)
        }
        .progressiveBlurBackdrop(LocalGlassBackdrop.current, true, { 1f }, 10.dp, bottomEdge = bottom))
}

@Composable
internal fun ReaderActivity.BookScreen(content: FragmentContainerView) {
    val paper = Color(readingTheme.paper)
    GlasmioTheme(isDark = readingTheme.dark) {
        val safe = WindowInsets.mandatorySystemGestures.union(WindowInsets.displayCutout)
            .union(WindowInsets.captionBarIgnoringVisibility)
        val viewport = if (statusBar) safe.union(WindowInsets.statusBarsIgnoringVisibility) else safe
        val obscuration = animateFloatAsState(if (chromeVisible) 1f else 0f, tween(235), label = "paper shade")
        GlasmioBackdropHost(modifier = Modifier.fillMaxSize().background(paper), sampledContent = {
            AndroidView(factory = { content }, modifier = Modifier.fillMaxSize().windowInsetsPadding(viewport))
        }, overlayContent = {
            val short = windowSize.height.value < 460
            if (obscuration.value > 0f) {
                val h = windowSize.height
                // In short windows the controls share one row. Keep the middle clear.
                PageFeather(paper, if (short) h * .34f else 160.dp, bottom = false, reveal = obscuration)
                PageFeather(paper, if (short) h * .32f else 210.dp, bottom = true, reveal = obscuration)
            }
            Box(Modifier.fillMaxSize().windowInsetsPadding(viewport.union(WindowInsets.navigationBars))
                .padding(start = 17.dp, end = 17.dp, top = if (short) 5.dp else 10.dp,
                    bottom = if (short) 3.dp else 4.dp)) {
                androidx.compose.animation.AnimatedVisibility(chromeVisible, Modifier.align(Alignment.TopCenter),
                    enter = fadeIn(tween(200)) + slideInVertically(spring(.85f, 420f)) { -it/2 },
                    exit = fadeOut(tween(180)) + slideOutVertically(tween(185)) { -it/3 }) {
                    ReaderTop()
                }
                androidx.compose.animation.AnimatedVisibility(chromeVisible, Modifier.align(Alignment.BottomCenter),
                    enter = fadeIn(tween(200)) + slideInVertically(spring(.81f, 420f)) { it/2 },
                    exit = fadeOut(tween(180)) + slideOutVertically(tween(184)) { it/3 }) {
                    ReaderDock(short)
                }
                val offerReturn = returnVisible && !chromeVisible && selectionPopup == null && panel == null
                var showReturn by remember { mutableStateOf(false) }
                LaunchedEffect(offerReturn, pageNumber) {
                    showReturn = offerReturn
                    if (offerReturn) {
                        val flags = AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT or
                            AccessibilityManager.FLAG_CONTENT_ICONS
                        val span = getSystemService(AccessibilityManager::class.java)?.getRecommendedTimeoutMillis(4500, flags)
                        delay((span ?: 4500).toLong())
                        showReturn = false
                    }
                }
                androidx.compose.animation.AnimatedVisibility(offerReturn && showReturn, Modifier.align(Alignment.BottomCenter),
                    enter = scaleIn(spring(.8f, 490f), initialScale = .86f) + fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 }) {
                    GlasmioButton(onClick = ::returnFromJump, sampleBackdrop = false) {
                        Symbol("enter", size = 18, color = ink.accent)
                        Spacer(Modifier.width(6.dp))
                        Text("返回原处", color = ink.accent, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    }
                }
                androidx.compose.animation.AnimatedVisibility(loading, Modifier.align(Alignment.Center), exit = fadeOut()) {
                    GlassStatus("正在打开…")
                }
                val hint = transient
                androidx.compose.animation.AnimatedVisibility(hint != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 119.dp),
                    enter = fadeIn() + scaleIn(initialScale = .86f), exit = fadeOut()) { GlassStatus(hint.orEmpty()) }
            }
            val popup = selectionPopup
            if (popup != null) {
                val pop = remember { Animatable(.77f) }
                LaunchedEffect(popup.title) { pop.animateTo(1f, spring(.73f, 610f)) }
                GlasmioButton(onClick = popup.perform, modifier = Modifier.offset { IntOffset(popup.x, popup.y) }
                    .width(144.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
                    Symbol("bookmark", size = 17)
                    Spacer(Modifier.width(5.dp))
                    Text(popup.title, fontSize = 16.sp, color = ink.content, fontWeight = FontWeight.Medium)
                }
            }
            when (val mode = panel) {
                Panel.Appearance -> bookAppearance?.let {
                    AppearanceSheet(it.effective, it, typography = !pdfMode, dismiss = ::closePanel, save = ::saveBookAppearance)
                }
                Panel.Chapters, Panel.Bookmarks -> ContentsSheet(mode == Panel.Bookmarks)
                Panel.Search -> SearchSheet()
                Panel.Jump -> EditPrompt("跳转页码", "", "输入 1 至 $totalPages 的页码", "跳转", true,
                    valid = { (it.toIntOrNull() ?: 0) in 1..totalPages }, close = ::closePanel) { page ->
                    closePanel(); jumpPage(page.toInt())
                }
                null -> Unit
            }
            Notice(notice, ::dismissNotice)
        })
    }
}

@Composable
private fun ReaderActivity.ReaderTop() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Action("back", "返回书库") { finish() }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(titleText, color = Color(readingTheme.ink), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val chapter = when {
                pdfMode -> "PDF 文档"
                chapterText.isNotBlank() && chapterText != titleText -> chapterText
                else -> chapterRemaining?.let { if (it == 0) "本章最后一页" else "本章还剩 $it 页" }.orEmpty()
            }
            val detail = when {
                windowSize.height < 460.dp && windowSize.width < 580.dp && totalPages > 0 ->
                    listOf(chapter, pageCounter).filter(String::isNotBlank).joinToString(" · ")
                else -> chapter
            }
            if (detail.isNotBlank()) Text(detail, color = ink.secondaryContent, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Action(if (marked) "bookmark.fill" else "bookmark",
            if (!pdfMode) "查看书签" else if (marked) "取消本页书签" else "添加本页书签", active = marked) {
            if (pdfMode) toggleCurrentBookmark() else openPanel(Panel.Bookmarks)
        }
    }
}

@Composable
private fun ReaderActivity.ReaderDock(short: Boolean) {
    if (short && windowSize.width >= 580.dp) {
        Row(Modifier.widthIn(max = 650.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            if (totalPages > 0) ReaderProgress(Modifier.weight(1f))
            ReaderActions()
        }
    } else {
        Column(Modifier.widthIn(max = 389.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!short && totalPages > 0) ReaderProgress(Modifier.fillMaxWidth())
            ReaderActions()
        }
    }
}

// Match the standard reader's ReadProgress. The bar reports position, never a seek target.
// Absorb touches on the overlay so the underlying EPUB/PDF cannot turn a page through it.
@Composable
private fun ReaderActivity.ReaderProgress(modifier: Modifier) {
    val number = pageNumber.coerceIn(1, totalPages)
    val fraction = number.toFloat() / totalPages
    val label = stringResource(R.string.reading_page_number, number, totalPages)
    val paperInk = Color(readingTheme.ink)
    val secondary = Color(ColorUtils.blendARGB(readingTheme.paper, readingTheme.ink, .73f))
    val screenWidth = windowSize.width
    val density = LocalDensity.current
    // The original View rounds these sizes down to whole pixels.
    val trackWidth = with(density) { minOf(screenWidth.toPx() * .44f, 216.dp.toPx()).toInt().toDp() }
    val thickness = with(density) { 6.dp.toPx().toInt().coerceAtLeast(1).toDp() }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(min = trackWidth).heightIn(min = 44.dp)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Canvas(Modifier.width(trackWidth).height(thickness).semantics {
                contentDescription = "阅读进度"
                stateDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            }) {
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(paperInk.copy(alpha = 45f / 255f), cornerRadius = radius)
                clipRect(right = size.width * fraction) {
                    drawRoundRect(paperInk.copy(alpha = 125f / 255f), cornerRadius = radius)
                }
            }
            Spacer(Modifier.height(thickness))
            // The separate PDF page number still opens the explicit page entry dialog.
            val jump = if (pdfMode) Modifier.clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "跳转页码", role = Role.Button) { openPanel(Panel.Jump) } else Modifier
            Text(label, fontSize = 12.sp, lineHeight = 17.sp, color = secondary, maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = jump.semantics { contentDescription = "阅读页码，$label" })
        }
    }
}

@Composable
private fun ReaderActivity.ReaderActions() {
    GlasmioToolbarActionGroup {
        if (returnVisible) {
            Action("enter", "返回原处") { hideChrome(); returnFromJump() }
        }
        Action("type", "主题与设置") { openPanel(Panel.Appearance) }
        Action("search", "搜索正文") { openPanel(Panel.Search) }
        if (pdfMode) {
            PopMenu(listOf(
                Option("跳转页码", "page") { openPanel(Panel.Jump) },
                Option("适合宽度", "fit_width") { hideChrome(); setPdfFit(true) },
                Option("整页显示", "fit_page") { hideChrome(); setPdfFit(false) },
            )) { open -> Action("fit_page", "页面显示", onClick = open) }
        }
        Action("toc", "目录") { openPanel(Panel.Chapters) }
    }
}
