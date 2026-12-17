package jp.convly.passkeyqrdirect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrPayloadTest {

    @Test
    fun `FIDO payload is detected`() {
        assertTrue(isFidoPayload("FIDO:/1234"))
    }

    @Test
    fun `FIDO detection ignores case`() {
        assertTrue(isFidoPayload("fido:/1234"))
    }

    @Test
    fun `FIDO detection rejects a leading space`() {
        assertFalse(isFidoPayload(" FIDO:/1234"))
    }

    @Test
    fun `FIDO detection rejects other text`() {
        assertFalse(isFidoPayload("https://example.com"))
    }

    @Test
    fun `http and https are detected ignoring case`() {
        assertTrue(isHttpUrl("http://example.com"))
        assertTrue(isHttpUrl("HTTPS://example.com"))
    }

    @Test
    fun `non http schemes are not http urls`() {
        assertFalse(isHttpUrl("ftp://example.com"))
        assertFalse(isHttpUrl("FIDO:/1234"))
        assertFalse(isHttpUrl(" http://example.com"))
    }

    @Test
    fun `selection prefers a FIDO value over an earlier non-FIDO value`() {
        val values = listOf("https://example.com", "FIDO:/1234", "FIDO:/5678")

        assertEquals("FIDO:/1234", selectBarcodeValue(values))
    }

    @Test
    fun `selection falls back to the first non-null value`() {
        assertEquals("a", selectBarcodeValue(listOf(null, "a", "b")))
    }

    @Test
    fun `selection returns null for empty or all-null input`() {
        assertNull(selectBarcodeValue(emptyList()))
        assertNull(selectBarcodeValue(listOf(null, null)))
    }

    @Test
    fun `sanitize removes bidi override, zero-width, BOM and control characters`() {
        val input = "a\u202Eb\u200Bc\uFEFFd\te\u0000f\u2066g\u2069h"

        assertEquals("abcdefgh", sanitizeForDisplay(input))
    }

    @Test
    fun `sanitize keeps newline, Japanese and URL text`() {
        val input = "https://example.com/path?q=1\nパスキーを使用"

        assertEquals(input, sanitizeForDisplay(input))
    }
}
