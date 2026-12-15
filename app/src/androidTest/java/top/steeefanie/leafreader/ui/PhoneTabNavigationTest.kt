package top.steeefanie.leafreader.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.drive.DriveActivity
import top.steeefanie.leafreader.library.LibraryActivity

class PhoneTabNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()

    @Suppress("DEPRECATION")
    @Test fun quickTapAndDragSwitchOnceAndReturningRestoresTheLibraryTab() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        var settingsResumes = 0
        var driveResumes = 0
        val opened = mutableSetOf<Activity>()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.RESUMED) {
                opened += activity
                when (activity) {
                    is SettingsActivity -> settingsResumes++
                    is DriveActivity -> driveResumes++
                    else -> Unit
                }
            }
        }
        instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) }
        try {
            val library = instrumentation.startActivitySync(Intent(instrumentation.targetContext, LibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
            awaitTabLayout(library)
            instrumentation.runOnMainSync {
                val bar = tabBar(library)
                assertTrue(bar.getChildAt(0).isSelected)
                listOf("书库", "云盘", "设置").forEachIndexed { index, name ->
                    val tab = bar.getChildAt(index) as ViewGroup
                    assertEquals(name, tab.contentDescription)
                    assertEquals(1, tab.childCount)
                    val icon = tab.getChildAt(0) as ImageView
                    assertTrue(icon.drawable.current is NavigationIcon)
                    assertEquals(library.dp(28), icon.width)
                    assertEquals(icon.width, icon.height)
                    assertTrue(kotlin.math.abs(icon.left + icon.right - tab.width) <= 1)
                    assertTrue(kotlin.math.abs(2 * tab.top + icon.top + icon.bottom - bar.height) <= 1)
                    val pixels = IntArray(icon.width * icon.height)
                    val bitmap = Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888)
                    try {
                        val canvas = Canvas(bitmap)
                        canvas.translate(-(tab.left + icon.left).toFloat(), -(tab.top + icon.top).toFloat())
                        bar.draw(canvas)
                        bitmap.getPixels(pixels, 0, icon.width, 0, 0, icon.width, icon.height)
                    } finally {
                        bitmap.recycle()
                    }
                    val expected = if (tab.isSelected) library.palette.accent else library.palette.ink
                    assertTrue(pixels.count { it == expected } > pixels.size / 4)
                    if (name == "设置") assertEquals(Color.TRANSPARENT, pixels[icon.width * (icon.height / 2) + icon.width / 2])
                }
                val capsule = bar.parent as View
                val stage = capsule.parent as View
                val insets = checkNotNull(ViewCompat.getRootWindowInsets(stage))
                assertTrue("The system navigation bar must be visible when it has a reserved area", systemNavigationReady(insets))
                assertEquals(Color.TRANSPARENT, library.window.navigationBarColor)
                if (Build.VERSION.SDK_INT >= 29) assertFalse(library.window.isNavigationBarContrastEnforced)
                val obstruction = maxOf(insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom,
                    insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout()).bottom)
                val gesture = if (Build.VERSION.SDK_INT >= 29)
                    insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()).bottom else 0
                val gap = stage.height - capsule.bottom
                val shadowGap = navigationShadowGap(capsule.height, library.resources.displayMetrics.density)
                assertTrue(gap >= shadowGap)
                assertEquals(bar.paddingTop, bar.paddingBottom)
                if (gesture > gap) {
                    val now = SystemClock.uptimeMillis()
                    val touch = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, bar.width / 2f,
                        bar.height - (gesture - gap) + .5f, 0)
                    try { assertFalse(bar.dispatchTouchEvent(touch)) } finally { touch.recycle() }
                }
                if (obstruction > 0) assertTrue(gap >= obstruction + library.dp(4))
                else assertEquals(maxOf(shadowGap, gesture - library.dp(12)), gap)
                val message = library.findViewById<View>(R.id.tab_message)
                assertEquals(gap + capsule.height + library.dp(12),
                    (message.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

                // Moving over the destination cannot commit before release. Reversing the drag
                // or cancelling returns to the starting option without launching an Activity.
                drag(bar, reverse = true, cancel = false)
                drag(bar, reverse = false, cancel = true)
            }
            SystemClock.sleep(420)
            instrumentation.runOnMainSync {
                assertEquals(0, settingsResumes)
                assertTrue(tabBar(library).getChildAt(0).isSelected)
                val settingsTab = tabBar(library).getChildAt(2)
                settingsTab.performClick()
                settingsTab.performClick()
            }
            val settings = awaitResumed(SettingsActivity::class.java)
            awaitTabLayout(settings)
            instrumentation.runOnMainSync {
                val bar = tabBar(settings)
                assertTrue(bar.getChildAt(2).isSelected)
                assertEquals(1, settingsResumes)
                drag(bar, reverse = false, cancel = false, from = 2, to = 0)
                // A late overlapping input must not start a second navigation from the outgoing Activity.
                assertFalse(bar.isEnabled)
                bar.getChildAt(1).performClick()
            }
            val returned = awaitResumed(LibraryActivity::class.java)
            awaitTabLayout(returned)
            instrumentation.runOnMainSync {
                assertTrue(returned === library)
                assertEquals(0, driveResumes)
                assertTrue(tabBar(returned).getChildAt(0).isSelected)
                tabBar(returned).getChildAt(2).performClick()
            }
            val reopened = awaitResumed(SettingsActivity::class.java)
            instrumentation.runOnMainSync { reopened.onBackPressedDispatcher.onBackPressed() }
            awaitTabLayout(awaitResumed(LibraryActivity::class.java))
            instrumentation.runOnMainSync {
                assertEquals(0, driveResumes)
                assertEquals(2, settingsResumes)
                assertTrue(tabBar(library).getChildAt(0).isSelected)
                assertNull(tabBar(library).captureMotion())
            }
        } finally {
            instrumentation.runOnMainSync {
                monitor.removeLifecycleCallback(callback)
                opened.forEach { if (!it.isFinishing && !it.isDestroyed) it.finish() }
            }
        }
    }

    @Test fun draggingTintsOnlyInkInsideTheRoundLensBeforeSelectionCommits() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val colors = context.palette
            for (vertical in listOf(false, true)) {
                // Solid foreground across both options makes the curved edge observable at every pixel.
                val bar = PhoneSelectionBar(context, 4, 0, vertical = vertical) { error("Unexpected commit") }
                bar.layoutDirection = View.LAYOUT_DIRECTION_LTR
                repeat(2) {
                    bar.addOption(object : View(context) {
                        override fun onDraw(canvas: Canvas) { canvas.drawColor(colors.ink) }
                    })
                }
                val width = context.dp(168)
                val height = context.dp(if (vertical) 104 else 56)
                if (!vertical) bar.setBottomGestureInset(context.dp(12))
                bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                bar.layout(0, 0, width, height)
                assertEquals(bar.paddingTop, bar.paddingBottom)
                val now = SystemClock.uptimeMillis()
                fun touch(action: Int, x: Int, y: Int): Boolean {
                    val event = MotionEvent.obtain(now, now, action, context.dp(x).toFloat(), context.dp(y).toFloat(), 0)
                    return try { bar.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                if (!vertical) assertFalse(touch(MotionEvent.ACTION_DOWN, 44, 50))
                assertTrue(touch(MotionEvent.ACTION_DOWN, if (vertical) 84 else 44, 28))
                assertTrue(touch(MotionEvent.ACTION_MOVE, 84, if (vertical) 52 else 28))
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    bar.draw(Canvas(bitmap))
                    assertTrue(bar.getChildAt(0).isSelected)
                    fun pixel(x: Int, y: Int) = bitmap.getPixel(context.dp(x), context.dp(y))
                    if (vertical) {
                        assertEquals(colors.ink, pixel(84, 20))
                        assertEquals(colors.accent, pixel(84, 36))
                        assertEquals(colors.accent, pixel(84, 68))
                        assertEquals(colors.ink, pixel(8, 72))
                    } else {
                        assertEquals(colors.ink, pixel(36, 28))
                        assertEquals(colors.accent, pixel(52, 28))
                        assertEquals(colors.accent, pixel(116, 28))
                        assertEquals(colors.ink, pixel(120, 8))
                    }
                } finally {
                    bitmap.recycle()
                    bar.restoreSelection(0)
                }
            }
        }
    }

    @Test fun verticalDragDelegatesFromAnOverlayAndFromAControlThatHoldsHorizontalTouch() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        val library = instrumentation.startActivitySync(Intent(instrumentation.targetContext, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        val headerHeight = library.dp(56)
        var rowClicks = 0
        var headerClicks = 0
        lateinit var dispatchGesture: (Int, Int) -> Unit
        try {
            instrumentation.runOnMainSync {
                val scroller = ScrollView(library)
                val stage = PhoneScrollStage(library) { scroller }
                val backdrop = stage.createScrollBackdrop().apply {
                    addView(scroller, FrameLayout.LayoutParams(-1, -1).apply { topMargin = headerHeight })
                }
                stage.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
                scroller.addView(LinearLayout(library).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(Button(library).apply {
                        setOnClickListener { rowClicks++ }
                        setOnTouchListener { view, event ->
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) view.parent.requestDisallowInterceptTouchEvent(true)
                            false
                        }
                    }, LinearLayout.LayoutParams(-1, library.dp(72)))
                    addView(View(library), LinearLayout.LayoutParams(-1, library.dp(600)))
                })
                stage.addView(Button(library).apply { setOnClickListener { headerClicks++ } },
                    FrameLayout.LayoutParams(-1, headerHeight))
                val size = library.dp(220)
                library.addContentView(stage, FrameLayout.LayoutParams(size, size))
                val exact = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
                stage.measure(exact, exact)
                stage.layout(0, 0, size, size)

                dispatchGesture = { y, end ->
                    val down = SystemClock.uptimeMillis()
                    fun send(action: Int, h: Int, dt: Long) {
                        val motion = MotionEvent.obtain(down, down + dt, action, size / 2f, h.toFloat(), 0)
                        try { stage.dispatchTouchEvent(motion) } finally { motion.recycle() }
                    }
                    send(MotionEvent.ACTION_DOWN, y, 0)
                    if (end != y) {
                        send(MotionEvent.ACTION_MOVE, (y + end) / 2, 70)
                        send(MotionEvent.ACTION_MOVE, end, 120)
                    }
                    send(MotionEvent.ACTION_UP, end, 160)
                }

                dispatchGesture(headerHeight + library.dp(32), library.dp(8))
                assertTrue(scroller.scrollY > 0)
                val afterRow = scroller.scrollY
                dispatchGesture(headerHeight / 2, -library.dp(48))
                assertTrue(scroller.scrollY > afterRow)
            }
            // Native Button clicks are posted after ACTION_UP. Drain them before checking each gesture outcome.
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertEquals(0, rowClicks)
                assertEquals(0, headerClicks)
                dispatchGesture(headerHeight / 2, headerHeight / 2)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertEquals(1, headerClicks)
            }
        } finally {
            instrumentation.runOnMainSync { library.finish() }
        }
    }

    private fun tabBar(activity: Activity): PhoneSelectionBar {
        fun find(view: View): PhoneSelectionBar? {
            if (view is PhoneSelectionBar && view.getChildAt(0)?.contentDescription == "书库") return view
            if (view is ViewGroup) for (index in 0 until view.childCount) find(view.getChildAt(index))?.let { return it }
            return null
        }
        return checkNotNull(find(activity.window.decorView))
    }

    private fun drag(bar: PhoneSelectionBar, reverse: Boolean, cancel: Boolean, from: Int = 0, to: Int = 2) {
        fun center(index: Int): Float = bar.getChildAt(index).let { (it.left + it.right) / 2f }
        val start = center(from)
        val towardTarget = start + (center(to) - start) * .92f
        val down = SystemClock.uptimeMillis()
        var event = 0L
        fun send(action: Int, x: Float) {
            val motion = MotionEvent.obtain(down, down + event++, action, x, bar.height / 2f, 0)
            try { assertTrue(bar.dispatchTouchEvent(motion)) } finally { motion.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, start)
        send(MotionEvent.ACTION_MOVE, towardTarget)
        assertTrue(bar.getChildAt(from).isSelected)
        if (reverse) send(MotionEvent.ACTION_MOVE, start)
        send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, if (reverse) start else towardTarget)
    }

    private fun <T : Activity> awaitResumed(type: Class<T>): T {
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var activity: T? = null
            instrumentation.runOnMainSync {
                activity = monitor.getActivitiesInStage(Stage.RESUMED).firstOrNull(type::isInstance)?.let(type::cast)
            }
            activity?.let { return it }
            SystemClock.sleep(16)
        }
        error("${type.simpleName} did not resume")
    }

    private fun awaitTabLayout(activity: Activity) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync {
                val bar = tabBar(activity)
                // The first insets may arrive before the focused window restores its system bars.
                val insets = ViewCompat.getRootWindowInsets(bar)
                ready = bar.isEnabled && bar.isLaidOut && bar.hasWindowFocus() &&
                    insets != null && systemNavigationReady(insets)
            }
            if (ready) return
            SystemClock.sleep(16)
        }
        error("${activity.javaClass.simpleName} tab bar or system navigation did not become ready")
    }

    private fun systemNavigationReady(insets: WindowInsetsCompat): Boolean {
        val navigationBars = WindowInsetsCompat.Type.navigationBars()
        return insets.getInsetsIgnoringVisibility(navigationBars) == Insets.NONE || insets.isVisible(navigationBars)
    }
}
