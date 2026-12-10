package com.xyron.photosync

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private val requestFilesCode = 201
    private val executor = Executors.newSingleThreadExecutor()
    private val selectedFiles = linkedMapOf<String, FileItem>()
    private val prefs by lazy { getSharedPreferences("photosync_private", MODE_PRIVATE) }
    private var deviceToken: String? = null
    @Volatile private var activeConnection: HttpURLConnection? = null
    private val cancelRequested = AtomicBoolean(false)
    @Volatile private var transferInProgress = false

    private lateinit var serverInput: EditText
    private lateinit var codeInput: EditText
    private lateinit var pairStatus: TextView
    private lateinit var summary: TextView
    private lateinit var fileList: TextView
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var pairButton: Button
    private lateinit var uploadButton: Button
    private lateinit var cancelButton: Button

    data class FileItem(val uri: Uri, val name: String, val size: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deviceToken = prefs.getString("device_token", null)
        buildUi()
        renderSelection()
        renderPairStatus()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 28)
            setBackgroundColor(0xFFF7F7FB.toInt())
        }
        root.addView(label("XYRON PhotoSync", 27f, 0xFF17172B.toInt(), true), matchWidth())
        root.addView(label("One-time photo and video backup", 15f, 0xFF666677.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 20)
        }, matchWidth())

        val serverCard = section()
        serverCard.addView(label("1. Connect to your backup server", 18f, 0xFF22223A.toInt(), true), matchWidth())
        serverInput = EditText(this).apply {
            hint = "HTTPS server address"
            textSize = 14f
            setSingleLine(true)
            setText(prefs.getString("server_url", ""))
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        serverCard.addView(serverInput, matchWidth())
        codeInput = EditText(this).apply {
            hint = "One-time pairing code from your Telegram bot"
            textSize = 14f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        serverCard.addView(codeInput, matchWidth())
        pairButton = Button(this).apply {
            text = "Pair this device"
            setOnClickListener { pairDevice() }
        }
        serverCard.addView(pairButton, matchWidth())
        pairStatus = label("", 13f, 0xFF555566.toInt())
        serverCard.addView(pairStatus, matchWidth())
        val unpairButton = Button(this).apply {
            text = "Clear pairing on this phone"
            setOnClickListener {
                deviceToken = null
                prefs.edit().remove("device_token").apply()
                renderPairStatus()
            }
        }
        serverCard.addView(unpairButton, matchWidth())
        root.addView(serverCard, matchWidth())

        val filesCard = section()
        filesCard.addView(label("2. Choose the files", 18f, 0xFF22223A.toInt(), true), matchWidth())
        filesCard.addView(label("Android's system picker lets you choose exactly which photos and videos this app can access.", 13f, 0xFF666677.toInt()), matchWidth())
        val chooseButton = Button(this).apply {
            text = "Choose photos and videos"
            setOnClickListener { openSystemPicker() }
        }
        filesCard.addView(chooseButton, matchWidth())
        summary = label("No files selected.", 15f, 0xFF222233.toInt(), true)
        summary.setPadding(0, 12, 0, 6)
        filesCard.addView(summary, matchWidth())
        fileList = label("Your selected files will appear here.", 13f, 0xFF555566.toInt())
        filesCard.addView(fileList, matchWidth())
        val clearButton = Button(this).apply {
            text = "Clear selection"
            setOnClickListener {
                if (transferInProgress) return@setOnClickListener
                selectedFiles.clear()
                renderSelection()
            }
        }
        filesCard.addView(clearButton, matchWidth())
        root.addView(filesCard, matchWidth())

        val transferCard = section()
        transferCard.addView(label("3. Review and back up", 18f, 0xFF22223A.toInt(), true), matchWidth())
        transferCard.addView(label("Nothing is sent until you press the backup button and confirm. Selected files are sent to the private Telegram chat configured by the server owner.", 13f, 0xFF666677.toInt()), matchWidth())
        uploadButton = Button(this).apply {
            text = "Review and back up selected files"
            isEnabled = false
            setOnClickListener { confirmUpload() }
        }
        transferCard.addView(uploadButton, matchWidth())
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        transferCard.addView(progressBar, matchWidth())
        progressText = label("", 13f, 0xFF555566.toInt())
        transferCard.addView(progressText, matchWidth())
        cancelButton = Button(this).apply {
            text = "Cancel transfer"
            visibility = View.GONE
            setOnClickListener { cancelTransfer() }
        }
        transferCard.addView(cancelButton, matchWidth())
        root.addView(transferCard, matchWidth())

        root.addView(label("Privacy: no background scanning, no continuous sync, and no automatic uploads. You can disconnect this device at any time.", 12f, 0xFF777788.toInt()).apply {
            setPadding(4, 16, 4, 0)
        }, matchWidth())

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun section(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(16, 16, 16, 16)
        setBackgroundColor(0xFFFFFFFF.toInt())
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.bottomMargin = 16
        layoutParams = p
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun baseUrl(): String? {
        val raw = serverInput.text.toString().trim().trimEnd('/')
        val parsed = try { URL(raw) } catch (_: Exception) { null }
        if (parsed == null || parsed.protocol != "https" || parsed.host.isBlank() || parsed.userInfo != null || (parsed.path != "" && parsed.path != "/") || parsed.query != null || parsed.ref != null) return null
        prefs.edit().putString("server_url", raw).apply()
        return raw
    }

    private fun pairDevice() {
        if (transferInProgress) return
        val base = baseUrl()
        val code = codeInput.text.toString().trim()
        if (base == null) {
            pairStatus.text = "Enter a valid HTTPS server address."
            return
        }
        if (code.isBlank()) {
            pairStatus.text = "Enter the one-time code sent by your Telegram bot."
            return
        }
        pairButton.isEnabled = false
        pairStatus.text = "Pairing…"
        executor.execute {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("$base/api/pair").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                activeConnection = connection
                val body = JSONObject()
                    .put("code", code)
                    .put("device_name", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
                    .toString()
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status !in 200..299) throw IllegalStateException(errorMessage(response, "Pairing failed (HTTP $status)."))
                val token = JSONObject(response).optString("token")
                if (token.isBlank()) throw IllegalStateException("Server did not return a device token.")
                deviceToken = token
                prefs.edit().putString("device_token", token).apply()
                runOnUiThread { codeInput.text.clear() }
                runOnUiThread { renderPairStatus() }
            } catch (e: Exception) {
                runOnUiThread { pairStatus.text = e.message ?: "Could not pair with the server." }
            } finally {
                connection?.disconnect()
                activeConnection = null
                runOnUiThread { pairButton.isEnabled = true }
            }
        }
    }

    private fun renderPairStatus() {
        pairStatus.text = if (deviceToken.isNullOrBlank()) {
            "Not paired. Ask the Telegram bot owner to generate a one-time pairing code."
        } else {
            "This device is paired. You can disconnect it here."
        }
        updateUploadButton()
    }

    private fun openSystemPicker() {
        if (transferInProgress) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            startActivityForResult(intent, requestFilesCode)
        } catch (_: Exception) {
            summary.text = "The Android system file picker is unavailable."
        }
    }

    @Deprecated("Deprecated Android result API retained for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != requestFilesCode || resultCode != RESULT_OK || data == null) return
        val uris = linkedSetOf<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let { uris.add(it) }
        }
        for (uri in uris) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            readFileInfo(uri)?.let { selectedFiles[uri.toString()] = it }
        }
        renderSelection()
    }

    private fun readFileInfo(uri: Uri): FileItem? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            if (cursor == null || !cursor.moveToFirst()) return null
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
            val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else 0L
            if (name.isNullOrBlank()) null else FileItem(uri, name, size.coerceAtLeast(0L))
        } catch (_: Exception) {
            null
        } finally {
            cursor?.close()
        }
    }

    private fun renderSelection() {
        val files = selectedFiles.values.toList()
        val totalBytes = files.sumOf { it.size }
        summary.text = "${files.size} file(s) selected • ${formatSize(totalBytes)}"
        fileList.text = if (files.isEmpty()) {
            "Your selected files will appear here."
        } else {
            files.take(100).mapIndexed { index, file ->
                "${index + 1}. ${file.name} (${formatSize(file.size)})"
            }.joinToString("\n") + if (files.size > 100) "\n…and ${files.size - 100} more" else ""
        }
        updateUploadButton()
    }

    private fun updateUploadButton() {
        if (::uploadButton.isInitialized) {
            uploadButton.isEnabled = !transferInProgress && !deviceToken.isNullOrBlank() && selectedFiles.isNotEmpty()
        }
    }

    private fun confirmUpload() {
        val files = selectedFiles.values.toList()
        if (files.isEmpty() || deviceToken.isNullOrBlank()) return
        val total = files.sumOf { it.size }
        AlertDialog.Builder(this)
            .setTitle("Confirm one-time backup")
            .setMessage("Send ${files.size} selected file(s), ${formatSize(total)} in total, to the private Telegram chat configured by the server owner?\n\nOnly the files listed in this selection will be sent.")
            .setNegativeButton("Go back", null)
            .setPositiveButton("Confirm backup") { _, _ -> startUpload(files) }
            .show()
    }

    private fun startUpload(files: List<FileItem>) {
        if (transferInProgress) return
        val base = baseUrl()
        val token = deviceToken
        if (base == null || token.isNullOrBlank()) {
            progressText.text = "Enter the HTTPS server address and pair this device first."
            return
        }
        cancelRequested.set(false)
        transferInProgress = true
        updateUploadButton()
        pairButton.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        cancelButton.visibility = View.VISIBLE
        progressText.text = "Preparing transfer…"
        executor.execute {
            var sent = 0L
            val total = files.sumOf { it.size }.coerceAtLeast(1L)
            try {
                files.forEachIndexed { index, file ->
                    if (cancelRequested.get()) throw InterruptedException("Transfer cancelled.")
                    uploadOne(base, token, file) { current ->
                        val percent = (((sent + current).toDouble() / total) * 100).toInt().coerceIn(0, 100)
                        runOnUiThread {
                            progressBar.progress = percent
                            progressText.text = "Uploading ${index + 1}/${files.size}: ${file.name} • $percent%"
                        }
                    }
                    sent += file.size
                }
                runOnUiThread {
                    progressBar.progress = 100
                    progressText.text = "Backup completed. ${files.size} file(s) sent."
                }
            } catch (e: InterruptedException) {
                runOnUiThread { progressText.text = "Transfer cancelled. Files already sent remain in Telegram." }
            } catch (e: Exception) {
                runOnUiThread { progressText.text = if (cancelRequested.get()) "Transfer cancelled. Files already sent remain in Telegram." else (e.message ?: "Transfer failed. Check your connection and try again.") }
            } finally {
                activeConnection?.disconnect()
                activeConnection = null
                runOnUiThread {
                    transferInProgress = false
                    updateUploadButton()
                    pairButton.isEnabled = true
                    cancelButton.visibility = View.GONE
                    progressBar.visibility = View.GONE
                }
            }
        }
    }

    private fun uploadOne(base: String, token: String, file: FileItem, onProgress: (Long) -> Unit) {
        val boundary = "XYRON-${System.currentTimeMillis()}-${(0..999999).random()}"
        val connection = (URL("$base/api/upload").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 120000
            doOutput = true
            useCaches = false
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        activeConnection = connection
        try {
            DataOutputStream(connection.outputStream).use { output ->
                val safeName = file.name.replace("\"", "_").replace("\r", "_").replace("\n", "_")
                output.writeBytes("--$boundary\r\n")
                output.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n")
                output.writeBytes("Content-Type: application/octet-stream\r\n\r\n")
                val input = contentResolver.openInputStream(file.uri)
                    ?: throw IllegalStateException("Cannot read ${file.name}. Re-select this file and retry.")
                input.use {
                    val buffer = ByteArray(64 * 1024)
                    var uploaded = 0L
                    while (true) {
                        val count = it.read(buffer)
                        if (count == -1) break
                        if (cancelRequested.get()) throw InterruptedException("Transfer cancelled.")
                        output.write(buffer, 0, count)
                        uploaded += count
                        onProgress(uploaded)
                    }
                }
                output.writeBytes("\r\n--$boundary--\r\n")
                output.flush()
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IllegalStateException(errorMessage(response, "Upload failed (HTTP $status)."))
        } finally {
            connection.disconnect()
            activeConnection = null
        }
    }

    private fun cancelTransfer() {
        cancelRequested.set(true)
        activeConnection?.disconnect()
        progressText.text = "Cancelling…"
    }

    private fun errorMessage(response: String, fallback: String): String {
        return try {
            JSONObject(response).optString("detail").takeIf { it.isNotBlank() } ?: fallback
        } catch (_: Exception) {
            fallback
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        do {
            value /= 1024.0
            unit++
        } while (value >= 1024.0 && unit < units.lastIndex)
        return String.format(Locale.US, "%.1f %s", value, units[unit])
    }

    override fun onDestroy() {
        activeConnection?.disconnect()
        executor.shutdownNow()
        super.onDestroy()
    }
}
