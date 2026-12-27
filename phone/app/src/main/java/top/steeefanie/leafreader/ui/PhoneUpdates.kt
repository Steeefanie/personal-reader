package top.steeefanie.leafreader.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.withResumed
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.steeefanie.leafreader.library.LibraryActivity

internal class PhoneUpdates(private val host: LibraryActivity) {
    private val updater by lazy { AppUpdate(host.applicationContext) }
    private val permission = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (host.packageManager.canRequestPackageInstalls()) install() else {
            updater.apk.delete()
            host.message("请允许图书安装未知应用后重试")
        }
    }
    private val installer = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        updater.apk.delete()
        if (result.resultCode == Activity.RESULT_FIRST_USER) host.message("系统安装失败")
    }

    private suspend fun <T> updateRequest(request: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            request()
        } catch (error: IOException) {
            throw IllegalStateException("更新失败，请检查网络或系统安装设置后重试", error)
        }
    }

    fun check(version: String) = host.task("正在检查更新…") {
        val release = updateRequest { updater.latest(version) }
        host.lifecycle.withResumed {
            host.dialog = if (release == null) Prompt("已是最新版本", "标准版 $version")
            else Prompt("发现新版本 ${release.version}", "下载完成后，将打开 Android 安装确认页面。",
                listOf(Option("下载并安装") { download(release) }))
        }
    }

    private fun download(release: AppUpdate.Release) = host.task("正在下载更新…") {
        updateRequest { updater.download(release) }
        host.lifecycle.withResumed {
            if (host.packageManager.canRequestPackageInstalls()) install() else {
                try {
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${host.packageName}".toUri()))
                } catch (_: ActivityNotFoundException) {
                    updater.apk.delete()
                    host.message("请允许图书安装未知应用后重试")
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun install() {
        val apk = updater.apk
        if (!apk.isFile) {
            host.message("更新包已被清除，请重新下载")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(host, "${host.packageName}.updates", apk)
            installer.launch(Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true))
        } catch (_: ActivityNotFoundException) {
            apk.delete()
            host.message("此设备未提供系统安装程序")
        } catch (_: SecurityException) {
            apk.delete()
            host.message("系统拒绝安装，请检查安装权限")
        }
    }
}
