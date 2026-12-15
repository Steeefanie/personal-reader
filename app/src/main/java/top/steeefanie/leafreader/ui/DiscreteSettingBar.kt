package top.steeefanie.leafreader.ui

import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.graphics.withClip
import top.steeefanie.leafreader.BuildConfig
import kotlin.math.abs
import kotlin.math.roundToInt

/** Discrete, equally spaced stops. A phone drag previews continuously and commits on release. */
class DiscreteSettingBar(
    context:Context,private val title:String,private var values:List<Double>,initial:Double,
    private val leftLabel:String,private val rightLabel:String,private val format:(Double)->String,
    private val changed:(Double)->Unit
):View(context) {
    var index:Int=values.indices.minByOrNull{kotlin.math.abs(values[it]-initial)} ?: 0
        private set
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val box=RectF()
    private val textSize=PaperText.DETAIL*resources.displayMetrics.scaledDensity
    private var touchX = 0f
    private var touchY = 0f
    private var grabOffset = 0f
    private var grabbedThumb = false
    private var horizontalDrag = false
    private var previewIndex = index
    var onPreview: ((String) -> Unit)? = null
        set(listener) {
            field = listener
            listener?.invoke(format(values[previewIndex]))
        }
    var onDragPreview: ((Double?) -> Unit)? = null
    private var finger = MotionEvent.INVALID_POINTER_ID
    private val dragThreshold = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private val rail = RectF()
    private val motion = if (BuildConfig.PHONE_EDITION) GlassTrackMotion(this, fraction()) else null
    private val lens = if (BuildConfig.PHONE_EDITION) GlassTrackLens(density, 3f, slider = true) else null
    private var phoneGeometry = PhoneSliderGeometry(0f, 0f, density)
    init{isFocusable=true;isClickable=true;updateDescription();importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES}
    private fun updateDescription(){contentDescription="$title，${format(values[index])}，第 ${index+1} 档，共 ${values.size} 档"}
    fun step(delta:Int)=select(index+delta)
    fun setOptions(options:List<Double>,target:Double){
        require(options.isNotEmpty())
        clearDrag()
        values=options;index=values.indices.minByOrNull{kotlin.math.abs(values[it]-target)} ?: 0
        isEnabled=values.size>1;updateDescription();preview(index, refresh = true);motion?.snap(fraction());invalidate()
    }
    fun setValue(target:Double){
        clearDrag()
        val next=values.indices.minByOrNull{kotlin.math.abs(values[it]-target)} ?: 0
        if(index==next)return
        index=next;updateDescription();preview(index);movePhoneSlider(fraction());invalidate()
    }
    private fun select(position:Int){
        if(!isEnabled)return
        val next=position.coerceIn(0,values.lastIndex)
        if(index==next)return
        index=next;updateDescription();preview(index);movePhoneSlider(fraction());invalidate();changed(values[index])
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED)
    }
    private fun radius()=minOf(context.dp(20).toFloat(),height*.40f,width*.5f)
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (BuildConfig.PHONE_EDITION) phoneGeometry = PhoneSliderGeometry(w.toFloat(), h.toFloat(), density)
    }

    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(BuildConfig.PHONE_EDITION) {
            drawPhoneSlider(canvas)
            return
        }
        val radius=radius();val y=height*.5f;val available=(width-2*radius).coerceAtLeast(1f)
        val x=if (values.size == 1) width / 2f else radius+available*index/values.lastIndex
        box.set(0f,y-radius,width.toFloat(),y+radius)
        paint.style=Paint.Style.FILL;paint.color=Color.LTGRAY;canvas.drawRoundRect(box,radius,radius,paint)
        if (isEnabled) {
            canvas.withClip(0f, 0f, x, height.toFloat()) {
                paint.color = Color.BLACK
                drawRoundRect(box, radius, radius, paint)
            }
        }
        paint.strokeWidth=context.dp(1).coerceAtLeast(1).toFloat()
        for(i in 1 until values.lastIndex){
            val tick=radius+available*i/values.lastIndex
            paint.color=if(i<=index)Color.LTGRAY else Color.WHITE
            canvas.drawLine(tick,y-radius+context.dp(2),tick,y+radius-context.dp(2),paint)
        }
        paint.typeface=Typeface.DEFAULT_BOLD;paint.textSize=minOf(textSize,radius*1.05f);paint.textAlign=Paint.Align.CENTER
        val baseline=y-(paint.fontMetrics.ascent+paint.fontMetrics.descent)*.5f
        val gap = context.dp(2)
        if (isEnabled && x - radius >= radius + paint.measureText(leftLabel) / 2 + gap) {
            paint.color=Color.WHITE;canvas.drawText(leftLabel,radius,baseline,paint)
        }
        if (isEnabled && x + radius <= width - radius - paint.measureText(rightLabel) / 2 - gap) {
            paint.color=Color.BLACK;canvas.drawText(rightLabel,width-radius,baseline,paint)
        }
        paint.color=Color.WHITE;canvas.drawCircle(x,y,radius-context.dp(1),paint)
        paint.style=Paint.Style.STROKE;paint.strokeWidth=context.dp(2).toFloat();paint.color=if(isEnabled) Color.BLACK else Paper.secondary
        canvas.drawCircle(x,y,radius-context.dp(1),paint)
        paint.style=Paint.Style.FILL;paint.textSize=textSize
        val textWidth=paint.measureText(format(values[index]))
        if(textWidth>radius*1.6f)paint.textSize*=radius*1.6f/textWidth
        canvas.drawText(format(values[index]),x,y-(paint.fontMetrics.ascent+paint.fontMetrics.descent)*.5f,paint)
    }
    private fun drawPhoneSlider(canvas: Canvas) {
        val motion = motion ?: return
        if (width <= 1 || height <= 1) return
        val geometry = phoneGeometry
        val y = height * .5f
        val amount = motion.amount
        val halfWidth = geometry.halfWidth(amount, motion.stretch)
        val halfHeight = geometry.halfHeight(amount, motion.stretch)
        val center = geometry.thumbCenter(motion.position, amount, halfWidth)
        box.set(center - halfWidth, y - halfHeight, center + halfWidth, y + halfHeight)
        rail.set(geometry.railLeft, y - geometry.railRadius, geometry.railRight, y + geometry.railRadius)
        val colors = context.palette
        // A disabled bar may still be settling. Include the shadow in its alpha layer.
        val overflow = 9f * density
        val save = if (isEnabled) canvas.save() else canvas.saveLayerAlpha(0f, -overflow, width.toFloat(), height + overflow, 130)
        lens?.draw(canvas, rail, box, colors.sliderEdge, colors.accent, geometry.fillEnd(motion.position), amount, colors.dark)
        if (isFocused && !isInTouchMode) {
            paint.color = colors.accentText
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            canvas.drawRoundRect(density, 4f * density, width - density, height - 4f * density,
                y, y, paint)
            paint.style = Paint.Style.FILL
        }
        canvas.restoreToCount(save)
    }
    private fun paperIndexFor(x: Float): Int {
        val available = (width - 2 * radius()).coerceAtLeast(1f)
        return ((x - radius()) / available * values.lastIndex).roundToInt()
    }
    private fun fraction() = index.toFloat() / values.lastIndex.coerceAtLeast(1)
    private fun indexFor(x: Float) = (phoneGeometry.fractionAt(x) * values.lastIndex).roundToInt()
    private fun movePhoneSlider(to: Float, held: Boolean = false, follow: Boolean = false) {
        motion?.move(to, held, phoneGeometry.travel / density, follow)
    }
    private fun preview(position: Int, refresh: Boolean = false) {
        if (previewIndex == position && !refresh) return
        previewIndex = position
        onPreview?.invoke(format(values[position]))
        if (finger != MotionEvent.INVALID_POINTER_ID) onDragPreview?.invoke(values[position])
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || values.size <= 1) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearDrag()
                finger = event.getPointerId(0)
                touchX = event.x
                touchY = event.y
                // Paper shares cancellation rules but redraws only when the user releases.
                if (!BuildConfig.PHONE_EDITION) return true
                val start = motion?.position?.coerceIn(0f, 1f) ?: fraction()
                val geometry = phoneGeometry
                val center = geometry.center(start)
                val target = geometry.fractionAt(touchX)
                val atEnd = touchX <= geometry.center(0f) + .5f * density ||
                    touchX >= geometry.center(1f) - .5f * density
                val otherEnd = atEnd && indexFor(touchX) != index
                val amount = motion?.amount ?: 0f
                val halfWidth = geometry.halfWidth(amount, motion?.stretch ?: 0f)
                grabbedThumb = !otherEnd && abs(touchX - geometry.thumbCenter(start, amount, halfWidth)) <= halfWidth
                grabOffset = if (grabbedThumb) touchX - center else 0f
                if (!grabbedThumb) preview(indexFor(touchX))
                movePhoneSlider(if (grabbedThumb) start else target, held = true)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                clearDrag()
                return true
            }
        }
        val pointer = event.findPointerIndex(finger)
        if (pointer < 0) return true
        val x = event.getX(pointer)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!horizontalDrag) {
                    val horizontal = abs(x - touchX)
                    val vertical = abs(event.getY(pointer) - touchY)
                    if (maxOf(horizontal, vertical) < dragThreshold) return true
                    if (vertical > horizontal) {
                        clearDrag()
                        return true
                    }
                    horizontalDrag = true
                }
                if (!BuildConfig.PHONE_EDITION) return true
                preview(indexFor(x - grabOffset))
                movePhoneSlider(phoneGeometry.fractionAt(x - grabOffset), held = true, follow = true)
            }
            MotionEvent.ACTION_UP -> {
                val next = when {
                    !BuildConfig.PHONE_EDITION -> paperIndexFor(x)
                    horizontalDrag -> indexFor(x - grabOffset)
                    grabbedThumb -> index
                    else -> indexFor(x)
                }
                clearDrag(notifyPreviewEnd = false)
                select(next)
                if (BuildConfig.PHONE_EDITION) onDragPreview?.invoke(null)
                performClick()
            }
        }
        return true
    }

    private fun clearDrag(notifyPreviewEnd: Boolean = true) {
        val wasDragging = finger != MotionEvent.INVALID_POINTER_ID
        finger = MotionEvent.INVALID_POINTER_ID
        horizontalDrag = false
        if (!BuildConfig.PHONE_EDITION) return
        if (wasDragging) parent?.requestDisallowInterceptTouchEvent(false)
        grabbedThumb = false
        preview(index)
        if (wasDragging && notifyPreviewEnd) onDragPreview?.invoke(null)
        movePhoneSlider(fraction())
        invalidate()
    }
    override fun onDetachedFromWindow() {
        clearDrag()
        motion?.snap(fraction())
        super.onDetachedFromWindow()
    }
    override fun performClick():Boolean{super.performClick();return true}
    override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean=when(keyCode){
        KeyEvent.KEYCODE_DPAD_LEFT->{step(-1);true}
        KeyEvent.KEYCODE_DPAD_RIGHT->{step(1);true}
        else->super.onKeyDown(keyCode,event)
    }
    override fun onInitializeAccessibilityNodeInfo(info:AccessibilityNodeInfo){
        super.onInitializeAccessibilityNodeInfo(info);info.className="android.widget.SeekBar"
        info.rangeInfo=AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,0f,values.lastIndex.toFloat(),index.toFloat())
        if (isEnabled) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
            if(index>0)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            if(index<values.lastIndex)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        }
    }
    override fun performAccessibilityAction(action:Int,arguments:Bundle?):Boolean {
        if (!isEnabled && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ||
                action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD || action == android.R.id.accessibilityActionSetProgress)) return false
        return when(action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD->{step(1);true}
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD->{step(-1);true}
            android.R.id.accessibilityActionSetProgress->{select(arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)?.roundToInt() ?: index);true}
            else->super.performAccessibilityAction(action,arguments)
        }
    }

}

/** The rail defines the touch interval. Reserve space for the optical shadow independently. */
internal class PhoneSliderGeometry(private val width: Float, height: Float, density: Float) {
    companion object {
        const val RAIL_DP = 10f
    }

    // Leave at least 15% of a narrow track for motion after accounting for stretch and both shadows.
    private val unit = minOf(RAIL_DP * density / 32f, width * .85f / (245f * 1.04f + 64f), height * .75f / 120f)
    private val inset = minOf(32f * density, width * .30f)
    private val margin = 32f * unit // 9dp shadow plus 1dp clearance at nominal size.
    val travel = (width - 2f * inset).coerceAtLeast(1f)
    val railRadius = 16f * unit
    val railLeft = inset - railRadius
    val railRight = width - railLeft

    fun center(position: Float) = inset + travel * position.coerceIn(0f, 1f)
    fun fractionAt(x: Float) = ((x - inset) / travel).coerceIn(0f, 1f)

    private fun deformation(amount: Float, stretch: Float) = amount * abs(stretch).coerceAtMost(.04f)
    fun halfWidth(amount: Float, stretch: Float) = (132f + 113f * amount) * unit * .5f *
        (1f + deformation(amount, stretch))
    fun halfHeight(amount: Float, stretch: Float) = (68f + 52f * amount) * unit * .5f *
        (1f - .45f * deformation(amount, stretch))

    fun thumbCenter(position: Float, amount: Float, halfWidth: Float): Float {
        val clearance = halfWidth + margin
        val lead = 22f * unit * amount
        val start = (center(0f) - lead).coerceAtLeast(clearance)
        val end = (center(1f) - lead).coerceAtMost(width - clearance)
        val span = end - start
        val desiredMiddle = center(.5f) - lead
        // Limit the middle offset so even the first and last steps move the optical center.
        val bias = (desiredMiddle - (start + end) * .5f).coerceIn(-.15f * span, .15f * span)
        val t = position.coerceIn(0f, 1f)
        return start + span * t + 4f * bias * t * (1f - t)
    }

    fun fillEnd(position: Float) = when {
        position <= .002f -> railLeft
        position >= .998f -> railRight
        else -> center(position)
    }
}
