package com.ishar.doom

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserRemotePolicyTest {
    @Test
    fun menuKeyTogglesControlsWhileOtherKeysPassThroughWhenPointerIsOff() {
        assertEquals(
            BrowserRemoteAction.TOGGLE_CONTROLS,
            remoteAction(KeyEvent.KEYCODE_MENU),
        )
        assertNull(remoteAction(KeyEvent.KEYCODE_DPAD_UP))
        assertNull(remoteAction(KeyEvent.KEYCODE_DPAD_DOWN))
        assertNull(remoteAction(KeyEvent.KEYCODE_DPAD_LEFT))
        assertNull(remoteAction(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertNull(remoteAction(KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test
    fun directionalAndSelectKeysMapToTheVirtualPointerOnlyWhenItIsEnabled() {
        assertEquals(BrowserRemoteAction.POINTER_UP, remoteAction(KeyEvent.KEYCODE_DPAD_UP, pointerEnabled = true))
        assertEquals(BrowserRemoteAction.POINTER_DOWN, remoteAction(KeyEvent.KEYCODE_DPAD_DOWN, pointerEnabled = true))
        assertEquals(BrowserRemoteAction.POINTER_LEFT, remoteAction(KeyEvent.KEYCODE_DPAD_LEFT, pointerEnabled = true))
        assertEquals(BrowserRemoteAction.POINTER_RIGHT, remoteAction(KeyEvent.KEYCODE_DPAD_RIGHT, pointerEnabled = true))
        assertEquals(BrowserRemoteAction.POINTER_CLICK, remoteAction(KeyEvent.KEYCODE_DPAD_CENTER, pointerEnabled = true))
        assertEquals(BrowserRemoteAction.POINTER_CLICK, remoteAction(KeyEvent.KEYCODE_ENTER, pointerEnabled = true))
    }

    @Test
    fun controlsPanelKeepsDirectionKeysForComposeControls() {
        assertNull(remoteAction(KeyEvent.KEYCODE_DPAD_RIGHT, pointerEnabled = true, controlsVisible = true))
        assertEquals(
            BrowserRemoteAction.TOGGLE_CONTROLS,
            remoteAction(KeyEvent.KEYCODE_MENU, pointerEnabled = true, controlsVisible = true),
        )
    }

    @Test
    fun horizontalPointerStepIsTwentyDpAndVerticalStepRemainsThirtySixDp() {
        val start = PointerPosition(x = 100f, y = 100f)

        assertEquals(
            PointerPosition(x = 150f, y = 100f),
            VirtualPointerMotion.move(
                x = start.x,
                y = start.y,
                action = BrowserRemoteAction.POINTER_RIGHT,
                width = 1_000,
                height = 1_000,
                density = 2.5f,
            ),
        )
        assertEquals(
            PointerPosition(x = 50f, y = 100f),
            VirtualPointerMotion.move(
                x = start.x,
                y = start.y,
                action = BrowserRemoteAction.POINTER_LEFT,
                width = 1_000,
                height = 1_000,
                density = 2.5f,
            ),
        )
        assertEquals(
            PointerPosition(x = 100f, y = 190f),
            VirtualPointerMotion.move(
                x = start.x,
                y = start.y,
                action = BrowserRemoteAction.POINTER_DOWN,
                width = 1_000,
                height = 1_000,
                density = 2.5f,
            ),
        )
    }

    @Test
    fun pointerMotionStaysWithinScreenBounds() {
        assertEquals(
            PointerPosition(x = 99f, y = 5f),
            VirtualPointerMotion.move(
                x = 99f,
                y = 5f,
                action = BrowserRemoteAction.POINTER_RIGHT,
                width = 100,
                height = 100,
                density = 1f,
            ),
        )
        assertEquals(
            PointerPosition(x = 99f, y = 0f),
            VirtualPointerMotion.move(
                x = 99f,
                y = 5f,
                action = BrowserRemoteAction.POINTER_UP,
                width = 100,
                height = 100,
                density = 1f,
            ),
        )
    }

    @Test
    fun upAndDownScrollThePageOnlyWhenPointerIsOffAndPanelIsClosed() {
        assertEquals(BrowserRemoteAction.SCROLL_DOWN, scrollAction(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(BrowserRemoteAction.SCROLL_UP, scrollAction(KeyEvent.KEYCODE_DPAD_UP))
        assertNull(scrollAction(KeyEvent.KEYCODE_DPAD_LEFT))
        assertNull(scrollAction(KeyEvent.KEYCODE_DPAD_CENTER))
        assertNull(scrollAction(KeyEvent.KEYCODE_DPAD_DOWN, pointerEnabled = true))
        assertNull(scrollAction(KeyEvent.KEYCODE_DPAD_UP, pointerEnabled = true))
        assertNull(scrollAction(KeyEvent.KEYCODE_DPAD_DOWN, controlsVisible = true))
    }

    private fun scrollAction(
        keyCode: Int,
        pointerEnabled: Boolean = false,
        controlsVisible: Boolean = false,
    ): BrowserRemoteAction? = BrowserRemotePolicy.scrollActionFor(
        keyCode = keyCode,
        virtualPointerEnabled = pointerEnabled,
        controlsVisible = controlsVisible,
    )

    private fun remoteAction(
        keyCode: Int,
        pointerEnabled: Boolean = false,
        controlsVisible: Boolean = false,
    ): BrowserRemoteAction? = BrowserRemotePolicy.actionFor(
        keyCode = keyCode,
        virtualPointerEnabled = pointerEnabled,
        controlsVisible = controlsVisible,
    )

}
