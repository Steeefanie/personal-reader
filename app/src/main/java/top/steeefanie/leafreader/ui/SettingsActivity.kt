package top.steeefanie.leafreader.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import top.steeefanie.leafreader.ui.PaperPanel as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.isNotEmpty
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.*
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.drive.DriveConnectionActivity
import top.steeefanie.leafreader.storage.*
import kotlin.math.roundToInt

class SettingsActivity:PaperActivity(){
    private val app get()=application as ReaderApplication
    private val updater by lazy { AppUpdate(applicationContext) }
    private lateinit var updateRow: View
    private val installPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (canInstallUpdate()) openInstaller() else {
            updater.apk.delete()
            message("请允许图书安装未知应用后重试")
        }
    }
    private val installUpdate = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        updater.apk.delete()
        if (result.resultCode == Activity.RESULT_FIRST_USER) message("系统安装失败")
    }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val root=column()
        val heading=pageHeader("设置")
        if(!BuildConfig.PHONE_EDITION)root.addView(heading)
        val body=column()
        if(BuildConfig.PHONE_EDITION) {
            body.setBackgroundColor(Color.TRANSPARENT)
            body.pad(PhoneTuning.horizontalInset)
        }
        fun section(title: String): LinearLayout {
            if(!BuildConfig.PHONE_EDITION) {
                if (body.isNotEmpty()) body.addView(rule())
                body.addView(caption(title))
                return body
            }
            body.addView(caption(title).apply{pad(12,12)})
            return column().apply {
                background=paperBackground(context.palette.card,radius=PhoneTuning.cardRadius(24))
                clipToOutline=true
                body.addView(this,LinearLayout.LayoutParams(-1,-2))
            }
        }
        val reading=section("阅读")
        if (BuildConfig.PHONE_EDITION) {
            reading.addView(settingRow(Glyph.TYPE, "默认主题与设置") {
                lifecycleScope.launch {
                    val current = app.settings.readAppearance()
                    showPhoneAppearance("默认主题与设置", current) { value, _ ->
                        app.applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try { app.settings.saveAppearance(value) }
                            catch (_: java.io.IOException) {
                                withContext(Dispatchers.Main) { if (!isDestroyed) message("默认阅读设置保存失败") }
                            }
                        }
                    }
                }
            })
        } else {
            reading.addView(settingRow(Glyph.TYPE, "默认阅读排版", "字号、行距、段距、页边距和字体") {
                lifecycleScope.launch {
                    val current = app.settings.readAppearance()
                    showTypography(current) { value, _ ->
                        app.applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try { app.settings.saveTypography(value.settings) }
                            catch (_: java.io.IOException) {
                                withContext(Dispatchers.Main) { if (!isDestroyed) message("默认排版保存失败") }
                            }
                        }
                    }
                }
            })
        }
        fun displaySwitch(title:String,initial:(ReadingSettings)->Boolean,update:(ReadingSettings,Boolean)->ReadingSettings){
            val control: CompoundButton = if (BuildConfig.PHONE_EDITION) GlassSettingSwitch(this)
            else androidx.appcompat.widget.SwitchCompat(this).apply { minHeight=dp(56);pad(20,8) }
            control.apply {
                text=title;textSize=PaperText.BODY
                isEnabled=false
            }
            reading.addView(control,LinearLayout.LayoutParams(-1,-2))
            lifecycleScope.launch{
                val current=app.settings.read()
                if (control is GlassSettingSwitch) control.restoreChecked(initial(current))
                else control.isChecked=initial(current)
                control.isEnabled=true
                var restoring = false
                var revision = 0
                control.setOnCheckedChangeListener { _, checked ->
                    if (restoring) return@setOnCheckedChangeListener
                    val change = ++revision
                    app.applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try { app.settings.updateDisplay { update(it, checked) } }
                        catch (_: java.io.IOException) {
                            val persisted = try { initial(app.settings.read()) } catch (_: java.io.IOException) { !checked }
                            withContext(Dispatchers.Main) {
                                if (!isDestroyed && revision == change) {
                                    restoring = true
                                    control.isChecked = persisted
                                    restoring = false
                                    message("阅读设置保存失败")
                                }
                            }
                        }
                    }
                }
            }
        }
        displaySwitch("触屏翻页",{it.touchTurnPage},{s,c->s.copy(touchTurnPage=c)})
        if (!BuildConfig.PHONE_EDITION) {
            displaySwitch("阅读时显示页码",{it.showPageNumbers},{s,c->s.copy(showPageNumbers=c)})
        }
        displaySwitch("阅读时显示系统状态栏",{it.showStatusBar},{s,c->s.copy(showStatusBar=c)})
        val cloudSubtitle = if (BuildConfig.PHONE_EDITION) "" else "管理设备、同步状态和账号空间"
        section("云盘").addView(settingRow(Glyph.CLOUD, "连接与账号", cloudSubtitle) {
            startActivity(Intent(this, DriveConnectionActivity::class.java))
        })
        val about=section("关于")
        val version=packageManager.getPackageInfo(packageName,0).versionName.orEmpty()
        val repoUrl="https://github.com/${AppUpdate.REPOSITORY}"
        about.addView(settingRow(Glyph.BOOK,"图书  $version","开源仓库 · github.com/${AppUpdate.REPOSITORY}"){
            runCatching{startActivity(Intent(Intent.ACTION_VIEW,repoUrl.toUri()))}
                .onFailure{message(repoUrl)}
        })
        updateRow = settingRow(Glyph.SYNC, "检查更新") { checkUpdate(version) }
        about.addView(updateRow)
        body.addView(gap(24))
        val scroll=ScrollView(this).apply{
            if (BuildConfig.BUILD_TYPE == "preview") id = R.id.preview_scroll
            if(BuildConfig.PHONE_EDITION)addView(column().apply{
                addView(heading)
                addView(body)
            })
            else addView(body)
        }
        installTabbedRoot(root,scroll,"设置",scroll)
    }

    private fun checkUpdate(version: String) = runUpdate("正在检查更新…") {
        val release = withContext(Dispatchers.IO) { updater.latest(version) }
        lifecycle.withResumed {
            if (release == null) {
                message("已是最新版本（$version）")
            } else {
                AlertDialog.Builder(this).setTitle("发现新版本 ${release.version}")
                    .setMessage("下载完成后，将打开 Android 安装确认页面。")
                    .setPositiveButton("下载并安装") { _, _ ->
                        runUpdate("正在下载更新…") {
                            withContext(Dispatchers.IO) { updater.download(release) }
                            lifecycle.withResumed {
                                if (canInstallUpdate()) {
                                    openInstaller()
                                } else {
                                    installPermission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()))
                                }
                            }
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
    }

    private fun runUpdate(status: String, action: suspend () -> Unit) {
        if (!updateRow.isEnabled) return
        updateRow.isEnabled = false
        val dismissProgress = showTabProgress(status)
        lifecycleScope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                updater.apk.delete()
                val detail = if (failure is IllegalStateException || failure is IllegalArgumentException) failure.message else null
                message(detail ?: "更新失败，请检查网络或系统安装设置后重试")
            } finally {
                dismissProgress()
                updateRow.isEnabled = true
            }
        }
    }

    private fun canInstallUpdate(): Boolean = Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    @Suppress("DEPRECATION")
    private fun openInstaller() {
        val apk = updater.apk
        if (!apk.isFile) { message("更新包已被清除，请重新下载"); return }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.updates", apk)
            installUpdate.launch(Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true))
        } catch (_: ActivityNotFoundException) {
            apk.delete()
            message("此设备未提供系统安装程序")
        } catch (_: SecurityException) {
            apk.delete()
            message("系统阻止了安装，请检查图书的安装权限")
        }
    }
}

internal fun AppCompatActivity.showTypography(
    initial: ReadingAppearance,
    book: BookReadingAppearance? = null,
    save: (ReadingAppearance, BookAppearanceOverrides?) -> Unit,
): AlertDialog {
    val app = application as ReaderApplication
    val editor = AppearanceEditor(initial, book, save)
    val previewReadingPage = book != null
    // Resolving the font before the catalog loads may return a fallback. Keep the stored ID.
    var selected = app.fonts.resolve(initial.settings.font)
    lateinit var undo: Button
    fun change(next: ReadingSettings) {
        editor.select(editor.current.copy(settings = next))
        undo.isEnabled = editor.canReset
    }
    val content = column().apply { pad(20, if (previewReadingPage) 4 else 8) }
    val stepHeight = dp(if (previewReadingPage) 48 else 56)
    val controls = mutableListOf<Pair<DiscreteSettingBar,(ReadingSettings)->Double>>()
    val weightButtons = mutableListOf<View>()
    fun stepper(title:String,values:List<Double>,getter:(ReadingSettings)->Double,left:String,right:String,
                format:(Double)->String,onChange:ReadingSettings.(Double)->ReadingSettings):DiscreteSettingBar {
        val bar = DiscreteSettingBar(this,title,values,getter(initial.settings),left,right,format) {
            change(editor.current.settings.onChange(it))
        }
        controls += bar to getter
        content.addView(row().apply {
            fun stepButton(glyph:Glyph,description:String,delta:Int) = iconButton(glyph,description) { bar.step(delta) }.apply {
                background = android.graphics.drawable.InsetDrawable(
                    paperBackground(android.graphics.Color.WHITE,Paper.INK,24),dp(6))
                setPadding(dp(15),dp(15),dp(15),dp(15))
                minimumWidth=dp(48);minimumHeight=dp(48)
                layoutParams=LinearLayout.LayoutParams(dp(48),dp(48))
                if(title=="字重")weightButtons+=this
            }
            addView(stepButton(Glyph.MINUS,"减小$title",-1))
            addView(bar,LinearLayout.LayoutParams(0,minOf(dp(52), stepHeight),1f)
                .apply { leftMargin=dp(6);rightMargin=dp(6) })
            addView(stepButton(Glyph.PLUS,"增大$title",1))
        },LinearLayout.LayoutParams(-1,stepHeight))
        return bar
    }
    stepper("字号",TypographyOptions.sizes,{it.fontSize},"小","大",{it.toInt().toString()}) { copy(fontSize=it) }
    val weight = stepper("字重",selected.weights.map { it/400.0 },{it.fontWeight},"细","粗",
        {if(selected.generic)"默认" else (it*400).roundToInt().toString()}) { copy(fontWeight=it) }
    stepper("行距",TypographyOptions.lines,{it.lineHeight},"紧","松",{"行距"}) { copy(lineHeight=it) }
    stepper("段距",TypographyOptions.paragraphs,{it.paragraphSpacing},"紧","松",{"段距"}) { copy(paragraphSpacing=it) }
    stepper("边距",TypographyOptions.margins,{it.margins},"小","大",{"边距"}) { copy(margins=it) }
    val currentFont = label("正在读取本机字体…",PaperText.BODY).strong().apply { pad(4,8) }
    val detail = label("",PaperText.DETAIL).apply { pad(4,4);setTextColor(context.palette.secondary) }
    fun updateWeight() {
        weight.setOptions(selected.weights.map { it/400.0 },editor.current.settings.fontWeight)
        weightButtons.forEach { it.isEnabled=selected.weights.size>1 }
        currentFont.text = getString(R.string.current_font_name, selected.name)
        detail.text=when {
            selected.generic -> "使用设备默认字体和字重"
            selected.weights.size==1 -> "此字体提供 ${selected.weights.single()} 一个字重"
            else -> "可用字重：${selected.weights.joinToString("、")}"
        }
    }
    var families = emptyList<top.steeefanie.leafreader.reader.fonts.DeviceFontFamily>()
    val choose = button("选择本机字体") {
        showFontPicker(families,selected.id,editor.current.settings.fontWeight) { family ->
            selected=family
            val value = editor.current.settings
            change(value.copy(font=selected.id,fontWeight=selected.nearest(value.fontWeight*400)/400.0))
            updateWeight()
        }
    }.apply { isEnabled=false }
    if (previewReadingPage) {
        currentFont.pad(4, 2)
        detail.pad(4, 2)
        choose.pad(8, 6)
        val description = column().apply { addView(currentFont); addView(detail) }
        content.addView(object : LinearLayout(this) {
            init {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(description, LayoutParams(0, -2, 1f))
                addView(choose, LayoutParams(-2, -2))
            }
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // Fit both columns at their natural widths, also after the font catalog loads.
                val natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                description.measure(natural, natural)
                choose.measure(natural, natural)
                val stacked = description.measuredWidth + choose.measuredWidth + context.dp(8) > MeasureSpec.getSize(widthMeasureSpec)
                if (stacked != (orientation == VERTICAL)) {
                    orientation = if (stacked) VERTICAL else HORIZONTAL
                    val params = description.layoutParams as LayoutParams
                    params.width = if (stacked) LayoutParams.MATCH_PARENT else 0
                    params.weight = if (stacked) 0f else 1f
                    choose.layoutParams.width = if (stacked) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }, LinearLayout.LayoutParams(-1, -2))
    } else {
        content.addView(currentFont)
        content.addView(detail)
        content.addView(choose,LinearLayout.LayoutParams(-1,-2))
    }
    undo=button(editor.resetLabel) {
        editor.reset()
        val restored = editor.current.settings
        selected=app.fonts.resolve(restored.font)
        controls.forEach { (bar,getter) -> bar.setValue(getter(restored)) }
        if (families.isNotEmpty()) updateWeight()
        undo.isEnabled = editor.canReset
    }.apply {
        isEnabled = editor.canReset
        val height = dp(48)
        minHeight=height;minimumHeight=height;pad(12,6)
        background=paperBackground(android.graphics.Color.WHITE,Paper.line)
    }
    // Only the font and its weight depend on discovery. All other edits keep the stored font.
    weight.isEnabled = false
    weightButtons.forEach { it.isEnabled = false }
    val dialog=AlertDialog.Builder(this).setTitle("字体设置").setHeaderAction(undo)
        .setView(if (previewReadingPage) content else ScrollView(this).apply { addView(content) })
        .apply {
            if (previewReadingPage) keepReadingPreview()
            else if(resources.configuration.fontScale>=1.5f || resources.configuration.screenWidthDp<400)fullScreen()
        }
        .show()
    val load=lifecycleScope.launch {
        families=app.fonts.families()
        if(!dialog.isShowing)return@launch
        selected=app.fonts.resolve(editor.current.settings.font)
        updateWeight()
        choose.isEnabled = families.isNotEmpty()
    }
    dialog.window?.decorView?.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view:View) = Unit
        override fun onViewDetachedFromWindow(view:View) { load.cancel();view.removeOnAttachStateChangeListener(this) }
    })
    return dialog
}
