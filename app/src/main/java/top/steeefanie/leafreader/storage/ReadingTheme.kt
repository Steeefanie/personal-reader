package top.steeefanie.leafreader.storage

/** One explicit book-wide choice, independent of Android night mode and pagination. */
enum class ReadingTheme(val key: String, val title: String, val dark: Boolean, val paper: Int, val ink: Int) {
    ORIGINAL("original", "原始", false, 0xFFFFFFFF.toInt(), 0xFF111111.toInt()),
    PAPER("paper", "纸张", false, 0xFFEEECED.toInt(), 0xFF222124.toInt()),
    CALM("calm", "平静", false, 0xFFF2E2C9.toInt(), 0xFF392E21.toInt()),
    ORIGINAL_DARK("original_dark", "原始", true, 0xFF000000.toInt(), 0xFFF5F5F7.toInt()),
    PAPER_DARK("paper_dark", "纸张", true, 0xFF1C1C1E.toInt(), 0xFFE7E7EA.toInt()),
    CALM_DARK("calm_dark", "平静", true, 0xFF423C30.toInt(), 0xFFF2E6D6.toInt());

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: ORIGINAL
    }
}
