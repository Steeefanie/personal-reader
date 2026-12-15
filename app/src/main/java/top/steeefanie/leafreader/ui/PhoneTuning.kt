package top.steeefanie.leafreader.ui

import android.graphics.Color
import top.steeefanie.leafreader.BuildConfig

internal object PhoneTuning {
    @Volatile private var values = emptyMap<String, Int>()

    fun apply(values: Map<String, Int>) {
        this.values = values.toMap()
    }

    private fun value(key: String, range: IntRange): Int? =
        if (BuildConfig.PHONE_EDITION) values[key]?.takeIf { it in range } else null

    val gridColumns get() = value("gridColumns", 2..6)
    val horizontalInset get() = value("horizontalInset", 8..36) ?: 20
    val titleSize get() = (value("titleSize", 20..44) ?: 30).toFloat()
    val navigationHeight get() = value("navigationHeight", 48..80) ?: 56
    val accentColor get() = value("accentColor", 0..0xFFFFFF)?.let { it or Color.BLACK }
    val coverRadius get() = value("cardRadius", 0..40)?.div(2) ?: 0

    fun cardRadius(default: Int) = value("cardRadius", 0..40) ?: default
}
