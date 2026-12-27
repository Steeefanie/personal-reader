package top.steeefanie.leafreader.drive

import android.text.format.Formatter
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import top.steeefanie.leafreader.library.Removal
import top.steeefanie.leafreader.ui.*

@Composable
internal fun DrivePage(model: DriveModel, state: LazyListState, bottom: Dp) {
    val current = model.connection
    val host = model.host
    val nested = model.path.size > 1
    val currentStatus by model.app.drive.status.collectAsState()
    val revision = model.scrollReset
    var seen by rememberSaveable { mutableIntStateOf(revision) }
    LaunchedEffect(revision) {
        if (seen != revision) { seen = revision; state.scrollToItem(0) }
    }
    LibraryPage(
        title = if (nested) model.path.last().second else "云盘",
        listState = state, bottomPadding = bottom,
        onNavigateBack = if (nested) { { model.goBack() } } else null,
        actions = {
            if (current != null) Action("sync", "同步并刷新", enabled = !model.running) { model.refresh() }
            if (current != null) Action("person", "连接与账号") { host.account = true }
        }) { bodyHeight ->
        if (current == null) item("connect") {
            Column(Modifier.fillMaxWidth().heightIn(min = bodyHeight),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CloudBookEmblem(Modifier.size(if (windowSize.height < 500.dp) 80.dp else 116.dp))
                Text("把书库带在身边", fontWeight = FontWeight.Bold, fontSize = 23.sp, color = ink.content,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
                Text("连接你的私人云盘，\n选择书籍下载后，即可离线阅读。", color = ink.secondaryContent,
                    fontSize = 16.sp, lineHeight = 22.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                Spacer(Modifier.height(16.dp))
                Command("连接云盘", Modifier.widthIn(min = 176.dp), prominent = true) { host.account = true }
            }
        } else {
            item("identity") {
                if (!nested) LibrarySection("当前账号", first = true)
                GlasmioGroupedList {
                    GlasmioListRow(current.userName, leading = { TileIcon("person", ink.accent) },
                        subtitle = current.deviceName + " · " + current.label, onClick = { host.account = true },
                        showTopSeparator = false)
                    if (model.transfers.isNotEmpty()) {
                        val active = model.transfers.values.count { it.phase != DownloadPhase.FAILED }
                        GlasmioListRow(if (active == 0) "下载记录" else "下载队列", detail = "共 ${model.transfers.size} 项",
                            onClick = { model.queue = true }, leading = { TileIcon("download", Color(0xFF17AE82)) })
                    }
                }
                Caption(if (model.running) "正在刷新…" else model.error ?: currentStatus,
                    Modifier.padding(top = 9.dp))
            }
            item("directory") {
                LibrarySection(model.path.joinToString("  /  ") { it.second }, maxLines = 2) {
                    if (model.candidates().isNotEmpty()) {
                        GlasmioButton(onClick = { model.selecting = true }, size = GlasmioButtonSize.Small, sampleBackdrop = false) {
                            Text("批量下载", color = ink.accent, fontSize = 14.sp)
                        }
                    }
                }
            }
            if (model.rows.isEmpty()) item("empty") {
                EmptyContent("folder", "目录为空", "点刷新获取最新内容", "刷新") { model.refresh() }
            }
            itemsIndexed(model.rows, key = { _, entry -> entry.id }) { index, entry ->
                Box(Modifier.animateItem().padding(top = if (index == 0) 0.dp else 10.dp)) {
                    DirectoryCell(model, entry)
                }
            }
        }
    }
}

@Composable
private fun DirectoryCell(model: DriveModel, entry: RemoteEntry) {
    val transfer = model.transfers[entry.id]
    val local = entry.hash in model.local
    val folder = entry.kind == "directory"
    val format = entry.format.ifBlank { entry.name.substringAfterLast('.', "") }.uppercase()
    val context = LocalContext.current
    fun size(value: Long) = Formatter.formatShortFileSize(context, value)
    val phase = when (transfer?.phase) {
        DownloadPhase.QUEUED -> if (transfer.ahead == 0) "排队中" else "排队中，前方 ${transfer.ahead} 本"
        DownloadPhase.ACTIVE -> if (transfer.total > 0) "${size(transfer.bytes)} / ${size(transfer.total)}" else "正在下载"
        DownloadPhase.CANCELLING -> "正在取消"
        DownloadPhase.FAILED -> if (local) "已下载" else "下载失败，点按重试"
        null -> if (local) "已下载" else "未下载"
    }
    val busy = transfer != null && transfer.phase != DownloadPhase.FAILED
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .977f else 1f, spring(.84f), label = "cloud press")
    Column(Modifier.fillMaxWidth().scale(scale).clip(RoundedCornerShape(21.dp)).background(ink.elevatedBackground)
        .combinedClickable(interactionSource = source, indication = null, role = Role.Button,
            onLongClick = if (folder || busy) null else { { model.entryMenu = entry } },
            onClick = { model.open(entry) }).padding(horizontal = 15.dp, vertical = 13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Symbol(if (folder) "folder" else "book", size = 27, color = ink.accent)
            Column(Modifier.weight(1f)) {
                Text(if (folder) entry.name else entry.name.replace(Regex("(?i)[.](epub|pdf)$"), ""),
                    fontSize = 17.sp, color = ink.content, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!folder) Caption("$format · ${size(entry.size)} · $phase")
            }
            when {
                folder -> Symbol("next", size = 17, color = ink.secondaryContent)
                busy -> Box(Modifier.size(44.dp).clickable { model.cancel(entry) }, contentAlignment = Alignment.Center) {
                    Symbol("close", "取消下载", color = ink.accent)
                }
                else -> {
                    val offerDownload = availableOffline(entry, model.local, model.transfers)
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) {
                        if (offerDownload) model.open(entry) else model.entryMenu = entry
                    }, contentAlignment = Alignment.Center) {
                        Symbol(if (offerDownload) "download" else "more", if (offerDownload) "下载到本机" else "书籍操作", 21, ink.accent)
                    }
                }
            }
        }
        if (transfer?.phase == DownloadPhase.ACTIVE && transfer.total > 0L) {
            GlasmioProgressView((transfer.bytes.toFloat()/transfer.total).coerceIn(0f, 1f),
                Modifier.fillMaxWidth().padding(top = 7.dp))
        }
    }
}

@Composable
internal fun DriveModel.Overlays() {
    if (selecting) {
        val choices = candidates()
        var chosen by remember { mutableStateOf(setOf<String>()) }
        val valid = choices.filter { it.id in chosen }
        Sheet("批量下载", dismiss = { selecting = false }) { hide ->
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                GlasmioListRow("全选", detail = "已选 ${valid.size} 本", showTopSeparator = false, showDisclosure = false,
                    onClick = { chosen = if (valid.size == choices.size) emptySet() else choices.mapTo(mutableSetOf()) { it.id } })
                LazyColumn(Modifier.weight(1f)) {
                    items(choices, key = { it.id }) { entry ->
                        val picked = entry.id in chosen
                        GlasmioListRow(entry.name, onClick = { chosen = if (picked) chosen - entry.id else chosen + entry.id },
                            leading = { Symbol(if (picked) "check" else "circle", if (picked) "已选" else "未选",
                                color = if (picked) ink.accent else ink.secondaryContent) }, showDisclosure = false)
                    }
                }
                Command("加入下载", Modifier.fillMaxWidth().padding(vertical = 12.dp), prominent = true,
                    enabled = valid.isNotEmpty()) { hide(); enqueue(valid) }
            }
        }
    }
    if (queue) Sheet("下载队列", dismiss = { queue = false }) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (transfers.isEmpty()) item { EmptyContent("download", "队列为空", "当前没有下载任务") }
            items(transfers.values.toList(), key = { it.entry.id }) { DirectoryCell(this@Overlays, it.entry) }
        }
    }
    entryMenu?.let { entry ->
        val offline = entry.hash in local
        val options = if (offline) listOf(Removal.Local, Removal.Cloud, Removal.Both) else listOf(Removal.Both)
        Sheet("书籍操作", dismiss = { entryMenu = null }, fit = true) { hide ->
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 18.dp)) {
                GroupTitle(entry.name)
                GlasmioGroupedList {
                    GlasmioListRow(if (offline) "打开阅读" else "下载到本机", showTopSeparator = false, showDisclosure = false,
                        leading = { Symbol(if (offline) "book" else "download", color = ink.accent) },
                        onClick = { hide(); open(entry) })
                    options.forEach { mode ->
                        GlasmioListRow(if (!offline) "删除云端书籍" else mode.label, titleColor = ink.destructive,
                            leading = { Symbol("trash", color = ink.destructive) }, showDisclosure = false,
                            onClick = { hide(); remove(entry, mode) })
                    }
                }
            }
        }
    }
}

/** A single continuous cloud outline over an open book. */
@Composable
private fun CloudBookEmblem(modifier: Modifier) {
    val color = ink.accent
    val outline = remember {
        androidx.compose.ui.graphics.Path().apply {
            moveTo(20f, 59f)
            cubicTo(4f, 53f, 9f, 29f, 29f, 27f)
            cubicTo(35f, 5f, 69f, 5f, 75f, 31f)
            cubicTo(94f, 30f, 97f, 54f, 80f, 59f)
            moveTo(50f, 54f)
            cubicTo(43f, 48f, 30f, 46f, 20f, 48f)
            lineTo(20f, 77f)
            cubicTo(32f, 75f, 43f, 78f, 50f, 84f)
            cubicTo(57f, 78f, 68f, 75f, 80f, 77f)
            lineTo(80f, 48f)
            cubicTo(70f, 46f, 57f, 48f, 50f, 54f)
            lineTo(50f, 84f)
            moveTo(13f, 65f)
            lineTo(13f, 84f)
            cubicTo(24f, 82f, 34f, 83f, 41f, 87f)
            moveTo(87f, 65f)
            lineTo(87f, 84f)
            cubicTo(76f, 82f, 66f, 83f, 59f, 87f)
        }
    }
    Canvas(modifier) {
        with(drawContext.canvas) {
            save()
            scale(size.width / 100f, size.height / 100f)
            drawPath(outline, androidx.compose.ui.graphics.Paint().apply {
                this.color = color
                style = androidx.compose.ui.graphics.PaintingStyle.Stroke
                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
                strokeJoin = androidx.compose.ui.graphics.StrokeJoin.Round
                strokeWidth = 2.9f
            })
            restore()
        }
    }
}
