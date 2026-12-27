package top.steeefanie.leafreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.ReaderApplication

internal val windowSize: DpSize @Composable get() = androidx.compose.ui.platform.LocalWindowInfo.current.containerDpSize
internal val ink: GlassColors @Composable get() = GlasmioTheme.colors
internal val readerApp: ReaderApplication @Composable get() = LocalContext.current.applicationContext as ReaderApplication

@Composable
internal fun Symbol(key: String, label: String? = null, size: Int = 22, color: Color = ink.content) {
    SfIcon(key, label, tint = color, size = size.dp)
}

@Composable
internal fun Action(key: String, label: String, enabled: Boolean = true, active: Boolean = false, onClick: () -> Unit) {
    GlasmioIconButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label; role = Role.Button }) {
        Symbol(key, null, 22, if (active) ink.accent else if (enabled) ink.content else ink.tertiaryContent)
    }
}

@Composable
internal fun Command(label: String, modifier: Modifier = Modifier, prominent: Boolean = false,
                     enabled: Boolean = true, icon: String? = null, onClick: () -> Unit) {
    GlasmioButton(onClick = onClick, modifier = modifier, enabled = enabled,
        emphasis = if (prominent) GlassEmphasis.Prominent else GlassEmphasis.Regular) {
        val textColor = when { !enabled -> ink.tertiaryContent; prominent -> Color.White; else -> ink.accent }
        if (icon != null) {
            Symbol(icon, size = 18, color = textColor)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, fontSize = 16.sp, color = textColor, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 13.sp, lineHeight = 19.sp, color = ink.secondaryContent)
}

@Composable
internal fun GroupTitle(text: String) {
    Text(text, Modifier.padding(start = 17.dp, top = 13.dp, bottom = 7.dp),
        fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ink.secondaryContent)
}

@Composable
internal fun TileIcon(name: String, color: Color) {
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(color), contentAlignment = Alignment.Center) {
        Symbol(name, size = 20, color = Color.White)
    }
}

internal data class Option(val label: String, val icon: String? = null, val dangerous: Boolean = false,
                           val checked: Boolean? = null, val enabled: Boolean = true, val perform: () -> Unit)

@Composable
internal fun PopMenu(items: List<Option>, anchor: @Composable (() -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    GlasmioMenu(expanded = open, onExpandedChange = { open = it }, itemCount = items.size, anchor = anchor,
        reserveCheckmarkSpace = items.any { it.checked != null }, menuWidth = 206.dp) { _, dismiss ->
        items.forEach { item ->
            GlasmioMenuItem(title = item.label, onClick = { dismiss(); item.perform() },
                checked = item.checked, enabled = item.enabled, systemName = item.icon, destructive = item.dangerous)
        }
    }
}

internal data class Prompt(val title: String, val message: String? = null, val actions: List<Option> = emptyList(),
                           val cancel: String? = null, val onCancel: () -> Unit = {})

@Composable
internal fun Notice(value: Prompt?, clear: () -> Unit) {
    var retained by remember { mutableStateOf<Prompt?>(null) }
    // The alert owns the exit transition. Retain the model until that window is gone.
    LaunchedEffect(value) {
        if (value == null) delay(540)
        retained = value
    }
    val prompt = value ?: retained ?: return
    key(prompt) {
        val actions = prompt.actions
        val cancel = prompt.cancel ?: if (actions.isEmpty()) "好" else "取消"
        val buttons = actions.map { option ->
            GlasmioAlertButtonSpec(option.label, { if (value != null) { clear(); option.perform() } },
                if (option.dangerous) GlasmioAlertButtonRole.Destructive else GlasmioAlertButtonRole.Default, option.enabled)
        }
        val close = { if (value != null) { clear(); value.onCancel() } }
        val closeButton = GlasmioAlertButtonSpec(cancel, close,
            if (actions.isEmpty()) GlasmioAlertButtonRole.Default else GlasmioAlertButtonRole.Cancel)
        val stacked = buttons.size > 1 || actions.any { it.label.length > 5 }
        GlasmioAlertDialog(onDismissRequest = close, title = prompt.title, message = prompt.message, visible = value != null,
            buttons = if (stacked) buttons + closeButton else listOf(closeButton) + buttons,
            buttonLayout = if (stacked) GlasmioAlertButtonLayout.Stacked else GlasmioAlertButtonLayout.SideBySide)
    }
}

@Composable
internal fun Sheet(title: String, dismiss: () -> Unit, medium: Boolean = false, fit: Boolean = false,
                   back: (() -> Unit)? = null, action: (@Composable RowScope.() -> Unit)? = null,
                   content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val state = io.github.neoruaa.glasmio.ui.rememberGlasmioSheetState(skipPartiallyExpanded = !medium)
    val scope = rememberCoroutineScope()
    val hide: () -> Unit = { scope.launch { state.hide() } }
    GlasmioBottomSheet(onDismissRequest = dismiss, sheetState = state, skipPartiallyExpanded = !medium,
        fitContent = fit, title = title, topBar = {
            GlasmioSheetTopToolbar(title, navigation = when {
                back != null -> { { SheetAction("back", "返回", onClick = back) } }
                action != null -> { { Row(content = action) } }
                else -> null
            }) {
                if (back != null) action?.invoke(this)
                SheetAction("close", "关闭", onClick = hide)
            }
        }) {
        if (back != null) BackHandler(onBack = back)
        // Our search, tab and live-typography headers stay fixed above their scrolling panes.
        val insets = LocalGlasmioSheetContentPadding.current
        val body: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().padding(insets)) { content(hide) }
        }
        // Full sheets own their material. Short action sheets keep the page visible behind them.
        if (fit) body() else GlasmioBackdropHost(sampledColor = ink.groupedBackground,
            modifier = Modifier.fillMaxSize()) { body() }
    }
}

@Composable
internal fun SheetAction(icon: String, label: String, enabled: Boolean = true, accent: Boolean = false, onClick: () -> Unit) {
    GlasmioSheetToolbarButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label; role = Role.Button }) {
        Symbol(icon, size = 21, color = if (!enabled) ink.tertiaryContent else if (accent) ink.accent else ink.content)
    }
}

@Composable
internal fun EmptyContent(name: String, title: String, message: String, button: String? = null, click: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Symbol(name, size = 64, color = ink.secondaryContent)
        Spacer(Modifier.height(15.dp))
        Text(title, color = ink.content, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        if (message.isNotBlank()) Text(message, color = ink.secondaryContent, fontSize = 15.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 7.dp, bottom = 18.dp))
        if (button != null) Command(button, prominent = true, onClick = click)
    }
}

@Composable
internal fun GlassStatus(message: String, modifier: Modifier = Modifier) {
    GlassSurface(modifier = modifier) {
        Text(message, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            color = ink.content, modifier = Modifier.padding(horizontal = 21.dp, vertical = 13.dp))
    }
}

internal suspend inline fun attempt(crossinline failed: (Throwable) -> Unit, body: () -> Unit) {
    try { body() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
}
