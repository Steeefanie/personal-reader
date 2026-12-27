package top.steeefanie.leafreader.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneReleaseIndexTest {
    @Test fun singleEditionReleaseKeepsOtherEditionOnItsPublishedVersion() {
        val phone = "${"a".repeat(64)}  personal-reader-1.1.1-phone-arm64.apk"
        val eink = "${"b".repeat(64)}  personal-reader-1.1.0-arm64.apk"
        for (lines in listOf(listOf(phone, eink), listOf(eink, phone))) {
            assertEquals("1.1.1", AppUpdate.releaseFromChecksums(lines.asSequence(), true)?.version)
            assertEquals("1.1.0", AppUpdate.releaseFromChecksums(lines.asSequence(), false)?.version)
        }
    }
}
