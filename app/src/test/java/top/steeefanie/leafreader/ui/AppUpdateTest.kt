package top.steeefanie.leafreader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateTest {
    private val ink = "${"a".repeat(64)}  personal-reader-1.2.3-arm64.apk"
    private val phone = "${"b".repeat(64)} *personal-reader-1.2.3-phone-arm64.apk"
    private val alternateInk = ink.replace("-arm64.apk", "-eink-arm64.apk")
    private val alternatePhone = phone.replace("-phone-arm64.apk", "-phone.apk")

    @Test fun alternateNamesStillSelectOnlyTheirOwnEdition() {
        val checksums = sequenceOf(alternateInk, alternatePhone)
        assertEquals("personal-reader-1.2.3-phone.apk", AppUpdate.releaseFromChecksums(checksums, true)?.apkName)
        assertEquals("personal-reader-1.2.3-eink-arm64.apk", AppUpdate.releaseFromChecksums(checksums, false)?.apkName)
        assertNull(AppUpdate.releaseFromChecksums(sequenceOf(alternateInk), true))
        assertNull(AppUpdate.releaseFromChecksums(sequenceOf(alternatePhone), false))
    }

    @Test fun arm64NamesKeepEditionVersionAndDigestTogether() {
        val inkApk = AppUpdate.Release("1.10.23", "personal-reader-1.10.23-arm64.apk", "c".repeat(64))
        val phoneApk = AppUpdate.Release("1.10.23", "personal-reader-1.10.23-phone-arm64.apk", "D".repeat(64))
        val inkLine = "${inkApk.sha256} *${inkApk.apkName}"
        val phoneLine = "${phoneApk.sha256}  ${phoneApk.apkName}"
        val checksums = sequenceOf(phoneLine, inkLine)
        assertEquals(phoneApk, AppUpdate.releaseFromChecksums(checksums, true))
        assertEquals(inkApk, AppUpdate.releaseFromChecksums(checksums, false))
        assertNull(AppUpdate.releaseFromChecksums(sequenceOf(inkLine), true))
        assertNull(AppUpdate.releaseFromChecksums(sequenceOf(phoneLine), false))
    }

    @Test fun releaseNamesTakePriorityOverAlternatesRegardlessOfOrder() {
        val lines = listOf(alternateInk, alternatePhone, phone, ink)
        for (checksums in listOf(lines, lines.reversed())) {
            assertEquals("personal-reader-1.2.3-phone-arm64.apk", AppUpdate.releaseFromChecksums(checksums.asSequence(), true)?.apkName)
            assertEquals("personal-reader-1.2.3-arm64.apk", AppUpdate.releaseFromChecksums(checksums.asSequence(), false)?.apkName)
        }
    }

    @Test fun ignoresMalformedChecksumsVersionsAndNames() {
        val invalid = sequenceOf(
            ink.drop(1),
            phone.replace("1.2.3", "1.2"),
            ink.replace("1.2.3", "1.2.3.4"),
            phone.replace("1.2.3", "v1.2.3"),
            ink.replace("-arm64.apk", "-phone-eink-arm64.apk"),
            ink.replace("-arm64.apk", "-eink.apk"),
            phone.replace("-phone-arm64.apk", "-phone-x86.apk"),
            phone.replace("personal-reader", "../personal-reader"),
            ink + ".bak",
        )
        assertNull(AppUpdate.releaseFromChecksums(invalid, true))
        assertNull(AppUpdate.releaseFromChecksums(invalid, false))
    }
}
