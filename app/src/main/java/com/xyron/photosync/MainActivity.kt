package com.xyron.photosync

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity(), LocationListener {
    private lateinit var locationManager: LocationManager
    private lateinit var galleryStatus: TextView
    private lateinit var locationStatus: TextView
    private lateinit var locationButton: Button

    private val mediaRequestCode = 101
    private val locationRequestCode = 102
    private val mediaPermissions: Array<String>
        get() = if (android.os.Build.VERSION.SDK_INT >= 34) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
        } else if (android.os.Build.VERSION.SDK_INT >= 33) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 42, 28, 28)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        val title = TextView(this).apply {
            text = "XYRON PhotoSync"
            textSize = 26f
            setTextColor(0xFF171717.toInt())
            gravity = Gravity.CENTER
        }
        root.addView(title, matchWidth())

        val subtitle = TextView(this).apply {
            text = "Choose what this device shares. Nothing is uploaded in this prototype."
            textSize = 14f
            setTextColor(0xFF666666.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 28)
        }
        root.addView(subtitle, matchWidth())

        val galleryButton = Button(this).apply {
            text = "Gallery"
            textSize = 18f
            setOnClickListener { requestGalleryAccess() }
        }
        root.addView(galleryButton, matchWidth())

        galleryStatus = TextView(this).apply {
            text = "Photos and videos have not been scanned."
            textSize = 14f
            setTextColor(0xFF444444.toInt())
            setPadding(4, 12, 4, 28)
        }
        root.addView(galleryStatus, matchWidth())

        val locationTitle = TextView(this).apply {
            text = "Location sharing"
            textSize = 19f
            setTextColor(0xFF171717.toInt())
        }
        root.addView(locationTitle, matchWidth())

        locationStatus = TextView(this).apply {
            text = "Off. Location is not being accessed."
            textSize = 14f
            setTextColor(0xFF555555.toInt())
            setPadding(4, 10, 4, 12)
        }
        root.addView(locationStatus, matchWidth())

        locationButton = Button(this).apply {
            text = "Enable location"
            setOnClickListener { enableLocation() }
        }
        root.addView(locationButton, matchWidth())

        val note = TextView(this).apply {
            text = "Location updates are visible while this screen is open. They are not sent to Telegram yet; a secure backend and device pairing must be configured first. You can stop location access at any time."
            textSize = 12f
            setTextColor(0xFF777777.toInt())
            setPadding(4, 14, 4, 0)
        }
        root.addView(note, matchWidth())

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun requestGalleryAccess() {
        val missing = mediaPermissions.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), mediaRequestCode)
        } else {
            scanGallery()
        }
    }

    private fun scanGallery() {
        val images = countMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val videos = countMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        galleryStatus.text = "Found $images accessible photos and $videos accessible videos on this device. Nothing has been uploaded."
    }

    private fun countMedia(uri: android.net.Uri): Int {
        return try {
            contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null
            )?.use { cursor -> cursor.count } ?: 0
        } catch (_: SecurityException) {
            0
        }
    }

    private fun enableLocation() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                locationRequestCode
            )
            return
        }
        startLocationUpdates()
    }

    private fun startLocationUpdates() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val provider = if (fine && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            LocationManager.GPS_PROVIDER
        } else {
            LocationManager.NETWORK_PROVIDER
        }
        try {
            locationManager.requestLocationUpdates(provider, 15000L, 10f, this)
            locationButton.text = "Stop location sharing"
            locationButton.setOnClickListener { stopLocationUpdates() }
            locationStatus.text = "Location permission granted. Waiting for a location update…"
            val last = locationManager.getLastKnownLocation(provider)
            if (last != null) onLocationChanged(last)
        } catch (_: SecurityException) {
            locationStatus.text = "Location permission is unavailable. Check Android app settings."
        } catch (_: Exception) {
            locationStatus.text = "Could not start location updates. Check that location services are enabled."
        }
    }

    private fun stopLocationUpdates() {
        locationManager.removeUpdates(this)
        locationButton.text = "Enable location"
        locationButton.setOnClickListener { enableLocation() }
        locationStatus.text = "Off. Location updates have stopped."
    }

    override fun onLocationChanged(location: Location) {
        locationStatus.text = String.format(
            Locale.US,
            "Location access is active on this device.\nLatitude: %.6f\nLongitude: %.6f\nAccuracy: %.0f m\n\nNot transmitted to a server in this prototype.",
            location.latitude,
            location.longitude,
            location.accuracy
        )
    }

    @Deprecated("Deprecated by Android; retained for compatibility")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) {
        runOnUiThread {
            locationStatus.text = "Location provider disabled. Turn on device location to continue."
        }
    }

    override fun onPause() {
        super.onPause()
        locationManager.removeUpdates(this)
        if (::locationButton.isInitialized && locationButton.text == "Stop location sharing") {
            locationButton.text = "Enable location"
            locationButton.setOnClickListener { enableLocation() }
            locationStatus.text = "Paused because the app is no longer in the foreground."
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == mediaRequestCode) {
            scanGallery()
        } else if (requestCode == locationRequestCode) {
            val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
            if (granted) startLocationUpdates()
            else Toast.makeText(this, "Location permission was not granted.", Toast.LENGTH_SHORT).show()
        }
    }
}
