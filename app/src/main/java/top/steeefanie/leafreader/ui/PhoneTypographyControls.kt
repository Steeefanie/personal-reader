package top.steeefanie.leafreader.ui

import android.annotation.SuppressLint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.steeefanie.leafreader.ReaderApplication
import top.steeefanie.leafreader.reader.fonts.DeviceFontFamily
import top.steeefanie.leafreader.storage.ReadingSettings
import top.steeefanie.leafreader.storage.TypographyOptions
import kotlin.math.ceil
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
internal class PhoneTypographyControls(
    private val host: AppCompatActivity,
    initial: ReadingSettings,
    private val changed: (ReadingSettings) -> Unit,
) : LinearLayout(host) {
    private val catalog = (host.application as ReaderApplication).fonts
    private var families = emptyList<DeviceFontFamily>()
    private var load: Job? = null
    private var selected = catalog.resolve(initial.font)
    private var value = initial
    var previewChanged: ((ReadingSettings) -> Unit)? = null

    private data class Setting(
        val label: TextView,
        val readout: TextView,
        val bar: DiscreteSettingBar,
        val get: (ReadingSettings) -> Double,
    )

    private val settings = mutableListOf<Setting>()
    private val weight: DiscreteSettingBar
    private val fontTitle = host.label("字体", 15f).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val fontName = host.label("", 14f).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.END
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val chevron = ImageView(host).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val choose = host.row().apply {
        isFocusable = true
        isEnabled = false
        minimumHeight = host.dp(50)
        pad(4, 5)
        val labelSpace = host.dp(8)
        addView(fontTitle, LayoutParams(-2, -2))
        addView(fontName, LayoutParams(0, -2, 1f).apply { marginStart = labelSpace })
        addView(chevron, LayoutParams(host.dp(18), host.dp(18)).apply { marginStart = labelSpace })
        setOnClickListener {
            host.showFontPicker(families, selected.id, value.fontWeight) { family ->
                selected = family
                commit(value.copy(font = family.id, fontWeight = family.nearest(value.fontWeight * 400) / 400.0))
                updateFont()
            }
        }
    }

    init {
        orientation = VERTICAL
        // The 50dp rows share their clear space. The pressed lens casts up to 6dp into the next row.
        clipChildren = false
        setting("字号", TypographyOptions.sizes, ReadingSettings::fontSize, { it.toInt().toString() }) { copy(fontSize = it) }
        weight = setting("字重", weightOptions(), ReadingSettings::fontWeight,
            { if (selected.generic) "默认" else (it * 400).roundToInt().toString() }) { copy(fontWeight = it) }
        val scale: (Double) -> String = { "${it.toString().removeSuffix(".0")}×" }
        setting("行距", TypographyOptions.lines, ReadingSettings::lineHeight, scale) { copy(lineHeight = it) }
        setting("段距", TypographyOptions.paragraphs, ReadingSettings::paragraphSpacing, scale) { copy(paragraphSpacing = it) }
        setting("边距", TypographyOptions.margins, ReadingSettings::margins, scale) { copy(margins = it) }
        addView(choose, LayoutParams(-1, -2).apply { topMargin = host.dp(4) })
        updateFont()
        recolor()
    }

    private fun setting(
        title: String,
        options: List<Double>,
        get: (ReadingSettings) -> Double,
        format: (Double) -> String,
        update: ReadingSettings.(Double) -> ReadingSettings,
    ): DiscreteSettingBar {
        val label = host.label(title, 15f).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        val readout = host.label("", 13f).apply {
            gravity = Gravity.START
            maxLines = 1
            minimumWidth = ceil(paint.measureText("0.125×")).toInt()
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val bar = DiscreteSettingBar(host, title, options, get(value), "", "", format) { commit(value.update(it)) }
        bar.onPreview = { readout.text = it }
        bar.onDragPreview = { previewChanged?.invoke(if (it == null) value else value.update(it)) }
        addView(host.row().apply {
            clipChildren = false
            minimumHeight = host.dp(50)
            addView(label, LayoutParams(-2, -2))
            addView(readout, LayoutParams(-2, -2).apply { marginStart = host.dp(5) })
            addView(bar, LayoutParams(0, host.dp(50), 1f).apply { marginStart = host.dp(3) })
        }, LayoutParams(-1, -2))
        settings += Setting(label, readout, bar, get)
        return bar
    }

    fun show(value: ReadingSettings) {
        if (this.value == value) return
        this.value = value
        selected = catalog.resolve(value.font)
        updateFont()
        settings.forEach { it.bar.setValue(it.get(value)) }
    }

    fun recolor() {
        val colors = host.palette
        settings.forEach {
            it.label.setTextColor(colors.ink)
            it.readout.setTextColor(colors.secondary)
            it.bar.invalidate()
        }
        fontTitle.setTextColor(colors.ink)
        fontName.setTextColor(colors.secondary)
        chevron.setImageDrawable(PaperIcon(Glyph.NEXT, colors.secondary))
        choose.background = host.phoneRipple(radius = 18)
        choose.pad(4, 5)
    }

    private fun weightOptions() = selected.weights.map { it / 400.0 }

    private fun updateFont() {
        weight.setOptions(weightOptions(), value.fontWeight)
        fontName.text = selected.name
        choose.contentDescription = "选择本机字体，当前字体 ${selected.name}"
    }

    private fun commit(next: ReadingSettings) {
        if (value == next) return
        value = next
        changed(value)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (families.isNotEmpty()) return
        load = host.lifecycleScope.launch {
            families = catalog.families()
            selected = catalog.resolve(value.font)
            updateFont()
            choose.isEnabled = families.isNotEmpty()
        }
    }

    override fun onDetachedFromWindow() {
        load?.cancel()
        load = null
        super.onDetachedFromWindow()
    }
}
