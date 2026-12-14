package jp.convly.passkeyqrdirect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomStateTest {

    @Test
    fun `selecting 2x persists the choice`() {
        val persisted = mutableListOf<Boolean>()
        val state = ZoomState(initialZoomed = false) { persisted.add(it) }

        state.select(zoomed = true)

        assertTrue(state.isZoomed)
        assertEquals(listOf(true), persisted)
    }

    @Test
    fun `handoff right after switching to 2x keeps 2x for the next launch`() {
        val persisted = mutableListOf<Boolean>()
        val state = ZoomState(initialZoomed = false) { persisted.add(it) }
        state.select(zoomed = true)

        state.onQrHandedOff()

        assertTrue(state.isZoomed)
        assertEquals(listOf(true), persisted)
    }

    @Test
    fun `rescan keeps the selected zoom`() {
        val persisted = mutableListOf<Boolean>()
        val state = ZoomState(initialZoomed = true) { persisted.add(it) }

        state.onRescan()

        assertTrue(state.isZoomed)
        assertEquals(emptyList<Boolean>(), persisted)
    }

    @Test
    fun `ratio is capped at the device maximum`() {
        val state = ZoomState(initialZoomed = true) {}
        assertEquals(2.0f, state.ratio(maxZoomRatio = 8.0f), 0.0f)
        assertEquals(1.5f, state.ratio(maxZoomRatio = 1.5f), 0.0f)

        state.select(zoomed = false)
        assertEquals(1.0f, state.ratio(maxZoomRatio = 8.0f), 0.0f)
        assertFalse(state.isZoomed)
    }
}
