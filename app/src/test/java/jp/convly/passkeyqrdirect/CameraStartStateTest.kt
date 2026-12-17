package jp.convly.passkeyqrdirect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraStartStateTest {

    @Test
    fun `start is refused without permission and allowed once granted later`() {
        val state = CameraStartState()

        assertFalse(state.tryBeginStart(hasCameraPermission = false))
        assertFalse(state.isBound)

        // deny -> grant in Settings -> return to the app (onResume)
        assertTrue(state.tryBeginStart(hasCameraPermission = true))
    }

    @Test
    fun `second start while one is in flight is refused`() {
        val state = CameraStartState()
        assertTrue(state.tryBeginStart(hasCameraPermission = true))

        assertFalse(state.tryBeginStart(hasCameraPermission = true))
        assertFalse(state.isBound)
    }

    @Test
    fun `start after success is refused and camera is bound`() {
        val state = CameraStartState()
        state.tryBeginStart(hasCameraPermission = true)

        state.onStartSucceeded()

        assertTrue(state.isBound)
        assertFalse(state.tryBeginStart(hasCameraPermission = true))
    }

    @Test
    fun `start can be retried after a failure`() {
        val state = CameraStartState()
        state.tryBeginStart(hasCameraPermission = true)

        state.onStartFailed()

        assertFalse(state.isBound)
        assertTrue(state.tryBeginStart(hasCameraPermission = true))
    }

    @Test
    fun `start after a failure is still refused without permission`() {
        val state = CameraStartState()
        state.tryBeginStart(hasCameraPermission = true)
        state.onStartFailed()

        assertFalse(state.tryBeginStart(hasCameraPermission = false))
    }
}
