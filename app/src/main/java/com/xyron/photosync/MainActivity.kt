package com.xyron.photosync

import android.Manifest
import android.app.AlertDialog
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

private data class MediaItem(val uri: Uri, val name: String, val mime: String, val category: String)

class MainActivity : ComponentActivity() {
    private lateinit var server: EditText
    private lateinit var pairing: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var send: Button
    private var items: List<MediaItem> = emptyList()
    private val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS).writeTimeout(180, TimeUnit.SECONDS).build()

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasMediaAccess()) scanMedia() else status.text = "Media access was not granted."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        root.addView(TextView(this).apply {
            text = "XYRON Data Transfer"; textSize = 25f; gravity = Gravity.CENTER
            setTextColor(0xFF17182B.toInt()); setPadding(0, dp(8), 0, dp(12))
        }, full())
        root.addView(TextView(this).apply {
            text = "Transfer existing photos and videos to your Telegram destination."
            textSize = 14f; gravity = Gravity.CENTER; setTextColor(0xFF687086.toInt())
        }, full())
        server = EditText(this).apply { hint = "HTTPS transfer server URL"; setSingleLine(true) }
        pairing = EditText(this).apply { hint = "Pairing code"; setSingleLine(true) }
        root.addView(server, full()); root.addView(pairing, full())
        root.addView(Button(this).apply { text = "Scan media"; setOnClickListener { requestAccess() } }, full())
        status = TextView(this).apply {
            text = "Scan your media to see what can be transferred."
            gravity = Gravity.CENTER; textSize = 14f; setPadding(0, dp(16), 0, dp(10))
            setTextColor(0xFF34384A.toInt())
        }
        root.addView(status, full())
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
        }
        root.addView(progress, full())
        send = Button(this).apply {
            text = "Send Data"; isEnabled = false; setOnClickListener { confirmTransfer() }
        }
        root.addView(send, full())
        root.addView(TextView(this).apply {
            text = "Order: Camera photos → Camera videos → Screenshots → Other photos → Other videos. Nothing uploads until you confirm Send Data."
            textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
            setTextColor(0xFF687086.toInt())
        }, full())
        setContentView(root)
    }

    private fun requestAccess() {
        if (hasMediaAccess()) { scanMedia(); return }
        val requested = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissions.launch(requested)
    }

    private fun hasMediaAccess(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            val image = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
            val video = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
            val selected = Build.VERSION.SDK_INT >= 34 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            return image || video || selected
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun scanMedia() {
        status.text = "Scanning accessible photos and videos…"
        lifecycleScope.launch {
            items = withContext(Dispatchers.IO) { collectMedia() }
            val photos = items.count { it.mime.startsWith("image/") }
            val videos = items.count { it.mime.startsWith("video/") }
            status.text = "Found " + photos + " photos and " + videos + " videos (" + items.size + " files)."
            send.isEnabled = items.isNotEmpty()
            if (items.isEmpty()) status.text = "No accessible photos or videos found."
        }
    }

    private fun collectMedia(): List<MediaItem> {
        val found = mutableListOf<MediaItem>()
        readCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, found)
        readCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, false, found)
        return found.sortedBy { order(it.category) }
    }

    private fun readCollection(uri: Uri, image: Boolean, out: MutableList<MediaItem>) {
        val columns = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE)
        val pathColumn = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
        columns.add(pathColumn)
        contentResolver.query(uri, columns.toTypedArray(), null, null, MediaStore.MediaColumns.DATE_ADDED + " ASC")?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val path = c.getColumnIndex(pathColumn)
            while (c.moveToNext()) {
                val fileName = c.getString(name) ?: if (image) "photo" else "video"
                val mimeType = c.getString(mime) ?: if (image) "image/*" else "video/*"
                val folder = if (path >= 0) c.getString(path).orEmpty().lowercase() else ""
                val category = when {
                    image && (folder.contains("screenshot") || fileName.lowercase().contains("screenshot")) -> "screenshots"
                    folder.contains("dcim/camera") || folder == "dcim/" || folder.endsWith("/camera/") ->
                        if (image) "camera_photos" else "camera_videos"
                    image -> "other_photos"
                    else -> "other_videos"
                }
                out.add(MediaItem(ContentUris.withAppendedId(uri, c.getLong(id)), fileName, mimeType, category))
            }
        }
    }

    private fun order(category: String) = when (category) {
        "camera_photos" -> 0
        "camera_videos" -> 1
        "screenshots" -> 2
        "other_photos" -> 3
        else -> 4
    }

    private fun confirmTransfer() {
        val base = server.text.toString().trim().trimEnd('/')
        val code = pairing.text.toString().trim()
        if (!base.startsWith("https://") || code.isBlank()) {
            status.text = "Enter the HTTPS server URL and pairing code first."; return
        }
        AlertDialog.Builder(this).setTitle("Confirm transfer")
            .setMessage("Send " + items.size + " existing media files to your configured Telegram destination?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send Data") { _, _ -> beginTransfer(base, code) }.show()
    }

    private fun beginTransfer(base: String, code: String) {
        send.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        lifecycleScope.launch {
            try {
                val token = withContext(Dispatchers.IO) { createSession(base, code) }
                items.forEachIndexed { index, item ->
                    status.text = "Transferring " + (index + 1) + "/" + items.size + ": " + item.name
                    withContext(Dispatchers.IO) { upload(base, token, item) }
                    progress.progress = ((index + 1) * 100 / items.size)
                }
                status.text = "Transfer complete. " + items.size + " files sent."
            } catch (e: Exception) {
                status.text = "Transfer stopped: " + (e.message ?: "network error") + ". Tap Send Data to retry."
            } finally { send.isEnabled = items.isNotEmpty() }
        }
    }

    private fun createSession(base: String, code: String): String {
        val body = JSONObject().put("pairing_code", code).toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(base + "/v1/session").post(body).build()
        http.newCall(request).execute().use { response ->
            val result = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("Pairing failed: " + result)
            return JSONObject(result).getString("token")
        }
    }

    private fun upload(base: String, token: String, item: MediaItem) {
        val safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val temp = File(cacheDir, "media_" + System.nanoTime() + "_" + safeName)
        try {
            contentResolver.openInputStream(item.uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Cannot read " + item.name)
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("category", item.category)
                .addFormDataPart("file", item.name, temp.asRequestBody(item.mime.toMediaType())).build()
            val request = Request.Builder().url(base + "/v1/upload")
                .header("Authorization", "Bearer " + token).post(body).build()
            http.newCall(request).execute().use { response ->
                val result = response.body?.string().orEmpty()
                if (!response.isSuccessful) error("Upload failed: " + result)
            }
        } finally { temp.delete() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
