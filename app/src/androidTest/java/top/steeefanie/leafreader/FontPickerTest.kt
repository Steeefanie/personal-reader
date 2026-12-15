package top.steeefanie.leafreader

import android.content.Intent
import android.graphics.*
import android.os.SystemClock
import android.view.*
import android.widget.*
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.steeefanie.leafreader.reader.epub.EpubTypesetter
import top.steeefanie.leafreader.reader.epub.NativeEpubView
import top.steeefanie.leafreader.reader.fonts.*
import top.steeefanie.leafreader.storage.ReadingAppearance
import top.steeefanie.leafreader.storage.ReadingSettings
import top.steeefanie.leafreader.storage.ReadingTheme
import top.steeefanie.leafreader.storage.TypographyOptions
import top.steeefanie.leafreader.ui.*
import java.io.File

class FontPickerTest {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app get()=ins.targetContext.applicationContext as ReaderApplication
    private fun all(view:View):List<View> = listOf(view)+if(view is ViewGroup)(0 until view.childCount).flatMap { all(view.getChildAt(it)) }else emptyList()
    private suspend fun waitUntil(expectation: String, condition: () -> Boolean) {
        val observed = withTimeoutOrNull(15_000) {
            while (true) {
                var ready = false
                ins.runOnMainSync { ready = condition() }
                if (ready) break
                delay(100)
            }
            true
        }
        assertTrue(expectation, observed == true)
    }
    private fun screenshot(name:String) {
        ins.waitForIdleSync();SystemClock.sleep(100)
        val bitmap=checkNotNull(ins.uiAutomation.takeScreenshot())
        File(app.cacheDir,"v053-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
    }
    private fun dividerInk(button:View):Int {
        val capsule=button.parent as View
        // At mdpi the 1.25 px divider is antialiased over two pixels.
        val scale = 4
        val bitmap=Bitmap.createBitmap(capsule.width*scale,capsule.height*scale,Bitmap.Config.ARGB_8888)
        return try {
            capsule.draw(Canvas(bitmap).apply { scale(scale.toFloat(), scale.toFloat()) })
            bitmap.getPixel(bitmap.width/2,bitmap.height/4)
        }finally { bitmap.recycle() }
    }
    @Test fun mutableResultsCanBeClearedAndReused(){
        ins.runOnMainSync {
            val original=listOf("旧结果")
            val existing=app.paperTextAdapter(original)
            existing.clear();existing.add("新结果");assertEquals("新结果",existing.getItem(0))
            assertEquals(listOf("旧结果"),original)
            val empty=app.paperTextAdapter<String>()
            empty.clear();empty.add("首次搜索");empty.clear();empty.add("再次搜索")
            assertEquals("再次搜索",empty.getItem(0))
        }
    }
    @Test fun namesSearchActualPreviewsSelectionAndBottomPaging()=runBlocking {
        val fonts=app.fonts.families()
        val sans=fonts.first { it.originalName=="Noto Sans CJK SC" }
        val serif=fonts.first { it.originalName=="Noto Serif CJK SC" }
        assertTrue(sans.name.contains("黑体"));assertTrue(serif.name.contains("宋体"))
        val sansFace=checkNotNull(app.fonts.preview(sans,1.0))
        val serifFace=checkNotNull(app.fonts.preview(serif,1.0))
        fun pixels(typeface:Typeface):IntArray {
            val bitmap=Bitmap.createBitmap(400,90,Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawText("山川阅读 Aa",0f,70f,Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface=typeface;textSize=52f;color=Color.BLACK })
            return IntArray(400*90).also { bitmap.getPixels(it,0,400,0,0,400,90);bitmap.recycle() }
        }
        assertFalse("Different device fonts must produce different preview glyphs",pixels(sansFace).contentEquals(pixels(serifFace)))
        val activity=ins.startActivitySync(Intent(app,SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SettingsActivity
        var panel:PaperPanel?=null
        var chosen:DeviceFontFamily?=null
        try {
            ins.runOnMainSync { panel=activity.showFontPicker(fonts,sans.id,1.0) { chosen=it } }
            val picker=checkNotNull(panel)
            lateinit var list:ListView;lateinit var search:EditText
            ins.runOnMainSync {
                list=all(picker.window!!.decorView).filterIsInstance<ListView>().single()
                search=all(picker.window!!.decorView).filterIsInstance<EditText>().single()
                assertTrue(picker.isFullScreen)
                assertEquals(0,picker.window!!.attributes.windowAnimations)
                assertTrue((0 until list.count).all { (list.getItemAtPosition(it) as DeviceFontFamily).let { f->f.generic||f.chinese } })
            }
            waitUntil("初始列表显示字体预览") { all(list).filterIsInstance<TextView>().any { it.contentDescription=="英文字体预览" && it.isShown } }
            val up = all(picker.window!!.decorView).firstOrNull { it.contentDescription == "向上翻屏" }
            val down = all(picker.window!!.decorView).firstOrNull { it.contentDescription == "向下翻屏" }
            fun canPage(direction: Int): Boolean = if (BuildConfig.PHONE_EDITION) list.canScrollVertically(direction)
                else checkNotNull(if (direction < 0) up else down).isEnabled
            fun pageDown() {
                if (BuildConfig.PHONE_EDITION) list.scrollListBy((list.height * .9f).toInt())
                else checkNotNull(down).performClick()
            }
            if (BuildConfig.PHONE_EDITION) {
                waitUntil("两条字体预览完整布局") { list.childCount > 1 && list.getChildAt(1).width > 0 }
                ins.runOnMainSync {
                    val views = all(picker.window!!.decorView)
                    val close = views.single { it.contentDescription == "关闭" }
                    val title = views.filterIsInstance<TextView>().single { it.text == "本机字体" }
                    assertEquals(activity.dp(48), close.width)
                    assertEquals(activity.dp(48), close.height)
                    assertTrue(close.right < title.right)
                    assertEquals(Gravity.CENTER, title.gravity)
                    val filters = views.filterIsInstance<PhoneSelectionBar>().single()
                    assertEquals(activity.dp(44), filters.height)
                    assertTrue(filters.getChildAt(0).isSelected)
                    assertFalse(filters.getChildAt(1).isSelected)
                    assertEquals(activity.dp(48), search.height)
                    assertEquals(activity.dp(48), search.left)
                    val searchCapsule = search.parent as View
                    val searchRow = searchCapsule.parent as View
                    assertEquals(filters.left, searchRow.left + searchCapsule.left)
                    assertEquals(filters.right, searchRow.left + searchCapsule.right)
                    val first = list.getChildAt(0) as ViewGroup
                    val second = list.getChildAt(1) as ViewGroup
                    val separator = second.getChildAt(0)
                    val sample = all(second).single { it.contentDescription == "中文字体预览" }
                    assertEquals(View.GONE, first.getChildAt(0).visibility)
                    assertEquals(View.VISIBLE, separator.visibility)
                    assertEquals(activity.dp(1), separator.height)
                    assertEquals(sample.left, separator.left)
                    assertEquals(sample.right, separator.right)
                    assertTrue(separator.width < second.width)
                }
            } else {
                waitUntil("初始列表允许向下翻屏") { !canPage(-1) && canPage(1) }
                ins.runOnMainSync { assertEquals(Color.BLACK, dividerInk(checkNotNull(up))) }
                screenshot("font-index")
            }
            waitUntil("初始列表允许向下翻页") { !canPage(-1) && canPage(1) }
            ins.runOnMainSync { assertEquals(0, list.firstVisiblePosition); pageDown() }
            waitUntil("翻屏后移到下一段列表且可向上翻屏") { list.firstVisiblePosition > 0 && canPage(-1) }
            withTimeout(10000) {
                while(true) {
                    var canDown=false
                    ins.runOnMainSync { canDown = canPage(1); if (canDown) pageDown() }
                    if(!canDown)break
                    delay(100)
                }
            }
            ins.runOnMainSync { assertTrue(canPage(-1)); assertFalse(canPage(1)) }
            if (!BuildConfig.PHONE_EDITION) screenshot("font-bottom-disabled")
            ins.runOnMainSync { search.setText("Noto Serif CJK SC") }
            waitUntil("按英文全名查找并显示字体预览") {
                val text=all(list).filterIsInstance<TextView>()
                list.count==1 && text.any { it.text.toString()==serif.name } &&
                    text.any { it.contentDescription=="英文字体预览" && it.isShown }
            }
            ins.runOnMainSync {
                val family=list.getItemAtPosition(0) as DeviceFontFamily
                assertEquals(serif.id,family.id)
                val sample=all(list).filterIsInstance<TextView>().single { it.contentDescription=="中文字体预览" }
                assertTrue("Preview must render this font file and TTC face",pixels(serifFace).contentEquals(pixels(sample.typeface)))
                if (BuildConfig.PHONE_EDITION) assertEquals(View.GONE, (list.getChildAt(0) as ViewGroup).getChildAt(0).visibility)
            }
            waitUntil("单条结果无需翻屏") { !canPage(-1) && !canPage(1) }
            if (!BuildConfig.PHONE_EDITION) {
                ins.runOnMainSync { assertEquals(Color.rgb(170,170,170), dividerInk(checkNotNull(up))) }
                screenshot("font-search")
            }
            ins.runOnMainSync { search.setText("not-installed-font-with-no-matches") }
            waitUntil("无匹配结果且上下翻屏禁用") { list.count==0 && !canPage(-1) && !canPage(1) }
            ins.runOnMainSync {
                search.setText("")
                all(picker.window!!.decorView).filterIsInstance<TextView>().first { it.text == "全部字体" && it.isClickable }.performClick()
                search.setText("Roboto")
            }
            waitUntil("全部字体可按 Roboto 查找") { list.count>0 && (list.getItemAtPosition(0) as DeviceFontFamily).originalName.contains("Roboto") }
            if (BuildConfig.PHONE_EDITION) ins.runOnMainSync {
                val filters = all(picker.window!!.decorView).filterIsInstance<PhoneSelectionBar>().single()
                assertFalse(filters.getChildAt(0).isSelected)
                assertTrue(filters.getChildAt(1).isSelected)
            }
            ins.runOnMainSync { search.setText("宋体 简体中文") }
            waitUntil("可按中文别名查找宋体") { list.count>=1 && (list.getItemAtPosition(0) as DeviceFontFamily).id==serif.id }
            ins.runOnMainSync { assertTrue(list.performItemClick(list.getChildAt(0),0,list.getItemIdAtPosition(0))) }
            waitUntil("选择字体后关闭面板") { !picker.isShowing }
            assertEquals(serif.id,chosen?.id)
        }finally { ins.runOnMainSync { panel?.dismiss();activity.finish() } }
    }

    @Test fun paperTypographyCanEditAndUndoIndependentlyOfFontDiscovery() = runBlocking {
        assumeTrue(!BuildConfig.PHONE_EDITION)
        val activity = ins.startActivitySync(Intent(app, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            as SettingsActivity
        val initial = ReadingSettings(font = "unavailable-font", fontWeight = 1.75)
        val values = mutableListOf<ReadingSettings>()
        var panel: PaperPanel? = null
        try {
            lateinit var choose: TextView
            lateinit var undo: TextView
            ins.runOnMainSync {
                val sheet = activity.showTypography(ReadingAppearance(ReadingTheme.ORIGINAL, initial)) { value, _ ->
                    values.add(value.settings)
                }
                panel = sheet
                // Exercise the controls immediately, before a pending catalog callback can run.
                val views = all(sheet.window!!.decorView)
                val bars = views.filterIsInstance<DiscreteSettingBar>()
                assertEquals(listOf(true, false, true, true, true), bars.map { it.isEnabled })
                assertFalse(views.single { it.contentDescription == "增大字重" }.isEnabled)
                choose = views.filterIsInstance<TextView>().single { it.text == "选择本机字体" }
                undo = views.filterIsInstance<TextView>().single { it.text == "撤回" }
                assertFalse(undo.isEnabled)
                val larger = views.single { it.contentDescription == "增大字号" }
                assertTrue(larger.isEnabled)
                larger.performClick()
                assertTrue(undo.isEnabled)
                undo.performClick()
                assertFalse(undo.isEnabled)
                bars.last().step(1)
            }
            waitUntil("读取字体后可打开字体列表") { choose.isEnabled }
            ins.runOnMainSync {
                assertEquals(listOf(initial.copy(fontSize = 24.0), initial, initial.copy(margins = 1.0)), values)
                assertTrue(undo.isEnabled)
                undo.performClick()
                assertEquals(initial, values.last())
                assertFalse(undo.isEnabled)
            }
        } finally {
            ins.runOnMainSync { panel?.dismiss(); activity.finish() }
        }
    }

    @Test fun phoneDefaultTypographyShowsOneRowPerControlAndUndoTracksChanges() = runBlocking {
        assumeTrue(BuildConfig.PHONE_EDITION)
        val activity = ins.startActivitySync(Intent(app, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            as SettingsActivity
        val initial = ReadingSettings()
        val values = mutableListOf<ReadingSettings>()
        var panel: PaperPanel? = null
        try {
            ins.runOnMainSync {
                panel = activity.showPhoneAppearance("默认主题与设置", ReadingAppearance(ReadingTheme.ORIGINAL, initial)) { value, _ ->
                    values.add(value.settings)
                }
            }
            val decor = checkNotNull(checkNotNull(panel).window).decorView
            waitUntil("默认排版面板已布局") {
                val bars = all(decor).filterIsInstance<DiscreteSettingBar>()
                bars.size == 5 && bars.all { it.width > 0 }
            }
            lateinit var sample: NativeEpubView
            lateinit var bars: List<DiscreteSettingBar>
            lateinit var undo: View
            var initialHorizontalMargin = 0f
            var initialVerticalMargin = 0f
            ins.runOnMainSync {
                val views = all(decor)
                assertTrue(views.filterIsInstance<TextView>().any { it.text == "默认主题与设置" })
                sample = views.filterIsInstance<NativeEpubView>().single()
                val layout = checkNotNull(sample.chapterLayout)
                assertEquals(listOf("然后，亏你打倒了怪物，我才能觉醒成为贤者……谢谢你，时之勇者。", "林克……你长大了呢。"),
                    layout.chapter.blocks.map { it.text })
                val density = activity.resources.displayMetrics.density
                val readerLayout = EpubTypesetter.layout(layout.chapter, sample.width, 5000, density, initial, sample.typeface)
                assertEquals(readerLayout.baseTextSizePx, layout.baseTextSizePx, .01f)
                val lines = layout.pages.single().lines
                val readerLines = readerLayout.pages.single().lines
                assertEquals(readerLines.map { it.text }, lines.map { it.text })
                lines.zip(readerLines).forEach { (previewLine, readerLine) ->
                    assertEquals(readerLine.baseline, previewLine.baseline, .01f)
                    assertArrayEquals(readerLine.charLeft, previewLine.charLeft, .01f)
                }
                initialHorizontalMargin = layout.marginHorizontal
                initialVerticalMargin = layout.marginTop
                bars = views.filterIsInstance<DiscreteSettingBar>()
                assertEquals(5, bars.size)
                for (bar in bars) {
                    val row = bar.parent as ViewGroup
                    val title = row.getChildAt(0) as TextView
                    val readout = row.getChildAt(1) as TextView
                    assertTrue(title.text.isNotBlank() && readout.text.isNotBlank())
                    assertTrue(title.right < readout.left && readout.right < bar.left)
                    assertTrue(kotlin.math.abs(title.top + title.height / 2 - bar.height / 2) <= 2)
                    assertEquals(activity.dp(50), bar.height)
                }
                assertEquals(bars[0].width, bars[4].width)
                assertTrue(views.any { it.contentDescription?.startsWith("选择本机字体，当前字体") == true })
                undo = views.single { it.contentDescription == "撤回" }
                assertFalse(undo.isEnabled)
                bars.first().step(1)
                assertEquals(listOf(initial.copy(fontSize = 24.0)), values)
            }
            waitUntil("字号与正文使用同一像素大小") {
                sample.chapterLayout?.baseTextSizePx == 24f * activity.resources.displayMetrics.density
            }
            ins.runOnMainSync {
                bars.last().step(1)
            }
            waitUntil("重新排版后的四边距使用正文规则") {
                val layout = checkNotNull(sample.chapterLayout)
                layout.marginHorizontal > initialHorizontalMargin && layout.marginTop > initialVerticalMargin
            }
            ins.runOnMainSync {
                val layout = checkNotNull(sample.chapterLayout)
                assertEquals(layout.marginTop, layout.marginBottom, .01f)
                assertEquals(layout.height - layout.pages.single().lines.last().bottom, layout.marginBottom, 1f)
                assertTrue(undo.isEnabled)
                undo.performClick()
                assertEquals(initial, values.last())
                assertFalse(undo.isEnabled)
            }
        } finally {
            ins.runOnMainSync { activity.finish(); panel?.dismiss() }
        }
    }

    @Test fun narrowPhoneAppearancePreviewScrollsIndependentlyOfSettingsSheet() = runBlocking {
        assumeTrue(BuildConfig.PHONE_EDITION)
        val activity = ins.startActivitySync(Intent(app, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            as SettingsActivity
        val settings = ReadingSettings(fontSize = TypographyOptions.sizes.last(), lineHeight = TypographyOptions.lines.last(),
            paragraphSpacing = TypographyOptions.paragraphs.last(), margins = TypographyOptions.margins.last())
        var panel: PaperPanel? = null
        try {
            ins.runOnMainSync {
                panel = activity.showPhoneAppearance("默认主题与设置", ReadingAppearance(ReadingTheme.ORIGINAL, settings)) { _, _ -> }
            }
            val decor = checkNotNull(checkNotNull(panel).window).decorView
            lateinit var viewport: ScrollView
            lateinit var sheet: ScrollView
            waitUntil("预览和设置面板已布局") {
                val scrollers = all(decor).filterIsInstance<ScrollView>()
                if (scrollers.size != 2 || scrollers.any { it.height <= 0 }) return@waitUntil false
                viewport = scrollers.single { it.contentDescription == "正文预览" }
                sheet = scrollers.single { it !== viewport }
                true
            }
            ins.runOnMainSync {
                viewport.layoutParams = viewport.layoutParams.apply { width = activity.dp(220) }
                (sheet.getChildAt(0) as LinearLayout).addView(Space(activity), LinearLayout.LayoutParams(-1, sheet.height))
            }
            waitUntil("两层滚动区域都存在可滚动内容") { viewport.canScrollVertically(1) && sheet.canScrollVertically(1) }
            // The full-screen sheet moves while opening. Use final screen coordinates for input.
            delay(400)
            repeat(8) {
                val scrolled = BooleanArray(1)
                ins.runOnMainSync { scrolled[0] = viewport.canScrollVertically(1) }
                if (scrolled[0]) {
                    swipePreview(viewport, towardBottom = true)
                    delay(250)
                }
            }
            ins.runOnMainSync {
                val state = "预览 scrollY=${viewport.scrollY}，设置页 scrollY=${sheet.scrollY}"
                assertEquals(state, 0, sheet.scrollY)
                assertTrue(state, viewport.scrollY > 0 && !viewport.canScrollVertically(1))
            }
            swipePreview(viewport, towardBottom = false)
            waitUntil("从底部可向上滚动样文") { viewport.canScrollVertically(1) && sheet.scrollY == 0 }
        } finally {
            ins.runOnMainSync { activity.finish(); panel?.dismiss() }
        }
    }

    private fun swipePreview(viewport: ScrollView, towardBottom: Boolean) {
        val location = IntArray(2)
        var x = 0f
        var start = 0f
        var end = 0f
        ins.runOnMainSync {
            viewport.getLocationOnScreen(location)
            x = location[0] + viewport.width / 2f
            val top = location[1] + viewport.height * .15f
            val bottom = location[1] + viewport.height * .85f
            start = if (towardBottom) bottom else top
            end = if (towardBottom) top else bottom
        }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            try { ins.sendPointerSync(event) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, start)
        for (step in 1..8) {
            SystemClock.sleep(20)
            send(MotionEvent.ACTION_MOVE, start + (end - start) * step / 8f)
        }
        send(MotionEvent.ACTION_UP, end)
    }
}
