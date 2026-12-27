package top.steeefanie.leafreader.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneBrandingTest {
    @Test fun launcherUsesOriginalPhoneArtworkInBothThemes() {
        val original = File("src/phone/res")
        val current = File("../phone/app/src/main/res")
        for (path in listOf(
            "drawable/book_launcher_surface.xml",
            "drawable/ic_book_glass.xml",
            "drawable/ic_book_mono.xml",
            "mipmap-anydpi-v26/ic_book_launcher.xml",
            "values/colors.xml",
            "values-night/colors.xml",
        )) {
            // The new phone minimum is API 31, so the adaptive icon needs no v26 fallback.
            val actual = current.resolve(path.replace("-v26/", "/"))
            assertEquals(path, original.resolve(path).readLines(), actual.readLines())
        }
    }
}
