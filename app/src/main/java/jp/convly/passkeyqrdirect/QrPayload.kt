package jp.convly.passkeyqrdirect

/**
 * Pure helpers for classifying and displaying scanned QR payloads.
 */

private const val FIDO_PREFIX = "FIDO:/"

/** True for a CTAP hybrid / caBLE URI (`FIDO:/...`), case-insensitive. */
fun isFidoPayload(value: String): Boolean =
    value.startsWith(FIDO_PREFIX, ignoreCase = true)

/** True for an http:// or https:// URL, case-insensitive. */
fun isHttpUrl(value: String): Boolean =
    value.startsWith("http://", ignoreCase = true) ||
        value.startsWith("https://", ignoreCase = true)

/**
 * Picks the value to act on from all codes in one frame: the first FIDO
 * value if any, else the first non-null value, else null. A non-FIDO code
 * in the same frame must not shadow a FIDO code.
 */
fun selectBarcodeValue(values: List<String?>): String? =
    values.firstOrNull { it != null && isFidoPayload(it) } ?: values.firstOrNull { it != null }

/**
 * Removes characters that can spoof the displayed text: control
 * characters (category Cc) except '\n', and format characters (category
 * Cf: RTL overrides, isolates, zero-width characters, BOM). Everything
 * else is kept unchanged.
 */
fun sanitizeForDisplay(value: String): String =
    value.filter { c ->
        when (Character.getType(c).toByte()) {
            Character.CONTROL -> c == '\n'
            Character.FORMAT -> false
            else -> true
        }
    }
