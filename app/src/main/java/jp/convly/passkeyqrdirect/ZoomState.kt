package jp.convly.passkeyqrdirect

/**
 * The selected camera zoom (1x or 2x) and the rule for when it changes:
 * only an explicit user selection changes it. In particular, handing a
 * scanned QR off to the system passkey flow and tapping Rescan both keep
 * the selection, so the next launch opens at the zoom the user last chose
 * (typically for the same PC screen at the same distance). An earlier
 * version reset to 1x on handoff, which meant switching to 2x and having
 * the QR read immediately silently reverted the next launch to 1x.
 */
class ZoomState(
    initialZoomed: Boolean,
    private val persist: (Boolean) -> Unit,
) {
    var isZoomed: Boolean = initialZoomed
        private set

    fun select(zoomed: Boolean) {
        if (zoomed == isZoomed) return
        isZoomed = zoomed
        persist(zoomed)
    }

    /** Deliberately keeps the selection; see the class comment. */
    fun onQrHandedOff() = Unit

    /** Deliberately keeps the selection; see the class comment. */
    fun onRescan() = Unit

    /** Camera zoom ratio for the selection, capped at the device maximum. */
    fun ratio(maxZoomRatio: Float): Float =
        if (isZoomed) minOf(ZOOM_RATIO_2X, maxZoomRatio) else 1.0f

    companion object {
        const val ZOOM_RATIO_2X = 2.0f
    }
}
