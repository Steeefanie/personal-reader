package top.steeefanie.leafreader.ui

import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/** Sends a vertical drag started outside the scrolling surface to the native scroller. */
internal open class PhoneScrollStage(context: Context, private val findScroller: () -> View?) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val stageLocation = IntArray(2)
    private val viewLocation = IntArray(2)
    private val visibleArea = Rect()
    var nestedScroller: View? = null
    private var first: MotionEvent? = null
    private var directTarget: View? = null
    private var nativeBranch = false
    private var startedInScroller = false
    private var childBlocksIntercept = false
    private var editingText = false
    private var consumeDrag = false

    /** A backdrop below floating controls marks when it actually received the initial event. */
    fun createScrollBackdrop(): FrameLayout = object : GlassSceneLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean = super.dispatchTouchEvent(event).also { handled ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) startedInScroller = handled
        }
    }.also { nativeBranch = true }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        childBlocksIntercept = disallowIntercept
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            resetGesture()
            getLocationOnScreen(stageLocation)
            val x = event.x + stageLocation[0]
            val y = event.y + stageLocation[1]
            // A scrollable preview takes a gesture that starts inside its visible viewport.
            // Start the native stream here so an outer ScrollView cannot intercept it.
            val nested = nestedScroller
            if (nested != null && hits(nested, x, y) && (nested.canScrollVertically(-1) || nested.canScrollVertically(1)) &&
                nested.getLocalVisibleRect(visibleArea) &&
                // getLocalVisibleRect reports positions in the scroller's content coordinates.
                visibleArea.contains((x - viewLocation[0]).toInt() + nested.scrollX,
                    (y - viewLocation[1]).toInt() + nested.scrollY) &&
                sendToScroller(nested, event)) {
                directTarget = nested
                return true
            }
            first = MotionEvent.obtainNoHistory(event)
            startedInScroller = !nativeBranch && findScroller()?.let { hits(it, x, y) } == true
            editingText = textEditorAt(this, x, y)
            super.dispatchTouchEvent(event)
            // Empty space still needs to receive MOVE and UP for classification.
            return true
        }
        val down = first
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            forgetDown()
        } else if (down != null && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
            val horizontal = abs(event.x - down.x)
            val vertical = abs(event.y - down.y)
            if (maxOf(horizontal, vertical) > slop) {
                val selectingText = editingText && event.eventTime - down.eventTime >= ViewConfiguration.getLongPressTimeout()
                if (vertical > horizontal && !selectingText) beginVerticalDrag(down, event)
                forgetDown()
            }
        }
        when {
            directTarget != null -> directTarget?.let { sendToScroller(it, event) }
            !consumeDrag -> super.dispatchTouchEvent(event)
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) resetGesture()
        return true
    }

    private fun beginVerticalDrag(down: MotionEvent, event: MotionEvent) {
        val scroller = findScroller()?.takeIf { it.isShown && (it.canScrollVertically(-1) || it.canScrollVertically(1)) }
        val moving = event.actionMasked == MotionEvent.ACTION_MOVE
        if (moving && scroller != null && startedInScroller && !childBlocksIntercept) return

        val cancel = MotionEvent.obtainNoHistory(event)
        try {
            cancel.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
        consumeDrag = true
        // Start a new stream at the scroller itself. Passing through dispatchTouchEvent here
        // could hit an unrelated row and give it a second DOWN.
        if (moving && scroller != null && sendToScroller(scroller, down)) directTarget = scroller
    }

    private fun sendToScroller(view: View, original: MotionEvent): Boolean {
        getLocationOnScreen(stageLocation)
        view.getLocationOnScreen(viewLocation)
        val event = MotionEvent.obtain(original)
        event.offsetLocation((stageLocation[0] - viewLocation[0]).toFloat(), (stageLocation[1] - viewLocation[1]).toFloat())
        return try { view.onTouchEvent(event) } finally { event.recycle() }
    }

    private fun hits(view: View, x: Float, y: Float): Boolean {
        if (!view.isShown) return false
        view.getLocationOnScreen(viewLocation)
        val localX = x - viewLocation[0]
        val localY = y - viewLocation[1]
        return localX >= 0 && localX < view.width && localY >= 0 && localY < view.height
    }

    private fun textEditorAt(view: View, x: Float, y: Float): Boolean {
        if (!hits(view, x, y)) return false
        if (view is TextView && (view.onCheckIsTextEditor() || view.isTextSelectable)) return true
        if (view is ViewGroup) for (i in view.childCount - 1 downTo 0) {
            if (textEditorAt(view.getChildAt(i), x, y)) return true
        }
        return false
    }

    private fun forgetDown() {
        first?.recycle()
        first = null
    }

    private fun resetGesture() {
        forgetDown()
        directTarget = null
        startedInScroller = false
        childBlocksIntercept = false
        editingText = false
        consumeDrag = false
    }

    override fun onDetachedFromWindow() {
        resetGesture()
        super.onDetachedFromWindow()
    }
}
