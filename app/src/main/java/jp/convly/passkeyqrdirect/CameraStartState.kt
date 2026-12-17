package jp.convly.passkeyqrdirect

/**
 * Whether the camera still needs to be started, and the rule for when a
 * start attempt may begin. Several triggers can ask for a start: onCreate,
 * the permission result, onResume and Rescan. They must not bind the camera
 * twice, and they must not give up for good after one miss.
 *
 * Why it exists: if the user denies the camera permission, grants it later
 * in system Settings and returns, the Activity is not recreated and no
 * permission callback fires, so only onResume sees the change. onResume
 * therefore asks for a start every time, and this state turns the repeated
 * asks into a single bind. A start that fails (for example CameraX cannot
 * obtain its provider) goes back to idle so a later trigger can retry
 * instead of leaving the app stuck.
 */
class CameraStartState {
    private enum class Phase { IDLE, STARTING, BOUND }

    private var phase = Phase.IDLE

    val isBound: Boolean get() = phase == Phase.BOUND

    /**
     * True exactly once per start attempt; false without permission,
     * while a start is in flight, or once bound.
     */
    fun tryBeginStart(hasCameraPermission: Boolean): Boolean {
        if (!hasCameraPermission || phase != Phase.IDLE) return false
        phase = Phase.STARTING
        return true
    }

    fun onStartSucceeded() {
        phase = Phase.BOUND
    }

    /** Back to idle so a later trigger can retry. */
    fun onStartFailed() {
        phase = Phase.IDLE
    }
}
