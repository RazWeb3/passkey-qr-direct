package jp.convly.passkeyqrdirect

import java.security.MessageDigest

/**
 * Suppresses repeated handoffs of the same QR while it is still in front
 * of the camera: the same payload is allowed again only once [windowMs]
 * has elapsed. Passkey QR codes are single-use and short-lived, so the
 * default of 15 s is plenty.
 *
 * Only the SHA-256 hex digest of the last payload is kept, never the
 * payload itself, so the one-time FIDO URI does not linger in memory
 * longer than the handoff needs it.
 */
class HandoffDedupe(
    private val windowMs: Long = 15_000L,
) {
    private var lastDigest: String? = null
    private var lastAtMs: Long = 0L

    /**
     * Returns false (do not fire) iff the same payload was recorded less
     * than [windowMs] ago; otherwise records it and returns true.
     */
    fun tryRecord(payload: String, nowMs: Long): Boolean {
        val digest = sha256Hex(payload)
        if (digest == lastDigest && nowMs - lastAtMs < windowMs) return false
        lastDigest = digest
        lastAtMs = nowMs
        return true
    }

    /** Clears the recorded digest and timestamp (manual Rescan). */
    fun reset() {
        lastDigest = null
        lastAtMs = 0L
    }

    /**
     * Current state as (digest, timestamp), or null if nothing is
     * recorded. Contains only the digest, never the payload.
     */
    fun snapshot(): Pair<String, Long>? =
        lastDigest?.let { it to lastAtMs }

    /** Restores state from [snapshot]; a null [digest] clears it. */
    fun restore(digest: String?, atMs: Long) {
        lastDigest = digest
        lastAtMs = if (digest == null) 0L else atMs
    }

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
