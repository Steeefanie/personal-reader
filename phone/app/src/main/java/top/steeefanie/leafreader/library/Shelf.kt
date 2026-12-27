package top.steeefanie.leafreader.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.steeefanie.leafreader.ui.*

internal fun shelfItems(source: List<LibraryItem>, sort: Int, query: String = ""): List<LibraryItem> {
    val term = query.trim()
    val results = if (term.isBlank()) source else source.filter {
        it.book.title.contains(term, true) || it.metadata?.author?.contains(term, true) == true
    }
    return when (sort) {
        1 -> results.sortedBy { it.book.title.lowercase() }
        2 -> results.sortedByDescending { it.book.importedAt }
        else -> results.sortedWith(compareByDescending<LibraryItem> { it.book.lastRead }.thenByDescending { it.book.importedAt })
    }
}

private val covers = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

@Composable
internal fun Cover(item: LibraryItem, modifier: Modifier, small: Boolean = false) {
    val app = readerApp
    val key = item.book.hash
    val file = item.metadata?.coverName.orEmpty()
    val bitmap by produceState(covers.get(key), key, file) {
        value = covers.get(key)
        if (value == null) {
            app.presentation.ensure(item.book)
            value = withContext(Dispatchers.IO) {
                val image = File(app.presentation.covers, file.ifBlank { "$key.png" })
                if (!image.isFile) null else BitmapFactory.decodeFile(image.path)?.also { covers.put(key, it) }
            }
        }
    }
    val radius = RoundedCornerShape(if (small) 4.dp else 6.dp)
    val color = listOf(Color(0xFF475C74), Color(0xFF8C5446), Color(0xFF41665F), Color(0xFF685B79))[(key.hashCode() and 3)]
    Box(modifier.shadow(if (small) 2.dp else 4.dp, radius, ambientColor = Color.Black.copy(.30f),
        spotColor = Color.Black.copy(.35f)).clip(radius).background(color).drawWithContent {
        drawContent()
        drawRect(Brush.horizontalGradient(0f to Color.Black.copy(.16f), .018f to Color.White.copy(.12f),
            .039f to Color.Black.copy(.08f), .055f to Color.Transparent, 1f to Color.Transparent))
    }) {
        val current = bitmap
        if (current != null) {
            Image(current.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else Column(Modifier.fillMaxSize().padding(if (small) 6.dp else 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(item.book.title, color = Color.White, fontWeight = FontWeight.SemiBold,
                fontSize = if (small) 10.sp else 15.sp, maxLines = if (small) 3 else 4, overflow = TextOverflow.Ellipsis)
            Text(item.book.format.uppercase(), color = Color.White.copy(.78f), fontSize = if (small) 8.sp else 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun Modifier.bookPress(label: String, click: () -> Unit, hold: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val amount by animateFloatAsState(if (down) .956f else 1f,
        spring(stiffness = 540f, dampingRatio = .76f), label = "book press")
    return this.graphicsLayer { scaleX = amount; scaleY = amount }.combinedClickable(
        interactionSource = source, indication = null, role = Role.Button,
        onClickLabel = "阅读《$label》", onLongClickLabel = "书籍操作", onClick = click, onLongClick = hold)
}

@Composable
private fun Mark(item: LibraryItem) {
    if (item.cloud != CloudMark.NONE) {
        val synced = item.cloud == CloudMark.SYNCED
        Symbol(if (synced) "cloud.fill" else "cloud", if (synced) "已同步" else "待上传", 15, ink.secondaryContent)
    }
}

private val LibraryItem.shelfProgress: String
    get() = progressLabel.let { if (it == "已读 0%") "刚开始" else it }

@Composable
private fun BookTile(item: LibraryItem, modifier: Modifier, recent: Boolean, open: () -> Unit, menu: () -> Unit) {
    Column(modifier.bookPress(item.book.title, open, menu)) {
        Cover(item, Modifier.fillMaxWidth().aspectRatio(.702f))
        Row(Modifier.fillMaxWidth().padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.book.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ink.content)
            Mark(item)
        }
        if (item.progress != null) {
            if (recent) Text("续读 · " + item.shelfProgress, color = ink.accent,
                fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 19.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            else Caption(item.shelfProgress)
        }
    }
}

@Composable
internal fun BookRow(item: LibraryItem, showMenu: Boolean, modifier: Modifier = Modifier, recent: Boolean = false, more: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Cover(item, Modifier.width(57.dp).aspectRatio(.702f), small = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.book.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, color = ink.content)
            item.metadata?.author?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = ink.secondaryContent, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (recent) Text("续读 · " + item.book.format.uppercase() + " · " + item.shelfProgress,
                    color = ink.accent, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 19.sp)
                else Caption(item.book.format.uppercase() + " · " + item.shelfProgress)
                Mark(item)
            }
        }
        if (showMenu) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = more),
                contentAlignment = Alignment.Center) {
                Symbol("more", "${item.book.title}的操作", color = ink.secondaryContent)
            }
        }
    }
}

@Composable
private fun ShelfLine(host: LibraryActivity, owner: String, item: LibraryItem, recent: Boolean = false) {
    val menu = { host.bookOptions(item, owner) }
    Column {
        BookRow(item, true, Modifier.bookPress(item.book.title, { host.openBook(item.book.hash, owner) }, menu), recent = recent, more = menu)
        Box(Modifier.fillMaxWidth().padding(start = 71.dp).height(.5.dp).background(ink.separator))
    }
}

@Composable
internal fun ShelfPage(host: LibraryActivity, library: LibrarySnapshot, state: LazyListState, bottom: Dp) {
    val scope = rememberCoroutineScope()
    val rows = remember(library, host.sort) { shelfItems(library.items, host.sort) }
    val cfg = LocalDensity.current
    val wide = windowSize.width.value.toInt() >= 600
    val columns = when {
        !host.grid -> if (wide) 2 else 1
        windowSize.width.value.toInt() <= 330 || cfg.fontScale > 1.32f -> 2
        else -> (windowSize.width.value.toInt() / 122).coerceIn(3, 7)
    }
    val grouped = remember(rows, columns) { rows.chunked(columns) }
    val recentHash = remember(rows) {
        rows.asSequence().filter { it.progress != null }
            .maxByOrNull { maxOf(it.book.lastRead, it.progress?.updatedAt ?: 0L) }?.book?.hash
    }
    val options = listOf("最近阅读", "书名", "最近导入")
    LibraryPage(title = "书库", listState = state, bottomPadding = bottom,
        actions = {
            Action("plus", "导入书籍", enabled = host.status == null) { host.importBooks() }
            PopMenu(options.mapIndexed { i, label -> Option(label, checked = i == host.sort) {
                host.selectSort(i); scope.launch { state.animateScrollToItem(0) }
            } }) { open -> Action("sort", "书籍排序", onClick = open) }
        }) {
        item("layout") {
            LibrarySection("全部书籍 · ${rows.size} 本", first = true) {
                GlasmioSegmentedControl(items = listOf(true to "宫格视图", false to "列表视图"), selected = host.grid,
                    onSelected = { host.selectGrid(it); scope.launch { state.scrollToItem(0) } },
                    modifier = Modifier.width(102.dp), height = 34.dp) { grid, selected ->
                    Symbol(if (grid) "grid" else "list", null,
                        21, if (selected) ink.content else ink.secondaryContent)
                }
            }
        }
        if (grouped.isEmpty()) item("empty") {
            EmptyContent("book", "从一本书开始", "点击右上角 ＋ 导入 EPUB 或 PDF", "导入书籍") { host.importBooks() }
        }
        items(grouped, key = { it.first().book.hash }) { group ->
            Row(Modifier.fillMaxWidth().animateItem().padding(bottom = if (host.grid) 20.dp else 6.dp), horizontalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 16.dp)) {
                repeat(columns) { col ->
                    val item = group.getOrNull(col)
                    if (item == null) Spacer(Modifier.weight(1f))
                    else key(item.book.hash) {
                        if (host.grid) BookTile(item, Modifier.weight(1f), item.book.hash == recentHash,
                            { host.openBook(item.book.hash, library.owner) }, { host.bookOptions(item, library.owner) })
                        else Box(Modifier.weight(1f)) { ShelfLine(host, library.owner, item, item.book.hash == recentHash) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchResults(host: LibraryActivity, library: LibrarySnapshot, term: String, padding: PaddingValues) {
    val list = remember(library, host.sort, term) { shelfItems(library.items, host.sort, term) }
    val last by rememberUpdatedState(library)
    LaunchedEffect(library.owner) {
        val seen = hashSetOf<String>()
        snapshotFlow { last.items }.collect { rows ->
            rows.filter { it.metadata == null && seen.add(it.book.hash) }.forEach { host.app.presentation.ensureAuthor(it.book) }
        }
    }
    LazyColumn(Modifier.fillMaxSize().background(ink.groupedBackground).padding(horizontal = 20.dp),
        contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { GroupTitle("搜索结果 · ${list.size} 本") }
        if (list.isEmpty()) item { EmptyContent("search", "没有找到书籍", "换一个书名或作者试试。") }
        items(list, key = { it.book.hash }) { ShelfLine(host, library.owner, it) }
    }
}
