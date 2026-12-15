package top.steeefanie.leafreader.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.storage.ReadingSettings

class GlassSettingsControlsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun pressedTypographyShadowFadesAcrossTheRowBoundaryAtBothEnds() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        val activity = instrumentation.startActivitySync(Intent(context, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SettingsActivity
        try {
            instrumentation.runOnMainSync {
                // A detached control snaps to the fully held state without depending on animation timing.
                val controls = PhoneTypographyControls(activity, ReadingSettings()) {}.apply { setSize(340, 320) }
                val row = controls.getChildAt(0) as ViewGroup
                val slider = row.getChildAt(2) as DiscreteSettingBar
                val density = activity.resources.displayMetrics.density
                val bitmap = Bitmap.createBitmap(controls.width, controls.height, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    val y = row.top + slider.bottom
                    for (atLeft in listOf(true, false)) {
                        val x = if (atLeft) 1 else (slider.width / density).toInt() - 1
                        val touch = Touch(slider)
                        touch.send(MotionEvent.ACTION_DOWN, x, 25)
                        bitmap.eraseColor(Color.TRANSPARENT)
                        controls.draw(canvas)
                        val center = row.left + if (atLeft) slider.left + activity.dp(48) else slider.right - activity.dp(48)
                        val side = row.left + if (atLeft) slider.left else slider.right - 1
                        assertTrue(Color.alpha(bitmap.getPixel(side, y - activity.dp(22))) <= 1)
                        assertTrue(Color.alpha(bitmap.getPixel(center, y)) > 1)
                        assertTrue(Color.alpha(bitmap.getPixel(center, y + activity.dp(8))) <= 1)
                        touch.send(MotionEvent.ACTION_CANCEL, x, 25)
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test fun sliderCommitsOnceAndCancelsVerticalAndMultitouchGestures() {
        instrumentation.runOnMainSync {
            val changes = mutableListOf<Double>()
            val slider = DiscreteSettingBar(context, "字号", listOf(16.0, 20.0, 24.0), 20.0,
                "小", "大", { it.toInt().toString() }, { changes.add(it) }).apply { setSize(240, 60) }

            val vertical = Touch(slider)
            vertical.send(MotionEvent.ACTION_DOWN, 120, 30)
            vertical.send(MotionEvent.ACTION_MOVE, 128, 55)
            vertical.send(MotionEvent.ACTION_UP, 210, 55)
            assertEquals(1, slider.index)
            assertTrue(changes.isEmpty())

            val multiple = Touch(slider)
            multiple.send(MotionEvent.ACTION_DOWN, 120, 30)
            multiple.send(MotionEvent.ACTION_MOVE, 205, 30)
            multiple.secondFinger(205, 30)
            multiple.send(MotionEvent.ACTION_UP, 205, 30)
            assertEquals(1, slider.index)
            assertTrue(changes.isEmpty())

            val horizontal = Touch(slider)
            horizontal.send(MotionEvent.ACTION_DOWN, 120, 30)
            horizontal.send(MotionEvent.ACTION_MOVE, 205, 30)
            assertTrue(changes.isEmpty())
            horizontal.send(MotionEvent.ACTION_UP, 205, 30)
            assertEquals(2, slider.index)
            assertEquals(listOf(24.0), changes)

            assertTrue(slider.performAccessibilityAction(android.R.id.accessibilityActionSetProgress, Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 0f)
            }))
            slider.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            assertEquals(listOf(24.0, 16.0, 20.0), changes)

            slider.setOptions(listOf(20.0), 20.0)
            assertFalse(slider.isEnabled)
            assertFalse(slider.createAccessibilityNodeInfo().actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS))
        }
    }

    @Test fun switchRetainsNativeCheckableSemanticsAndAcceptsHorizontalDrag() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        val activity = instrumentation.startActivitySync(Intent(context, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SettingsActivity
        try {
            instrumentation.runOnMainSync {
                val changes = mutableListOf<Boolean>()
                val row = GlassSettingSwitch(activity).apply {
                    text = "触屏翻页"
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    restoreChecked(false)
                    // A detached View has no window accessibility metadata. Use a real host
                    // and a separate fixture row so the test never changes the user setting.
                    activity.addContentView(this, ViewGroup.LayoutParams(activity.dp(320), activity.dp(56)))
                    setSize(320, 56)
                    assertTrue(isAttachedToWindow)
                    setOnCheckedChangeListener { _, checked -> changes.add(checked) }
                }

                val vertical = Touch(row)
                vertical.send(MotionEvent.ACTION_DOWN, 260, 28)
                vertical.send(MotionEvent.ACTION_MOVE, 260, 53)
                vertical.send(MotionEvent.ACTION_UP, 260, 53)
                val multiple = Touch(row)
                multiple.send(MotionEvent.ACTION_DOWN, 260, 28)
                multiple.secondFinger(260, 28)
                multiple.send(MotionEvent.ACTION_UP, 260, 28)
                assertTrue(changes.isEmpty())

                val drag = Touch(row)
                drag.send(MotionEvent.ACTION_DOWN, 260, 28)
                drag.send(MotionEvent.ACTION_MOVE, 295, 28)
                drag.send(MotionEvent.ACTION_UP, 295, 28)
                assertEquals(listOf(true), changes)
                val info = row.createAccessibilityNodeInfo()
                assertEquals("android.widget.Switch", info.className)
                assertTrue(info.isClickable)
                assertTrue(info.isCheckable)
                assertTrue(info.isChecked)

                val label = Touch(row)
                label.send(MotionEvent.ACTION_DOWN, 85, 28)
                label.send(MotionEvent.ACTION_UP, 85, 28)
                row.onKeyDown(KeyEvent.KEYCODE_SPACE, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE))
                row.onKeyUp(KeyEvent.KEYCODE_SPACE, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE))
                assertEquals(listOf(true, false, true), changes)
                val click = AccessibilityNodeInfo.ACTION_CLICK
                assertTrue(row.performAccessibilityAction(click, null))
                assertEquals(listOf(true, false, true, false), changes)
                row.restoreChecked(true)
                changes.clear()
                Touch(row).apply {
                    send(MotionEvent.ACTION_DOWN, 290, 28)
                    send(MotionEvent.ACTION_MOVE, 250, 28)
                    send(MotionEvent.ACTION_UP, 250, 28)
                }
                assertEquals(listOf(false), changes)
                row.isEnabled = false
                assertFalse(row.performAccessibilityAction(click, null))
                assertFalse(row.performClick())
                assertFalse(row.isChecked)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test fun sliderPreviewsBothEndStopsAndTheAdjacentStepsBeforeCommitting() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        instrumentation.runOnMainSync {
            val committed = mutableListOf<Double>()
            val previews = mutableListOf<String>()
            val slider = DiscreteSettingBar(context, "字号", (0..10).map(Int::toDouble), 5.0,
                "小", "大", { it.toInt().toString() }, { committed.add(it) }).apply {
                setSize(240, 60)
                onPreview = { previews.add(it) }
            }
            val gesture = Touch(slider)
            gesture.send(MotionEvent.ACTION_DOWN, 120, 30)
            gesture.send(MotionEvent.ACTION_MOVE, 50, 30)
            assertEquals("1", previews.last())
            gesture.send(MotionEvent.ACTION_MOVE, 32, 30)
            assertEquals("0", previews.last())
            gesture.send(MotionEvent.ACTION_MOVE, 15, 30)
            assertEquals("0", previews.last())
            gesture.send(MotionEvent.ACTION_MOVE, 190, 30)
            assertEquals("9", previews.last())
            gesture.send(MotionEvent.ACTION_MOVE, 208, 30)
            assertEquals("10", previews.last())
            gesture.send(MotionEvent.ACTION_MOVE, 235, 30)
            assertEquals("10", previews.last())
            assertTrue(committed.isEmpty())
            gesture.send(MotionEvent.ACTION_UP, 235, 30)
            assertEquals(10, slider.index)
            assertEquals(listOf(10.0), committed)
        }
    }

    @Test fun sliderEndCapsRemainTappableWhenAdjacentThumbOverlapsThem() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        instrumentation.runOnMainSync {
            val commits = mutableListOf<Double>()
            val slider = DiscreteSettingBar(context, "字号", (0..10).map(Int::toDouble), 1.0,
                "", "", { it.toInt().toString() }, { commits.add(it) }).apply { setSize(160, 50) }
            fun tap(x: Int) {
                Touch(slider).apply {
                    send(MotionEvent.ACTION_DOWN, x, 25)
                    send(MotionEvent.ACTION_UP, x, 25)
                }
            }
            tap(32)
            assertEquals(0, slider.index)
            slider.setOptions((0..10).map(Int::toDouble), 9.0)
            tap(128)
            assertEquals(10, slider.index)
            assertEquals(listOf(0.0, 10.0), commits)
        }
    }

    private fun View.setSize(widthDp: Int, heightDp: Int) {
        val width = context.dp(widthDp)
        val height = context.dp(heightDp)
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(0, 0, width, height)
    }

    private class Touch(private val view: View) {
        private val down = SystemClock.uptimeMillis()
        private var eventTime = down
        private val density = view.resources.displayMetrics.density

        fun send(action: Int, x: Int, y: Int) {
            dispatch(MotionEvent.obtain(down, eventTime, action, x * density, y * density, 0))
        }

        fun secondFinger(x: Int, y: Int) {
            val properties = Array(2) { index -> MotionEvent.PointerProperties().apply {
                id = index
                toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val positions = Array(2) { index -> MotionEvent.PointerCoords().apply {
                this.x = (x + 4 * index) * density
                this.y = y * density
            } }
            dispatch(MotionEvent.obtain(down, eventTime,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                2, properties, positions, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0))
        }

        private fun dispatch(event: MotionEvent) {
            try {
                assertTrue(view.onTouchEvent(event))
            } finally {
                event.recycle()
                eventTime += 16
            }
        }
    }
}
