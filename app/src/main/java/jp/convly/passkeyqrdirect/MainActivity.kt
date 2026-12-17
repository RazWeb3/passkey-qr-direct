package jp.convly.passkeyqrdirect

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import jp.convly.passkeyqrdirect.databinding.ActivityMainBinding
import java.util.concurrent.Executors

/**
 * Passkey QR Direct — prototype.
 *
 * Purpose: remove the single intermediate "パスキーを使用" tap that the
 * stock camera app shows after scanning a PC-login passkey QR code.
 *
 * How: this app scans the QR itself. When the payload starts with `FIDO:/`
 * (the CTAP hybrid / caBLE URI that a PC passkey login displays), it hands
 * the URI straight to the OS with an ACTION_VIEW intent — the same handoff
 * the stock camera performs only *after* the user taps "Use passkey".
 * The system passkey flow (including the fingerprint unlock screen) is then
 * driven entirely by the OS / Play services / Chrome, exactly as in the
 * normal flow. This app never touches the passkey, the CTAP protocol, or
 * any biometric — it only removes the relay tap.
 *
 * Background: Chromium's CableAuthenticatorActivity documents that it is the
 * target for "Intents from Play Services when a FIDO QR code has been
 * scanned" and that it handles ACTION_VIEW intents carrying a FIDO URL.
 * Routing is ultimately up to the OS / Play services on each device, so if
 * no component handles the intent, [ActivityNotFoundException] is caught
 * below and surfaced to the user.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var barcodeScanner: BarcodeScanner
    private val analysisExecutor = Executors.newSingleThreadExecutor()

    /** Suppresses repeated handoffs of the same QR (see HandoffDedupe). */
    private val handoffDedupe = HandoffDedupe()

    /** Camera control for the zoom selector; set once the camera is bound. */
    private var cameraControl: CameraControl? = null
    private var maxZoomRatio: Float = ZoomState.ZOOM_RATIO_2X

    /** Guards camera start against double binds and allows retry. */
    private val cameraStartState = CameraStartState()

    /** Selected zoom; created in onCreate from the saved preference. */
    private lateinit var zoomState: ZoomState

    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            handoffDedupe.restore(
                savedInstanceState.getString(KEY_DEDUPE_DIGEST),
                savedInstanceState.getLong(KEY_DEDUPE_AT_MS),
            )
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Keeps the camera preview and decoded text out of recents
        // thumbnails and screenshots.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        // Edge-to-edge is enforced at targetSdk 36: without this, the
        // bottom button row is drawn underneath the navigation bar and
        // is half-covered on devices with a tall 3-button nav bar (seen
        // on an OPPO; the Pixel's thin gesture bar did not expose it).
        // Lift the whole layout by the system-bar insets. The top inset
        // is left at 0 because the action bar already sits below the
        // status bar; applying it here as well would double that space.
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        barcodeScanner = BarcodeScanning.getClient(options)

        // Restore the last used zoom. The camera hardware always
        // restarts at 1x when it is (re)opened, so the saved selection
        // is re-applied on bind and on every resume (see
        // applyZoomState); without that, the selector kept the previous
        // state while the actual zoom fell back to 1x after reopening
        // the app.
        zoomState = ZoomState(prefs.getBoolean(KEY_ZOOMED, false)) { zoomed ->
            prefs.edit().putBoolean(KEY_ZOOMED, zoomed).apply()
        }
        applyZoomState()

        binding.rescanButton.setOnClickListener {
            // Manual reset: clear the dedupe window so the same QR can fire again.
            handoffDedupe.reset()
            // The zoom selection is kept: Rescan only re-arms scanning.
            zoomState.onRescan()
            if (allPermissionsGranted()) {
                setStatus(getString(R.string.status_scanning))
                // Also retries a previously failed start; no-op when
                // already bound or starting.
                startCamera()
            } else {
                setStatus(getString(R.string.error_no_camera_permission))
            }
            binding.decodedText.text = ""
            binding.openButton.visibility = View.GONE
        }
        binding.zoom1xButton.setOnClickListener { setZoomed(false) }
        binding.zoom2xButton.setOnClickListener { setZoomed(true) }
        binding.openButton.setOnClickListener {
            val url = binding.decodedText.text.toString()
            if (isHttpUrl(url)) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.error_no_handler_generic, Toast.LENGTH_LONG).show()
                }
            }
        }

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA_PERMISSION
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA_PERMISSION && allPermissionsGranted()) {
            startCamera()
        } else if (requestCode == REQUEST_CAMERA_PERMISSION) {
            setStatus(getString(R.string.error_no_camera_permission))
        }
    }

    private fun allPermissionsGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Single guarded entry point for starting the camera. Called from
     * onCreate, the permission result, onResume and Rescan; the guard
     * makes it a no-op without permission, while a start is in flight,
     * or once bound. Any failure returns to idle so a later trigger can
     * retry instead of crashing or staying stuck.
     */
    private fun startCamera() {
        if (!cameraStartState.tryBeginStart(allPermissionsGranted())) return
        try {
            val providerFuture = ProcessCameraProvider.getInstance(this)
            providerFuture.addListener({
                try {
                    val provider = providerFuture.get()

                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(binding.previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(analysisExecutor, ::analyzeFrame) }

                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                    )
                    cameraControl = camera.cameraControl
                    maxZoomRatio = camera.cameraInfo.zoomState.value?.maxZoomRatio
                        ?: ZoomState.ZOOM_RATIO_2X
                    cameraStartState.onStartSucceeded()
                    // A fresh bind starts the camera at 1x; re-apply the
                    // saved selection so the actual ratio and the selector
                    // agree.
                    applyZoomState()
                    // Also clears a stale permission-error message after
                    // returning from Settings with the permission granted.
                    setStatus(getString(R.string.status_scanning))
                } catch (e: Exception) {
                    cameraStartState.onStartFailed()
                    cameraControl = null
                    Log.e(TAG, "Camera start failed", e)
                    setStatus(getString(R.string.error_camera_start))
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (e: Exception) {
            cameraStartState.onStartFailed()
            Log.e(TAG, "Camera start failed", e)
            setStatus(getString(R.string.error_camera_start))
        }
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }
        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        barcodeScanner.process(image)
            .addOnSuccessListener { barcodes ->
                selectBarcodeValue(barcodes.map { it.rawValue })?.let { onQrDetected(it) }
            }
            .addOnCompleteListener { imageProxy.close() }
    }

    private fun onQrDetected(value: String) {
        runOnUiThread {
            if (isFidoPayload(value)) {
                handOffToSystemPasskeyFlow(value)
            } else {
                // Non-FIDO QR: show the text only, never auto-open anything.
                binding.decodedText.text = sanitizeForDisplay(value)
                binding.openButton.visibility =
                    if (isHttpUrl(value)) {
                        View.VISIBLE
                    } else {
                        View.GONE
                    }
                setStatus(getString(R.string.status_non_fido))
            }
        }
    }

    /**
     * Fire the FIDO URI at the OS. This is the entire trick of the app:
     * the stock camera waits for a user tap before doing exactly this.
     */
    private fun handOffToSystemPasskeyFlow(payload: String) {
        // Same QR still in front of the camera: don't fire repeatedly.
        if (!handoffDedupe.tryRecord(payload, System.currentTimeMillis())) return

        // Keep the zoom selection for the next launch: the user chose
        // it for this screen and distance, and a QR read immediately
        // after switching to 2x must not revert the next launch to 1x.
        zoomState.onQrHandedOff()
        vibrateBriefly()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(payload)))
            setStatus(getString(R.string.status_handed_off))
        } catch (e: ActivityNotFoundException) {
            // No system component accepted the FIDO URI from a third-party
            // app on this device. On such a device the intent-handoff route
            // cannot remove the tap; see README.md.
            Log.w(TAG, "No handler for FIDO URI (${e.javaClass.simpleName})")
            setStatus(getString(R.string.error_no_fido_handler))
        } catch (e: Exception) {
            Log.w(TAG, "FIDO handoff failed (${e.javaClass.simpleName})")
            setStatus(getString(R.string.error_handoff_failed))
        }
    }

    private fun vibrateBriefly() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator.vibrate(
                VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        } else {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(60)
            }
        }
    }

    private fun setStatus(text: String) {
        binding.statusText.text = text
    }

    /**
     * Select 1x or 2x digital zoom. The choice is saved, so reopening
     * the app restores the last used zoom for both the camera and the
     * selector. The selector shows the *current* ratio as the filled
     * segment. Capped at the device's maximum.
     */
    private fun setZoomed(zoomed: Boolean) {
        zoomState.select(zoomed)
        applyZoomState()
    }

    /** Push the current zoom selection to the camera and the selector. */
    private fun applyZoomState() {
        cameraControl?.setZoomRatio(zoomState.ratio(maxZoomRatio))
        binding.zoom1xButton.isChecked = !zoomState.isZoomed
        binding.zoom2xButton.isChecked = zoomState.isZoomed
    }

    override fun onResume() {
        super.onResume()
        // Leaving the app closes the camera and returning reopens it at
        // 1x; re-apply the saved selection so it cannot drift from the
        // selector.
        if (cameraStartState.isBound) {
            if (cameraControl != null) applyZoomState()
        } else {
            // The user may have denied the permission, granted it in
            // system Settings and come back: the Activity is not
            // recreated and no permission callback fires, so this is the
            // only place that sees it. startCamera() is a no-op without
            // permission or while a start is already in flight.
            startCamera()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExecutor.shutdown()
        barcodeScanner.close()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Digest and timestamp only; the raw payload is never saved.
        handoffDedupe.snapshot()?.let { (digest, atMs) ->
            outState.putString(KEY_DEDUPE_DIGEST, digest)
            outState.putLong(KEY_DEDUPE_AT_MS, atMs)
        }
    }

    companion object {
        private const val TAG = "PasskeyQrDirect"
        private const val REQUEST_CAMERA_PERMISSION = 10
        private const val PREFS_NAME = "passkey_qr_direct"
        private const val KEY_ZOOMED = "zoomed"
        private const val KEY_DEDUPE_DIGEST = "dedupe_digest"
        private const val KEY_DEDUPE_AT_MS = "dedupe_at_ms"
    }
}
