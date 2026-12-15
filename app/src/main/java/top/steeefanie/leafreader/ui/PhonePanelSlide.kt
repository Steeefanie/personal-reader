package top.steeefanie.leafreader.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.view.OneShotPreDrawListener

/** Moves the panel while keeping the stationary scrim and window in place. */
internal class PhonePanelSlide(
    private val windowContent: View,
    private val surface: View,
    private val scrim: View,
) {
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var firstDraw: OneShotPreDrawListener? = null

    fun open() {
        if (!surface.glassMotionEnabled()) {
            render(1f)
            return
        }
        surface.visibility = View.INVISIBLE
        scrim.alpha = 0f
        firstDraw = OneShotPreDrawListener.add(windowContent) {
            firstDraw = null
            render(0f)
            surface.visibility = View.VISIBLE
            animate(1f, 187L)
        }
    }

    fun close(finish: () -> Unit) {
        if (firstDraw != null || !surface.isAttachedToWindow || progress <= 0f || !surface.glassMotionEnabled()) {
            dispose()
            finish()
        } else {
            animate(0f, 147L, finish)
        }
    }

    fun dispose() {
        firstDraw?.removeListener()
        firstDraw = null
        stopAnimation()
        surface.visibility = View.VISIBLE
        render(0f)
    }

    private fun stopAnimation() {
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
    }

    private fun animate(target: Float, duration: Long, finish: () -> Unit = {}) {
        stopAnimation()
        animator = ValueAnimator.ofFloat(progress, target).apply {
            this.duration = duration
            interpolator = if (target == 1f) PathInterpolator(.18f, .76f, .25f, 1f)
                else PathInterpolator(.4f, 0f, .8f, .36f)
            addUpdateListener { render(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    finish()
                }
            })
            start()
        }
    }

    private fun render(fraction: Float) {
        progress = fraction
        surface.translationY = (windowContent.height - surface.top).coerceAtLeast(0) * (1f - fraction)
        scrim.alpha = fraction
    }
}
