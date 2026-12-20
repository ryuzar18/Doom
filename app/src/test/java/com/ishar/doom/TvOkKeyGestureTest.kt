package com.ishar.doom

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvOkKeyGestureTest {

    private fun down(gesture: TvOkKeyGesture, repeat: Int = 0, capture: Boolean = true) =
        gesture.actionFor(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, repeat, false, capture)

    private fun up(gesture: TvOkKeyGesture, canceled: Boolean = false) =
        gesture.actionFor(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0, canceled, true)

    @Test
    fun singlePressWaitsAndFlushesAsNativeReplay() {
        val gesture = TvOkKeyGesture()
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
        assertEquals(TvOkKeyAction.WAIT_FOR_SECOND, up(gesture))
        assertEquals(TvOkKeyAction.REPLAY_NATIVE, gesture.flushSinglePress(pointerEnabled = false))
        assertNull(gesture.flushSinglePress(pointerEnabled = false))
    }

    @Test
    fun singlePressFlushesAsPointerClickInPointerMode() {
        val gesture = TvOkKeyGesture()
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
        assertEquals(TvOkKeyAction.WAIT_FOR_SECOND, up(gesture))
        assertEquals(TvOkKeyAction.POINTER_CLICK, gesture.flushSinglePress(pointerEnabled = true))
    }

    @Test
    fun doublePressTogglesAndSwallowsBothPresses() {
        val gesture = TvOkKeyGesture()
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
        assertEquals(TvOkKeyAction.WAIT_FOR_SECOND, up(gesture))
        assertEquals(TvOkKeyAction.TOGGLE_POINTER, down(gesture))
        assertEquals(TvOkKeyAction.CONSUME, up(gesture))
        // The gesture is ready for a fresh sequence afterwards.
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
    }

    @Test
    fun longHoldNoLongerToggles() {
        val gesture = TvOkKeyGesture()
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
        assertEquals(TvOkKeyAction.CONSUME, down(gesture, repeat = 1))
        assertEquals(TvOkKeyAction.CONSUME, down(gesture, repeat = 9))
        assertEquals(TvOkKeyAction.WAIT_FOR_SECOND, up(gesture))
    }

    @Test
    fun canceledFirstPressIsDropped() {
        val gesture = TvOkKeyGesture()
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
        assertEquals(TvOkKeyAction.CONSUME, up(gesture, canceled = true))
        assertNull(gesture.flushSinglePress(pointerEnabled = false))
    }

    @Test
    fun captureDisabledPassesThrough() {
        val gesture = TvOkKeyGesture()
        assertEquals(TvOkKeyAction.PASS_THROUGH, down(gesture, capture = false))
    }

    @Test
    fun otherKeysPassThrough() {
        val gesture = TvOkKeyGesture()
        assertEquals(
            TvOkKeyAction.PASS_THROUGH,
            gesture.actionFor(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, false, true),
        )
    }

    @Test
    fun cancelPendingDropsTheWaitingPress() {
        val gesture = TvOkKeyGesture()
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
        assertEquals(TvOkKeyAction.WAIT_FOR_SECOND, up(gesture))
        gesture.cancelPending()
        assertNull(gesture.flushSinglePress(pointerEnabled = false))
        assertEquals(TvOkKeyAction.BUFFER_DOWN, down(gesture))
    }
}
