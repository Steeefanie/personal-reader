@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)
package top.steeefanie.leafreader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.steeefanie.leafreader.reader.ReaderActivity
import top.steeefanie.leafreader.reader.epub.*
import top.steeefanie.leafreader.storage.*
import top.steeefanie.leafreader.ui.*
import java.io.File
import java.util.UUID

/** Exercise the shipping native Canvas navigator, never the retired WebView navigator. */
class ReadingLayoutTest {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app get()=ins.targetContext.applicationContext as ReaderApplication
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
    private suspend fun until(test:()->Boolean)=withTimeout(15000){while(!test())delay(50)}
    private suspend fun navigator(reader:ReaderActivity):NativeEpubNavigatorFragment {
        var nav:NativeEpubNavigatorFragment?=null
        until{ins.runOnMainSync{nav=reader.supportFragmentManager.findFragmentByTag("navigator") as? NativeEpubNavigatorFragment};nav?.pageCount?.let{it>0}==true}
        return checkNotNull(nav)
    }
    private fun tap(reader:ReaderActivity,fraction:Float){
        val now=SystemClock.uptimeMillis();val x=reader.window.decorView.width*fraction;val y=reader.window.decorView.height*.5f
        for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
            val e=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x,y,0);try{ins.sendPointerSync(e)}finally{e.recycle()}
        }
    }
    private suspend fun fixture(source:File,body:suspend (ReaderActivity,NativeEpubNavigatorFragment,Book,String)->Unit){
        val owner="native-layout-${UUID.randomUUID()}";val old=app.settings.read();var reader:ReaderActivity?=null;var book:Book?=null
        try{
            app.settings.save(ReadingSettings());app.repository.importBook(Uri.fromFile(source),app.engine::validate,owner)
            book=app.repository.dao.ownedBooks(owner).first()
            reader=ins.startActivitySync(Intent(app,ReaderActivity::class.java).putExtra("bookHash",book.hash).putExtra("ownerKey",owner).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ReaderActivity
            body(reader,navigator(reader),book,owner)
        }finally{reader?.let{ins.runOnMainSync{it.finish()}};app.settings.save(old);book?.let{app.repository.remove(it,owner)}}
    }
    private fun source(asset:String)=File.createTempFile("native-layout-",".epub",app.cacheDir).also{file->ins.context.assets.open(asset).use{input->file.outputStream().use{input.copyTo(it)}}}
    @Test fun accessibleClickUsesTheCenterAfterAnEdgeTapAndSkipsPreviews() {
        ins.runOnMainSync {
            val taps = mutableListOf<Float>()
            val page = NativeEpubView(app).apply {
                layout(0, 0, 400, 600)
                onTapPoint = { taps.add(it.x) }
            }
            val now = SystemClock.uptimeMillis()
            for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, 380f, 250f, 0)
                try { assertTrue(page.dispatchTouchEvent(event)) } finally { event.recycle() }
            }
            val click = AccessibilityNodeInfo.ACTION_CLICK
            val node = page.createAccessibilityNodeInfo()
            assertEquals("显示或隐藏阅读工具", node.actionList.first { it.id == click }.label)
            assertTrue(page.performAccessibilityAction(click, null))
            assertEquals(listOf(380f, 200f), taps)
            page.isEnabled = false
            assertFalse(page.performClick())
            val preview = NativeEpubView(app, interactive = false)
            preview.onTapPoint = { taps.add(it.x) }
            assertFalse(preview.performClick())
            assertFalse(preview.performAccessibilityAction(click, null))
            assertEquals(2, taps.size)
        }
    }

    @Test fun accessibilityExposesOnlyTheDisplayedPageAndUpdatesAfterTurning() = runBlocking {
        val input = source("traditional.epub")
        try {
            fixture(input) { reader, nav, _, _ ->
                val view = nav.publicationView as NativeEpubView
                fun verifyCurrentPage() = ins.runOnMainSync {
                    val page = checkNotNull(view.currentPage())
                    val fullText = checkNotNull(view.chapterLayout).chapter.fullText
                    val expected = fullText.substring(page.bodyStart, page.bodyEnd)
                    assertTrue(expected.isNotEmpty() && expected.length < fullText.length)
                    val node = view.createAccessibilityNodeInfo()
                    assertEquals(expected, node.text.toString())
                    assertNull(node.contentDescription)
                }
                verifyCurrentPage()
                val before = nav.pageIndex
                tap(reader, .9f)
                until { nav.pageIndex == before + 1 }
                verifyCurrentPage()
                ins.runOnMainSync {
                    assertTrue(view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                    assertEquals(before + 1, nav.pageIndex)
                }
            }
        } finally { input.delete() }
    }

    @Test fun repeatedFontSizeRoundTripsKeepTheSameTextAndRespectManualTurns() = runBlocking {
        val input = source("sample.epub")
        try {
            fixture(input) { _, nav, _, _ ->
                val view = nav.publicationView as NativeEpubView
                val original = nav.settings
                suspend fun applySize(settings: ReadingSettings) {
                    val before = view.chapterLayout
                    ins.runOnMainSync { nav.submit(settings) }
                    until { view.chapterLayout !== before }
                }
                assertTrue(nav.pageCount > 2)
                repeat(2) {
                    ins.runOnMainSync { assertTrue(nav.goForward(false)) }
                    val page = nav.pageIndex
                    val start = checkNotNull(view.currentPage()).bodyStart
                    repeat(3) {
                        applySize(original.copy(fontSize = 30.0))
                        applySize(original)
                        assertEquals(page, nav.pageIndex)
                        assertEquals(start, checkNotNull(view.currentPage()).bodyStart)
                    }
                }
            }
        } finally {
            input.delete()
        }
    }

    @Test fun traditionalLanguageIsHorizontalAndChapterPageChangesWithTypography()=runBlocking {
        val input=source("traditional.epub")
        try{fixture(input){reader,nav,_,_->
            assertTrue(nav.publicationView is NativeEpubView)
            assertTrue(nav.pageCount>1)
            val view=nav.publicationView as NativeEpubView
            val lines=checkNotNull(view.currentPage()).lines.filter{it.charCount>5}
            assertTrue(lines.isNotEmpty());assertTrue(lines.all{line->(1 until line.charCount).all{line.charLeft[it]>=line.charLeft[it-1]}})
            val before=nav.pageIndex;tap(reader,.9f);until{nav.pageIndex==before+1};tap(reader,.1f);until{nav.pageIndex==before}
            val original=nav.pageCount;val layout=view.chapterLayout
            ins.runOnMainSync{nav.submit(nav.settings.copy(fontSize=36.0))}
            until{view.chapterLayout!==layout};assertTrue(nav.pageCount>original)
            val compact=view.chapterLayout
            ins.runOnMainSync{nav.submit(nav.settings.copy(fontSize=22.0,paragraphSpacing=0.0))};until{view.chapterLayout!==compact}
            val count=nav.pageCount;val close=view.chapterLayout
            ins.runOnMainSync{nav.submit(nav.settings.copy(paragraphSpacing=1.25))};until{view.chapterLayout!==close};assertTrue(nav.pageCount>=count)
            val panel=CompletableDeferred<PaperPanel>();ins.runOnMainSync{panel.complete(reader.showTypography(ReadingAppearance(ReadingTheme.ORIGINAL, ReadingSettings())) { _, _ -> })}
            val sheet=panel.await()
            until {
                var ready=false
                ins.runOnMainSync { ready=all(sheet.window!!.decorView).filterIsInstance<DiscreteSettingBar>().first().isEnabled }
                ready
            }
            ins.runOnMainSync{
                assertEquals(0f,sheet.window!!.attributes.dimAmount,0f);assertEquals(0f,sheet.window!!.decorView.elevation,0f)
                assertEquals(0,sheet.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                val bars=all(sheet.window!!.decorView).filterIsInstance<DiscreteSettingBar>()
                assertEquals(5,bars.size);assertFalse(bars.first().contentDescription.contains("%"))
                repeat(20){bars.first().step(1)};assertEquals(10,bars.first().index)
                repeat(20){bars.first().step(-1)};assertEquals(0,bars.first().index);sheet.dismiss()
            }
        }}finally{input.delete()}
    }
    @Test fun marginStepsMoveAllFourEdgesAndKeepEditionDefaults() {
        val chapter = EpubChapterParser.parse("<p>墨水屏测试正文</p>")
        fun layout(margins: Double) = EpubTypesetter.layout(chapter, 720, 1440, 2f,
            ReadingSettings(margins = margins), Typeface.DEFAULT) { null }
        val default = layout(TypographyOptions.defaultMargin)
        assertEquals(if (BuildConfig.PHONE_EDITION) 27f else 24f, default.marginTop, .01f)
        val layouts = TypographyOptions.margins.map(::layout)
        for ((smaller, larger) in layouts.zipWithNext()) {
            assertTrue(larger.marginHorizontal > smaller.marginHorizontal)
            assertTrue(larger.marginTop > smaller.marginTop)
            assertEquals(larger.marginTop, larger.marginBottom, .01f)
        }
    }

    @Test fun narrowMarginsStillContainHangingPunctuation() {
        val chapter = EpubChapterParser.parse("<p>" + ("山".repeat(16) + "！").repeat(9) + "</p>")
        val layout = EpubTypesetter.layout(chapter, 364, 640, 1f,
            ReadingSettings(fontSize = 22.0, margins = .25), Typeface.DEFAULT)
        val lines = layout.pages.flatMap { it.lines }
        assertEquals(9, lines.sumOf { it.text.count { ch -> ch == '！' } })
        for (line in lines) {
            assertFalse(line.text.startsWith("！"))
            assertTrue(line.charRight.all { it <= 364.01f })
        }
    }

    @Test fun paperTypographyLeavesTheBookVisibleAndEverySettingReachable() = runBlocking {
        assumeTrue(!BuildConfig.PHONE_EDITION)
        val input = source("traditional.epub")
        try {
            fixture(input) { reader, nav, _, _ ->
                val original = nav.settings
                val initialLayout = (nav.publicationView as NativeEpubView).chapterLayout
                lateinit var sheet: PaperPanel
                ins.runOnMainSync {
                    val book = BookReadingAppearance(ReadingAppearance(ReadingTheme.ORIGINAL, original), BookAppearanceOverrides.Empty)
                    sheet = reader.showTypography(book.effective, book) { value, _ -> nav.submit(value.settings) }
                }
                try {
                    val decor = sheet.window!!.decorView
                    until {
                        var ready = false
                        ins.runOnMainSync { ready = decor.height > 0 && all(decor).any { it.contentDescription == "增大字号" && it.isEnabled } }
                        ready
                    }
                    ins.runOnMainSync {
                        assertFalse(sheet.isFullScreen)
                        val screen = reader.window.decorView
                        val top = IntArray(2).also(decor::getLocationOnScreen)[1]
                        val readerTop = IntArray(2).also(screen::getLocationOnScreen)[1]
                        val bars = checkNotNull(ViewCompat.getRootWindowInsets(screen))
                            .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                        val usable = screen.height - bars.top - bars.bottom
                        val revealed = top - readerTop - bars.top
                        assertTrue("Visible book $revealed of $usable px", revealed * 3 >= usable)
                        if (usable >= reader.dp(900) && reader.resources.configuration.fontScale <= 1.1f) {
                            assertTrue("Unneeded panel space should return to the book", revealed * 3 > usable + reader.dp(100))
                        }
                        val controls = all(decor)
                        val scroll = controls.filterIsInstance<android.widget.ScrollView>().single()
                        val down = controls.single { it.contentDescription == "向下翻屏" }
                        val up = controls.single { it.contentDescription == "向上翻屏" }
                        assertTrue(scroll.height >= reader.dp(48))
                        assertTrue(down.isShown && up.isShown)
                        val follow = controls.filterIsInstance<TextView>().single { it.text == "跟随默认" }
                        assertFalse(follow.isEnabled)
                        assertTrue(controls.single { it.contentDescription == "增大字号" }.performClick())
                        assertTrue(follow.isEnabled)
                        repeat(16) { if (scroll.canScrollVertically(1)) down.performClick() }
                        assertFalse(scroll.canScrollVertically(1))
                        val choose = controls.filterIsInstance<TextView>().single { it.text == "选择本机字体" }
                        val visible = android.graphics.Rect()
                        assertTrue(choose.getGlobalVisibleRect(visible))
                        assertTrue(visible.height() >= minOf(choose.height, scroll.height) - 1)
                        repeat(16) { if (scroll.canScrollVertically(-1)) up.performClick() }
                        assertFalse(scroll.canScrollVertically(-1))
                        assertTrue(follow.getGlobalVisibleRect(visible))
                    }
                    until { (nav.publicationView as NativeEpubView).chapterLayout !== initialLayout }
                    ins.runOnMainSync {
                        assertTrue(nav.settings.fontSize > original.fontSize)
                        val follow = all(decor).filterIsInstance<TextView>().single { it.text == "跟随默认" }
                        assertTrue(follow.performClick())
                        assertFalse(follow.isEnabled)
                        assertEquals(original, nav.settings)
                    }
                } finally { ins.runOnMainSync { sheet.dismiss() } }
            }
        } finally { input.delete() }
    }

    @Test fun disabledPaperTrackDoesNotCommitAccessibilityOrKeyInput() {
        assumeTrue(!BuildConfig.PHONE_EDITION)
        ins.runOnMainSync {
            val bar = DiscreteSettingBar(app, "字重", listOf(1.0, 2.0), 1.0, "细", "粗", { it.toString() }) { fail("disabled edit") }
            bar.isEnabled = false
            bar.step(1)
            assertFalse(bar.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
            assertEquals(0, bar.index)
        }
    }

    @Test fun chineseDashesDrawAsContinuousTwoEmStrokes() {
        val chapter = EpubChapterParser.parse("<p>甲——乙丙丁戊己庚辛壬癸</p><p>甲⸺乙</p>")
        val settings = ReadingSettings(fontSize = 30.0)
        for (face in listOf(Typeface.DEFAULT, Typeface.SERIF)) {
            val layout = EpubTypesetter.layout(chapter, 250, 400, 1f, settings, face)
            val bitmap = Bitmap.createBitmap(250, 400, Bitmap.Config.ARGB_8888)
            try {
                ins.runOnMainSync {
                    val view = NativeEpubView(app)
                    view.layout(0, 0, bitmap.width, bitmap.height)
                    view.updateContent(layout, 0, face, emptyList()) { null }
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    view.draw(canvas)
                }
                for (dash in listOf("——", "⸺")) {
                    val line = layout.pages.single().lines.single { dash in it.text }
                    val start = line.text.indexOf(dash)
                    val end = start + dash.length - 1
                    assertEquals(dash, chapter.fullText.substring(line.bodyStart + start, line.bodyStart + end + 1))
                    val left = line.charLeft[start]
                    val right = line.charRight[end]
                    assertEquals(line.textSizePx * 2, right - left, 0.01f)
                    if (dash.length == 2) assertEquals(line.charRight[start], line.charLeft[end], 0.01f)
                    assertTrue("$dash must fill its width on a single pixel row", (line.top.toInt() until line.baseline.toInt()).any { y ->
                        (left.toInt() + 1 until right.toInt()).all { x -> Color.red(bitmap.getPixel(x, y)) < 128 }
                    })
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test fun chineseDashPairStaysTogetherNearLineBreaks() {
        val chapter = EpubChapterParser.parse("<p>甲乙丙丁戊——，己庚辛壬癸</p><p>——，，，甲乙丙</p><p>————，甲乙丙</p>")
        val dashPair = Regex("——")
        for (width in 200..365 step 5) {
            val layout = EpubTypesetter.layout(chapter, width, 400, 1f, ReadingSettings(fontSize = 30.0), Typeface.DEFAULT)
            val lines = layout.pages.flatMap { it.lines }
            var pairsOnSameLine = 0
            for (block in chapter.blocks) {
                val blockLines = lines.filter { it.blockIndex == block.index }
                for (pair in dashPair.findAll(block.text)) {
                    val line = blockLines.first { pair.range.first in it.blockStartOffset until it.blockEndOffset }
                    assertTrue("Dash split at width $width", pair.range.last < line.blockEndOffset)
                    pairsOnSameLine++
                }
            }
            assertEquals(4, pairsOnSameLine)
        }
    }
    @Test fun suppliedEpubUsesHorizontalTextAndCorrectPageDirection()=runBlocking {
        val path=InstrumentationRegistry.getArguments().getString("epubPath")
        assumeTrue("Optional user book; never bundled",path!=null)
        fixture(File(checkNotNull(path))){reader,nav,_,_->
            assertTrue(nav.publicationView is NativeEpubView)
            val before=nav.currentLocator.value;tap(reader,.9f);until{nav.currentLocator.value!=before};tap(reader,.1f)
        }
    }
    @Test fun readingDisplaySwitchesApplyToNativePages()=runBlocking {
        assumeTrue(!BuildConfig.PHONE_EDITION)
        val input=source("sample.epub");val old=app.settings.read();val owner="native-display-${UUID.randomUUID()}";var book:Book?=null;var reader:ReaderActivity?=null
        try{
            app.repository.importBook(Uri.fromFile(input),app.engine::validate,owner);book=app.repository.dao.ownedBooks(owner).first()
            for (showStatus in listOf(true, false)) for (showPage in listOf(true, false)) {
                app.settings.save(ReadingSettings(showPageNumbers=showPage,showStatusBar=showStatus))
                val activity=ins.startActivitySync(Intent(app,ReaderActivity::class.java).putExtra("bookHash",book.hash).putExtra("ownerKey",owner).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ReaderActivity
                reader=activity
                val nav=navigator(activity)
                until {
                    var ready=false
                    ins.runOnMainSync {
                        ready=ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars())==showStatus
                    }
                    ready
                }
                ins.runOnMainSync {
                    val footer=all(activity.window.decorView).first{it.contentDescription=="阅读页码"}
                    val view=nav.publicationView as NativeEpubView
                    val container=view.parent as View
                    val root=container.parent as View
                    val density=activity.resources.displayMetrics.density
                    assertEquals(showPage,footer.isShown)
                    assertEquals(if(showPage)footer.height else 0,root.height-root.paddingBottom-container.bottom)
                    assertEquals(if(showStatus)0f else 8f,(container.top-root.paddingTop)/density,0.6f)
                    val layout=checkNotNull(view.chapterLayout)
                    assertEquals(12f,layout.marginTop/density,0.1f)
                    assertEquals(12f,layout.marginBottom/density,0.1f)
                    activity.finish()
                }
                ins.waitForIdleSync();reader=null
            }
        }finally{reader?.let{ins.runOnMainSync{it.finish()}};app.settings.save(old);book?.let{app.repository.remove(it,owner)};input.delete()}
    }
    @Test fun stationaryReadingHasNoContinuousRendering()=runBlocking {
        val input=source("sample.epub")
        fun frames(reset:Boolean=false):String {
            val fd=ins.uiAutomation.executeShellCommand("dumpsys gfxinfo top.steeefanie.leafreader"+if(reset)" reset"else "")
            return android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use{it.readText()}
        }
        try{fixture(input){_,_,_,_->
            delay(3000);frames(true);delay(10000);val result=frames()
            File(app.cacheDir,"v1.0.0-idle-reading.log").writeText(result)
            val count=Regex("Total frames rendered: (\\d+)").find(result)?.groupValues?.get(1)?.toInt() ?: error("Missing frame metrics")
            assertTrue("Static reading rendered $count frames",count<=1)
        }}finally{input.delete()}
    }
}
