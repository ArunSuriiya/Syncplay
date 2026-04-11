package com.syncplay.ui.ott

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.syncplay.databinding.ActivityOttPickerBinding
import com.syncplay.ui.auth.ProfileManager
import com.syncplay.util.Constants
import com.syncplay.service.OttSyncService
import com.syncplay.service.SyncNotificationListenerService

class OttPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOttPickerBinding
    private var roomId: String = ""
    private var userId: String = ""
    private var isHost: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOttPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        roomId = intent.getStringExtra(Constants.EXTRA_ROOM_ID).orEmpty()
        userId = intent.getStringExtra(Constants.EXTRA_USER_ID).orEmpty()
        isHost = intent.getBooleanExtra(Constants.EXTRA_IS_HOST, false)

        binding.roomIdDisplay.text = "ROOM: $roomId"
        
        if (!isHost) {
            binding.statusText.text = "Joined Room $roomId. Pick a platform!"
        }

        ProfileManager.setupProfileHeader(this, binding.profileHeader.profileAvatar)

        setupPlatformClicks()
        requestNotificationPermission()
        checkNotificationAccess()
    }

    private fun checkNotificationAccess() {
        val enabled = isNotificationServiceEnabled()
        android.util.Log.d("SyncPlay", "Notification Access enabled: $enabled")
        if (!enabled) {
            showNotificationAccessDialog()
        }
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val cn = ComponentName(this, SyncNotificationListenerService::class.java)
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        val enabled = flat != null && flat.contains(cn.flattenToString())
        android.util.Log.d("SyncPlay", "Notification Listener service ($cn) enabled: $enabled")
        return enabled
    }

    private fun showNotificationAccessDialog() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Auto-Sync Required")
            .setMessage("To automatically sync JioHotstar/Netflix, please grant 'Notification Access' to SyncPlay.\n\nIf the setting is greyed out, go to App Info -> ⋮ -> Allow restricted settings first.")
            .setPositiveButton("Enable") { _, _ ->
                startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            }
            .setNegativeButton("Manual Only", null)
            .show()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (!isGranted) {
            Toast.makeText(this, "Notifications recommended for sync tracking", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupPlatformClicks() {
        binding.cardNetflix.setOnClickListener { launchPlatform(Constants.OTT_NETFLIX, "com.netflix.mediaclient") }
        binding.cardPrime.setOnClickListener { launchPlatform(Constants.OTT_PRIME, "com.amazon.avod.thirdpartyclient") }
        binding.cardHotstar.setOnClickListener { launchPlatform(Constants.OTT_HOTSTAR, "in.startv.hotstar") }
    }

    private fun launchPlatform(platform: String, packageName: String) {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${this.packageName}")
            )
            overlayPermissionLauncher.launch(intent)
            Toast.makeText(this, "Enable 'Display over other apps'. If greyed out, go to App Info -> ⋮ -> Allow restricted settings.", Toast.LENGTH_LONG).show()
            return
        }

        // Potential package names for the platform
        val packageNames = if (platform == Constants.OTT_HOTSTAR) {
            listOf("in.startv.hotstar", "com.hotstar")
        } else {
            listOf(packageName)
        }

        var launchIntent: Intent? = null
        for (pkg in packageNames) {
            launchIntent = packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) break
        }

        // Start Sync Service
        val serviceIntent = Intent(this, OttSyncService::class.java).apply {
            putExtra(Constants.EXTRA_ROOM_ID, roomId)
            putExtra(Constants.EXTRA_USER_ID, userId)
            putExtra(Constants.EXTRA_IS_HOST, isHost)
            putExtra(Constants.EXTRA_OTT_PLATFORM, platform)
        }
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        // Launch External App or Browser
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            val webUrl = when(platform) {
                Constants.OTT_NETFLIX -> "https://www.netflix.com"
                Constants.OTT_PRIME -> "https://www.amazon.com/video"
                Constants.OTT_HOTSTAR -> "https://www.hotstar.com"
                else -> ""
            }
            if (webUrl.isNotEmpty()) {
                Toast.makeText(this, "$platform app not found. Using browser...", Toast.LENGTH_LONG).show()
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
            } else {
                Toast.makeText(this, "App not installed: $platform", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Permission granted! Select platform again.", Toast.LENGTH_SHORT).show()
        }
    }
}
