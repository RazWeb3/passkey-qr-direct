package jp.convly.passkeyqrdirect

import org.junit.Assert.assertFalse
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
}
