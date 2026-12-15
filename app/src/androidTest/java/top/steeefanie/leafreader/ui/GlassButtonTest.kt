package top.steeefanie.leafreader.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.steeefanie.leafreader.BuildConfig
import kotlin.math.abs

class GlassButtonTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun pageBackActionHasRoundGlassCenteredInkAndUnclippedShadow() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        instrumentation.runOnMainSync {
            var clicked = false
            val header = context.pageHeader("连接与账号", onBack = { clicked = true }) as ViewGroup
            header.measure(View.MeasureSpec.makeMeasureSpec(context.dp(360), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            header.layout(0, 0, header.measuredWidth, header.measuredHeight)
            val glass = header.getChildAt(0) as LiquidGlassLayout
            val button = glass.getChildAt(0) as ImageButton
            assertFalse(header.clipChildren)
            assertFalse(header.clipToPadding)
            assertEquals(context.dp(48), glass.width)
            assertEquals(glass.width, glass.height)
            assertEquals(glass.width / 2f, glass.revealRadius, .01f)
            assertEquals(glass.width, button.width)
            assertEquals(glass.height, button.height)
            val image = Bitmap.createBitmap(button.width, button.height, Bitmap.Config.ARGB_8888)
            try {
                button.draw(Canvas(image))
                val ink = Rect()
                for (y in 0 until image.height) for (x in 0 until image.width) {
                    if (Color.alpha(image.getPixel(x, y)) > 128) ink.union(x, y, x + 1, y + 1)
                }
                assertFalse(ink.isEmpty)
                assertEquals(image.width / 2f, ink.exactCenterX(), 1f)
                assertEquals(image.height / 2f, ink.exactCenterY(), 1f)
            } finally {
                image.recycle()
            }
            assertEquals("返回", button.contentDescription)
            assertTrue(button.performClick())
            assertTrue(clicked)
        }
    }

    @Test fun longFieldsAndPrimaryButtonsHaveMatchingLeftAndRightRims() {
        assumeTrue(BuildConfig.PHONE_EDITION)
        instrumentation.runOnMainSync {
            val width = context.dp(315)
            val height = context.dp(48)
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                for (face in listOf(context.phoneControlSurface(24), context.phoneGlassButtonBackground(primary = true))) {
                    image.eraseColor(context.palette.page)
                    face.state = intArrayOf(android.R.attr.state_enabled)
                    face.setBounds(0, 0, width, height)
                    face.draw(Canvas(image))
                    for (x in 0..context.dp(2)) {
                        val left = image.getPixel(x, height / 2)
                        val right = image.getPixel(width - 1 - x, height / 2)
                        assertTrue(abs(Color.red(left) - Color.red(right)) <= 4)
                        assertTrue(abs(Color.green(left) - Color.green(right)) <= 4)
                        assertTrue(abs(Color.blue(left) - Color.blue(right)) <= 4)
                    }
                }
            } finally {
                image.recycle()
            }
        }
    }
}
