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

    /** Payload of the last FIDO handoff and when it fired (dedupe window). */
    private var lastHandoffPayload: String? = null
    private var lastHandoffAtMs: Long = 0L

    /** Camera control for the 2x zoom toggle; set once the camera is bound. */
    private var cameraControl: CameraControl? = null
    private var maxZoomRatio: Float = ZOOM_RATIO_2X
    private var isZoomed: Boolean = false

    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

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

        // Restore the last used zoom state. The camera hardware always
        // restarts at 1x when it is (re)opened, so the saved state is
        // re-applied on bind and on every resume (see applyZoomState);
        // without that, the toggle label kept the previous state while
        // the actual zoom fell back to 1x after reopening the app.
        isZoomed = prefs.getBoolean(KEY_ZOOMED, false)
        binding.zoomButton.text =
            getString(if (isZoomed) R.string.zoom_to_1x else R.string.zoom_to_2x)

        binding.rescanButton.setOnClickListener {
            // Manual reset: clear the dedupe window so the same QR can fire again.
            lastHandoffPayload = null
            lastHandoffAtMs = 0L
            resetZoom()
            setStatus(getString(R.string.status_scanning))
            binding.decodedText.text = ""
            binding.openButton.visibility = View.GONE
        }
        binding.zoomButton.setOnClickListener {
            setZoomed(!isZoomed)
        }
        binding.openButton.setOnClickListener {
            val url = binding.decodedText.text.toString()
            if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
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

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(binding.previewView.surfaceProvider)
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(analysisExecutor, ::analyzeFrame) }

            try {
                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                )
                cameraControl = camera.cameraControl
                maxZoomRatio = camera.cameraInfo.zoomState.value?.maxZoomRatio
                    ?: ZOOM_RATIO_2X
                // A fresh bind starts the camera at 1x; re-apply the
                // saved zoom state so the actual ratio and the toggle
                // label agree.
                applyZoomState()
            } catch (e: Exception) {
                Log.e(TAG, "Camera bind failed", e)
                setStatus(getString(R.string.error_camera_start))
            }
        }, ContextCompat.getMainExecutor(this))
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
                barcodes.firstOrNull()?.rawValue?.let { onQrDetected(it) }
            }
            .addOnCompleteListener { imageProxy.close() }
    }

    private fun onQrDetected(value: String) {
        runOnUiThread {
            if (value.startsWith(FIDO_PREFIX, ignoreCase = true)) {
                handOffToSystemPasskeyFlow(value)
            } else {
                // Non-FIDO QR: show the text only, never auto-open anything.
                binding.decodedText.text = value
                binding.openButton.visibility =
                    if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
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
        val now = System.currentTimeMillis()
        if (payload == lastHandoffPayload && now - lastHandoffAtMs < DEDUPE_WINDOW_MS) {
            return // Same QR still in front of the camera; don't fire repeatedly.
        }
        lastHandoffPayload = payload
        lastHandoffAtMs = now

        resetZoom()
        vibrateBriefly()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(payload)))
            setStatus(getString(R.string.status_handed_off))
        } catch (e: ActivityNotFoundException) {
            // No system component accepted the FIDO URI from a third-party
            // app on this device. On such a device the intent-handoff route
            // cannot remove the tap; see README.md.
            Log.w(TAG, "No handler for FIDO URI", e)
            setStatus(getString(R.string.error_no_fido_handler))
        } catch (e: Exception) {
            Log.w(TAG, "FIDO handoff failed", e)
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
     * Toggle between 1x and 2x digital zoom. The chosen state is saved,
     * so reopening the app restores the last used zoom for both the
     * camera and the toggle label. The button label always names the
     * ratio a tap will switch *to*, so the current state reads at a
     * glance from the preview itself. Capped at the device's maximum.
     */
    private fun setZoomed(zoomed: Boolean) {
        isZoomed = zoomed
        prefs.edit().putBoolean(KEY_ZOOMED, zoomed).apply()
        applyZoomState()
    }

    /** Push the current zoom state to the camera and the toggle label. */
    private fun applyZoomState() {
        val ratio = if (isZoomed) minOf(ZOOM_RATIO_2X, maxZoomRatio) else 1.0f
        cameraControl?.setZoomRatio(ratio)
        binding.zoomButton.text =
            getString(if (isZoomed) R.string.zoom_to_1x else R.string.zoom_to_2x)
    }

    override fun onResume() {
        super.onResume()
        // Leaving the app closes the camera and returning reopens it at
        // 1x; re-apply the saved zoom state so it cannot drift from the
        // toggle label.
        if (cameraControl != null) applyZoomState()
    }

    private fun resetZoom() {
        if (isZoomed) setZoomed(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExecutor.shutdown()
        barcodeScanner.close()
    }

    companion object {
        private const val TAG = "PasskeyQrDirect"
        private const val REQUEST_CAMERA_PERMISSION = 10
        private const val FIDO_PREFIX = "FIDO:/"
        private const val PREFS_NAME = "passkey_qr_direct"
        private const val KEY_ZOOMED = "zoomed"

        /** Passkey QR codes are single-use and short-lived; 15 s is plenty. */
        private const val DEDUPE_WINDOW_MS = 15_000L

        private const val ZOOM_RATIO_2X = 2.0f
    }
}
