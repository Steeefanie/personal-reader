package top.steeefanie.leafreader.ui

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.withClip
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.RecyclerView
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.R

/** Round down so even an odd pixel goes to the visible book. */
internal fun paperReadingPanelLimit(available: Int): Int = (available.toLong() * 2 / 3).toInt()

/** Presents reading pages and bounded dialogs in both editions. */
class PaperPanel private constructor(context: Context, private val spec: Builder) :
    Dialog(context, if (BuildConfig.PHONE_EDITION) R.style.ReaderSheetWindow else 0) {
    private lateinit var heading: TextView
    private val buttons = mutableMapOf<Int,Button>()
    private val phoneSheet = BuildConfig.PHONE_EDITION && (spec.full || spec.expandBody)
    private var sheetSurface: View? = null
    private var closeHeader: PhonePanelButton? = null
    private var slide: PhonePanelSlide? = null
    private var closing = false
    private var cancelable = true
    private var cancelOnOutside = true
    val isFullScreen get() = spec.full
    private val host get() = ownerActivity ?: contextActivity(spec.context)
    private val statusVisible get() = (host as? PaperActivity)?.phoneStatusBarVisible ?: true

    // Use the reader window throughout measurement, including remeasures of the shorter dialog.
    private fun readingPanelLimit(): Int {
        val reader = host?.window?.decorView
        val bars = reader?.let { ViewCompat.getRootWindowInsets(it) }
            ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val height = reader?.height?.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        return paperReadingPanelLimit((height - (bars?.top ?: 0) - (bars?.bottom ?: 0)).coerceAtLeast(0))
    }

    private inner class ReadingPanel(context: Context) : LinearLayout(context) {
        val header = context.column()
        val settings = context.column()

        init {
            orientation = VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val limit = readingPanelLimit() + paddingTop + paddingBottom
            val cap = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) limit
                else minOf(limit, MeasureSpec.getSize(heightMeasureSpec))

            // Rotation and split screen can resize the open dialog. When the fixed header
            // would leave less than one row, let it scroll with the controls instead.
            val width = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
            header.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val fixed = header.measuredHeight + paddingTop + paddingBottom + context.dp(Paper.BOTTOM_BAR_HEIGHT + 2)
            val inline = cap - fixed < context.dp(48 + 8)
            val parent = if (inline) settings else this
            if (header.parent !== parent) {
                (header.parent as? ViewGroup)?.removeView(header)
                parent.addView(header, if (inline) 0 else 1)
            }
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val floating = BuildConfig.PHONE_EDITION && !phoneSheet
        val paperPopup = !BuildConfig.PHONE_EDITION && !spec.full
        val reading = if (paperPopup && spec.readingPreview) ReadingPanel(context) else null
        val root = reading ?: context.column()
        if (!floating) root.addView(context.rule(0))
        val headerHost = reading?.header ?: root
        if (reading != null) root.addView(headerHost)
        heading = context.label(spec.title, PaperText.PANEL_TITLE).strong()
        if (phoneSheet) {
            heading.gravity = Gravity.CENTER
            val close = context.phonePanelButton { cancel() }
            closeHeader = close
            root.addView(context.phonePanelHeader(heading, close, spec.headerAction))
        } else headerHost.addView(context.row().apply {
            if (floating) allowGlassOverflow()
            pad(20, if (floating) 8 else 4)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(56)
            // A long book title must stay readable without pushing the actions off the screen.
            val titleView = if (paperPopup && spec.headerAction == null) object : ScrollView(context) {
                init { addView(heading, FrameLayout.LayoutParams(-1, -2)) }
                override fun onMeasure(w: Int, h: Int) {
                    val windowHeight = host?.window?.decorView?.height?.takeIf { it > 0 }
                        ?: resources.displayMetrics.heightPixels
                    val cap = maxOf(context.dp(48), windowHeight / 3)
                    val height = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) cap else minOf(cap, MeasureSpec.getSize(h))
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
                }
            } else heading
            addView(titleView, LinearLayout.LayoutParams(0,-2,1f))
            spec.headerAction?.let { addView(it) }
            if (floating && BUTTON_NEGATIVE !in spec.actions) {
                addView(context.phonePanelButton(onSheet = spec.underlyingSheet != null) { cancel() },
                    LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = context.dp(8) })
            }
        })
        if(spec.headerRule && !floating)headerHost.addView(context.rule())
        val body:View=when {
            spec.items!=null -> ListView(context).apply {
                if(floating) {
                    divider=null
                    pad(12,4)
                    selector=context.phoneRipple(radius=24)
                } else if (BuildConfig.PHONE_EDITION) divider = null
                else {divider=context.contentDivider();dividerHeight=context.dp(1)}
                adapter=context.paperTextAdapter(spec.items!!.toList(),singleChoice=spec.checked>=0,alignEnd=spec.itemsEnd,compact=floating)
                if(spec.checked>=0){
                    choiceMode=ListView.CHOICE_MODE_SINGLE
                    setItemChecked(spec.checked,true)
                    setSelectionFromTop(spec.checked,0)
                }
                setOnItemClickListener{_,_,index,_->
                    spec.selection?.onClick(this@PaperPanel,index)
                    if(spec.checked<0)dismiss()
                }
            }
            spec.view!=null -> spec.view!!.let { supplied ->
                (supplied.parent as? ViewGroup)?.removeView(supplied)
                if (reading != null) ScrollView(context).apply {
                    reading.settings.addView(supplied)
                    addView(reading.settings)
                } else if(supplied is ScrollView || supplied is ListView || supplied is RecyclerView || phoneSheet || spec.full) supplied
                else ScrollView(context).apply { addView(supplied) }
            }
            else -> ScrollView(context).apply {
                addView(context.label(spec.message,PaperText.BODY).apply{pad(if (floating) 20 else 24,12);setTextIsSelectable(true)})
            }
        }
        if(spec.full || phoneSheet) {
            root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        } else {
            // Only the scroll viewport shrinks when a paper panel runs out of space.
            val wrapper = object : FrameLayout(context) {
                override fun onMeasure(w: Int, h: Int) {
                    if (spec.readingPreview || (paperPopup && MeasureSpec.getMode(h) == MeasureSpec.EXACTLY)) {
                        super.onMeasure(w, h)
                        return
                    }
                    val windowHeight = if (paperPopup) host?.window?.decorView?.height?.takeIf { it > 0 } else null
                    val limit = ((windowHeight ?: resources.displayMetrics.heightPixels) * .65f).toInt()
                    val available = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) limit else minOf(limit, MeasureSpec.getSize(h))
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST))
                }
            }.apply {
                addView(body, FrameLayout.LayoutParams(-1, -2))
                if (floating) addPanelFeather(body)
            }
            root.addView(wrapper, LinearLayout.LayoutParams(-1, -2, if (paperPopup) 1f else 0f))
        }
        if (!floating) root.addView(context.rule(0))
        if (floating && spec.actions.isNotEmpty()) {
            val actions = listOf(BUTTON_NEGATIVE, BUTTON_NEUTRAL, BUTTON_POSITIVE).mapNotNull { which ->
                val (label, callback) = spec.actions[which] ?: return@mapNotNull null
                val button = context.button(label, which == BUTTON_POSITIVE) {
                    callback?.onClick(this@PaperPanel, which)
                    if (spec.dismissOnAction[which] != false) dismiss()
                }.apply {
                    if (which in spec.destructiveActions) applyPhoneGlassButtonStyle(destructive = true)
                    textSize = PaperText.DETAIL
                    minWidth = 0
                    minimumWidth = 0
                    gravity = Gravity.CENTER
                    pad(12, 8)
                }
                buttons[which] = button
                button
            }
            root.addView(object : LinearLayout(context) {
                private var stack: Boolean? = null
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val gap = context.dp(8)
                    val usable = (MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd).coerceAtLeast(0)
                    val cell = (usable - (actions.size - 1) * gap) / actions.size
                    val vertical = actions.size > 1 && actions.any {
                        it.paint.measureText(it.text.toString()) + it.paddingStart + it.paddingEnd > cell
                    }
                    if (stack != vertical) {
                        stack = vertical
                        orientation = if (vertical) VERTICAL else HORIZONTAL
                        actions.forEachIndexed { index, button ->
                            // Children already own LinearLayout params. Reset both margins on rotation.
                            (button.layoutParams as LayoutParams).apply {
                                width = if (vertical) MATCH_PARENT else if (actions.size == 1) WRAP_CONTENT else 0
                                height = if (vertical) WRAP_CONTENT else MATCH_PARENT
                                weight = if (vertical || actions.size == 1) 0f else 1f
                                topMargin = if (vertical && index > 0) gap else 0
                                marginStart = if (!vertical && index > 0) gap else 0
                            }
                        }
                    }
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }.apply {
                allowGlassOverflow()
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                pad(20, 0)
                setPaddingRelative(paddingStart, context.dp(8), paddingEnd, context.dp(16))
                actions.forEach { addView(it) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        if (!floating && (!phoneSheet || spec.actions.isNotEmpty())) root.addView(context.row().apply {
            pad(8,0)
            if (spec.actions.isEmpty()) {
                addView(context.readerBackButton("返回") { cancel() })
                addView(Space(context), LinearLayout.LayoutParams(0, 1, 1f))
            } else {
                val actions = context.row().apply {
                    gravity=Gravity.END or Gravity.CENTER_VERTICAL
                    if (phoneSheet) {
                        allowGlassOverflow()
                        pad(4, 4)
                    }
                }
                val actionKeys = listOf(BUTTON_NEGATIVE, BUTTON_NEUTRAL, BUTTON_POSITIVE).filter { it in spec.actions }
                actionKeys.forEachIndexed { index, which ->
                    val (label, callback) = spec.actions.getValue(which)
                    val isLast = index == actionKeys.lastIndex
                    val button = context.button(label, which == BUTTON_POSITIVE) {
                        callback?.onClick(this@PaperPanel, which)
                        if (spec.dismissOnAction[which] != false) dismiss()
                    }.apply {
                        if (which in spec.destructiveActions) applyPhoneGlassButtonStyle(destructive = true)
                        if (spec.itemsEnd && which != BUTTON_POSITIVE) {
                            textSize = PaperText.ITEM_TITLE
                            minWidth = 0; minimumWidth = 0
                            gravity = Gravity.END or Gravity.CENTER_VERTICAL
                            pad(12, 10)
                        }
                    }
                    buttons[which] = button
                    actions.addView(button, LinearLayout.LayoutParams(-2, -2).apply {
                        rightMargin = context.dp(if (spec.itemsEnd && isLast && which != BUTTON_POSITIVE) 0 else 8)
                    })
                }
                val actionStrip = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    isFillViewport = true
                    addView(actions,FrameLayout.LayoutParams(-2,-2))
                }
                addView(actionStrip, LinearLayout.LayoutParams(0, -2, 1f))
            }
            if ((spec.full || spec.readingPreview) && !BuildConfig.PHONE_EDITION) addView(context.pageControls { body })
        }, LinearLayout.LayoutParams(-1, context.dp(Paper.BOTTOM_BAR_HEIGHT)))
        val compact = spec.view == null && spec.actions.size >= 2
        val surface = if (floating) object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(MeasureSpec.getSize(widthMeasureSpec), context.dp(if (compact) 452 else 532))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        }.apply {
            val glass = LiquidGlassLayout(context, cornerDp = 28, material = GlassMaterial.PANEL)
            glass.source = spec.underlyingSheet ?: host?.findViewById<View>(R.id.reader_container)
                ?: host?.findViewById<View>(R.id.phone_backdrop)
            glass.addView(root, FrameLayout.LayoutParams(-1, -2))
            addView(glass, FrameLayout.LayoutParams(-1, -2).apply {
                leftMargin=context.dp(16);rightMargin=context.dp(16)
                topMargin=context.dp(12);bottomMargin=context.dp(12)
            })
        } else root.apply {
            if (phoneSheet) {
                sheetSurface = this
                recolorSheet()
            }
        }
        if (BuildConfig.PHONE_EDITION) {
            val panel = if (phoneSheet) PhoneScrollStage(context) { pageScrollTarget(body) }.apply {
                nestedScroller = spec.nestedScroller
                addView(surface, FrameLayout.LayoutParams(-1, -1))
            } else surface
            setContentView(phoneContent(panel))
            window?.apply {
                configurePhoneWindow()
                setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
                if (phoneSheet) clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                else {
                    addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    setDimAmount(.12f)
                }
                setWindowAnimations(if (!phoneSheet && surface.glassMotionEnabled()) R.style.PhoneGlassDialogAnimation else 0)
                decorView.elevation = 0f
                applyPhoneSystemBars(context.palette, statusVisible)
            }
        } else {
            setContentView(surface)
            window?.apply {
                setBackgroundDrawable(context.palette.card.toDrawable())
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
                setWindowAnimations(0)
                decorView.elevation = 0f
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                statusBarColor = Color.WHITE
                WindowInsetsControllerCompat(this, decorView).isAppearanceLightStatusBars = true
            }
            ViewCompat.setOnApplyWindowInsetsListener(surface) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(bars.left, if (spec.full) bars.top else 0, bars.right, bars.bottom)
                insets
            }
        }
    }

    private fun phoneContent(surface: View): FrameLayout {
        val stage = FrameLayout(context).apply {
            allowGlassOverflow()
            setOnClickListener { if (cancelable && cancelOnOutside) cancel() }
        }
        if (phoneSheet) {
            val scrim = View(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setBackgroundColor(0x47000000)
            }
            stage.addView(scrim, FrameLayout.LayoutParams(-1, -1))
            slide = PhonePanelSlide(stage, surface, scrim)
        }
        val bounds = FrameLayout(context).apply { allowGlassOverflow() }
        surface.isClickable = true
        bounds.addView(surface, FrameLayout.LayoutParams(-1, if (phoneSheet) -1 else -2,
            if (phoneSheet) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL else Gravity.CENTER).apply {
            if (phoneSheet) topMargin = context.dp(14)
        })
        stage.addView(bounds, FrameLayout.LayoutParams(-1, -1))
        ViewCompat.setOnApplyWindowInsetsListener(bounds) { view, insets ->
            val bars = insets.phoneControlInsets(statusVisible)
            val bottom = maxOf(bars.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            if (phoneSheet) {
                view.setPadding(0, bars.top, 0, 0)
                sheetSurface?.setPadding(bars.left, 0, bars.right, bottom)
            } else view.setPadding(bars.left, bars.top, bars.right, bottom)
            insets
        }
        return stage
    }

    override fun onStart() {
        super.onStart()
        closing = false
        window?.apply {
            if (BuildConfig.PHONE_EDITION) {
                setGravity(Gravity.FILL)
                setLayout(-1, -1)
                slide?.open()
            } else {
                setGravity(Gravity.BOTTOM)
                setLayout(-1, if (spec.full) -1 else WindowManager.LayoutParams.WRAP_CONTENT)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (BuildConfig.PHONE_EDITION && hasFocus) window?.applyPhoneSystemBars(context.palette, statusVisible)
    }

    internal fun recolorSheet() {
        val surface = sheetSurface ?: return
        surface.background = context.phoneSheetBackground(context.palette.card)
        heading.setTextColor(context.palette.ink)
        (spec.headerAction as? PhonePanelButton)?.recolor()
        closeHeader?.recolor()
        window?.applyPhoneSystemBars(context.palette, statusVisible)
    }

    override fun setCancelable(flag: Boolean) {
        super.setCancelable(flag)
        cancelable = flag
    }

    override fun setCanceledOnTouchOutside(cancel: Boolean) {
        super.setCanceledOnTouchOutside(cancel)
        cancelOnOutside = cancel
        if (cancel) cancelable = true
    }

    override fun dispatchTouchEvent(event: MotionEvent) = closing || super.dispatchTouchEvent(event)

    override fun dismiss() {
        val animation = slide
        if (animation == null) {
            super.dismiss()
        } else if (host?.let { it.isFinishing || it.isDestroyed } == true) {
            dismissNow()
        } else if (!closing && isShowing) {
            closing = true
            animation.close(::dismissNow)
        }
    }

    private fun dismissNow() {
        slide?.dispose()
        super.dismiss()
    }
    override fun setTitle(title:CharSequence?){super.setTitle(title);if(::heading.isInitialized)heading.text=title}
    fun getButton(which:Int):Button=checkNotNull(buttons[which])

    private tailrec fun contextActivity(value: Context): android.app.Activity? = when (value) {
        is android.app.Activity -> value
        is android.content.ContextWrapper -> contextActivity(value.baseContext)
        else -> null
    }

    private fun FrameLayout.addPanelFeather(body: View) {
        val fade = View(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.INVISIBLE
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0, 50, 217).map { androidx.core.graphics.ColorUtils.setAlphaComponent(context.palette.card, it) }.toIntArray())
        }
        addView(fade, FrameLayout.LayoutParams(-1, context.dp(32), Gravity.BOTTOM))
        val update = ViewTreeObserver.OnScrollChangedListener {
            fade.visibility = if (body.canScrollVertically(1)) View.VISIBLE else View.INVISIBLE
        }
        body.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update.onScrollChanged() }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            private var observer: ViewTreeObserver? = null
            override fun onViewAttachedToWindow(view: View) {
                observer = view.viewTreeObserver.also { it.addOnScrollChangedListener(update) }
            }
            override fun onViewDetachedFromWindow(view: View) {
                observer?.takeIf { it.isAlive }?.removeOnScrollChangedListener(update)
                observer = null
            }
        })
    }

    class Builder(internal val context:Context) {
        internal var title=""
        internal var message=""
        internal var view:View?=null
        internal var headerAction:View?=null
        internal var underlyingSheet: View? = null
        internal var nestedScroller:ScrollView?=null
        internal var items:Array<out String>?=null
        internal var checked=-1
        internal var full=false
        internal var readingPreview=false
        internal var expandBody=false
        internal var headerRule=true
        internal var itemsEnd=false
        internal var selection:DialogInterface.OnClickListener?=null
        internal val actions=linkedMapOf<Int,Pair<String,DialogInterface.OnClickListener?>>()
        internal val dismissOnAction=mutableMapOf<Int,Boolean>()
        internal val destructiveActions=mutableSetOf<Int>()
        private var cancel:DialogInterface.OnCancelListener?=null
        fun setTitle(value:String)=apply{title=value}
        fun setMessage(value:String)=apply{message=value}
        fun setView(value:View)=apply{view=value}
        fun setHeaderAction(value:View)=apply{headerAction=value}
        internal fun setNestedScroller(value:ScrollView)=apply{nestedScroller=value}
        fun hideHeaderRule()=apply{headerRule=false}
        fun alignItemsEnd()=apply{itemsEnd=true}
        fun fullScreen()=apply{full=true}
        internal fun keepReadingPreview()=apply{readingPreview=true}
        internal fun expandBody()=apply{expandBody=true}
        fun setItems(values:Array<out String>,listener:DialogInterface.OnClickListener)=apply{items=values;selection=listener}
        fun setSingleChoiceItems(values:Array<out String>,current:Int,listener:DialogInterface.OnClickListener)=apply{items=values;checked=current;selection=listener}
        fun setPositiveButton(value:String,listener:DialogInterface.OnClickListener?)=apply{actions[BUTTON_POSITIVE]=value to listener}
        fun setDestructiveAction(which: Int = BUTTON_POSITIVE) = apply { destructiveActions.add(which) }
        fun setNegativeButton(value:String,listener:DialogInterface.OnClickListener?)=apply{actions[BUTTON_NEGATIVE]=value to listener}
        fun setNeutralButton(value:String,dismiss:Boolean=true,listener:DialogInterface.OnClickListener?)=apply{actions[BUTTON_NEUTRAL]=value to listener;dismissOnAction[BUTTON_NEUTRAL]=dismiss}
        fun setOnCancelListener(listener:DialogInterface.OnCancelListener)=apply{cancel=listener}
        fun create()=PaperPanel(context,this).also{it.setOnCancelListener(cancel)}
        fun show()=create().also{it.show()}
    }
    companion object {
        const val BUTTON_POSITIVE=DialogInterface.BUTTON_POSITIVE
        const val BUTTON_NEGATIVE=DialogInterface.BUTTON_NEGATIVE
        const val BUTTON_NEUTRAL=DialogInterface.BUTTON_NEUTRAL
    }
}

private fun pageScrollTarget(view:View?):View? {
    if(view==null || view.visibility!=View.VISIBLE)return null
    return when(view) {
        is RecyclerView,is ScrollView,is ListView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { pageScrollTarget(view.getChildAt(it)) }
        else -> null
    }
}
fun pageScroll(view:View,down:Boolean){
    val target=pageScrollTarget(view) ?: return
    val direction=if(down)1 else -1
    if(!target.canScrollVertically(direction))return
    val distance=((target.height-target.paddingTop-target.paddingBottom)*.9f).toInt().coerceAtLeast(1)*direction
    when(target) {
        is ListView -> target.scrollListBy(distance)
        else -> target.scrollBy(0,distance)
    }
}
/** Draw the frame, divider and arrows together with shared bounds and availability state. */
private class PageControlDrawable(private val density:Float):Drawable() {
    private val borderWidth=1.25f*density
    private val arrowWidth=2f*density
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin=Paint.Join.ROUND }
    private val frame=RectF()
    private val arrow=Path()
    private val disabledInk=Color.rgb(170,170,170)
    private var upAvailable=false
    private var downAvailable=false
    fun setAvailability(up:Boolean,down:Boolean) {
        if(upAvailable==up && downAvailable==down)return
        upAvailable=up;downAvailable=down;invalidateSelf()
    }
    override fun draw(canvas:Canvas) {
        if(bounds.width()<=0 || bounds.height()<=0)return
        paint.strokeWidth=borderWidth
        val inset=borderWidth/2f
        frame.set(bounds.left+inset,bounds.top+inset,bounds.right-inset,bounds.bottom-inset)
        val radius=frame.height()/2f
        paint.style=Paint.Style.FILL;paint.color=Color.WHITE
        canvas.drawRoundRect(frame,radius,radius,paint)
        paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.BUTT
        repeat(2) { index ->
            val down = index == 1
            val available = if (down) downAvailable else upAvailable
            paint.color = if (available) Paper.INK else disabledInk
            canvas.withClip(
                if (down) frame.centerX() else bounds.left.toFloat(), bounds.top.toFloat(),
                if (down) bounds.right.toFloat() else frame.centerX(), bounds.bottom.toFloat()
            ) { drawRoundRect(frame, radius, radius, paint) }
        }
        // With no available direction the entire capsule is gray, including its divider.
        paint.color=if(upAvailable || downAvailable)Paper.INK else disabledInk
        canvas.drawLine(frame.centerX(),frame.top,frame.centerX(),frame.bottom,paint)
        paint.strokeCap=Paint.Cap.ROUND;paint.strokeWidth=arrowWidth
        for(down in listOf(false,true)) {
            paint.color=if(if(down)downAvailable else upAvailable)Paper.INK else disabledInk
            val x=bounds.left+bounds.width()*(if(down).75f else .25f)
            val y=frame.centerY()
            val direction=if(down)-1f else 1f
            val halfWidth=9f*density;val halfHeight=4.5f*density
            arrow.reset();arrow.moveTo(x-halfWidth,y+direction*halfHeight)
            arrow.lineTo(x,y-direction*halfHeight);arrow.lineTo(x+halfWidth,y+direction*halfHeight)
            canvas.drawPath(arrow,paint)
        }
    }
    override fun setAlpha(alpha:Int) { paint.alpha=alpha;invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter;invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
fun Context.pageControls(width: Int = Paper.PAGE_CONTROLS_WIDTH, scrollTarget:()->View?):View=row().apply {
    layoutParams=LinearLayout.LayoutParams(dp(width),dp(Paper.PAGE_CONTROLS_HEIGHT))
    val frame=PageControlDrawable(resources.displayMetrics.density)
    background=if(BuildConfig.PHONE_EDITION)phoneControlSurface(24) else frame
    val up=iconButton(Glyph.UP,"向上翻屏") { scrollTarget()?.let { pageScroll(it,false) } }
    val down=iconButton(Glyph.DOWN,"向下翻屏") { scrollTarget()?.let { pageScroll(it,true) } }
    listOf(up,down).forEach { button ->
        if (!BuildConfig.PHONE_EDITION) {
            button.setImageDrawable(null);button.background=null
        }
        button.setPadding(0,0,0,0)
        button.minimumWidth=0;button.minimumHeight=0;button.isEnabled=false
        addView(button,LinearLayout.LayoutParams(0,-1,1f))
    }
    fun updateAvailability() {
        val target=pageScrollTarget(scrollTarget())
        val canUp=target?.canScrollVertically(-1)==true
        val canDown=target?.canScrollVertically(1)==true
        if(up.isEnabled!=canUp)up.isEnabled=canUp
        if(down.isEnabled!=canDown)down.isEnabled=canDown
        if (BuildConfig.PHONE_EDITION) {
            up.alpha = if (canUp) 1f else .35f
            down.alpha = if (canDown) 1f else .35f
        } else frame.setAvailability(canUp,canDown)
    }
    // Update on actual scroll/layout changes only; remove observers when this footer leaves the window.
    val layout=ViewTreeObserver.OnGlobalLayoutListener { updateAvailability() }
    val scroll=ViewTreeObserver.OnScrollChangedListener { updateAvailability() }
    var observer:ViewTreeObserver?=null
    addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view:View) {
            observer=view.viewTreeObserver.also {
                it.addOnGlobalLayoutListener(layout);it.addOnScrollChangedListener(scroll)
            }
            updateAvailability()
        }
        override fun onViewDetachedFromWindow(view:View) {
            observer?.takeIf { it.isAlive }?.let {
                it.removeOnGlobalLayoutListener(layout);it.removeOnScrollChangedListener(scroll)
            }
            observer=null
        }
    })
}
