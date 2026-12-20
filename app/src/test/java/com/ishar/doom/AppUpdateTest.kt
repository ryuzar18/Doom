package com.ishar.doom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {

    private val releaseJson = """{"url": "https://api.github.com/repos/ryuzar18/Doom/releases/1", "tag_name": "v1.0.14", "name": "Doom 1.0.14"}"""

    @Test
    fun parseTagNameFindsTag() {
        assertEquals("v1.0.14", AppUpdate.parseTagName(releaseJson))
    }

    @Test
    fun parseTagNameReturnsNullWhenAbsent() {
        assertNull(AppUpdate.parseTagName("""{"tag": "v1.0.14"}"""))
        assertNull(AppUpdate.parseTagName(null))
        assertNull(AppUpdate.parseTagName(""))
    }

    @Test
    fun isNewerComparesNumerically() {
        assertTrue(AppUpdate.isNewer("1.0.14", "1.0.9"))
        assertTrue(AppUpdate.isNewer("1.0.14", "1.0.13"))
        assertTrue(AppUpdate.isNewer("2.0.0", "1.9.9"))
        assertTrue(AppUpdate.isNewer("v1.0.14", "1.0.13"))
        assertFalse(AppUpdate.isNewer("1.0.13", "1.0.14"))
        assertFalse(AppUpdate.isNewer("1.0.14", "1.0.14"))
        assertFalse(AppUpdate.isNewer("1.0.9", "1.0.14"))
    }

    @Test
    fun isNewerRejectsGarbage() {
        assertFalse(AppUpdate.isNewer("abc", "1.0.13"))
        assertFalse(AppUpdate.isNewer("1.0.14", "abc"))
        assertFalse(AppUpdate.isNewer("", "1.0.13"))
    }

    @Test
    fun apkFileNameUnderscoresDots() {
        assertEquals("Doom_v1_0_14.apk", AppUpdate.apkFileName("1.0.14"))
    }

    @Test
    fun downloadUrlsPointAtOwnRepoOnly() {
        val (apkUrl, sha256Url) = AppUpdate.downloadUrls("v1.0.14", "1.0.14")
        assertEquals(
            "https://github.com/ryuzar18/Doom/releases/download/v1.0.14/Doom_v1_0_14.apk",
            apkUrl,
        )
        assertEquals("$apkUrl.sha256", sha256Url)
    }

    @Test
    fun verifyChecksumAcceptsMatchingHash() {
        val bytes = "abc".toByteArray(Charsets.UTF_8)
        // Plain hex, and the two-field sha256sum format the workflow writes.
        assertTrue(
            AppUpdate.verifyChecksum(
                bytes,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ),
        )
        assertTrue(
            AppUpdate.verifyChecksum(
                bytes,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  Doom_v1_0_14.apk\n",
            ),
        )
    }

    @Test
    fun verifyChecksumRejectsMismatch() {
        val bytes = "abc".toByteArray(Charsets.UTF_8)
        assertFalse(
            AppUpdate.verifyChecksum(
                bytes,
                "0000000000000000000000000000000000000000000000000000000000000000",
            ),
        )
        assertFalse(AppUpdate.verifyChecksum(bytes, null))
        assertFalse(AppUpdate.verifyChecksum(bytes, "not a hash"))
    }

    @Test
    fun checkForUpdateFindsNewerRelease() {
        val info = AppUpdate.checkForUpdate("1.0.13") { releaseJson }
        assertEquals("1.0.14", info?.versionName)
        assertEquals("v1.0.14", info?.tag)
        assertEquals(
            "https://github.com/ryuzar18/Doom/releases/download/v1.0.14/Doom_v1_0_14.apk",
            info?.apkUrl,
        )
    }

    @Test
    fun checkForUpdateReturnsNullWhenCurrentOrFailed() {
        assertNull(AppUpdate.checkForUpdate("1.0.14") { releaseJson })
        assertNull(AppUpdate.checkForUpdate("1.0.13") { null })
        assertNull(AppUpdate.checkForUpdate("1.0.13") { "garbage" })
    }
}
