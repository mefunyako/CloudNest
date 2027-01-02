package com.cloudnest.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.cloudnest.app.ui.CloudTheme
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.client.android.Intents
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.CaptureManager
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

class ShareScanActivity : ComponentActivity() {
    private lateinit var scanner: DecoratedBarcodeView
    private lateinit var capture: CaptureManager
    private var decoding by mutableStateOf(false)
    private var cameraActive by mutableStateOf(false)
    private val hasCamera by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && !decoding) capture.onResume()
    }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scanPhoto(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val dark = intent.getBooleanExtra(EXTRA_DARK_APPEARANCE,
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)
        scanner = layoutInflater.inflate(R.layout.share_scan, FrameLayout(this), false) as DecoratedBarcodeView
        scanner.barcodeView.addStateListener(object : CameraPreview.StateListener {
            override fun previewSized() = Unit
            override fun previewStarted() { cameraActive = true }
            override fun previewStopped() { cameraActive = false }
            override fun cameraError(error: Exception) { cameraActive = false }
            override fun cameraClosed() { cameraActive = false }
        })
        capture = CaptureManager(this, scanner).also {
            it.initializeFromIntent(intent, savedInstanceState)
            it.decode()
        }
        setContent {
            CloudTheme(dark) {
                ShareScanScreen(dark, scanning = cameraActive && !decoding, albumEnabled = !decoding, back = ::finish,
                    choosePhoto = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    AndroidView(factory = { scanner }, modifier = Modifier.fillMaxSize())
                }
            }
        }
        if (savedInstanceState == null && hasCamera && !hasCameraPermission()) cameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun hasCameraPermission() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        if (hasCamera && hasCameraPermission() && !decoding) capture.onResume()
    }

    override fun onPause() {
        super.onPause()
        capture.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        capture.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        capture.onSaveInstanceState(outState)
    }

    private fun scanPhoto(uri: Uri) {
        if (decoding) return
        decoding = true
        scanner.pause()
        lifecycleScope.launch {
            val content = withContext(Dispatchers.Default) { decodePhoto(uri) }
            if (content != null) {
                setResult(RESULT_OK, Intent(Intents.Scan.ACTION).putExtra(Intents.Scan.RESULT, content))
                finish()
            } else {
                decoding = false
                Toast.makeText(this@ShareScanActivity, R.string.share_photo_no_code, Toast.LENGTH_SHORT).show()
                if (hasCamera && hasCameraPermission() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    capture.onResume()
                }
            }
        }
    }

    private fun decodePhoto(uri: Uri): String? {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = (2048.0 / maxOf(info.size.width, info.size.height)).coerceAtMost(1.0)
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        val source = try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        } finally {
            bitmap.recycle()
        }
        for (image in listOf(source, source.invert())) {
            try {
                val results = QRCodeMultiReader().decodeMultiple(BinaryBitmap(HybridBinarizer(image)),
                    mapOf(DecodeHintType.TRY_HARDER to true))
                val content = results.map { it.text }.distinct().joinToString("\n")
                if (content.isNotBlank()) return content
            } catch (_: ReaderException) {
                // A photo can also contain a QR code with inverted colors.
            }
        }
        return null
    }

    companion object {
        internal const val EXTRA_DARK_APPEARANCE = "com.cloudnest.app.share_scan_dark"
    }
}
