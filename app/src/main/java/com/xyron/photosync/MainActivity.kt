package com.xyron.photosync

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity() {
    private val requestFilesCode = 201
    private val selectedFiles = linkedMapOf<String, FileItem>()
    private lateinit var summary: TextView
    private lateinit var fileList: TextView

    data class FileItem(val uri: Uri, val name: String, val size: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 36, 24, 28)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        val title = TextView(this).apply {
            text = "XYRON PhotoSync"
            textSize = 26f
            setTextColor(0xFF171717.toInt())
            gravity = Gravity.CENTER
        }
        root.addView(title, matchWidth())

        val intro = TextView(this).apply {
            text = "Select the photos and videos you want to back up. You review every selection before anything is transferred."
            textSize = 15f
            setTextColor(0xFF555555.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 24)
        }
        root.addView(intro, matchWidth())

        val chooseButton = Button(this).apply {
            text = "Choose photos and videos"
            textSize = 16f
            setOnClickListener { openSystemPicker() }
        }
        root.addView(chooseButton, matchWidth())

        summary = TextView(this).apply {
            text = "No files selected."
            textSize = 15f
            setTextColor(0xFF222222.toInt())
            setPadding(4, 20, 4, 8)
        }
        root.addView(summary, matchWidth())

        fileList = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF555555.toInt())
            setPadding(4, 4, 4, 20)
        }
        root.addView(fileList, matchWidth())

        val clearButton = Button(this).apply {
            text = "Clear selection"
            setOnClickListener {
                selectedFiles.clear()
                renderSelection()
            }
        }
        root.addView(clearButton, matchWidth())

        val notice = TextView(this).apply {
            text = "Privacy: Android's system file picker gives access only to files you select. This build does not upload anything. Transfer will require a separate review and confirmation step."
            textSize = 12f
            setTextColor(0xFF777777.toInt())
            setPadding(4, 22, 4, 0)
        }
        root.addView(notice, matchWidth())

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun openSystemPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            startActivityForResult(intent, requestFilesCode)
        } catch (_: Exception) {
            summary.text = "The system file picker is unavailable on this device."
        }
    }

    @Deprecated("Deprecated Android result API retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != requestFilesCode || resultCode != RESULT_OK || data == null) return

        val uris = linkedSetOf<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) {
                clip.getItemAt(index).uri?.let { uris.add(it) }
            }
        }

        for (uri in uris) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Some document providers grant temporary access only.
            } catch (_: UnsupportedOperationException) {
                // Provider does not support persistable grants.
            }
            readFileInfo(uri)?.let { selectedFiles[uri.toString()] = it }
        }
        renderSelection()
    }

    private fun readFileInfo(uri: Uri): FileItem? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(
                OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE
            ), null, null, null)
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
        summary.text = "\${files.size} file(s) selected • \${formatSize(totalBytes)}"
        fileList.text = if (files.isEmpty()) {
            "Your selected files will appear here."
        } else {
            files.take(100).mapIndexed { index, file ->
                "\${index + 1}. \${file.name} (\${formatSize(file.size)})"
            }.joinToString("\\n") + if (files.size > 100) "\\n…and \${files.size - 100} more" else ""
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "\$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        do {
            value /= 1024.0
            unit++
        } while (value >= 1024.0 && unit < units.lastIndex)
        return String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}
