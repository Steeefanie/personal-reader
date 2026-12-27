package top.steeefanie.leafreader.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.library.LibraryActivity
import top.steeefanie.leafreader.storage.ReadingSettings

@Composable
private fun SettingsIcon(name: String) {
    Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
        Symbol(name, size = 23, color = ink.content.copy(alpha = .78f))
    }
}

@Composable
private fun ReadingSwitch(
    title: String,
    icon: String,
    checked: Boolean,
    enabled: Boolean,
    label: String = title,
    onChange: (Boolean) -> Unit,
) {
    GlasmioPreferenceEntry(
        title = { Text(title, fontSize = 17.sp, color = ink.content) },
        icon = { SettingsIcon(icon) },
        trailingContent = {
            GlasmioSwitch(
                checked = checked, enabled = enabled, onCheckedChange = onChange,
                onTintColor = ink.accent,
                modifier = Modifier.semantics { contentDescription = label },
            )
        },
        onClick = { onChange(!checked) },
        isEnabled = enabled,
    )
}

@Composable
internal fun SettingsPage(host: LibraryActivity, scroll: LazyListState, bottom: Dp, appearance: Int, theme: (Int) -> Unit) {
    val app = readerApp
    var about by remember { mutableStateOf(false) }
    val config = LocalDensity.current
    val compactLabel = windowSize.width.value / config.fontScale < 311
    var display by remember { mutableStateOf<ReadingSettings?>(null) }
    LaunchedEffect(app) { display = app.settings.read() }
    fun save(transform: (ReadingSettings) -> ReadingSettings) {
        val previous = display ?: return
        val next = transform(previous)
        display = next
        app.applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { app.settings.updateDisplay(transform) }
            catch (e: java.io.IOException) {
                withContext(Dispatchers.Main) {
                    if (display == next) display = previous
                    host.message("未能保存阅读设置")
                }
            }
        }
    }
    val version = BuildConfig.VERSION_NAME
    fun visit(url: String) {
        runCatching { host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { host.message("没有可用的浏览器") }
    }
    LibraryPage(title = "设置", listState = scroll, bottomPadding = bottom) {
        item("reading") {
            LibrarySection("阅读", first = true, grouped = true)
            GlasmioGroupedList {
                GlasmioListRow("默认主题与设置", leading = { SettingsIcon("type") },
                    showTopSeparator = false, onClick = {
                        host.task("读取设置…") { host.appearance = app.settings.readAppearance() }
                    })
                ReadingSwitch("触屏翻页", "touch", checked = display?.touchTurnPage ?: true,
                    enabled = display != null) { on -> save { it.copy(touchTurnPage = on) } }
                ReadingSwitch(if (compactLabel) "显示状态栏" else "阅读时显示状态栏", "display",
                    checked = display?.showStatusBar ?: true, enabled = display != null, label = "阅读时显示状态栏"
                ) { on -> save { it.copy(showStatusBar = on) } }
            }
        }
        item("style") {
            LibrarySection("应用外观", grouped = true)
            GlasmioSegmentedControl(items = listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色"),
                selected = appearance, onSelected = theme, modifier = Modifier.fillMaxWidth(), height = 38.dp)
        }
        item("account") {
            LibrarySection("云盘", grouped = true)
            GlasmioGroupedList {
                GlasmioListRow("连接与账号", leading = { SettingsIcon("cloud") },
                    showTopSeparator = false, onClick = { host.account = true })
            }
        }
        item("about") {
            LibrarySection("其他", grouped = true)
            GlasmioGroupedList {
                GlasmioListRow("关于图书", detail = version, leading = { SettingsIcon("info") },
                    showTopSeparator = false, onClick = { about = true })
                GlasmioListRow("检查更新", leading = { SettingsIcon("sync") },
                    onClick = { host.updates.check(version) })
            }
        }
    }
    if (about) Sheet("关于图书", dismiss = { about = false }, fit = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            .padding(top = 6.dp, bottom = 24.dp)) {
            Text("版本 $version", style = IosTypography.subheadline, color = ink.secondaryContent,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp))
            GlasmioGroupedList {
                GlasmioListRow("项目主页", leading = { SettingsIcon("book") }, showTopSeparator = false,
                    onClick = { visit("https://github.com/${AppUpdate.REPOSITORY}") })
            }
            GroupTitle("开源许可")
            GlasmioGroupedList {
                GlasmioListRow("Glasmio", detail = "0.1.7 · Apache 2.0", showTopSeparator = false,
                    onClick = { visit("https://github.com/NEORUAA/Glasmio") })
            }
        }
    }
}
