package top.steeefanie.leafreader.storage

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONObject

private val Context.readerSettings by preferencesDataStore("reader-settings")
data class ReadingSettings(val fontSize: Double = 22.0, val lineHeight: Double = TypographyOptions.defaultLine, val margins: Double = TypographyOptions.defaultMargin, val font: String = "system-default", val showPageNumbers: Boolean = true, val showStatusBar: Boolean = true, val fontWeight: Double = 1.0, val paragraphSpacing: Double = TypographyOptions.defaultParagraph, val touchTurnPage: Boolean = true)

internal data class ReadingAppearance(val theme: ReadingTheme, val settings: ReadingSettings)

internal data class BookAppearanceOverrides(
    val theme: ReadingTheme? = null,
    val fontSize: Double? = null,
    val lineHeight: Double? = null,
    val paragraphSpacing: Double? = null,
    val margins: Double? = null,
    val font: String? = null,
    val fontWeight: Double? = null,
) {
    fun applyTo(defaults: ReadingAppearance) = ReadingAppearance(
        theme ?: defaults.theme, TypographyOptions.normalize(defaults.settings.copy(
            fontSize = fontSize ?: defaults.settings.fontSize,
            lineHeight = lineHeight ?: defaults.settings.lineHeight,
            paragraphSpacing = paragraphSpacing ?: defaults.settings.paragraphSpacing,
            margins = margins ?: defaults.settings.margins,
            font = font ?: defaults.settings.font,
            fontWeight = fontWeight ?: defaults.settings.fontWeight,
        )),
    )

    fun updated(before: ReadingAppearance, after: ReadingAppearance): BookAppearanceOverrides {
        val old = before.settings
        val next = after.settings
        val fontChanged = old.font != next.font || old.fontWeight != next.fontWeight
        return copy(
            theme = if (before.theme != after.theme) after.theme else theme,
            fontSize = if (old.fontSize != next.fontSize) next.fontSize else fontSize,
            lineHeight = if (old.lineHeight != next.lineHeight) next.lineHeight else lineHeight,
            paragraphSpacing = if (old.paragraphSpacing != next.paragraphSpacing) next.paragraphSpacing else paragraphSpacing,
            margins = if (old.margins != next.margins) next.margins else margins,
            font = if (fontChanged) next.font else font,
            fontWeight = if (fontChanged) next.fontWeight else fontWeight,
        )
    }

    fun toJson() = JSONObject().apply {
        put("theme", theme?.key)
        put("fontSize", fontSize)
        put("lineHeight", lineHeight)
        put("paragraphSpacing", paragraphSpacing)
        put("margins", margins)
        put("font", font)
        put("fontWeight", fontWeight)
    }.toString()

    companion object {
        val Empty = BookAppearanceOverrides()

        fun fromJson(raw: String?): BookAppearanceOverrides {
            val json = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return Empty
            fun number(key: String) = json.optDouble(key).takeIf(Double::isFinite)
            return BookAppearanceOverrides(
                theme = ReadingTheme.entries.firstOrNull { it.key == json.optString("theme") },
                fontSize = number("fontSize"),
                lineHeight = number("lineHeight"),
                paragraphSpacing = number("paragraphSpacing"),
                margins = number("margins"),
                font = json.optString("font").takeIf { it.isNotBlank() && it.length <= 200 },
                fontWeight = number("fontWeight"),
            )
        }
    }
}

internal data class BookReadingAppearance(val defaults: ReadingAppearance, val overrides: BookAppearanceOverrides) {
    val effective: ReadingAppearance get() = overrides.applyTo(defaults)
}

class Settings(context: Context) {
    private val store = context.readerSettings
    private val themeKey = stringPreferencesKey("readingTheme")
    suspend fun readTheme() = ReadingTheme.fromKey(store.data.first()[themeKey])
    suspend fun saveTheme(theme: ReadingTheme) {
        store.edit { it[themeKey] = theme.key }
    }
    private val size = doublePreferencesKey("fontSizePoints")
    private val line = doublePreferencesKey("lineHeight")
    private val margin = doublePreferencesKey("margins")
    private val family = stringPreferencesKey("fontFamily")
    private val weight = doublePreferencesKey("fontWeight")
    private val paragraph = doublePreferencesKey("paragraphSpacingV2")
    private val pageNumbers = booleanPreferencesKey("showPageNumbers")
    private val statusBar = booleanPreferencesKey("showStatusBar")
    private val touchTurn = booleanPreferencesKey("touchTurnPage")
    private fun bookKey(hash: String) = stringPreferencesKey("bookAppearance:$hash")
    suspend fun read(): ReadingSettings = readPreferences(store.data.first())
    internal suspend fun readAppearance() = appearance(store.data.first())
    internal suspend fun readBookAppearance(hash: String) = store.data.first().let {
        BookReadingAppearance(appearance(it), BookAppearanceOverrides.fromJson(it[bookKey(hash)]))
    }

    internal suspend fun saveBookAppearance(hash: String, overrides: BookAppearanceOverrides) {
        val key = bookKey(hash)
        store.edit {
            if (overrides == BookAppearanceOverrides.Empty) it.remove(key)
            else it[key] = overrides.toJson()
        }
    }

    internal suspend fun saveAppearance(appearance: ReadingAppearance) {
        val value = TypographyOptions.normalize(appearance.settings)
        store.edit {
            it[themeKey] = appearance.theme.key
            writeTypography(it, value)
        }
    }

    private fun appearance(data: Preferences) = ReadingAppearance(ReadingTheme.fromKey(data[themeKey]), readPreferences(data))

    private fun readPreferences(data: Preferences): ReadingSettings = data.let {
        val savedFont = it[family]
        val defaults = ReadingSettings()
        TypographyOptions.normalize(ReadingSettings(
            fontSize = it[size] ?: defaults.fontSize,
            lineHeight = it[line] ?: defaults.lineHeight,
            margins = it[margin] ?: defaults.margins,
            font = savedFont?.takeIf { name -> name.length <= 200 } ?: defaults.font,
            showPageNumbers = it[pageNumbers] ?: defaults.showPageNumbers,
            showStatusBar = it[statusBar] ?: defaults.showStatusBar,
            fontWeight = it[weight] ?: defaults.fontWeight,
            paragraphSpacing = it[paragraph] ?: defaults.paragraphSpacing,
            touchTurnPage = it[touchTurn] ?: defaults.touchTurnPage,
        ))
    }
    suspend fun save(settings: ReadingSettings) {
        val value = TypographyOptions.normalize(settings)
        store.edit {
            writeTypography(it, value)
            writeDisplay(it, value)
        }
    }

    suspend fun saveTypography(value: ReadingSettings) {
        store.edit { writeTypography(it, TypographyOptions.normalize(value)) }
    }

    suspend fun updateDisplay(update: (ReadingSettings) -> ReadingSettings) {
        store.edit { writeDisplay(it, update(readPreferences(it))) }
    }

    private fun writeDisplay(data: MutablePreferences, value: ReadingSettings) {
        data[pageNumbers] = value.showPageNumbers
        data[statusBar] = value.showStatusBar
        data[touchTurn] = value.touchTurnPage
    }

    private fun writeTypography(data: MutablePreferences, value: ReadingSettings) {
        data[size] = value.fontSize
        data[line] = value.lineHeight
        data[margin] = value.margins
        data[family] = value.font
        data[weight] = value.fontWeight
        data[paragraph] = value.paragraphSpacing
    }
}
