package top.steeefanie.leafreader.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import top.steeefanie.leafreader.BuildConfig
import top.steeefanie.leafreader.R

internal fun Context.phoneControlSurface(radius: Int): GradientDrawable =
    object : GradientDrawable() {
        private val light = GlassLight(this@phoneControlSurface)
        private val rounding = dp(radius).toFloat()

        init {
            setColor(palette.control)
            cornerRadius = rounding
        }

        override fun draw(canvas: Canvas) {
            super.draw(canvas)
            light.drawControlRim(canvas, bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), bounds.bottom.toFloat(), rounding)
        }
    }

internal fun Context.phoneRipple(fill: Int = Color.TRANSPARENT, radius: Int = 28,
                                content: android.graphics.drawable.Drawable = paperBackground(fill, radius = radius)) =
    RippleDrawable(ColorStateList.valueOf(palette.ripple), content,
        paperBackground(Color.WHITE, radius = radius))

internal fun Context.toolbarActions(actions: List<View>, elastic: Boolean = false): View =
    LiquidGlassLayout(this, material = GlassMaterial.BUTTON, responsive = true, pull = elastic).apply {
    tintButtonContent(*actions.toTypedArray())
    addView(row().apply {
        gravity = Gravity.CENTER
        if (elastic) {
            actions.forEach { action ->
                action.background = null
                addView(action, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
        } else {
            minimumHeight = dp(56)
            pad(4, 4)
            actions.forEachIndexed { index, action ->
                if (index > 0) addView(View(context), LinearLayout.LayoutParams(dp(2), 1))
                addView(action)
            }
        }
    }, FrameLayout.LayoutParams(-2, -2))
}

/** Inline controls sit directly on the page and use the same glass surface as the floating bar. */
internal fun Context.phoneGlassControl(content: View, elastic: Boolean = false, pull: Boolean = false) =
    LiquidGlassLayout(this, material = GlassMaterial.BUTTON, responsive = elastic, pull = pull).apply {
    if (elastic) content.background = null
    if (content is ImageView) tintButtonContent(content)
    addView(content, FrameLayout.LayoutParams(-1, -1))
}

/** Keep the same interactive header when RecyclerView recycles its row. */
internal class ScrollingHeaderAdapter(private val header: View) :
    RecyclerView.Adapter<ScrollingHeaderAdapter.Holder>() {
    class Holder(val frame: FrameLayout) : RecyclerView.ViewHolder(frame)
    var isVisible = true
        set(value) {
            if (field == value) return
            field = value
            if (value) notifyItemInserted(0) else notifyItemRemoved(0)
        }

    override fun getItemCount() = if (isVisible) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(FrameLayout(parent.context).apply {
        allowGlassOverflow()
        layoutParams = RecyclerView.LayoutParams(-1, -2)
    })

    override fun onBindViewHolder(holder: Holder, position: Int) {
        if (header.parent === holder.frame) return
        (header.parent as? ViewGroup)?.removeView(header)
        holder.frame.addView(header, FrameLayout.LayoutParams(-1, -2))
    }
}

/** Keep the phone's floating glass above the scrollable content it samples. */
internal fun AppCompatActivity.installTabbedRoot(
    root: LinearLayout, content: View, selected: String, vararg scrollViews: View, fixedControls: View? = null,
) {
    if (!BuildConfig.PHONE_EDITION) {
        root.addView(FrameLayout(this).apply {
            addView(content, FrameLayout.LayoutParams(-1, -1))
            addTabMessage()
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(navigation(selected) { scrollViews.firstOrNull { it.isVisible } })
        installRoot(root)
        observeDownloadMessages()
        return
    }

    val navHeight = PhoneTuning.navigationHeight
    val bottom = 9
    val capsuleHeight = dp(navHeight)
    val capsuleGap = maxOf(dp(bottom), navigationShadowGap(capsuleHeight, resources.displayMetrics.density))
    root.setBackgroundColor(palette.page)
    root.allowGlassOverflow()
    scrollViews.forEach { scroll ->
        (scroll as? ViewGroup)?.clipToPadding = false
    }
    val selectedIndex = navigationSections.indexOfFirst { it.first == selected }
    val fixedGlass = mutableListOf<LiquidGlassLayout>()
    lateinit var capsule: LiquidGlassLayout
    val stage = object : PhoneScrollStage(this, { scrollViews.firstOrNull { it.isShown } }) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val available = MeasureSpec.getSize(widthMeasureSpec)
            capsule.layoutParams.width = (available * .62f).toInt().coerceIn(dp(216), dp(300))
                .coerceAtMost((available - dp(24)).coerceAtLeast(0))
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        @RequiresApi(26)
        override fun onDescendantInvalidated(child: View, target: View) {
            super.onDescendantInvalidated(child, target)
            if (child.id == R.id.phone_backdrop) {
                capsule.invalidateBackdrop()
                fixedGlass.forEach { it.invalidateBackdrop() }
            }
        }
    }
    val backdrop = stage.createScrollBackdrop().apply {
        id = R.id.phone_backdrop
        addView(content, FrameLayout.LayoutParams(-1, -1))
    }
    fun bindGlass(view: View) {
        when (view) {
            is LiquidGlassLayout -> {
                view.source = backdrop
                fixedGlass.add(view)
            }
            is ViewGroup -> for (index in 0 until view.childCount) bindGlass(view.getChildAt(index))
        }
    }
    fixedControls?.let(::bindGlass)
    val iconColors = palette
    val selectionBar = PhoneSelectionBar(this, 11, selectedIndex, commitEarly = true) { index ->
        val motion = captureMotion()
        blockSelection()
        openSection(navigationSections[index].third, motion)
    }.apply {
        navigationSections.forEach { (name, icon) ->
            addOption(FrameLayout(context).apply {
                contentDescription = name
                val iconSize = dp(28)
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(NavigationIcon(icon, true, iconColors.ink))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            })
        }
    }
    capsule = LiquidGlassLayout(this).apply {
        source = backdrop
        addView(selectionBar, FrameLayout.LayoutParams(-1, -1))
    }
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        private var resumeDraw: OneShotPreDrawListener? = null

        override fun onResume(owner: LifecycleOwner) {
            val motion = (this@installTabbedRoot as? PaperActivity)?.takeSectionMotion()
            if (motion == null) {
                selectionBar.restoreSelection(selectedIndex)
            } else {
                selectionBar.blockSelection()
                resumeDraw = OneShotPreDrawListener.add(selectionBar) {
                    resumeDraw = null
                    selectionBar.restoreSelection(selectedIndex, motion)
                }
            }
        }

        override fun onPause(owner: LifecycleOwner) {
            resumeDraw?.removeListener()
            resumeDraw = null
            selectionBar.blockSelection()
        }
    })
    val statusFeather = View(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    stage.apply {
        allowGlassOverflow()
        setBackgroundColor(palette.page)
        addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        addView(statusFeather, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        fixedControls?.let {
            addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
                marginStart = dp(PhoneTuning.horizontalInset)
                marginEnd = dp(PhoneTuning.horizontalInset)
                topMargin = dp(16)
            })
        }
        addView(capsule, FrameLayout.LayoutParams(-1, capsuleHeight, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = capsuleGap
        })
    }
    val messages = stage.addTabMessage(backdrop, navHeight + bottom + 12)
    var previousTop = -1
    var previousBottom = -1
    var previousGestureBottom = -1
    var previousIme = false
    val originalTops = scrollViews.associateWith { it.paddingTop }
    val originalBottoms = scrollViews.associateWith { it.paddingBottom }
    ViewCompat.setOnApplyWindowInsetsListener(stage) { _, insets ->
        val safe = insets.phoneControlInsets(showStatusBar = true)
        val top = safe.top
        if (previousTop != top) {
            previousTop = top
            originalTops.forEach { (scroll, original) ->
                scroll.setPaddingRelative(scroll.paddingStart, original + top, scroll.paddingEnd, scroll.paddingBottom)
            }
            fixedControls?.let { it.layoutParams = (it.layoutParams as FrameLayout.LayoutParams).apply { topMargin = top + dp(16) } }
            statusFeather.layoutParams = statusFeather.layoutParams.apply { height = if (top == 0) 0 else top + dp(5) }
            statusFeather.background = object : android.graphics.drawable.Drawable() {
                private val paint = android.graphics.Paint()
                override fun onBoundsChange(bounds: android.graphics.Rect) {
                    val h = bounds.height().coerceAtLeast(1).toFloat()
                    val page = palette.page
                    paint.shader = android.graphics.LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(page, page, androidx.core.graphics.ColorUtils.setAlphaComponent(page, 214),
                            androidx.core.graphics.ColorUtils.setAlphaComponent(page, 78), page and 0x00FFFFFF),
                        floatArrayOf(0f, .30f, .56f, .83f, 1f), android.graphics.Shader.TileMode.CLAMP,
                    )
                }
                override fun draw(canvas: Canvas) { canvas.drawRect(bounds, paint) }
                override fun setAlpha(alpha: Int) { paint.alpha = alpha }
                override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
                @Deprecated("Deprecated in Android") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            }
        }
        val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
        val obstruction = maxOf(insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom,
            insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout()).bottom)
        val gestureBottom = if (Build.VERSION.SDK_INT >= 29)
            insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()).bottom else 0
        // The glass can reach below its tappable rows when the system reserves a home gesture strip.
        val bottomGap = maxOf(capsuleGap, gestureBottom - dp(12), if (obstruction > 0) obstruction + dp(4) else 0)
        if (bottomGap != previousBottom || gestureBottom != previousGestureBottom || imeVisible != previousIme) {
            previousBottom = bottomGap
            previousGestureBottom = gestureBottom
            previousIme = imeVisible
            if (imeVisible && capsule.isVisible) selectionBar.blockSelection()
            if (!imeVisible && !capsule.isVisible) selectionBar.restoreSelection(selectedIndex)
            capsule.isVisible = !imeVisible
            selectionBar.setBottomGestureInset((gestureBottom - bottomGap).coerceAtLeast(0))
            capsule.layoutParams = (capsule.layoutParams as FrameLayout.LayoutParams).apply {
                bottomMargin = bottomGap
            }
            val clearance = if (imeVisible) 0 else bottomGap + capsuleHeight
            originalBottoms.forEach { (scroll, original) ->
                scroll.setPaddingRelative(scroll.paddingStart, scroll.paddingTop, scroll.paddingEnd, original + clearance)
            }
            messages.layoutParams = (messages.layoutParams as FrameLayout.LayoutParams).apply {
                bottomMargin = clearance + dp(12)
            }
        }
        insets
    }
    root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
    installRoot(root, edgeToEdgeTop = true)
    observeDownloadMessages()
}
