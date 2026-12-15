package top.steeefanie.leafreader.ui

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout

internal fun Context.phonePanelSegments(
    names: List<String>,
    selected: Int = 0,
    select: (Int) -> Unit,
): FrameLayout = FrameLayout(this).apply {
    // Keep the existing gutters available for the raised lens, even inside a clipping column.
    clipChildren = false
    addView(PhoneSelectionBar(context, 4, selected) { select(it) }.apply {
        background = phoneControlSurface(22)
        names.forEach { name ->
            addOption(label(name, 14f).apply { gravity = Gravity.CENTER })
        }
    }, FrameLayout.LayoutParams(-1, dp(44)).apply {
        setMargins(dp(18), dp(6), dp(18), dp(6))
    })
}

internal fun Context.phonePanelSearchField(hintText: String, description: String): EditText = EditText(this).apply {
    applyInputColors()
    hint = hintText
    contentDescription = description
    background = null
    textSize = 16f
    inputType = InputType.TYPE_CLASS_TEXT
    isSingleLine = true
    setPadding(0, 0, 0, 0)
    imeOptions = EditorInfo.IME_ACTION_SEARCH
}

internal fun Context.phonePanelSearchBox(
    field: EditText,
    horizontalInset: Int = 10,
    submit: () -> Unit,
): LinearLayout = row().apply {
    pad(horizontalInset, 8)
    addView(row().apply {
        background = phoneControlSurface(26)
        addView(iconButton(Glyph.SEARCH, "开始搜索", submit))
        addView(field, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(14) })
    }, LinearLayout.LayoutParams(0, dp(48), 1f))
}
