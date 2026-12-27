@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package top.steeefanie.leafreader.reader

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import kotlinx.coroutines.delay
import org.json.JSONObject
import top.steeefanie.leafreader.reader.ReaderActivity.Panel
import top.steeefanie.leafreader.storage.Bookmark
import top.steeefanie.leafreader.ui.*

@Composable
internal fun ReaderActivity.ContentsSheet(initialMarks: Boolean) {
    var marks by rememberSaveable { mutableStateOf(initialMarks) }
    var editing by remember { mutableStateOf<Bookmark?>(null) }
    var deleting by remember { mutableStateOf<Bookmark?>(null) }
    val tocState = rememberLazyListState(initialFirstVisibleItemIndex = (currentChapter - 2).coerceAtLeast(0))
    val markState = rememberLazyListState()
    Sheet("目录与书签", dismiss = ::closePanel) { hide ->
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(titleText, color = ink.content, modifier = Modifier.weight(1f),
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Caption(pageCounter)
            }
            GlasmioSegmentedControl(listOf(false to "目录", true to "书签"), marks, { marks = it },
                modifier = Modifier.fillMaxWidth(), height = 37.dp)
            Spacer(Modifier.height(12.dp))
            AnimatedContent(marks, modifier = Modifier.weight(1f), transitionSpec = {
                val d = if (targetState) 1 else -1
                (fadeIn(tween(210)) + slideInHorizontally(tween(255)) { d * it / 5 })
                    .togetherWith(fadeOut(tween(155)) + slideOutHorizontally { -d * it/5 })
            }, label = "contents segment") { showingMarks ->
                if (!showingMarks) {
                    LazyColumn(Modifier.fillMaxSize(), state = tocState, contentPadding = PaddingValues(bottom = 24.dp)) {
                        if (chapters.isEmpty()) item {
                            EmptyContent("toc", "本书没有目录", if (pdfMode) "可以直接跳转到指定页码" else "长按正文可添加文字书签",
                                if (pdfMode) "跳转页码" else null) { openPanel(Panel.Jump) }
                        }
                        itemsIndexed(chapters) { index, chapter ->
                            val chosen = index == currentChapter
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                                .background(if (chosen) ink.accent.copy(.10f) else Color.Transparent)
                                .clickable { goChapter(chapter); hide() }
                                .semantics { selected = chosen }
                                .heightIn(min = 52.dp).padding(start = (14 + chapter.depth.coerceAtMost(7)*13).dp,
                                    end = 14.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(chapter.name, modifier = Modifier.weight(1f), fontSize = if (chapter.depth == 0) 17.sp else 16.sp,
                                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (chosen) ink.accent else ink.content)
                                chapter.page?.let { Caption(it.toString(), Modifier.padding(start = 8.dp)) }
                                if (chosen) Symbol("check", "当前章节", 19, ink.accent)
                            }
                        }
                    }
                } else LazyColumn(Modifier.fillMaxSize(), state = markState, contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (bookmarkSnapshot.isEmpty()) item {
                        EmptyContent("bookmark", "还没有书签", if (pdfMode) "在工具栏轻点书签图标，标记当前页面" else "长按正文，选择文字后添加书签")
                    }
                    items(bookmarkSnapshot, key = { it.id }) { mark ->
                        val sub = remember(mark) { runCatching {
                            val location = JSONObject(mark.locator)
                            if (mark.format == "pdf") "第 " + location.getJSONObject("locations").getInt("position") + " 页"
                            else location.optString("title").takeIf { it.isNotBlank() } ?: "文字书签"
                        }.getOrDefault("书签") }
                        Row(Modifier.fillMaxWidth().animateItem().clip(RoundedCornerShape(16.dp))
                            .combinedClickable(onClick = { jumpToBookmark(mark); hide() }, onLongClick = { editing = mark })
                            .padding(horizontal = 10.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Symbol("bookmark.fill", size = 18, color = ink.accent)
                            Column(Modifier.weight(1f)) {
                                Text(mark.label, fontSize = 16.sp, lineHeight = 22.sp, color = ink.content,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Caption(sub, Modifier.padding(top = 3.dp))
                            }
                            PopMenu(listOf(Option("修改名称", "type") { editing = mark },
                                Option("删除书签", "trash", dangerous = true) { deleting = mark })) { open ->
                                Action("more", "书签操作", onClick = open)
                            }
                        }
                    }
                }
            }
        }
        editing?.let { mark ->
            EditPrompt("书签名称", mark.label, "输入新名称", "保存", false, { it.isNotBlank() },
                { editing = null }) { text -> rename(mark, text); editing = null }
        }
        deleting?.let { mark ->
            Notice(Prompt("删除书签？", mark.label.take(110), listOf(
                Option("删除", dangerous = true) { removeTextBookmark(mark) }))) { deleting = null }
        }
    }
}

@Composable
internal fun ReaderActivity.SearchSheet() {
    fun submit(focus: androidx.compose.ui.focus.FocusManager) {
        focus.clearFocus()
        startSearch(searchText)
    }
    Sheet("搜索正文", dismiss = ::closePanel, action = {
        val focus = LocalFocusManager.current
        SheetAction("search", "开始搜索", enabled = searchText.isNotBlank(), accent = true) { submit(focus) }
    }) { hide ->
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            val focus = LocalFocusManager.current
            val field = remember { FocusRequester() }
            GlasmioGroupedList {
                GlasmioTextField(searchText, { searchText = it }, Modifier.fillMaxWidth().focusRequester(field)
                .semantics { contentDescription = "搜索书中内容" }, placeholder = "输入要查找的文字",
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(focus) }), trailing = {
                    if (searchText.isNotEmpty()) Box(Modifier.size(36.dp).clickable {
                        searchText = ""; startSearch("")
                    }, contentAlignment = Alignment.Center) { Symbol("close", "清空", 18, ink.secondaryContent) }
                })
            }
            LaunchedEffect(Unit) { if (searchText.isEmpty()) { delay(480); field.requestFocus() } }
            Caption(searchStatus.ifBlank { "在《$titleText》中查找" }, Modifier.padding(horizontal = 10.dp, vertical = 13.dp))
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(results) { index, result ->
                    val hit = result.first.indexOf(searchText, ignoreCase = true)
                    val text = buildAnnotatedString {
                        append(result.first)
                        if (hit >= 0 && searchText.isNotEmpty()) {
                            addStyle(SpanStyle(color = ink.accent, fontWeight = FontWeight.Bold,
                                background = ink.accent.copy(.11f)), hit, hit + searchText.length)
                        }
                    }
                    GlasmioListRow(titleContent = {
                        Text(text, fontSize = 16.sp, lineHeight = 23.sp, color = ink.content,
                            modifier = Modifier.padding(vertical = 7.dp), maxLines = 5, overflow = TextOverflow.Ellipsis)
                    }, showTopSeparator = index > 0, onClick = { focus.clearFocus(); jumpTo(result.second); hide() })
                }
            }
        }
    }
}

@Composable
internal fun EditPrompt(label: String, start: String, placeholder: String, submit: String, numeric: Boolean,
                        valid: (String) -> Boolean, close: () -> Unit, save: (String) -> Unit) {
    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    val ready = valid(field.text)
    val focus = remember { FocusRequester() }
    GlasmioAlertDialog(onDismissRequest = close, title = label, message = if (numeric) placeholder else null,
        buttons = listOf(GlasmioAlertButtonSpec("取消", close, GlasmioAlertButtonRole.Cancel),
            GlasmioAlertButtonSpec(submit, { if (ready) save(field.text) }, enabled = ready))) {
        GlasmioAlertFieldGroup {
            GlasmioAlertTextField(field, { if (it.text.length <= 1024 && (!numeric || it.text.all(Char::isDigit))) field = it },
                placeholder = if (numeric) "输入页码" else placeholder,
                modifier = Modifier.focusRequester(focus).semantics { contentDescription = label },
                keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ready) save(field.text) }))
        }
        LaunchedEffect(Unit) { delay(310); focus.requestFocus() }
    }
}
