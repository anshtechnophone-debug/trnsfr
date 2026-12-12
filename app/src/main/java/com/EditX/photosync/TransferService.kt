package com.EditX.photosync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

private data class TransferItem(val uri: Uri, val name: String, val mime: String, val category: String)

class TransferService : Service() {
    companion object {
        const val ACTION_PROGRESS = "com.EditX.photosync.TRANSFER_PROGRESS"
        const val EXTRA_STATE = "state"
        const val EXTRA_PERCENT = "percent"
        const val EXTRA_URIS = "uris"
        const val EXTRA_NAMES = "names"
        const val EXTRA_MIMES = "mimes"
        const val EXTRA_CATEGORIES = "categories"
        private const val CHANNEL_ID = "editx_transfer"
        private const val NOTIFICATION_ID = 2401
        private const val API_BASE = "https://m9qsr.aiccloud.online"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        startAsForeground(buildNotification("Preparing transfer", 0, true))
        val uris = intent?.getStringArrayListExtra(EXTRA_URIS).orEmpty()
        val names = intent?.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
        val mimes = intent?.getStringArrayListExtra(EXTRA_MIMES).orEmpty()
        val categories = intent?.getStringArrayListExtra(EXTRA_CATEGORIES).orEmpty()
        if (uris.isEmpty() || uris.size != names.size || uris.size != mimes.size || uris.size != categories.size) {
            broadcast("failed", 0)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val items = uris.indices.map { i -> TransferItem(Uri.parse(uris[i]), names[i], mimes[i], categories[i]) }
        serviceScope.launch {
            try {
                transfer(items)
                broadcast("completed", 100)
                updateNotification("Transfer completed", 100, false)
            } catch (_: Exception) {
                broadcast("failed", 0)
                updateNotification("Transfer paused. Reopen EditX to retry.", 0, false)
            } finally {
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun transfer(items: List<TransferItem>) {
        val prefs = getSharedPreferences("photosync_uploads", MODE_PRIVATE)
        val total = items.size
        var completed = items.count { prefs.getBoolean(uploadKey(it), false) }
        updateProgress(completed, total)
        for (item in items) {
            if (prefs.getBoolean(uploadKey(item), false)) continue
            uploadWithRetry(item)
            check(prefs.edit().putBoolean(uploadKey(item), true).commit()) {
                "Uploaded, but couldn't save progress"
            }
            completed++
            updateProgress(completed, total)
        }
    }

    private fun updateProgress(completed: Int, total: Int) {
        val percent = (completed * 100 / total).coerceIn(0, 100)
        broadcast("progress", percent)
        updateNotification("Uploading photos and videos", percent, true)
    }

    private fun uploadKey(item: TransferItem): String {
        val identity = item.uri.toString() + "|" + item.name
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return "uploaded_" + digest.joinToString("") { "%02x".format(it) }
    }

    private fun uploadWithRetry(item: TransferItem) {
        var lastError: Exception? = null
        for (attempt in 0 until 5) {
            try {
                upload(item)
                return
            } catch (e: Exception) {
                lastError = e
                val retryable = e is IOException ||
                    e.message?.startsWith("HTTP 408") == true ||
                    e.message?.startsWith("HTTP 429") == true ||
                    e.message?.startsWith("HTTP 5") == true
                if (!retryable || attempt == 4) throw e
                Thread.sleep(2000L * (1L shl attempt))
            }
        }
        throw lastError ?: IOException("Upload failed")
    }

    private fun upload(item: TransferItem) {
        val safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val temp = File(cacheDir, "media_" + System.nanoTime() + "_" + safeName)
        try {
            contentResolver.openInputStream(item.uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Cannot read " + item.name)
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("category", item.category)
                .addFormDataPart("file", item.name, temp.asRequestBody(item.mime.toMediaType()))
                .build()
            val request = Request.Builder().url(API_BASE + "/v1/upload").post(body).build()
            http.newCall(request).execute().use { response ->
                val result = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IOException("HTTP " + response.code + ": " + result.take(300))
            }
        } finally {
            temp.delete()
        }
    }

    private fun broadcast(state: String, percent: Int) {
        sendBroadcast(Intent(ACTION_PROGRESS).setPackage(packageName)
            .putExtra(EXTRA_STATE, state).putExtra(EXTRA_PERCENT, percent))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "EditX transfers", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String, percent: Int, ongoing: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("EditX PhotoSync")
            .setContentText(message)
            .setProgress(100, percent, false)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .build()

    private fun updateNotification(message: String, percent: Int, ongoing: Boolean) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message, percent, ongoing))
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        http.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}
