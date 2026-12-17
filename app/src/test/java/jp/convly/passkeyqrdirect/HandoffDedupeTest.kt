package jp.convly.passkeyqrdirect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffDedupeTest {

    @Test
    fun `first record fires`() {
        val dedupe = HandoffDedupe()

        assertTrue(dedupe.tryRecord("FIDO:/123", nowMs = 1_000L))
    }

    @Test
    fun `same payload inside the window is blocked`() {
        val dedupe = HandoffDedupe(windowMs = 15_000L)
        dedupe.tryRecord("FIDO:/123", nowMs = 1_000L)

        assertFalse(dedupe.tryRecord("FIDO:/123", nowMs = 15_999L))
    }

    @Test
    fun `same payload at exactly the window fires`() {
        val dedupe = HandoffDedupe(windowMs = 15_000L)
        dedupe.tryRecord("FIDO:/123", nowMs = 1_000L)

        assertTrue(dedupe.tryRecord("FIDO:/123", nowMs = 16_000L))
    }

    @Test
    fun `different payload inside the window fires`() {
        val dedupe = HandoffDedupe(windowMs = 15_000L)
        dedupe.tryRecord("FIDO:/123", nowMs = 1_000L)

        assertTrue(dedupe.tryRecord("FIDO:/456", nowMs = 2_000L))
    }

    @Test
    fun `after reset the same payload fires`() {
        val dedupe = HandoffDedupe(windowMs = 15_000L)
        dedupe.tryRecord("FIDO:/123", nowMs = 1_000L)

        dedupe.reset()

        assertTrue(dedupe.tryRecord("FIDO:/123", nowMs = 2_000L))
    }

    @Test
    fun `restored state suppresses same payload just inside the window`() {
        val original = HandoffDedupe(windowMs = 15_000L)
        original.tryRecord("FIDO:/123", nowMs = 1_000L)
        val state = original.snapshot()

        val recreated = HandoffDedupe(windowMs = 15_000L)
        recreated.restore(state?.first, state?.second ?: 0L)

        assertFalse(recreated.tryRecord("FIDO:/123", nowMs = 1_000L + 14_999L))
    }

    @Test
    fun `restored state allows same payload at exactly the window`() {
        val original = HandoffDedupe(windowMs = 15_000L)
        original.tryRecord("FIDO:/123", nowMs = 1_000L)
        val state = original.snapshot()

        val recreated = HandoffDedupe(windowMs = 15_000L)
        recreated.restore(state?.first, state?.second ?: 0L)

        assertTrue(recreated.tryRecord("FIDO:/123", nowMs = 1_000L + 15_000L))
    }

    @Test
    fun `snapshot of a fresh or reset dedupe restores to an allowing state`() {
        val fresh = HandoffDedupe(windowMs = 15_000L)
        assertNull(fresh.snapshot())

        val used = HandoffDedupe(windowMs = 15_000L)
        used.tryRecord("FIDO:/123", nowMs = 1_000L)
        used.reset()
        assertNull(used.snapshot())

        val state = used.snapshot()
        val recreated = HandoffDedupe(windowMs = 15_000L)
        recreated.restore(state?.first, state?.second ?: 0L)

        assertTrue(recreated.tryRecord("FIDO:/123", nowMs = 1_001L))
    }

    @Test
    fun `snapshot holds a digest, not the raw payload`() {
        val dedupe = HandoffDedupe()
        dedupe.tryRecord("FIDO:/123", nowMs = 1_000L)

        val digest = dedupe.snapshot()?.first

        assertEquals(64, digest?.length)
        assertFalse(digest!!.contains("FIDO"))
    }
}