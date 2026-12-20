package com.ishar.doom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectorConfigTest {

    private val validJson = """{"version": 1, "viewerPath": "/mediaviewer", "snapSearchDepth": 12, "scrollSlackPx": 40, "visibilityThreshold": 0.25, "minVisibleFraction": 0.05, "viewerFillFraction": 0.9, "controlsIdleMs": 3500, "volumeCap": 0.5}"""

    @Test
    fun parseValidConfig() {
        assertEquals(SelectorConfig.DEFAULT, SelectorConfig.parse(validJson))
    }

    @Test
    fun parseRejectsMissingField() {
        val missing = validJson.replace(", \"volumeCap\": 0.5", "")
        assertNull(SelectorConfig.parse(missing))
    }

    @Test
    fun parseRejectsOutOfRange() {
        assertNull(SelectorConfig.parse(validJson.replace("\"volumeCap\": 0.5", "\"volumeCap\": 2.0")))
        assertNull(SelectorConfig.parse(validJson.replace("\"version\": 1", "\"version\": 0")))
        assertNull(SelectorConfig.parse(validJson.replace("\"viewerPath\": \"/mediaviewer\"", "\"viewerPath\": \"\"")))
    }

    @Test
    fun parseRejectsGarbage() {
        assertNull(SelectorConfig.parse("not json"))
        assertNull(SelectorConfig.parse(null))
        assertNull(SelectorConfig.parse(""))
    }

    @Test
    fun sha256HexKnownVector() {
        // SHA-256("abc"), the standard test vector.
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            SelectorConfig.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
    }

    @Test
    fun resolveAcceptsVerifiedNewerRemote() {
        val remote = validJson.replace("\"version\": 1", "\"version\": 2")
            .replace("\"volumeCap\": 0.5", "\"volumeCap\": 0.4")
        val hash = SelectorConfig.sha256Hex(remote.toByteArray(Charsets.UTF_8))
        val resolved = SelectorConfig.resolve(SelectorConfig.DEFAULT, remote, hash)
        assertEquals(2, resolved.version)
        assertEquals(0.4, resolved.volumeCap, 0.0)
    }

    @Test
    fun resolveAcceptsSameVersionRemote() {
        val remote = validJson.replace("\"volumeCap\": 0.5", "\"volumeCap\": 0.4")
        val hash = SelectorConfig.sha256Hex(remote.toByteArray(Charsets.UTF_8))
        val resolved = SelectorConfig.resolve(SelectorConfig.DEFAULT, remote, hash)
        assertEquals(0.4, resolved.volumeCap, 0.0)
    }

    @Test
    fun resolveRejectsBadHash() {
        val remote = validJson.replace("\"volumeCap\": 0.5", "\"volumeCap\": 0.4")
        val resolved = SelectorConfig.resolve(
            SelectorConfig.DEFAULT,
            remote,
            "0000000000000000000000000000000000000000000000000000000000000000",
        )
        assertEquals(SelectorConfig.DEFAULT, resolved)
    }

    @Test
    fun resolveRejectsOlderVersion() {
        val current = SelectorConfig.DEFAULT.copy(version = 3)
        val hash = SelectorConfig.sha256Hex(validJson.toByteArray(Charsets.UTF_8))
        assertEquals(current, SelectorConfig.resolve(current, validJson, hash))
    }

    @Test
    fun resolveKeepsCurrentWhenRemoteMissing() {
        assertEquals(SelectorConfig.DEFAULT, SelectorConfig.resolve(SelectorConfig.DEFAULT, null, null))
        assertEquals(
            SelectorConfig.DEFAULT,
            SelectorConfig.resolve(SelectorConfig.DEFAULT, validJson, null),
        )
    }
}
