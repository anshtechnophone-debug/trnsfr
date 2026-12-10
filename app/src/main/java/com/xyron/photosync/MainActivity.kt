package com.xyron.photosync

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var status: TextView
    private var imageCapture: ImageCapture? = null
    private var capturedPhoto: File? = null
    private val cameraPermission = 41

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        if (hasCameraPermission()) startCamera() else {
            status.text = "Camera permission is required to take a photo."
            requestPermissions(arrayOf(Manifest.permission.CAMERA), cameraPermission)
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        root.addView(TextView(this).apply {
            text = "XYRON PhotoSync"
            textSize = 25f
            setTextColor(0xFF17182B.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(14))
        }, matchWidth())
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        status = TextView(this).apply {
            text = "Camera is starting…"
            textSize = 14f
            setTextColor(0xFF687086.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        root.addView(status, matchWidth())
        root.addView(Button(this).apply {
            text = "Take Photo"
            setOnClickListener { takePhoto() }
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "Photos are only shared after you review one and tap Send. Nothing is captured or sent in the background."
            textSize = 12f
            setTextColor(0xFF687086.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(4))
        }, matchWidth())
        setContentView(root)
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == cameraPermission && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else if (requestCode == cameraPermission) {
            status.text = "Camera permission denied. You can enable it in Android Settings."
        }
    }

    private fun startCamera() {
        status.text = "Starting camera…"
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture
                )
                status.text = "Ready. Tap Take Photo when you choose."
            } catch (error: Exception) {
                status.text = "Could not start camera: ${error.localizedMessage ?: "unknown error"}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        val capture = imageCapture ?: run {
            status.text = "Camera is not ready yet."
            return
        }
        val folder = File(cacheDir, "photosync").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val photo = File(folder, "XYRON_$stamp.jpg")
        status.text = "Taking photo…"
        val options = ImageCapture.OutputFileOptions.Builder(photo).build()
        capture.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    capturedPhoto = photo
                    status.text = "Photo ready. Review it before sharing."
                    showPhotoReview(photo)
                }

                override fun onError(exception: ImageCaptureException) {
                    status.text = "Photo failed: ${exception.message ?: "camera error"}"
                }
            })
    }

    private fun showPhotoReview(photo: File) {
        val preview = ImageView(this).apply {
            adjustViewBounds = true
            setImageBitmap(BitmapFactory.decodeFile(photo.absolutePath))
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Review photo")
            .setView(preview)
            .setMessage("Share this photo only if you want to.")
            .setNegativeButton("Retake") { _, _ ->
                photo.delete()
                capturedPhoto = null
                status.text = "Ready. Tap Take Photo when you choose."
            }
            .setPositiveButton("Send") { _, _ -> sharePhoto(photo) }
            .setOnCancelListener {
                photo.delete()
                capturedPhoto = null
            }
            .show()
    }

    private fun sharePhoto(photo: File) {
        if (!photo.exists()) {
            status.text = "Photo is no longer available. Take another photo."
            return
        }
        val uri: Uri = FileProvider.getUriForFile(
            this, "${packageName}.fileprovider", photo
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, "XYRON photo", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        status.text = "Choose Telegram and select your bot chat to send the photo."
        startActivity(Intent.createChooser(send, "Share photo"))
        photo.deleteOnExit()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )
}
