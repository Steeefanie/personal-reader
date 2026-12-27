package top.steeefanie.leafreader.drive

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.core.graphics.createBitmap
import io.github.neoruaa.glasmio.core.*
import io.github.neoruaa.glasmio.glass.*
import io.github.neoruaa.glasmio.icons.*
import io.github.neoruaa.glasmio.preference.*
import io.github.neoruaa.glasmio.scaffold.*
import io.github.neoruaa.glasmio.ui.*
import io.nayuki.qrcodegen.QrCode
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.ui.*

@Composable
internal fun ConnectionSheet(model: DriveModel, dismiss: () -> Unit) {
    val app = model.app
    val context = LocalContext.current
    val current = model.connection
    var address by remember(current?.id) { mutableStateOf(current?.baseUrl?.removePrefix("https://").orEmpty()) }
    var notice by remember { mutableStateOf<Prompt?>(null) }
    var alert by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var awaiting by remember { mutableStateOf<BindingRequest?>(null) }
    var code by remember { mutableStateOf<Bitmap?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> Unit) {
        if (work?.isActive == true) return
        work = scope.launch {
            busy = true
            alert = null
            try { attempt({ alert = driveMessage(it) }) { action() } }
            finally { code = null; awaiting = null; busy = false }
        }
    }
    fun bind(focus: androidx.compose.ui.focus.FocusManager) {
        focus.clearFocus()
        if (address.isBlank()) { alert = "请输入云盘域名"; return }
        run {
            val client = DriveClient(address.trim())
            val binding = client.createBinding(BuildConfig.VERSION_NAME)
            code = withContext(Dispatchers.Default) {
                val qr = QrCode.encodeText(binding.verificationUrl, QrCode.Ecc.MEDIUM)
                val scale = maxOf(2, 480 / (qr.size + 8))
                val side = (qr.size + 8) * scale
                createBitmap(side, side).apply {
                    val pixels = IntArray(side * side) { i ->
                        if (qr.getModule(i % side / scale - 4, i / side / scale - 4))
                            android.graphics.Color.BLACK else android.graphics.Color.WHITE
                    }
                    setPixels(pixels, 0, side, 0, 0, side, side)
                }
            }
            awaiting = binding
            val expires = SystemClock.elapsedRealtime() + binding.expiresIn * 1000L
            var interval = binding.interval.coerceAtLeast(1)
            while (SystemClock.elapsedRealtime() < expires) {
                delay(minOf(interval * 1000L, (expires - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
                if (SystemClock.elapsedRealtime() >= expires) break
                val result = try { client.poll(binding) }
                catch (e: DriveException) {
                    if (e.status == 429) {
                        interval = maxOf(interval, ((e.retryAfterMillis + 999) / 1000).toInt().coerceAtLeast(5))
                        continue
                    }
                    if (e.status >= 500) { interval = (interval * 2).coerceAtMost(30); continue }
                    throw e
                } catch (_: java.io.IOException) { interval = (interval * 2).coerceAtMost(30); continue }
                when (result.status) {
                    "pending" -> interval = result.interval.coerceAtLeast(1)
                    "slow_down" -> interval = maxOf(interval + 5, result.interval).coerceAtMost(300)
                    "approved" -> {
                        val connection = withContext(Dispatchers.IO) { app.drive.bind(client.origin, result) }
                        code = null
                        awaiting = null
                        model.reload()
                        app.repository.adoptLocal(connection.ownerKey)
                        model.refresh()
                        return@run
                    }
                    else -> {
                        alert = when (result.status) {
                            "denied" -> "授权已被拒绝"
                            "expired" -> "二维码已过期，请重新生成"
                            else -> "授权结果已被领取，请重新绑定"
                        }
                        return@run
                    }
                }
            }
            alert = "二维码已过期，请重新生成"
        }
    }
    fun unbind(local: Boolean) {
        run { app.drive.revoke(localOnly = local); model.reload(); address = "" }
    }
    fun confirm() {
        notice = Prompt("解除当前设备绑定？", "将向云盘撤销本设备的授权并清除本机凭证。本机已有的书籍和阅读进度继续保留。",
            listOf(Option("撤销并解除", dangerous = true) { unbind(false) },
                Option("仅本机忘记") {
                    notice = Prompt("仅清除本机凭证？", "云盘上的设备权限仍然有效。请到云盘安全页撤销旧设备。",
                        listOf(Option("清除", dangerous = true) { unbind(true) }))
                }))
    }
    val stop: (() -> Unit)? = if (awaiting == null) null else { { work?.cancel() } }
    Sheet(if (awaiting == null) "连接与账号" else "扫码绑定设备", dismiss = { work?.cancel(); dismiss() }, back = stop, fit = true) {
        val focus = LocalFocusManager.current
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
            .padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val binding = awaiting
            if (binding == null) {
                if (current != null) {
                    GlasmioGroupedList {
                        GlasmioListRow(current.userName, subtitle = current.deviceName, detail = current.label,
                            leading = { TileIcon("person", ink.accent) }, showTopSeparator = false)
                        GlasmioListRow("最近同步", detail = if (current.lastSync == 0L) "尚未同步"
                            else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(current.lastSync)))
                        GlasmioListRow("待同步", detail = "${model.pending} 项")
                    }
                } else {
                    Spacer(Modifier.height(24.dp))
                    Symbol("cloud", size = 65, color = ink.accent)
                    Spacer(Modifier.height(22.dp))
                }
                Column(Modifier.fillMaxWidth()) {
                    GroupTitle("云盘地址")
                    GlasmioGroupedList {
                        Row(Modifier.fillMaxWidth().padding(start = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("https://", fontSize = 16.sp, color = ink.secondaryContent)
                        GlasmioTextField(address, { address = it.trim().removePrefix("https://"); alert = null },
                            modifier = Modifier.weight(1f).semantics { contentDescription = "云盘域名" },
                            placeholder = "你的云盘域名", enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { bind(focus) }))
                        }
                    }
                    Caption("使用兼容阅读器接口的 HTTPS 地址，扫码后在云盘端授权。", Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                }
                alert?.let { Text(it, color = ink.destructive, fontSize = 14.sp, modifier = Modifier.padding(10.dp)) }
                Command(if (busy) "正在处理…" else if (current == null) "扫码连接" else "重新绑定设备",
                    modifier = Modifier.fillMaxWidth().padding(top = 9.dp), enabled = !busy, prominent = true) { bind(focus) }
                if (current != null) {
                    Spacer(Modifier.height(18.dp))
                    GlasmioButton(onClick = ::confirm, enabled = !busy, destructive = true) { Text("解除设备绑定", color = ink.destructive) }
                }
            } else {
                code?.let { Image(it.asImageBitmap(), "设备绑定二维码", Modifier.size(267.dp)) }
                Text("核对码　${binding.confirmationCode}", color = ink.content, fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                Caption("请在云盘端核对设备和权限。", Modifier.padding(vertical = 13.dp))
                Command("在本机浏览器授权", prominent = true) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(binding.verificationUrl))) }
                        .onFailure { notice = Prompt("无法打开浏览器", "请在其他设备扫码完成授权。") }
                }
            }
        }
        Notice(notice) { notice = null }
    }
}
