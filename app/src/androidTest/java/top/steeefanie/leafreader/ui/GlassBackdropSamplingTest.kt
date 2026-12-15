package top.steeefanie.leafreader.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.library.LibraryActivity

class GlassBackdropSamplingTest {
    @Test fun liveLensMatchesTheExposedSceneInEachPresentedFrame() {
        assumeTrue(BuildConfig.PHONE_EDITION && Build.VERSION.SDK_INT >= 33)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val host = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, LibraryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as LibraryActivity
        val started = CountDownLatch(1)
        val handler = Handler(Looper.getMainLooper())
        lateinit var layer: GlassSceneLayout
        val rect = Rect()
        val frame = Bitmap.createBitmap(120, 48, Bitmap.Config.ARGB_8888)
        var running = true
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE)
        var tick = 0
        try {
            instrumentation.runOnMainSync {
                val stage = FrameLayout(host)
                layer = GlassSceneLayout(host)
                val moving = View(host)
                layer.addView(moving)
                stage.addView(layer)
                val glass = LiquidGlassLayout(host).apply { source = layer }
                stage.addView(glass, FrameLayout.LayoutParams(host.dp(48), host.dp(48), Gravity.CENTER))
                host.addContentView(stage, FrameLayout.LayoutParams(host.dp(120), host.dp(48), Gravity.CENTER))
                stage.postOnAnimation(object : Runnable {
                    override fun run() {
                        if (!running) return
                        moving.setBackgroundColor(colors[tick++ % colors.size])
                        glass.invalidateBackdrop()
                        if (tick == 8) {
                            val position = IntArray(2)
                            stage.getLocationInWindow(position)
                            rect.set(position[0], position[1], position[0] + stage.width, position[1] + stage.height)
                            started.countDown()
                        }
                        stage.postOnAnimation(this)
                    }
                })
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val observed = mutableSetOf<Int>()
            var matched = 0
            fun dominant(pixel: Int): Int {
                val channels = listOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
                assertTrue("Expected a distinct background color", channels.max() - channels.min() > 24)
                return channels.indexOf(channels.max())
            }
            repeat(30) {
                val copied = CountDownLatch(1)
                var result = -1
                PixelCopy.request(host.window, rect, frame, { result = it; copied.countDown() }, handler)
                assertTrue(copied.await(2, TimeUnit.SECONDS))
                assertEquals(PixelCopy.SUCCESS, result)
                val exposed = dominant(frame.getPixel(12, 24))
                observed += exposed
                if (dominant(frame.getPixel(60, 24)) == exposed) matched++
                SystemClock.sleep(19)
            }
            Log.i("GlassCaptureQA", "matched=$matched/30 colors=${observed.size}")
            assertEquals(3, observed.size)
            assertEquals(30, matched)
            instrumentation.runOnMainSync { assertEquals(0, GlassBackdrop.of(layer).revision) }
        } finally {
            instrumentation.runOnMainSync {
                running = false
                host.finish()
            }
            frame.recycle()
        }
    }

    @Test fun refreshPacingAndStaticCache() {
        assumeTrue(BuildConfig.PHONE_EDITION && Build.VERSION.SDK_INT >= 33)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val legacy = InstrumentationRegistry.getArguments().getString("legacyGlassSampling") == "true"
        val done = CountDownLatch(1)
        val syncFrameSamples = mutableListOf<Long>()
        val costs = mutableListOf<Long>()
        var onTime = 0
        var idleCaptures = 0
        instrumentation.runOnMainSync {
            var sky = Color.BLUE
            val layer = object : View(instrumentation.targetContext) {
                override fun onDraw(canvas: Canvas) = canvas.drawColor(sky)
            }.apply { layout(0, 0, 900, 1900) }
            val backdrop = GlassBackdrop.of(layer)
            val frames = Choreographer.getInstance()
            frames.postFrameCallback(object : Choreographer.FrameCallback {
                var frame = 0
                override fun doFrame(frameTimeNanos: Long) {
                    val revision = backdrop.revision
                    if (frame < MOVING) {
                        sky = Color.rgb(frame, 90, 190)
                        backdrop.invalidate()
                    }
                    val start = SystemClock.elapsedRealtimeNanos()
                    backdrop.update(layer, Color.WHITE)
                    if (backdrop.revision != revision) {
                        if (frame < MOVING) {
                            syncFrameSamples += frameTimeNanos
                            costs += SystemClock.elapsedRealtimeNanos() - start
                            if (backdrop.bitmap(false)?.getPixel(100, 100) == sky) onTime++
                        } else if (frame >= MOVING + 3) idleCaptures++
                    }
                    frame++
                    if (frame < MOVING + 30) frames.postFrameCallback(this) else done.countDown()
                }
            })
        }
        assertTrue("The display-refresh sample did not finish", done.await(8, TimeUnit.SECONDS))
        val spacingMs = syncFrameSamples.zipWithNext { a, b -> (b - a) / 1e6 }.sorted()
        val captureMs = costs.map { it / 1e6 }.sorted()
        val median = spacingMs[spacingMs.size / 2]
        val p95Cost = captureMs[(captureMs.lastIndex * .95).toInt()]
        Log.i("GlassCaptureQA", "updated=$onTime/$MOVING medianIntervalMs=$median p95SampleMs=$p95Cost idle=$idleCaptures/27")
        assertEquals(0, idleCaptures)
        assertEquals(syncFrameSamples.size, onTime)
        if (!legacy) assertTrue("A low-cost moving source should update on most refreshes", onTime >= MOVING * .80)
    }

    private companion object {
        const val MOVING = 90
    }
}
