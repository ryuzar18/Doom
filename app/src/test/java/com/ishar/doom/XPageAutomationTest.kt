package com.ishar.doom

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XPageAutomationTest {

    @Test
    fun defaultScriptUsesDefaultConfig() {
        val script = XPageAutomation.installScript(SelectorConfig.DEFAULT)
        assertTrue(script.contains("indexOf('/mediaviewer')"))
        assertTrue(script.contains("threshold: 0.25"))
        assertTrue(script.contains("depth < 12"))
    }

    @Test
    fun installScriptUsesConfigValues() {
        val config = SelectorConfig.DEFAULT.copy(
            viewerPath = "/customviewer",
            snapSearchDepth = 7,
            controlsIdleMs = 9_999L,
            volumeCap = 0.25,
        )
        val script = XPageAutomation.installScript(config)
        assertTrue(script.contains("indexOf('/customviewer')"))
        assertTrue(script.contains("depth < 7"))
        assertTrue(script.contains("> 9999"))
        assertTrue(script.contains("video.volume = 0.25"))
        assertFalse(script.contains("/mediaviewer"))
    }
}
