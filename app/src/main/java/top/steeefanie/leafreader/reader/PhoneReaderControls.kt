package top.steeefanie.leafreader.reader

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.view.ViewCompat
import top.steeefanie.leafreader.R
import top.steeefanie.leafreader.ui.*

/** A transparent overlay. Opening or closing the tools never measures the book again. */
@SuppressLint("ViewConstructor")
internal class PhoneReaderControls(
    private val host: ReaderActivity,
    private val source: View,
    exit: () -> Unit,
    bookmark: () -> Unit,
    more: () -> Unit,
    returnToOrigin: () -> Unit,
) : FrameLayout(host) {
    private val lenses = mutableListOf<LiquidGlassLayout>()
    private val closeButton = host.iconButton(Glyph.CLOSE, "返回书库", exit)
    private val bookmarkButton = host.iconButton(Glyph.BOOKMARK, "书签", bookmark)
    private val menuButton = host.iconButton(Glyph.MORE, "更多阅读操作", more)
    val menuAnchor: View get() = menuButton.parent as? View ?: menuButton
    private val returnAction = host.button("返回原处", action = returnToOrigin).apply {
        textSize = 12f
        minWidth = 0
        minimumWidth = 0
        minHeight = host.dp(48)
        maxWidth = host.dp(94)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        contentDescription = "返回原处"
        background = host.phoneRipple(radius = 22)
        elevation = 0f
        pad(9, 0)
    }
    val returnButton: View = LiquidGlassLayout(host, material = GlassMaterial.BUTTON, responsive = true).apply {
        source = this@PhoneReaderControls.source
        tintButtonContent(returnAction)
        addView(returnAction, LayoutParams(-2, -1))
    }
    private val heading = host.label("", 13f).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        contentDescription = "阅读章节与进度"
    }
    private val pageLabel = host.label("", 12f).apply {
        gravity = Gravity.CENTER
        maxLines = 2
        contentDescription = "阅读页码"
    }
    private val progress = ReadProgress(host)
    private val footer = host.column().apply {
        gravity = Gravity.CENTER
        visibility = GONE
        addView(progress, LinearLayout.LayoutParams(host.dp(154), host.dp(6)))
        addView(pageLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(6) })
    }
    private var isPdf = false
    private var marked = false

    init {
        val size = host.dp(48)
        allowGlassOverflow()
        fun lens(button: ImageButton, edge: Int) {
            val decorated = LiquidGlassLayout(host, material = GlassMaterial.BUTTON, responsive = true, pull = true).apply {
                source = this@PhoneReaderControls.source
                tintButtonContent(button)
                button.setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(12))
                addView(button, LayoutParams(-1, -1))
                lenses.add(this)
            }
            addView(decorated, LayoutParams(size, size, edge).apply {
                setMargins(host.dp(16), host.dp(9), host.dp(16), host.dp(12))
            })
        }
        lens(closeButton, Gravity.TOP or Gravity.START)
        lens(bookmarkButton, Gravity.TOP or Gravity.END)
        lens(menuButton, Gravity.BOTTOM or Gravity.END)
        if (returnButton is LiquidGlassLayout) lenses.add(returnButton)
        addView(returnButton, LayoutParams(-2, size, Gravity.BOTTOM or Gravity.START).apply {
            marginStart = host.dp(16)
            bottomMargin = host.dp(12)
        })
        addView(heading, LayoutParams(-1, size, Gravity.TOP).apply {
            setMargins(host.dp(72), host.dp(9), host.dp(72), 0)
        })
        val bar = FrameLayout(host).apply {
            minimumHeight = size
            addView(footer, LayoutParams(-1, -2, Gravity.CENTER))
        }
        val footerInset = host.dp(68)
        addView(bar, LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(footerInset, 0, footerInset, host.dp(12))
        })
        bar.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val target = minOf((width * .44f).toInt(), host.dp(216), v.width)
            if (target > 0 && progress.layoutParams.width != target) {
                progress.layoutParams = progress.layoutParams.apply { width = target }
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val content = insets.phoneContentInsets(host.phoneStatusBarVisible)
            val controls = insets.phoneControlInsets(host.phoneStatusBarVisible)
            view.setPadding(controls.left - content.left, controls.top - content.top,
                controls.right - content.right, controls.bottom - content.bottom)
            insets
        }
        visibility = GONE
    }

    fun updatePage(title: String, remaining: Int?, page: Int?, total: Int?) {
        heading.text = when {
            remaining == null -> title
            remaining == 0 -> "本章最后一页"
            else -> "本章还剩 ${remaining} 页"
        }
        val visible = page != null && total != null && total > 0
        footer.visibility = if (visible) VISIBLE else GONE
        if (visible) {
            pageLabel.text = host.getString(R.string.reading_page_number, page, total)
            pageLabel.contentDescription = "阅读页码，${pageLabel.text}"
            progress.fraction = page!!.toFloat() / total!!
        }
    }

    fun updateBookmark(pdf: Boolean, active: Boolean) {
        isPdf = pdf
        marked = active
        val color = host.palette.ink
        bookmarkButton.setImageDrawable(PaperIcon(Glyph.BOOKMARK, color, filled = pdf && active))
        bookmarkButton.contentDescription = when {
            !pdf -> "查看书签"
            active -> "取消本页书签"
            else -> "添加本页书签"
        }
    }

    fun recolor() {
        val colors = host.palette
        heading.setTextColor(colors.secondary)
        pageLabel.setTextColor(colors.secondary)
        closeButton.setImageDrawable(PaperIcon(Glyph.CLOSE, colors.ink))
        menuButton.setImageDrawable(PaperIcon(Glyph.MORE, colors.ink))
        updateBookmark(isPdf, marked)
        listOf(closeButton, bookmarkButton, menuButton).forEach {
            it.background = null
        }
        returnAction.background = host.phoneRipple(radius = 22)
        returnAction.pad(9, 0)
        progress.invalidate()
        invalidateGlass()
    }

    fun invalidateGlass() = lenses.forEach { it.invalidateBackdrop() }

    private class ReadProgress(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var fraction = 0f
            set(value) { field = value.coerceIn(0f, 1f); invalidate() }

        override fun onDraw(canvas: Canvas) {
            val ink = context.palette.ink
            val w = width.toFloat()
            val h = height.toFloat()
            paint.color = ColorUtils.setAlphaComponent(ink, 45)
            canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, paint)
            canvas.withClip(0f, 0f, w * fraction, h) {
                paint.color = ColorUtils.setAlphaComponent(ink, 125)
                drawRoundRect(0f, 0f, w, h, h / 2, h / 2, paint)
            }
        }
    }
}

/** Paints outside the layout pass, so tool visibility never affects pagination. */
internal class PhoneReaderBackdrop(host: ReaderActivity) : GlassSceneLayout(host) {
    private var extraBottomInset = 0
    private var shadeAlpha = 0f
    private var shadeAnimation: ValueAnimator? = null
    var showShades = false
        set(value) {
            if (field == value) return
            field = value
            shadeAnimation?.cancel()
            val target = if (value) 1f else 0f
            if (shadeAlpha == target || !isAttachedToWindow || !glassMotionEnabled()) {
                setShadeAlpha(target)
                return
            }
            shadeAnimation = ValueAnimator.ofFloat(shadeAlpha, target).apply {
                duration = if (value) 320L else 280L
                interpolator = PathInterpolator(.25f, .2f, .25f, 1f)
                addUpdateListener { setShadeAlpha(it.animatedValue as Float) }
                start()
            }
        }
    var paperColor: Int = context.palette.page
        set(value) {
            if (field != value) {
                field = value
                top.colors = topColors()
                bottom.colors = bottomColors()
                invalidate()
            }
        }
    private val top = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, topColors())
    private val bottom = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, bottomColors())

    init {
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val controls = insets.phoneControlInsets(host.phoneStatusBarVisible)
            val content = insets.phoneContentInsets(host.phoneStatusBarVisible)
            val extra = controls.bottom - content.bottom
            if (extraBottomInset != extra) {
                extraBottomInset = extra
                positionShades(width, height)
                invalidate()
            }
            insets
        }
    }

    private fun topColors() =
        intArrayOf(paperColor, paperColor, ColorUtils.setAlphaComponent(paperColor, 105), ColorUtils.setAlphaComponent(paperColor, 0))
    private fun bottomColors() =
        intArrayOf(paperColor, paperColor, ColorUtils.setAlphaComponent(paperColor, 110), ColorUtils.setAlphaComponent(paperColor, 0))

    private fun setShadeAlpha(fraction: Float) {
        shadeAlpha = fraction
        val alpha = (255 * fraction).toInt()
        top.alpha = alpha
        bottom.alpha = alpha
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        positionShades(w, h)
    }

    private fun positionShades(width: Int, height: Int) {
        top.setBounds(0, 0, width, minOf(context.dp(138), height / 2))
        val band = minOf(context.dp(138) + extraBottomInset, height / 2)
        bottom.setBounds(0, height - band, width, height)
    }

    override fun drawScene(canvas: Canvas) {
        super.drawScene(canvas)
        if (shadeAlpha > 0f) {
            top.draw(canvas)
            bottom.draw(canvas)
        }
    }

    override fun onDetachedFromWindow() {
        shadeAnimation?.cancel()
        shadeAnimation = null
        setShadeAlpha(if (showShades) 1f else 0f)
        super.onDetachedFromWindow()
    }
}
