package com.xyron.photosync

import android.Manifest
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
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

private data class MediaItem(val uri: Uri, val name: String, val mime: String, val category: String)

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var send: Button
    private var items: List<MediaItem> = emptyList()
    private var scanning = false
    private var transferring = false
    private val apiBase = "https://m9qsr.aiccloud.online"
    private val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS).writeTimeout(180, TimeUnit.SECONDS).build()

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasMediaAccess()) scanMedia() else {
            status.text = "Allow photo and video access to continue."
            send.text = "Grant access"
            send.isEnabled = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        root.addView(TextView(this).apply {
            text = "XYRON PhotoSync"; textSize = 27f; gravity = Gravity.CENTER
            setTextColor(0xFF17182B.toInt()); setPadding(0, dp(8), 0, dp(12))
        }, full())
        root.addView(TextView(this).apply {
            text = "Send your photos and videos to your Telegram."
            textSize = 14f; gravity = Gravity.CENTER; setTextColor(0xFF687086.toInt())
        }, full())
        status = TextView(this).apply {
            text = "Requesting photo and video access…"
            gravity = Gravity.CENTER; textSize = 14f; setPadding(0, dp(28), 0, dp(18))
            setTextColor(0xFF34384A.toInt())
        }
        root.addView(status, full())
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
        }
        root.addView(progress, full())
        send = Button(this).apply {
            text = "Send"; isEnabled = false
            setOnClickListener {
                when {
                    transferring || scanning -> Unit
                    !hasMediaAccess() -> requestAccess()
                    items.isEmpty() -> scanMedia()
                    else -> beginTransfer()
                }
            }
        }
        root.addView(send, full())
        root.addView(TextView(this).apply {
            text = "Only media Android allows this app to access will be transferred. Nothing is sent until you tap Send."
            textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0)
            setTextColor(0xFF687086.toInt())
        }, full())
        setContentView(root)
        requestAccess()
    }

    private fun requestAccess() {
        if (hasMediaAccess()) { scanMedia(); return }
        val requested = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            )
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        status.text = "Allow access to your photos and videos."
        send.text = "Grant access"
        send.isEnabled = false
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
        if (scanning || transferring) return
        scanning = true
        send.isEnabled = false
        send.text = "Scanning…"
        status.text = "Scanning accessible photos and videos…"
        lifecycleScope.launch {
            try {
                items = withContext(Dispatchers.IO) { collectMedia() }
                val photos = items.count { it.mime.startsWith("image/") }
                val videos = items.count { it.mime.startsWith("video/") }
                status.text = "Ready: $photos photos and $videos videos (${items.size} files)."
                send.text = "Send"
                send.isEnabled = items.isNotEmpty()
                if (items.isEmpty()) status.text = "No accessible photos or videos found."
            } catch (e: Exception) {
                status.text = "Could not scan media: ${e.message ?: "unknown error"}"
                send.text = "Retry scan"
                send.isEnabled = true
            } finally { scanning = false }
        }
    }

    private fun collectMedia(): List<MediaItem> {
        val found = mutableListOf<MediaItem>()
        if (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)) {
            readCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, found)
        }
        if (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)) {
            readCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, false, found)
        }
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

    private fun beginTransfer() {
        if (transferring || items.isEmpty()) return
        transferring = true
        send.isEnabled = false
        send.text = "Sending…"
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            var completed = 0
            try {
                val prefs = getSharedPreferences("photosync_uploads", MODE_PRIVATE)
                completed = items.count { prefs.getBoolean(uploadKey(it), false) }
                progress.progress = (completed * 100 / items.size)
                var index = 0
                var lastAlbumAt = 0L

                while (index < items.size) {
                    val current = items[index]
                    if (prefs.getBoolean(uploadKey(current), false)) {
                        index++
                        continue
                    }

                    if (current.mime.startsWith("image/")) {
                        val batch = mutableListOf<MediaItem>()
                        var cursor = index
                        while (cursor < items.size && batch.size < 10) {
                            val candidate = items[cursor]
                            if (!candidate.mime.startsWith("image/")) break
                            if (!prefs.getBoolean(uploadKey(candidate), false)) batch.add(candidate)
                            cursor++
                        }

                        if (batch.size >= 2) {
                            val wait = 1100L - (System.currentTimeMillis() - lastAlbumAt)
                            if (lastAlbumAt > 0L && wait > 0L) Thread.sleep(wait)
                            status.text = "Sending photo album: ${batch.size} photos…"
                            withContext(Dispatchers.IO) { uploadBatchWithRetry(batch) }
                            lastAlbumAt = System.currentTimeMillis()
                            val editor = prefs.edit()
                            batch.forEach { editor.putBoolean(uploadKey(it), true) }
                            check(editor.commit()) { "Uploaded album, but couldn't save resume progress" }
                            completed += batch.size
                            progress.progress = (completed * 100 / items.size)
                        } else {
                            status.text = "Sending ${index + 1}/${items.size}: ${current.name}"
                            withContext(Dispatchers.IO) { uploadWithRetry(current) }
                            check(prefs.edit().putBoolean(uploadKey(current), true).commit()) {
                                "Uploaded, but couldn't save resume progress"
                            }
                            completed++
                            progress.progress = (completed * 100 / items.size)
                        }
                        index = cursor
                    } else {
                        status.text = "Sending ${index + 1}/${items.size}: ${current.name}"
                        withContext(Dispatchers.IO) { uploadWithRetry(current) }
                        check(prefs.edit().putBoolean(uploadKey(current), true).commit()) {
                            "Uploaded, but couldn't save resume progress"
                        }
                        completed++
                        progress.progress = (completed * 100 / items.size)
                        index++
                    }
                }
                status.text = "Transfer complete. $completed/${items.size} files are saved in Telegram."
                send.text = "Send again"
            } catch (e: Exception) {
                status.text = "Transfer paused at $completed/${items.size}: ${e.message ?: "network error"}. Tap Retry to resume."
                send.text = "Retry"
            } finally {
                transferring = false
                send.isEnabled = items.isNotEmpty()
            }
        }
    }

    private fun uploadKey(item: MediaItem): String {
        val identity = item.uri.toString() + "|" + item.name
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
        return "uploaded_" + digest.joinToString("") { "%02x".format(it) }
    }

    private fun uploadWithRetry(item: MediaItem) {
        var lastError: Exception? = null
        for (attempt in 0 until 5) {
            try {
                upload(item)
                return
            } catch (e: Exception) {
                lastError = e
                val retryable = e is java.io.IOException ||
                    (e.message?.startsWith("HTTP 408") == true) ||
                    (e.message?.startsWith("HTTP 429") == true) ||
                    (e.message?.startsWith("HTTP 5") == true)
                if (!retryable || attempt == 4) throw e
                Thread.sleep(2000L * (1L shl attempt))
            }
        }
        throw lastError ?: java.io.IOException("Upload failed")
    }

    private fun uploadBatchWithRetry(batch: List<MediaItem>) {
        var lastError: Exception? = null
        for (attempt in 0 until 5) {
            try {
                uploadBatch(batch)
                return
            } catch (e: Exception) {
                lastError = e
                val retryable = e is java.io.IOException ||
                    (e.message?.startsWith("HTTP 408") == true) ||
                    (e.message?.startsWith("HTTP 429") == true) ||
                    (e.message?.startsWith("HTTP 5") == true)
                if (!retryable || attempt == 4) throw e
                Thread.sleep(2000L * (1L shl attempt))
            }
        }
        throw lastError ?: java.io.IOException("Album upload failed")
    }

    private fun uploadBatch(batch: List<MediaItem>) {
        require(batch.size in 2..10) { "Photo albums must contain 2 to 10 photos" }
        val tempFiles = mutableListOf<File>()
        try {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            for (item in batch) {
                val safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val temp = File(cacheDir, "album_" + System.nanoTime() + "_" + safeName)
                contentResolver.openInputStream(item.uri)?.use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Cannot read " + item.name)
                tempFiles.add(temp)
                body.addFormDataPart("categories", item.category)
                body.addFormDataPart("files", item.name, temp.asRequestBody(item.mime.toMediaType()))
            }
            val request = Request.Builder().url(apiBase + "/v1/upload-batch")
                .post(body.build()).build()
            http.newCall(request).execute().use { response ->
                val result = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw java.io.IOException("HTTP ${response.code}: " + result.take(300))
                }
                val json = JSONObject(result)
                if (!json.optBoolean("ok", false)) {
                    throw java.io.IOException("Album upload was not confirmed")
                }
            }
        } finally {
            tempFiles.forEach { it.delete() }
        }
    }

    private fun upload(item: MediaItem) {
        val safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val temp = File(cacheDir, "media_" + System.nanoTime() + "_" + safeName)
        try {
            contentResolver.openInputStream(item.uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Cannot read " + item.name)
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("category", item.category)
                .addFormDataPart("file", item.name, temp.asRequestBody(item.mime.toMediaType())).build()
            val request = Request.Builder().url(apiBase + "/v1/upload").post(body).build()
            http.newCall(request).execute().use { response ->
                val result = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw java.io.IOException("HTTP ${response.code}: " + result.take(300))
                }
            }
        } finally { temp.delete() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
