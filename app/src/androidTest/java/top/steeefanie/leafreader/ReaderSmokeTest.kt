@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package top.steeefanie.leafreader

import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.readium.r2.navigator.OverflowableNavigator
import top.steeefanie.leafreader.reader.ReaderActivity
import top.steeefanie.leafreader.reader.epub.NativeEpubView
import top.steeefanie.leafreader.reader.epub.NativeEpubNavigatorFragment
import top.steeefanie.leafreader.storage.Book
import top.steeefanie.leafreader.storage.ReadingSettings
import java.io.File
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.publication.services.positions
import top.steeefanie.leafreader.storage.Progress
import top.steeefanie.leafreader.storage.BookAppearanceOverrides
import top.steeefanie.leafreader.storage.ReadingAppearance
import top.steeefanie.leafreader.storage.ReadingTheme
import top.steeefanie.leafreader.storage.TypographyOptions
import top.steeefanie.leafreader.ui.dp

class ReaderSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as ReaderApplication

    @Test fun epubImportRenderTurnAndRestore() = exercise("sample.epub")
    @Test fun pdfImportRenderTurnAndRestore() = exercise("sample.pdf")

    @Test fun phonePageCounterFollowsToolsWithoutResizingEitherBookFormat() = runBlocking {
        assumeTrue(BuildConfig.PHONE_EDITION)
        val original = app.settings.read()
        try {
            for (name in listOf("sample.epub", "sample.pdf")) {
                app.repository.importBook(Uri.fromFile(fixture(name)), app.engine::validate)
                val book = app.repository.books.first().first { it.format == name.substringAfterLast('.') }
                val intent = Intent(app, ReaderActivity::class.java).putExtra("bookHash", book.hash)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                for (legacy in listOf(false, true)) {
                    app.settings.save(original.copy(showPageNumbers = legacy))
                    val reader = instrumentation.startActivitySync(intent) as ReaderActivity
                    try {
                        lateinit var navigator: OverflowableNavigator
                        awaitUi {
                            val found = reader.supportFragmentManager.findFragmentByTag("navigator") as? OverflowableNavigator
                            if ((found?.publicationView?.width ?: 0) <= 0) false
                            else { navigator = checkNotNull(found); true }
                        }
                        delay(1100)
                        val view = navigator.publicationView
                        var viewport = 0 to 0
                        var position: Int? = null
                        val screen = IntArray(2)
                        instrumentation.runOnMainSync {
                            assertFalse("The reader must open without a page counter", visibleCounter(reader.window.decorView))
                            viewport = view.width to view.height
                            position = navigator.currentLocator.value.locations.position
                            view.getLocationOnScreen(screen)
                        }
                        tap(screen[0] + viewport.first / 2f, screen[1] + viewport.second / 2f)
                        awaitUi { visibleCounter(reader.window.decorView) }
                        instrumentation.runOnMainSync {
                            val label = checkNotNull(findView(reader.window.decorView) {
                                it.isShown && it.contentDescription?.startsWith("阅读页码") == true
                            }) as TextView
                            val page = checkNotNull(Regex("""第 (\d+) 页（共 (\d+) 页）""").matchEntire(label.text))
                            assertTrue(page.groupValues[1].toInt() in 1..page.groupValues[2].toInt())
                            val footer = label.parent as ViewGroup
                            assertNull(footer.background)
                            assertEquals(reader.dp(6), footer.getChildAt(0).height)
                            assertEquals(viewport, view.width to view.height)
                            assertEquals(position, navigator.currentLocator.value.locations.position)
                            reader.onBackPressedDispatcher.onBackPressed()
                            assertFalse(visibleCounter(reader.window.decorView))
                            assertEquals(viewport, view.width to view.height)
                        }
                    } finally {
                        instrumentation.runOnMainSync { reader.finish() }
                        instrumentation.waitForIdleSync()
                    }
                }
            }
        } finally { app.settings.save(original) }
    }

    @Test fun phoneThemePanelPreviewsBookTypographyAndClearsOverrides() = runBlocking {
        assumeTrue(BuildConfig.PHONE_EDITION)
        val original = app.settings.readAppearance()
        val defaults = ReadingAppearance(ReadingTheme.ORIGINAL, original.settings.copy(fontSize = 22.0, lineHeight = 1.6, margins = .75))
        try {
            app.settings.saveAppearance(defaults)
            for (format in listOf("epub", "pdf")) {
                app.repository.importBook(Uri.fromFile(fixture("sample.$format")), app.engine::validate)
                val book = app.repository.books.first().first { it.format == format }
                val saved = app.settings.readBookAppearance(book.hash).overrides
                val initial = if (format == "epub") BookAppearanceOverrides(lineHeight = 1.8)
                    else BookAppearanceOverrides.Empty
                app.settings.saveBookAppearance(book.hash, initial)
                val intent = Intent(app, ReaderActivity::class.java).putExtra("bookHash", book.hash)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val reader = instrumentation.startActivitySync(intent) as ReaderActivity
                try {
                    val screen = Rect()
                    awaitUi {
                        val view = (reader.supportFragmentManager.findFragmentByTag("navigator") as? OverflowableNavigator)
                            ?.publicationView
                        if (view == null || view.width <= 0 || view.height <= 0) false
                        else if (view is NativeEpubView && view.chapterLayout == null) false
                        else view.getGlobalVisibleRect(screen)
                    }
                    if (format == "epub") instrumentation.runOnMainSync {
                        val navigator = reader.supportFragmentManager.findFragmentByTag("navigator") as OverflowableNavigator
                        val layout = checkNotNull((navigator.publicationView as NativeEpubView).chapterLayout)
                        val density = reader.resources.displayMetrics.density
                        assertEquals(18f, layout.marginHorizontal / density, .1f)
                        assertEquals(13.5f, layout.marginTop / density, .1f)
                        assertEquals(13.5f, layout.marginBottom / density, .1f)
                    }
                    delay(1100)
                    tap(screen.exactCenterX(), screen.exactCenterY())
                    fun more() = findView(reader.window.decorView) { it.contentDescription == "更多阅读操作" }
                    awaitUi { more()?.isShown == true }
                    instrumentation.runOnMainSync { assertTrue(checkNotNull(more()).performClick()) }
                    assertTrue(awaitNode { it.contentDescription == "主题与设置" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    awaitNode { it.contentDescription == "浅色原始" && it.isSelected }
                    val themeNames = ReadingTheme.entries.map { (if (it.dark) "深色" else "浅色") + it.title }
                    val positions = settledThemeBounds(themeNames)
                    val rows = positions.groupBy(Rect::centerY).toSortedMap().values.toList()
                    assertEquals("Theme card bounds: $positions", 2, rows.size)
                    assertEquals(listOf(3, 3), rows.map { it.size })
                    val columns = rows.map { row -> row.map(Rect::centerX).sorted() }
                    assertEquals(3, columns.first().distinct().size)
                    assertEquals(columns.first(), columns.last())
                    val close = bounds(awaitNode { it.contentDescription == "关闭" })
                    val title = bounds(awaitNode { it.text == "主题与设置" })
                    assertEquals(reader.dp(48), close.width())
                    assertEquals(reader.dp(48), close.height())
                    assertTrue(close.right < title.centerX())
                    assertEquals(format == "epub", awaitNode { it.contentDescription == "跟随默认" }.isEnabled)
                    assertFalse(windowNodes().any { it.text?.toString() in listOf("详细排版", "大小", "浅色", "深色") })
                    assertFalse(windowNodes().any { it.text == "跟随默认" })
                    awaitNode { it.text == "然后，亏你打倒了怪物，我才能觉醒成为贤者……谢谢你，时之勇者。\n林克……你长大了呢。" }
                    if (format == "epub") {
                        val size = awaitNode { it.contentDescription?.startsWith("字号，22") == true }
                        assertEquals(5, windowNodes().count { it.className == "android.widget.SeekBar" })
                        assertTrue(size.performAction(android.R.id.accessibilityActionSetProgress, Bundle().apply {
                            putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, TypographyOptions.sizes.indexOf(24.0).toFloat())
                        }))
                        awaitNode { it.contentDescription?.startsWith("字号，24") == true }
                    } else {
                        assertFalse(windowNodes().any { it.className == "android.widget.SeekBar" })
                    }
                    assertTrue(awaitNode { it.contentDescription == "深色纸张" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    awaitNode { it.contentDescription == "深色纸张" && it.isSelected }
                    awaitNode { it.contentDescription == "浅色原始" && !it.isSelected }
                    if (format == "epub") awaitNode { it.contentDescription?.startsWith("字号，24") == true }
                    withTimeout(5000) {
                        val changed = initial.copy(theme = ReadingTheme.PAPER_DARK, fontSize = if (format == "epub") 24.0 else null)
                        while (app.settings.readBookAppearance(book.hash).overrides != changed) delay(50)
                    }
                    assertEquals(defaults, app.settings.readAppearance())
                    if (format == "epub") {
                        val inheritedMargin = if (defaults.settings.margins == .25) .5 else .25
                        val newDefaults = defaults.copy(settings = defaults.settings.copy(margins = inheritedMargin))
                        app.settings.saveAppearance(newDefaults)
                        val effective = app.settings.readBookAppearance(book.hash).effective
                        assertEquals(ReadingTheme.PAPER_DARK, effective.theme)
                        assertEquals(24.0, effective.settings.fontSize, .001)
                        assertEquals(1.8, effective.settings.lineHeight, .001)
                        assertEquals(inheritedMargin, effective.settings.margins, .001)
                        assertEquals(newDefaults, app.settings.readBookAppearance("unmodified-appearance-fixture").effective)
                        app.settings.saveAppearance(defaults)
                    }
                    val reset = awaitNode { it.contentDescription == "跟随默认" && it.isEnabled }
                    assertTrue(reset.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    awaitNode { it.contentDescription == "浅色原始" && it.isSelected }
                    awaitNode { it.contentDescription == "跟随默认" && !it.isEnabled }
                    if (format == "epub") {
                        awaitNode { it.contentDescription?.startsWith("字号，22") == true }
                        awaitNode { it.contentDescription?.startsWith("行距，1.6") == true }
                    }
                    withTimeout(5000) {
                        while (app.settings.readBookAppearance(book.hash).overrides != BookAppearanceOverrides.Empty) delay(50)
                    }
                    assertTrue(awaitNode { it.contentDescription == "关闭" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                } finally {
                    instrumentation.runOnMainSync { reader.finish() }
                    instrumentation.waitForIdleSync()
                    app.settings.saveBookAppearance(book.hash, saved)
                }
            }
        } finally {
            app.settings.saveAppearance(original)
        }
    }

    @Test fun paperBooksInheritUnchangedFieldsAndResetIndependently() = runBlocking {
        assumeTrue(!BuildConfig.PHONE_EDITION)
        val original = app.settings.read()
        val defaults = ReadingSettings(fontSize = 20.0)
        val owner = "paper-layout-" + java.util.UUID.randomUUID()
        val saved = mutableMapOf<Book, BookAppearanceOverrides>()

        suspend fun importFixture(name: String): Book {
            val file = File.createTempFile("paper-book-", ".epub", app.cacheDir)
            try {
                instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
                app.repository.importBook(Uri.fromFile(file), app.engine::validate, owner)
            } finally { file.delete() }
            val book = app.repository.dao.ownedBooks(owner).single { item -> saved.keys.none { it.hash == item.hash } }
            saved[book] = app.settings.readBookAppearance(book.hash).overrides
            app.settings.saveBookAppearance(book.hash, BookAppearanceOverrides.Empty)
            return book
        }

        suspend fun open(book: Book, expected: ReadingSettings, action: suspend (NativeEpubNavigatorFragment) -> Unit) {
            val intent = Intent(app, ReaderActivity::class.java).putExtra("bookHash", book.hash)
                .putExtra("ownerKey", owner).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val reader = instrumentation.startActivitySync(intent) as ReaderActivity
            try {
                lateinit var nav: NativeEpubNavigatorFragment
                val viewport = Rect()
                awaitUi {
                    val fragment = reader.supportFragmentManager.findFragmentByTag("navigator") as? NativeEpubNavigatorFragment
                    if (fragment == null || fragment.pageCount == 0) false
                    else { nav = fragment; fragment.publicationView.getGlobalVisibleRect(viewport) }
                }
                assertEquals(expected, nav.settings)
                tap(viewport.exactCenterX(), viewport.exactCenterY())
                assertTrue(awaitNode { it.contentDescription == "排版" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode { it.contentDescription == "增大字号" && it.isEnabled }
                action(nav)
            } finally {
                instrumentation.runOnMainSync { reader.finish() }
                instrumentation.waitForIdleSync()
            }
        }

        suspend fun expectOverrides(book: Book, value: BookAppearanceOverrides) = withTimeout(5000) {
            while (app.settings.readBookAppearance(book.hash).overrides != value) delay(40)
        }

        try {
            app.settings.save(defaults)
            val a = importFixture("traditional.epub")
            val b = importFixture("sample.epub")
            open(a, defaults) { nav ->
                assertFalse(awaitNode { it.text == "跟随默认" }.isEnabled)
                assertTrue(awaitNode { it.contentDescription == "增大字号" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitUi { nav.settings.fontSize == 22.0 }
                expectOverrides(a, BookAppearanceOverrides(fontSize = 22.0))
            }
            assertEquals(defaults, app.settings.read())
            open(b, defaults) {
                assertTrue(awaitNode { it.contentDescription == "增大行距" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                expectOverrides(b, BookAppearanceOverrides(lineHeight = 1.8))
            }
            val changed = defaults.copy(fontSize = 27.0, margins = .5)
            app.settings.saveTypography(changed)
            open(a, changed.copy(fontSize = 22.0)) { nav ->
                assertTrue(awaitNode { it.text == "跟随默认" && it.isEnabled }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode { it.text == "跟随默认" && !it.isEnabled }
                awaitUi { nav.settings == changed }
                expectOverrides(a, BookAppearanceOverrides.Empty)
            }
            assertEquals(changed, app.settings.read())
            val latest = changed.copy(fontSize = 24.0)
            app.settings.saveTypography(latest)
            assertEquals(latest, app.settings.readBookAppearance(a.hash).effective.settings)
            assertEquals(latest.copy(lineHeight = 1.8), app.settings.readBookAppearance(b.hash).effective.settings)
        } finally {
            app.settings.save(original)
            for ((book, prior) in saved) {
                app.settings.saveBookAppearance(book.hash, prior)
                app.repository.remove(book, owner)
            }
        }
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private suspend fun settledThemeBounds(names: List<String>): List<Rect> = withTimeout(15_000) {
        // The panel translates as it opens, so compare one stationary tree snapshot.
        var previous: List<Rect>? = null
        var settled: List<Rect>? = null
        while (settled == null) {
            val nodes = windowNodes().filter { it.isVisibleToUser }.associateBy { it.contentDescription?.toString() }
            val positions = names.mapNotNull { nodes[it]?.let(::bounds) }
                .takeIf { it.size == names.size && it.none(Rect::isEmpty) }
            if (positions != null && positions == previous) settled = positions
            previous = positions
            if (settled == null) delay(75)
        }
        checkNotNull(settled)
    }

    private fun windowNodes(): List<AccessibilityNodeInfo> {
        fun descendants(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
            listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::descendants)
        return instrumentation.uiAutomation.rootInActiveWindow?.let(::descendants).orEmpty()
    }

    private suspend fun awaitNode(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo = withTimeout(15_000) {
        var found: AccessibilityNodeInfo? = null
        while (found == null) {
            found = windowNodes().firstOrNull(match)
            if (found == null) delay(50)
        }
        checkNotNull(found)
    }

    private suspend fun awaitUi(check: () -> Boolean) = withTimeout(15_000) {
        var done = false
        while (!done) {
            instrumentation.runOnMainSync { done = check() }
            if (!done) delay(100)
        }
    }

    private fun visibleCounter(view: View): Boolean = view.isShown &&
        (view.contentDescription?.startsWith("阅读页码") == true ||
            view is ViewGroup && (0 until view.childCount).any { visibleCounter(view.getChildAt(it)) })

    private fun findView(view: View, match: (View) -> Boolean): View? =
        if (match(view)) view else (view as? ViewGroup)?.let { parent ->
            (0 until parent.childCount).firstNotNullOfOrNull { findView(parent.getChildAt(it), match) }
        }

    private fun tap(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, x, y, 0).let {
                try { instrumentation.sendPointerSync(it) } finally { it.recycle() }
            }
        }
    }

    @Test fun epubSearchFindsChineseText() = runBlocking {
        val publication = app.engine.open(fixture("sample.epub"))
        try {
            val iterator = publication.search("山川") ?: error("No search service")
            try { assertTrue(iterator.next().getOrNull()!!.locators.isNotEmpty()) }
            finally { iterator.close() }
        } finally { publication.close() }
    }

    @Test fun pdfTextLayerCanBeSearched() {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(app)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(fixture("sample.pdf")).use { document ->
            val stripper = com.tom_roush.pdfbox.text.PDFTextStripper()
            stripper.startPage = 2; stripper.endPage = 2
            assertTrue(stripper.getText(document).contains("mountain"))
        }
    }

    @Test fun fontSettingsPersist() = runBlocking {
        val original = app.settings.read()
        try {
            val value = original.copy(fontSize = 24.0, lineHeight = 2.0, paragraphSpacing = .75, margins = .5, font = "source-han-serif", fontWeight = 1.5, showPageNumbers = false, showStatusBar = false)
            app.settings.save(value)
            assertEquals(value, app.settings.read())
        } finally { app.settings.save(original) }
    }

    @Test fun typographyEditsAndUndoPreserveNewerDisplaySwitches() = runBlocking {
        val original = app.settings.read()
        val display = original.copy(
            showPageNumbers = !original.showPageNumbers,
            showStatusBar = !original.showStatusBar,
            touchTurnPage = !original.touchTurnPage,
        )
        try {
            app.settings.updateDisplay { it.copy(showPageNumbers = display.showPageNumbers) }
            app.settings.updateDisplay { it.copy(showStatusBar = display.showStatusBar) }
            app.settings.updateDisplay { it.copy(touchTurnPage = display.touchTurnPage) }
            assertEquals(display, app.settings.read())

            // The open panel still has the display switches from before the edits.
            val edited = original.copy(fontSize = 24.0, lineHeight = 2.0, paragraphSpacing = .75,
                margins = .5, font = "source-han-serif", fontWeight = 1.5)
            app.settings.saveTypography(edited)
            assertEquals(edited.copy(showPageNumbers = display.showPageNumbers, showStatusBar = display.showStatusBar,
                touchTurnPage = display.touchTurnPage), app.settings.read())
            app.settings.saveTypography(original)
            assertEquals(display, app.settings.read())
        } finally { app.settings.save(original) }
    }

    @Test fun readingThemeAndTypographyPersistIndependently() = runBlocking {
        val initialTheme = app.settings.readTheme()
        val original = app.settings.read()
        try {
            for (choice in ReadingTheme.entries) {
                app.settings.saveTheme(choice)
                assertEquals(original, app.settings.read())
                app.settings.save(original)
                assertEquals(choice, app.settings.readTheme())
            }
        } finally {
            app.settings.saveTheme(initialTheme)
        }
    }

    @Test fun damagedFileDoesNotEnterLibrary() = runBlocking {
        val file = fixture("broken.epub")
        val count = app.repository.books.first().size
        try {
            app.repository.importBook(Uri.fromFile(file), app.engine::validate)
            fail("Damaged input must fail")
        } catch (_: IllegalStateException) { }
        assertEquals(count, app.repository.books.first().size)
    }

    private fun fixture(name: String): File = File(app.cacheDir, name).apply {
        instrumentation.context.assets.open(name).use { input -> outputStream().use { input.copyTo(it) } }
    }

    private fun exercise(name: String) = runBlocking {
        val file = fixture(name)
        app.repository.importBook(Uri.fromFile(file), app.engine::validate)
        assertFalse(app.repository.importBook(Uri.fromFile(file), app.engine::validate))
        val book = app.repository.books.first().first { it.format == name.substringAfterLast('.') }
        // Each run starts at page one, independent of progress left by earlier test runs.
        val publication = app.engine.open(app.repository.file(book))
        try {
            val first = publication.positions().first()
            app.repository.dao.putProgress(Progress(book.hash, book.format, first.toJSON().toString(), System.currentTimeMillis()))
        } finally { publication.close() }
        val intent = Intent(app, ReaderActivity::class.java).putExtra("bookHash", book.hash).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as ReaderActivity
        try {
            var navigator: OverflowableNavigator? = null
            withTimeout(45000) {
                while (navigator == null) {
                    instrumentation.runOnMainSync {
                        navigator = activity.supportFragmentManager.findFragmentByTag("navigator") as? OverflowableNavigator
                    }
                    delay(100)
                }
            }
            // Wait for asynchronous EPUB/PDF page rendering, then turn via the real navigator.
            delay(2500)
            var before = ""
            instrumentation.runOnMainSync { before = navigator!!.currentLocator.value.toJSON().toString(); navigator!!.goForward(false) }
            var after = before
            withTimeout(15000) {
                while (after == before) {
                    delay(100)
                    instrumentation.runOnMainSync { after = navigator!!.currentLocator.value.toJSON().toString() }
                }
            }
            assertNotEquals(before, after)
            delay(500)
            instrumentation.runOnMainSync { after = navigator!!.currentLocator.value.toJSON().toString() }
            instrumentation.uiAutomation.takeScreenshot()?.let { screenshot ->
                File(app.cacheDir, "${book.format}-reading.png").outputStream().use {
                    screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                screenshot.recycle()
            }
            instrumentation.runOnMainSync { activity.finish() }
            val targetPosition = org.json.JSONObject(after).getJSONObject("locations").optInt("position")
            var saved = app.repository.dao.progress(book.hash)
            withTimeout(10000) {
                while (saved == null || org.json.JSONObject(saved!!.locator).getJSONObject("locations").optInt("position") != targetPosition) {
                    delay(100)
                    saved = app.repository.dao.progress(book.hash)
                }
            }
            val persisted = saved!!
            assertTrue(persisted.locator.isNotEmpty())
            val reopened = instrumentation.startActivitySync(intent) as ReaderActivity
            try {
                var restored: String? = null
                withTimeout(45000) {
                    while (restored == null) {
                        delay(100)
                        instrumentation.runOnMainSync {
                            val nav = reopened.supportFragmentManager.findFragmentByTag("navigator") as? OverflowableNavigator
                            restored = nav?.currentLocator?.value?.href?.toString()
                        }
                    }
                }
                assertEquals(org.json.JSONObject(persisted.locator).getString("href"), restored)
                instrumentation.runOnMainSync {
                    val nav = reopened.supportFragmentManager.findFragmentByTag("navigator") as OverflowableNavigator
                    val expected = org.readium.r2.shared.publication.Locator.fromJSON(org.json.JSONObject(persisted.locator))!!
                    assertEquals(expected.locations.position, nav.currentLocator.value.locations.position)
                }
            } finally { instrumentation.runOnMainSync { reopened.finish() } }
        } finally { instrumentation.runOnMainSync { if (!activity.isFinishing) activity.finish() } }
    }
}
