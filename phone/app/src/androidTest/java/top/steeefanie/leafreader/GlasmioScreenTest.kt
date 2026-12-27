package top.steeefanie.leafreader

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import top.steeefanie.leafreader.library.LibraryActivity
import top.steeefanie.leafreader.reader.ReaderActivity
import top.steeefanie.leafreader.reader.ReaderActivity.Panel

/** Exercise the installed UI and the same navigators as production, without a live cloud. */
@RunWith(AndroidJUnit4::class)
class GlasmioScreenTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as ReaderApplication

    private fun main(block: () -> Unit) = ins.runOnMainSync(block)
    private suspend fun until(label: String, test: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 12000
        do {
            var ok = false
            main { ok = test() }
            if (ok) return
            delay(85)
        } while (SystemClock.uptimeMillis() < end)
        fail("Timed out waiting for $label")
    }
    private fun find(node: AccessibilityNodeInfo?, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || node.packageName?.toString() != app.packageName) return null
        if (match(node) && node.isVisibleToUser) return node
        repeat(node.childCount) { index -> find(node.getChild(index), match)?.let { return it } }
        return null
    }
    private suspend fun node(label: String, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val ui = ins.uiAutomation
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        repeat(38) {
            if (android.os.Build.VERSION.SDK_INT >= 33) ins.uiAutomation.clearCache()
            val automation = ins.uiAutomation
            find(automation.rootInActiveWindow, match)?.let { return it }
            automation.windows.forEach { window -> find(window.root, match)?.let { return it } }
            delay(105)
        }
        error("Missing control: $label")
    }
    private suspend fun click(label: String) {
        delay(380)
        val item = node(label) { it.text?.toString() == label || it.contentDescription?.toString() == label }
        val bounds = android.graphics.Rect().also(item::getBoundsInScreen)
        check(bounds.width() > 0 && bounds.height() > 0)
        tap(bounds.exactCenterX(), bounds.exactCenterY())
        ins.waitForIdleSync()
        delay(550)
    }
    private suspend fun checkReadingToolbar() {
        delay(420)
        val centers = listOf("主题与设置", "搜索正文", "目录").map { label ->
            // Glasmio exposes the description on a wrapper and the hit target on its button.
            val wrapper = node(label) { it.contentDescription?.toString() == label }
            val action = checkNotNull(find(wrapper) { it.isEnabled && it.isClickable }) { "No active button for $label" }
            val bounds = android.graphics.Rect().also(action::getBoundsInScreen)
            assertFalse("Empty hit area for $label", bounds.isEmpty)
            bounds.centerX()
        }
        assertTrue("Expected Aa, search, contents in order: $centers", centers.zipWithNext().all { (a, b) -> a < b })
        val removed = setOf("下一页", "上一页", "更多阅读操作")
        val root = ins.uiAutomation.rootInActiveWindow
        assertNull(find(root) { it.contentDescription?.toString() in removed || it.text?.toString() in removed })
    }
    private suspend fun fill(text: String) {
        delay(700)
        val field = node("input") { it.isEditable }
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }))
        delay(450)
    }
    private fun tapCenter(screen: Activity) {
        val window = screen.window.decorView
        tap(window.width*.5f, window.height*.5f)
    }
    private fun tap(x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        for (event in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val sample = MotionEvent.obtain(time, SystemClock.uptimeMillis(), event, x, y, 0)
            try { ins.sendPointerSync(sample) } finally { sample.recycle() }
        }
    }

    private fun withFixture(name: String, test: suspend (ReaderActivity) -> Unit) = runBlocking<Unit> {
        val owner = "glass-fixture-" + UUID.randomUUID()
        val local = File(app.cacheDir, "$owner-$name")
        var reader: ReaderActivity? = null
        try {
            ins.context.assets.open(name).use { input -> local.outputStream().use { input.copyTo(it) } }
            assertTrue(app.repository.importBook(Uri.fromFile(local), app.engine::validate, owner))
            assertFalse(app.repository.importBook(Uri.fromFile(local), app.engine::validate, owner))
            val book = app.repository.dao.ownedBooks(owner).single()
            val launched = ins.startActivitySync(Intent(app, ReaderActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("bookHash", book.hash)
                .putExtra("ownerKey", owner)) as ReaderActivity
            reader = launched
            until("rendered $name") { !launched.loading && launched.totalPages > 1 }
            delay(800)
            test(launched)
        } finally {
            reader?.let { main(it::finish) }
            delay(550)
            app.repository.dao.ownedBooks(owner).forEach { app.repository.remove(it, owner) }
            app.database.openHelper.writableDatabase.execSQL("DELETE FROM cloud_states WHERE ownerKey=?", arrayOf(owner))
            local.delete()
        }
    }

    @Test fun epubSearchAndReturn() = withFixture("sample.epub") { reader ->
        assertFalse(reader.pdfMode)
        tapCenter(reader)
        until("reading controls") { reader.chromeVisible }
        checkReadingToolbar()
        val screen = reader.window.decorView
        tap(screen.width * .86f, screen.height * .5f)
        until("turn page") { reader.pageNumber > 1 }
        if (!reader.chromeVisible) tapCenter(reader)
        click("搜索正文")
        fill("山川")
        until("Chinese query") { reader.searchText == "山川" }
        click("开始搜索")
        until("EPUB search results") { reader.results.isNotEmpty() }
        val hit = node("EPUB passage") { !it.isEditable && it.text?.contains("山川") == true && it.text.length > 12 }
        val line = android.graphics.Rect().also(hit::getBoundsInScreen)
        tap(line.exactCenterX(), line.exactCenterY())
        until("search jump") { reader.returnVisible && reader.panel == null }
        delay(650)
        tapCenter(reader)
        until("tools after jump") { reader.chromeVisible }
        checkReadingToolbar()
        click("返回原处")
        until("return after jump") { !reader.returnVisible && reader.pageNumber > 1 }
    }

    @Test fun pdfToolsAndBookmarks() = withFixture("sample.pdf") { reader ->
        assertTrue(reader.pdfMode)
        tapCenter(reader)
        until("pdf tools") { reader.chromeVisible }
        click("添加本页书签")
        until("pdf bookmark") { reader.marked && reader.bookmarkSnapshot.size == 1 }
        click("取消本页书签")
        until("undo pdf bookmark") { !reader.marked && reader.bookmarkSnapshot.isEmpty() }
        checkReadingToolbar()
        click("页面显示")
        click("适合宽度")
        until("fit to width") { !reader.chromeVisible && reader.panel == null }
        tapCenter(reader)
        click("页面显示")
        click("整页显示")
        until("fit page") { !reader.chromeVisible && reader.panel == null }
        tapCenter(reader)
        click("页面显示")
        click("跳转页码")
        fill("2")
        click("跳转")
        until("jump page 2") { reader.pageNumber == 2 && reader.panel == null }
        tapCenter(reader)
        click("搜索正文")
        fill("mountain")
        click("开始搜索")
        until("PDF search") { reader.results.any { it.second.locations.position == 2 } }
        click("关闭")
        until("closed search") { reader.panel == null }
        // Wait until the search sheet and keyboard have left the reader window.
        until("reader focus") { reader.hasWindowFocus() &&
            reader.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == false }
        ins.waitForIdleSync()
        tapCenter(reader)
        until("PDF tools after search") { reader.chromeVisible }
        checkReadingToolbar()
        click("主题与设置")
        until("pdf colors only") { reader.panel == Panel.Appearance }
        node("pdf theme") { it.contentDescription?.toString() == "浅色平静" }
        click("关闭")
        until("closed themes") { reader.panel == null }
    }

    private suspend fun checkReadOnlyProgress(reader: ReaderActivity, cancel: Boolean = false) {
        val initial = reader.pageNumber
        assertEquals(1, initial)
        tapCenter(reader)
        until("visible rail") { reader.chromeVisible }
        delay(500)
        val progress = node("current reading progress") { it.contentDescription?.toString() == "阅读进度" }
        assertFalse(progress.isClickable)
        assertFalse(progress.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id })
        val label = app.getString(R.string.reading_page_number, initial, reader.totalPages)
        node("current page") { it.text?.toString() == label }
        val bounds = android.graphics.Rect().also(progress::getBoundsInScreen)
        assertTrue(bounds.width() > bounds.height() && bounds.height() > 0)
        tap(bounds.exactCenterX(), bounds.exactCenterY())
        delay(350)
        assertEquals(initial, reader.pageNumber)
        assertTrue(reader.chromeVisible)
        assertNull(reader.panel)
        val time = SystemClock.uptimeMillis()
        fun event(action: Int, fraction: Float) {
            val e = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action,
                bounds.left + fraction * bounds.width(), bounds.exactCenterY(), 0)
            try { ins.sendPointerSync(e) } finally { e.recycle() }
        }
        event(MotionEvent.ACTION_DOWN, .06f)
        try {
            repeat(13) { i ->
                delay(55)
                event(MotionEvent.ACTION_MOVE, .06f + .075f * i)
            }
            delay(450)
            assertEquals("Turned during a drag on the read-only bar", initial, reader.pageNumber)
            assertFalse(reader.returnVisible)
            assertTrue(reader.chromeVisible)
        } finally { event(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, .96f) }
        delay(720)
        assertEquals("The bar must never navigate", initial, reader.pageNumber)
        assertTrue(reader.chromeVisible)
        assertFalse(reader.returnVisible)
        assertNull(reader.panel)
        if (!cancel) {
            tap(reader.window.decorView.width * .86f, reader.window.decorView.height * .5f)
            until("ordinary page turn") { reader.pageNumber > initial && !reader.chromeVisible }
            tapCenter(reader)
            until("show page progress") { reader.chromeVisible }
            val next = app.getString(R.string.reading_page_number, reader.pageNumber, reader.totalPages)
            node("updated page number") { it.text?.toString() == next }
            tapCenter(reader)
            until("hide controls") { !reader.chromeVisible }
        }
    }

    @Test fun epubReadOnlyProgressAndAppearance() = withFixture("sample.epub") { reader ->
        checkReadOnlyProgress(reader)
        tapCenter(reader)
        click("主题与设置")
        until("book appearance") { reader.panel == Panel.Appearance }
        node("size step") { it.contentDescription?.toString() == "增大字号" }
        val saved = checkNotNull(reader.bookAppearance).effective
        assertNull(find(ins.uiAutomation.rootInActiveWindow) { it.text?.toString() == "行距" })
        click("增大字号")
        until("larger type") { reader.bookAppearance!!.effective.settings.fontSize > saved.settings.fontSize }
        click("更多排版")
        node("line height") { it.text?.toString() == "行距" }
        click("浅色平静")
        until("book paper") { reader.readingTheme.title == "平静" }
        click("跟随默认")
        until("default restored") { reader.bookAppearance!!.effective == saved }
        click("关闭")
        until("closed picker") { reader.panel == null }
        tapCenter(reader)
        click("目录")
        until("open chapters") { reader.panel == Panel.Chapters }
        node("contents sheet") { it.text?.toString() == "目录与书签" }
        click("关闭")
        until("closed chapters") { reader.panel == null }
    }

    @Test fun cancelledEpubProgressDragKeepsPage() = withFixture("sample.epub") { reader ->
        checkReadOnlyProgress(reader, cancel = true)
    }

    @Test fun cancelledPdfProgressDragKeepsPage() = withFixture("sample.pdf") { reader ->
        checkReadOnlyProgress(reader, cancel = true)
    }

    @Test fun pdfReadOnlyProgress() = withFixture("sample.pdf") { reader ->
        checkReadOnlyProgress(reader)
    }

    @Test fun keyOnlyReadingWhenTouchDisabled() = runBlocking<Unit> {
        val baseline = app.settings.read()
        try {
            app.settings.updateDisplay { it.copy(touchTurnPage = false) }
            withFixture("sample.epub") { reader ->
                val view = reader.window.decorView
                tap(view.width * .86f, view.height * .5f)
                until("edge opens toolbar instead of advancing") { reader.chromeVisible }
                assertEquals(1, reader.pageNumber)
                tapCenter(reader)
                until("hide toolbar") { !reader.chromeVisible }
                fun key(code: Int) = main {
                    for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP))
                        assertTrue(reader.dispatchKeyEvent(android.view.KeyEvent(action, code)))
                }
                key(android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
                until("next by volume down") { reader.pageNumber == 2 }
                key(android.view.KeyEvent.KEYCODE_VOLUME_UP)
                until("previous by volume up") { reader.pageNumber == 1 }
            }
        } finally { app.settings.updateDisplay { baseline } }
    }

    @Test fun iconOnlyNavigation() = runBlocking<Unit> {
        val home = ins.startActivitySync(Intent(app, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        try {
            node("empty library") { it.text?.toString() == "从一本书开始" }
            val names = listOf("书库", "云盘", "设置")
            val route = names + "书库"
            for ((index, active) in route.withIndex()) {
                delay(750)
                val floor = home.window.decorView.height * .75f
                val bounds = names.associateWith { name ->
                    val tab = node("bottom tab $name") {
                        it.contentDescription?.toString() == name && (it.isClickable || it.isSelected)
                    }
                    assertTrue("A caption is visible on $name", tab.text.isNullOrBlank())
                    assertEquals("Selected tab $name", name == active, tab.isSelected)
                    android.graphics.Rect().also(tab::getBoundsInScreen).also { rect ->
                        assertTrue("Missing hit area for $name", rect.centerY() > floor && !rect.isEmpty)
                    }
                }
                assertNull(find(ins.uiAutomation.rootInActiveWindow) {
                    it.text?.toString() in names && android.graphics.Rect().also(it::getBoundsInScreen).centerY() > floor
                })
                val search = find(ins.uiAutomation.rootInActiveWindow) {
                    it.contentDescription?.toString() == "搜索书籍" && it.isClickable
                }
                assertEquals("Search must be shelf-only in $active", active == "书库", search != null)
                if (active != "书库") {
                    val center = (bounds.getValue("书库").left + bounds.getValue("设置").right) / 2
                    assertTrue("Navigation not centered", kotlin.math.abs(center - home.window.decorView.width / 2) <= 2)
                }
                val next = route.getOrNull(index + 1) ?: break
                val target = bounds.getValue(next)
                tap(target.exactCenterX(), target.exactCenterY())
                ins.waitForIdleSync()
            }
        } finally { main { home.finish() } }
    }

    @Test fun updateRowFollowsAboutOnSettingsPage() = runBlocking<Unit> {
        val home = ins.startActivitySync(Intent(app, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        try {
            node("shelf ready") { it.isHeading && it.text?.toString() == "书库" }
            delay(650)
            click("设置")
            val about = node("about row") { it.text?.toString() == "关于图书" }
            val update = node("update row") { it.text?.toString() == "检查更新" }
            val aboutBounds = android.graphics.Rect().also(about::getBoundsInScreen)
            val updateBounds = android.graphics.Rect().also(update::getBoundsInScreen)
            assertTrue("Update must follow About", updateBounds.top >= aboutBounds.bottom)
            click("关于图书")
            val link = node("project link") { it.text?.toString() == "项目主页" }
            val aboutSheet = generateSequence(link) { it.parent }.first { parent ->
                find(parent) { it.text?.toString() == "开源许可" } != null
            }
            assertNull(find(aboutSheet) { it.text?.toString() == "检查更新" })
            node("version") { it.text?.toString() == "版本 ${BuildConfig.VERSION_NAME}" }
            click("关闭")
            node("update row remains accessible") { it.text?.toString() == "检查更新" }
        } finally { main { home.finish() } }
    }

    @Test fun shelfSearchAndPreferenceRoutes() = runBlocking<Unit> {
        val home = ins.startActivitySync(Intent(app, LibraryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        val grid = home.grid
        val sort = home.sort
        val owner = app.repository.owner.value
        val local = File(app.cacheDir, "shelf-test.epub")
        val before = app.repository.dao.ownedBooks(owner).map { it.hash }.toSet()
        try {
            ins.context.assets.open("sample.epub").use { input -> local.outputStream().use { input.copyTo(it) } }
            assertTrue(app.repository.importBook(Uri.fromFile(local), app.engine::validate, owner))
            node("fixture book") { it.text?.contains("中文排版") == true }
            delay(750)
            click("书籍排序")
            click("书名")
            until("sort by title") { home.sort == 1 }
            click("书籍排序")
            click("最近阅读")
            until("sort by last read") { home.sort == 0 }
            click("列表视图")
            until("list") { !home.grid }
            click("宫格视图")
            until("grid") { home.grid }
            click("搜索书籍")
            fill("中文排版")
            node("book") { it.text?.contains("中文排版") == true && !it.isEditable }
            node("one result") { it.text?.toString() == "搜索结果 · 1 本" }
            click("取消")
            click("设置")
            click("默认主题与设置")
            click("字体")
            node("original CJK sample") { it.text?.contains("山川与日常，读书也读世界。") == true }
            node("original Latin sample") { it.text?.contains("Reading Aa 0123456789") == true }
            fill("Noto")
            node("font match") { it.text?.contains("Noto") == true && !it.isEditable }
            click("返回")
            click("关闭")
            click("连接与账号")
            node("connection") { it.isEditable }
            click("关闭")
        } finally {
            main { home.selectSort(sort); home.selectGrid(grid); home.finish() }
            app.repository.dao.ownedBooks(owner).singleOrNull { it.hash !in before }?.let {
                app.repository.remove(it, owner)
            }
            local.delete()
        }
    }

    // Compare screen coordinates across tabs rather than baking in a device density.
    private suspend fun headingBounds(prefix: String): android.graphics.Rect {
        val heading = node("heading $prefix") { it.isHeading && it.text?.toString()?.startsWith(prefix) == true }
        return android.graphics.Rect().also(heading::getBoundsInScreen)
    }

    @Test fun offlineDriveFolderSelectionAndBack() = runBlocking<Unit> {
        val id = "review-directory-" + UUID.randomUUID()
        val fixture = top.steeefanie.leafreader.drive.DriveConnection(id, "https://example.invalid",
            "fixture", "离线测试", "user", "device", "本机缓存", "root", status = "unbound")
        val owner = fixture.ownerKey
        val dao = app.database.drive()
        check(app.drive.connection() == null) { "Use the dedicated offline review emulator" }
        var home: LibraryActivity? = null
        try {
            dao.putConnection(fixture)
            dao.putEntries(listOf(
                top.steeefanie.leafreader.drive.RemoteEntry(owner, "notes", "root", "directory", "旅行手记"),
                top.steeefanie.leafreader.drive.RemoteEntry(owner, "one", "notes", "file", "山野地图.pdf", 264040, "pdf", "a".repeat(64)),
                top.steeefanie.leafreader.drive.RemoteEntry(owner, "two", "notes", "file", "远方来信.epub", 768090, "epub", "b".repeat(64)),
                top.steeefanie.leafreader.drive.RemoteEntry(owner, "hidden", "notes", "file", "records.json", 500, "json")
            ))
            app.drive.select(fixture)
            val screen = ins.startActivitySync(Intent(app, LibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
            home = screen
            until("offline root") { screen.cloud.rows.size == 1 }
            // Accessibility bounds include the entry scale until the window animation ends.
            node("shelf ready") { it.isHeading && it.text?.toString()?.startsWith("全部书籍") == true }
            ins.waitForIdleSync()
            delay(650)
            val large = screen.resources.configuration.screenHeightDp >= 535
            val originalTitle = if (large) headingBounds("书库") else null
            val first = headingBounds("全部书籍")
            suspend fun verifyHeadings(page: String, section: String) {
                delay(550)
                if (originalTitle != null) {
                    val title = headingBounds(page)
                    assertEquals("$page left", originalTitle.left, title.left)
                    assertEquals("$page top", originalTitle.top, title.top)
                    assertEquals("$page height", originalTitle.height(), title.height())
                }
                val group = headingBounds(section)
                assertEquals("$section left", first.left, group.left)
                assertEquals("$section top", first.top, group.top)
                assertEquals("$section height", first.height(), group.height())
            }
            click("设置")
            verifyHeadings("设置", "阅读")
            for (name in listOf("应用外观", "云盘", "其他")) {
                val subsection = find(ins.uiAutomation.rootInActiveWindow) {
                    it.isHeading && it.text?.toString() == name
                } ?: continue // Short windows may only compose the first sections.
                assertEquals(name, first.left, android.graphics.Rect().also(subsection::getBoundsInScreen).left)
            }
            click("书库")
            click("云盘")
            verifyHeadings("云盘", "当前账号")
            click("旅行手记")
            until("cached entries") { screen.cloud.rows.size == 2 && screen.cloud.path.size == 2 }
            click("批量下载")
            click("全选")
            node("selected count") { it.text?.toString() == "已选 2 本" }
            click("远方来信.epub")
            node("one selected") { it.text?.toString() == "已选 1 本" }
            click("关闭")
            until("selection closed") { !screen.cloud.selecting }
            click("返回上级目录")
            until("directory back") { screen.cloud.path.size == 1 && screen.cloud.rows.singleOrNull()?.id == "notes" }
            click("书库")
            node("owner isolation") { it.text?.toString() == "从一本书开始" }
        } finally {
            home?.let { main(it::finish) }
            delay(480)
            app.drive.select(null)
            val db = app.database.openHelper.writableDatabase
            db.execSQL("DELETE FROM remote_entries WHERE ownerKey=?", arrayOf(owner))
            db.execSQL("DELETE FROM drive_connections WHERE id=?", arrayOf(id))
        }
    }


    @Test fun settingsPersistenceAndUndo() = runBlocking<Unit> {
        val baseline = app.settings.readAppearance()
        val display = app.settings.read()
        val prefs = app.getSharedPreferences("library-ui", 0)
        val theme = prefs.getInt("theme", 0)
        val home = ins.startActivitySync(Intent(app, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        try {
            delay(1100)
            click("设置")
            node("about entry") { it.text?.toString() == "关于图书" }
            assertNull(find(ins.uiAutomation.rootInActiveWindow) {
                it.contentDescription?.toString() in setOf("切换浅色","切换深色")
            })
            click("关于图书")
            node("app version") { it.text?.toString() == "版本 " + BuildConfig.VERSION_NAME }
            assertNull(find(ins.uiAutomation.rootInActiveWindow) { it.text?.toString() == "图书" })
            node("project entry") { it.text?.toString() == "项目主页" }
            node("credits") { it.text?.toString() == "Glasmio" }
            click("关闭")
            click("触屏翻页")
            withTimeout(5000) { while (app.settings.read().touchTurnPage == display.touchTurnPage) delay(70) }
            click("阅读时显示状态栏")
            withTimeout(5000) { while (app.settings.read().showStatusBar == display.showStatusBar) delay(70) }
            click("深色")
            assertEquals(2, prefs.getInt("theme", -1))
            click("浅色")
            assertEquals(1, prefs.getInt("theme", -1))
            click("默认主题与设置")
            click("深色平静")
            click("浅色纸张")
            withTimeout(5000) { while (app.settings.readAppearance().theme.title != "纸张") delay(70) }
            click("撤回")
            withTimeout(5000) { while (app.settings.readAppearance().theme != baseline.theme) delay(70) }
            click("关闭")
            click("触屏翻页")
            click("阅读时显示状态栏")
            click(listOf("跟随系统", "浅色", "深色")[theme])
            withTimeout(5000) { while (app.settings.read() != display) delay(70) }
            assertEquals(theme, prefs.getInt("theme", -1))
        } finally {
            main { home.finish() }
            prefs.edit().putInt("theme", theme).apply()
            app.settings.updateDisplay { display }
            app.settings.saveAppearance(baseline)
        }
    }


    @Test fun rotationKeepsAppearanceAndFontSearch() = runBlocking<Unit> {
        val home = ins.startActivitySync(Intent(app, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        val previous = home.requestedOrientation
        try {
            delay(950)
            click("设置")
            click("默认主题与设置")
            until("open appearance") { home.appearance != null }
            main { home.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            until("landscape") { home.window.decorView.width > home.window.decorView.height }
            delay(1150)
            assertFalse(home.isDestroyed)
            assertNotNull(home.appearance)
            node("landscape font") { it.text?.toString() == "字体" }
            main { home.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            until("portrait") { home.window.decorView.height > home.window.decorView.width }
            delay(950)
            click("字体")
            fill("Noto")
            // ACTION_SET_TEXT can set text without focusing the keyboard. A synthetic back
            // gesture in that case would pop the picker instead of dismissing an IME.
            node("initial font filter") { it.isEditable && it.text?.toString() == "Noto" }
            main { home.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            until("font landscape") { home.window.decorView.width > home.window.decorView.height }
            delay(1050)
            node("preserved font filter") { it.isEditable && it.text?.toString() == "Noto" }
        } finally {
            main { home.requestedOrientation = previous; home.finish() }
            delay(1200)
        }
    }

}
