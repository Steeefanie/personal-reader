package top.steeefanie.leafreader.ui

import android.graphics.Typeface
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.*
import androidx.core.view.doOnLayout
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import kotlin.math.roundToInt
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.reader.fonts.DeviceFontFamily
import top.steeefanie.leafreader.storage.*

@Composable
internal fun AppearanceSheet(initial: ReadingAppearance, book: BookReadingAppearance?, typography: Boolean = true,
                             dismiss: () -> Unit, save: (ReadingAppearance, BookAppearanceOverrides?) -> Unit) {
    val host = androidx.activity.compose.LocalActivity.current as? AppCompatActivity ?: return
    val fonts = readerApp.fonts
    val callback by rememberUpdatedState(save)
    val editor = remember { AppearanceEditor(initial, book) { v, extra -> callback(v, extra) } }
    var live by remember { mutableStateOf(initial) }
    var resettable by remember { mutableStateOf(editor.canReset) }
    val adjustmentScroll = rememberScrollState()
    val samplePosition = rememberSaveable { mutableFloatStateOf(0f) }
    var moreLayout by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var choices by remember { mutableStateOf(emptyList<DeviceFontFamily>()) }
    val family = remember(live.settings.font, choices) { fonts.resolve(live.settings.font) }
    LaunchedEffect(fonts) { choices = fonts.families() }
    fun commit(value: ReadingAppearance) {
        editor.select(value)
        live = editor.current
        resettable = editor.canReset
    }
    val perBook = book != null
    val back: (() -> Unit)? = if (picker) { { picker = false } } else null
    Sheet(title = if (picker) "本机字体" else if (book == null) "默认主题与设置" else "主题与设置",
        dismiss = dismiss, back = back, fit = !typography,
        action = if (picker) null else { {
            GlasmioSheetButton(onClick = { editor.reset(); live = editor.current; resettable = editor.canReset },
                modifier = Modifier.semantics { contentDescription = editor.resetLabel; role = Role.Button },
                enabled = resettable) {
                Text(editor.resetLabel, fontSize = 14.sp, color = if (resettable) ink.accent else ink.tertiaryContent)
            }
        } }) {
        AnimatedContent(picker, label = "font picker", transitionSpec = {
            val direction = if (targetState) 1 else -1
            (slideInHorizontally(tween(340)) { direction * it } + fadeIn(tween(260)))
                .togetherWith(slideOutHorizontally(tween(320)) { -direction * it/3 } + fadeOut(tween(215)))
        }) { selecting ->
            if (selecting) FontList(choices, family, live.settings.fontWeight) {
                val s = live.settings
                commit(live.copy(settings = s.copy(font = it.id, fontWeight = it.nearest(s.fontWeight * 400)/400.0)))
                picker = false
            } else {
                val wide = windowSize.width.value >= 610 && windowSize.height.value < 650
                val body: @Composable ColumnScope.() -> Unit = {
                    if (perBook) PaperSwatches(live.theme) { commit(live.copy(theme = it)) }
                    else ThemeOptions(live.theme) { commit(live.copy(theme = it)) }
                    if (typography) {
                        Spacer(Modifier.height(14.dp))
                        GlasmioGroupedList {
                            GlasmioListRow("字体", detail = family.name, onClick = { picker = true },
                                showTopSeparator = false, enabled = choices.isNotEmpty())
                            val s = live.settings
                            fun preview(next: ReadingSettings) { live = live.copy(settings = next) }
                            val saveSetting = { commit(live) }
                            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp)) {
                                if (perBook) FontSizeRow(s.fontSize,
                                    preview = { preview(s.copy(fontSize = it)) }, save = saveSetting,
                                    choose = { commit(live.copy(settings = s.copy(fontSize = it))) })
                                else StopSlider("字号", TypographyOptions.sizes, s.fontSize,
                                    { it.toInt().toString() }, { preview(s.copy(fontSize = it)) }, saveSetting)
                                if (!perBook || family.weights.size > 1) {
                                    StopSlider("字重", family.weights.map { it / 400.0 }, s.fontWeight,
                                        { if (family.generic) "默认" else (it*400).roundToInt().toString() },
                                        { preview(s.copy(fontWeight = it)) }, saveSetting)
                                }
                                if (!perBook) LayoutAdjustments(s, ::preview, saveSetting)
                            }
                            if (perBook) {
                                GlasmioListRow("更多排版", onClick = { moreLayout = !moreLayout },
                                    modifier = Modifier.semantics { stateDescription = if (moreLayout) "已展开" else "已收起" },
                                    trailing = { Symbol(if (moreLayout) "up" else "down", size = 18, color = ink.secondaryContent) })
                                androidx.compose.animation.AnimatedVisibility(moreLayout,
                                    enter = expandVertically(tween(190)) + fadeIn(tween(140)),
                                    exit = shrinkVertically(tween(165)) + fadeOut(tween(120))) {
                                    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp)) {
                                        LayoutAdjustments(s, ::preview, saveSetting)
                                    }
                                }
                            }
                        }
                        if (!perBook && family.weights.size == 1) Caption("当前字体只有一个字重", Modifier.padding(start = 16.dp, top = 7.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                }
                val preview: @Composable (Modifier) -> Unit = { mod ->
                    AndroidView(factory = {
                        // The sample moves to a different parent in landscape. Preserve its scroll
                        // fraction even when the new viewport fits the entire passage.
                        val start = samplePosition.floatValue
                        AppearanceSample(host, live).apply {
                            setOnScrollChangeListener { _, _, y, _, _ ->
                                val range = getChildAt(0).height - height
                                if (range > 0) samplePosition.floatValue = (y.toFloat() / range).coerceIn(0f, 1f)
                            }
                            doOnLayout {
                                val range = (getChildAt(0).height - height).coerceAtLeast(0)
                                scrollTo(0, (range * start).roundToInt())
                            }
                        }
                    }, update = { it.render(live) },
                        modifier = mod.clip(RoundedCornerShape(21.dp)).border(.7.dp, ink.separator, RoundedCornerShape(21.dp)))
                }
                if (wide && typography) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        preview(Modifier.weight(.92f).fillMaxHeight())
                        Column(Modifier.weight(1.08f).verticalScroll(adjustmentScroll), content = body)
                    }
                } else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    if (typography) {
                        val height = if (perBook) (windowSize.height.value * .30f).coerceIn(112f, 280f)
                            else (windowSize.height.value * .236f).coerceIn(100f, 234f)
                        preview(Modifier.fillMaxWidth().height(height.dp))
                        Spacer(Modifier.height(13.dp))
                    }
                    Column(Modifier.fillMaxWidth().verticalScroll(adjustmentScroll), content = body)
                }
            }
        }
    }
}

private fun multiple(value: Double) = value.toString().removeSuffix(".0") + "×"

@Composable
private fun LayoutAdjustments(s: ReadingSettings, preview: (ReadingSettings) -> Unit, save: () -> Unit) {
    StopSlider("行距", TypographyOptions.lines, s.lineHeight, ::multiple, { preview(s.copy(lineHeight = it)) }, save)
    StopSlider("段距", TypographyOptions.paragraphs, s.paragraphSpacing, ::multiple, { preview(s.copy(paragraphSpacing = it)) }, save)
    StopSlider("边距", TypographyOptions.margins, s.margins, ::multiple, { preview(s.copy(margins = it)) }, save)
}

@Composable
private fun FontSizeRow(size: Double, preview: (Double) -> Unit, save: () -> Unit, choose: (Double) -> Unit) {
    val sizes = TypographyOptions.sizes
    val index = sizes.indices.minBy { kotlin.math.abs(sizes[it] - size) }
    val config = remember { GlasmioSliderTrackConfiguration(ticks = sizes.indices.map {
        GlasmioSliderTrackConfiguration.Tick(it.toFloat() / sizes.lastIndex)
    }) }
    @Composable
    fun Step(delta: Int) {
        val enabled = index + delta in sizes.indices
        Box(Modifier.size(44.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button) { choose(sizes[index + delta]) }
            .semantics { contentDescription = if (delta < 0) "减小字号" else "增大字号" },
            contentAlignment = Alignment.Center) {
            Text("A", color = if (enabled) ink.content else ink.tertiaryContent,
                fontWeight = FontWeight.Medium, fontSize = if (delta < 0) 15.sp else 24.sp)
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("字号", style = IosTypography.body, color = ink.content)
            Spacer(Modifier.weight(1f))
            Text(sizes[index].toInt().toString(), style = IosTypography.body, color = ink.secondaryContent)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Step(-1)
            GlasmioSlider(value = index.toFloat(), onValueChange = { preview(sizes[it.roundToInt().coerceIn(sizes.indices)]) },
                onValueChangeFinished = save, valueRange = 0f..sizes.lastIndex.toFloat(), trackConfiguration = config,
                modifier = Modifier.weight(1f).semantics { contentDescription = "字号"; stateDescription = sizes[index].toInt().toString() })
            Step(1)
        }
    }
}

@Composable
private fun PaperSwatches(selected: ReadingTheme, pick: (ReadingTheme) -> Unit) {
    fun name(theme: ReadingTheme) = (if (theme.dark) "深色" else "浅色") + theme.title
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("纸色", color = ink.content, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(name(selected), color = ink.secondaryContent, fontSize = 14.sp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ReadingTheme.entries.forEach { tone ->
                val chosen = selected == tone
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                val size by animateFloatAsState(if (pressed) .89f else 1f, spring(.76f, 560f), label = "paper press")
                val border by animateColorAsState(if (chosen) ink.accent else Color.Transparent, tween(165), label = "paper focus")
                Box(Modifier.weight(1f).height(54.dp)
                    .clickable(interactionSource = source, indication = null, role = Role.RadioButton) { pick(tone) }
                    .semantics { contentDescription = name(tone); this.selected = chosen }, contentAlignment = Alignment.Center) {
                    Box(Modifier.sizeIn(maxWidth = 47.dp, maxHeight = 47.dp).aspectRatio(1f)
                        .scale(size).border(2.dp, border, CircleShape).padding(4.dp)
                        .clip(CircleShape).background(Color(tone.paper)).border(.65.dp, ink.separator, CircleShape),
                        contentAlignment = Alignment.Center) {
                        androidx.compose.animation.AnimatedVisibility(chosen, enter = scaleIn() + fadeIn(), exit = fadeOut()) {
                            Symbol("check", size = 20, color = Color(tone.ink))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StopSlider(label: String, stops: List<Double>, current: Double, format: (Double) -> String,
                       preview: (Double) -> Unit, save: () -> Unit) {
    val index = stops.indices.minBy { kotlin.math.abs(stops[it] - current) }
    val max = stops.lastIndex.coerceAtLeast(1)
    val config = remember(stops) { GlasmioSliderTrackConfiguration(
        ticks = List(max + 1) { i -> GlasmioSliderTrackConfiguration.Tick(i.toFloat()/max) }) }
    Row(Modifier.fillMaxWidth().heightIn(min = 47.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = IosTypography.body, color = ink.content)
        val readout = format(stops[index])
        Text(readout, fontSize = 13.sp, color = ink.secondaryContent,
            modifier = Modifier.padding(start = 7.dp).widthIn(min = 48.dp), maxLines = 1)
        GlasmioSlider(value = index.toFloat(), onValueChange = { preview(stops[it.roundToInt().coerceIn(0, stops.lastIndex)]) },
            modifier = Modifier.weight(1f).padding(start = 7.dp).semantics {
                contentDescription = label; stateDescription = readout
            }, valueRange = 0f..max.toFloat(), enabled = stops.size > 1, trackConfiguration = config,
            onValueChangeFinished = save)
    }
}

@Composable
private fun ThemeOptions(selected: ReadingTheme, pick: (ReadingTheme) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingTheme.entries.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                row.forEach { style ->
                    val chosen = selected == style
                    val frame by animateColorAsState(if (chosen) ink.accent else ink.separator, tween(190), label = "theme ring")
                    val shape = RoundedCornerShape(15.dp)
                    val caption = (if (style.dark) "深色" else "浅色") + style.title
                    val source = remember { MutableInteractionSource() }
                    val pressed by source.collectIsPressedAsState()
                    val scale by animateFloatAsState(if (pressed) .925f else 1f, spring(.68f, 530f), label = "theme press")
                    Box(Modifier.weight(1f).scale(scale).heightIn(min = 49.dp).clip(shape)
                        .background(Color(style.paper)).border(if (chosen) 2.dp else .6.dp, frame, shape)
                        .clickable(interactionSource = source, indication = null, role = Role.RadioButton) { pick(style) }
                        .semantics { contentDescription = caption; this.selected = chosen },
                        contentAlignment = Alignment.Center) {
                        Text(style.title, color = Color(style.ink), fontSize = 16.sp,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                        androidx.compose.animation.AnimatedVisibility(chosen, Modifier.align(Alignment.TopEnd).padding(5.dp),
                            enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                            Box(Modifier.size(14.dp).background(ink.accent, CircleShape), contentAlignment = Alignment.Center) {
                                Symbol("check", size = 11, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FontList(fonts: List<DeviceFontFamily>, selected: DeviceFontFamily, weight: Double, change: (DeviceFontFamily) -> Unit) {
    val catalog = readerApp.fonts
    var term by rememberSaveable { mutableStateOf("") }
    var chinese by rememberSaveable { mutableStateOf(true) }
    val focus = LocalFocusManager.current
    val rows = remember(fonts, term, chinese) {
        fonts.filter { (!chinese || it.generic || it.chinese) && (term.isBlank() || it.matches(term)) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 17.dp)) {
        GlasmioGroupedList {
            GlasmioTextField(value = term, onValueChange = { term = it }, modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "搜索本机字体"
        }, placeholder = "搜索中文名、英文名或别名", keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }))
        }
        Spacer(Modifier.height(10.dp))
        GlasmioSegmentedControl(items = listOf(true to "中文字体", false to "全部字体"), selected = chinese,
            onSelected = { chinese = it; focus.clearFocus() }, modifier = Modifier.fillMaxWidth())
        Caption("${rows.size} 款字体", Modifier.padding(vertical = 12.dp, horizontal = 8.dp))
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(rows, key = { _, f -> f.id }) { index, font ->
                val typeface by produceState<Typeface?>(null, font.id, weight) { value = catalog.preview(font, weight) }
                val current = font.id == selected.id
                GlasmioListRow(titleContent = { Text(font.name, color = ink.content, fontSize = 17.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    subtitleContent = {
                        Column {
                            val family = typeface?.let { FontFamily(it) }
                            Text(stringResource(R.string.font_chinese_sample), color = ink.secondaryContent,
                                fontSize = 16.sp, fontFamily = family, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.font_latin_sample), color = ink.secondaryContent,
                                fontSize = 16.sp, fontFamily = family, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }, trailing = {
                        if (current) Symbol("check", "已选中", color = ink.accent)
                    }, onClick = { focus.clearFocus(); change(font) }, showTopSeparator = index > 0, showDisclosure = false)
            }
            if (rows.isEmpty()) item { EmptyContent("type", "没有匹配的字体", "试试其他关键字或选择全部字体") }
        }
    }
}
