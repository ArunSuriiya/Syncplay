package com.syncplay.ui.home

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.text.HtmlCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.syncplay.R
import com.syncplay.databinding.ActivityMainBinding
import com.syncplay.ui.player.PlayerActivity
import com.syncplay.util.Constants
import com.syncplay.util.IdGenerator
import kotlinx.coroutines.launch

import coil.load
import com.google.firebase.auth.FirebaseAuth
import android.content.Context
import androidx.activity.result.contract.ActivityResultContracts
import com.syncplay.ui.auth.ProfileManager
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: HomeViewModel by viewModels()

    private var selectedAvatarUri: String? = null
    private var isJoining = false
    private var pendingOfflineAction: (() -> Unit)? = null

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (allGranted) {
            pendingOfflineAction?.invoke()
        } else {
            Toast.makeText(this, "Permissions required for offline sync", Toast.LENGTH_SHORT).show()
        }
        pendingOfflineAction = null
    }

    private fun checkNearbyPermissionsAndRun(action: () -> Unit) {
        val requiredPermissions = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            arrayOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_ADVERTISE,
                android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.NEARBY_WIFI_DEVICES,
                android.Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
        
        val missingPermissions = requiredPermissions.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(this, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        
        if (missingPermissions.isEmpty()) {
            action()
        } else {
            pendingOfflineAction = action
            requestPermissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        val auth = FirebaseAuth.getInstance()
        val currentUser = auth.currentUser
        if (currentUser == null) {
            startActivity(Intent(this, com.syncplay.ui.auth.LoginActivity::class.java))
            finish()
            return
        }

        // Verify Drive Scope - force re-login if missing full Drive access
        val account = GoogleSignIn.getLastSignedInAccount(this)
        val driveScope = Scope("https://www.googleapis.com/auth/drive")
        if (account != null && !GoogleSignIn.hasPermissions(account, driveScope)) {
            auth.signOut()
            GoogleSignIn.getClient(this, GoogleSignInOptions.DEFAULT_SIGN_IN).signOut()
            startActivity(Intent(this, com.syncplay.ui.auth.LoginActivity::class.java))
            finish()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Initialize Global Profile Header
        ProfileManager.setupProfileHeader(this, binding.profileHeader.profileAvatar)

        val prefs = getSharedPreferences("SyncPlayPrefs", Context.MODE_PRIVATE)
        val savedName = prefs.getString("PREF_DISPLAY_NAME", "")
        if (savedName.isNullOrEmpty()) {
            binding.displayNameInput.setText(currentUser.displayName ?: "")
        } else {
            binding.displayNameInput.setText(savedName)
        }
        
        selectedAvatarUri = prefs.getString("PREF_AVATAR_URI", null)
        if (selectedAvatarUri == null && currentUser.photoUrl != null) {
            selectedAvatarUri = currentUser.photoUrl.toString()
        }



        binding.tipText.text = HtmlCompat.fromHtml(
            getString(
                R.string.home_tip_html,
                "#FB5310",
                getString(R.string.home_tip_plain)
            ),
            HtmlCompat.FROM_HTML_MODE_LEGACY
        )

        bindClicks()
        observeState()

        binding.roomIdInput.filters = arrayOf(android.text.InputFilter.AllCaps())
    }

    private fun saveProfile(): String {
        var name = binding.displayNameInput.text.toString().trim()
        if (name.isEmpty()) {
            // Auto-generate a name instead of blocking the user
            name = "User${(1000..9999).random()}"
            binding.displayNameInput.setText(name)
        }
        val prefs = getSharedPreferences("SyncPlayPrefs", Context.MODE_PRIVATE)
        var userId = prefs.getString("PREF_USER_ID", null)
        if (userId == null) {
            userId = IdGenerator.userId()
        }
        
        prefs.edit()
            .putString("PREF_DISPLAY_NAME", name)
            .putString("PREF_AVATAR_URI", selectedAvatarUri)
            .putString("PREF_USER_ID", userId)
            .apply()
        return userId ?: ""
    }

    private fun bindClicks() {
        binding.connectionToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val isOffline = checkedId == R.id.offlineConnectionButton
                binding.driveModeButton.visibility = if (isOffline) android.view.View.GONE else android.view.View.VISIBLE
                binding.ottModeButton.visibility = if (isOffline) android.view.View.GONE else android.view.View.VISIBLE
                if (isOffline) {
                    binding.modeToggleGroup.check(R.id.localModeButton)
                    binding.joinRoomContainer.visibility = android.view.View.GONE
                    binding.scanNearbyButton.visibility = android.view.View.VISIBLE
                } else {
                    binding.joinRoomContainer.visibility = android.view.View.VISIBLE
                    binding.scanNearbyButton.visibility = android.view.View.GONE
                }
            }
        }

        binding.createRoomButton.setOnClickListener {
            val userId = saveProfile()
            val isOfflineMode = binding.connectionToggleGroup.checkedButtonId == R.id.offlineConnectionButton
            val isDriveMode = !isOfflineMode && binding.modeToggleGroup.checkedButtonId == R.id.driveModeButton
            val isOttMode = !isOfflineMode && binding.modeToggleGroup.checkedButtonId == R.id.ottModeButton
            
            val roomType = when {
                isDriveMode -> Constants.ROOM_TYPE_DRIVE
                isOttMode -> Constants.ROOM_TYPE_OTT
                isOfflineMode -> Constants.ROOM_TYPE_OFFLINE
                else -> Constants.ROOM_TYPE_LOCAL
            }

            if (isOfflineMode) {
                checkNearbyPermissionsAndRun {
                    // Quick hack for now: generate a local offline room ID
                    val roomId = String.format("%06d", (0..999999).random())
                    com.syncplay.data.repository.RepositoryProvider.current = com.syncplay.data.repository.NearbyRoomRepository(this@MainActivity)
                    lifecycleScope.launch {
                        com.syncplay.data.repository.RepositoryProvider.current.createRoom(roomId, userId, roomType)
                        openPlayer(roomId = roomId, isHost = true, userId = userId, roomType = roomType)
                    }
                }
            } else {
                com.syncplay.data.repository.RepositoryProvider.switchToOnline()
                viewModel.createRoom(userId, roomType) { roomId ->
                    openPlayer(roomId = roomId, isHost = true, userId = userId, roomType = roomType)
                }
            }
        }

        binding.scanNearbyButton.setOnClickListener {
            if (isJoining) return@setOnClickListener
            val userId = saveProfile()
            isJoining = true
            checkNearbyPermissionsAndRun {
                com.syncplay.data.repository.RepositoryProvider.current = com.syncplay.data.repository.NearbyRoomRepository(this@MainActivity)
                showScannerBottomSheet(userId)
                isJoining = false
            }
        }

        binding.joinRoomButton.setOnClickListener {
            if (isJoining) return@setOnClickListener
            
            val userId = saveProfile()

            val roomInput = binding.roomIdInput.text.toString().trim().uppercase()
            
            // VALIDATION: Only letters OR only numbers
            val isOnlyLetters = roomInput.matches(Regex("^[A-Z]+$"))
            val isOnlyNumbers = roomInput.matches(Regex("^[0-9]+$"))
            
            if (!isOnlyLetters && !isOnlyNumbers) {
                Toast.makeText(this, "Room ID must be all letters or all numbers!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (roomInput.length == 6) {
                isJoining = true
                com.syncplay.data.repository.RepositoryProvider.switchToOnline()
                viewModel.joinRoom(roomInput) { info ->
                    when (info.roomType) {
                        Constants.ROOM_TYPE_DRIVE -> {
                            binding.connectionToggleGroup.check(R.id.onlineConnectionButton)
                            binding.modeToggleGroup.check(R.id.driveModeButton)
                        }
                        Constants.ROOM_TYPE_OTT -> {
                            binding.connectionToggleGroup.check(R.id.onlineConnectionButton)
                            binding.modeToggleGroup.check(R.id.ottModeButton)
                        }
                        Constants.ROOM_TYPE_OFFLINE -> {
                            binding.connectionToggleGroup.check(R.id.offlineConnectionButton)
                            binding.modeToggleGroup.check(R.id.localModeButton)
                        }
                        else -> {
                            binding.connectionToggleGroup.check(R.id.onlineConnectionButton)
                            binding.modeToggleGroup.check(R.id.localModeButton)
                        }
                    }

                    if (info.roomType == Constants.ROOM_TYPE_DRIVE) {
                        val name = binding.displayNameInput.text.toString()
                        if (!info.currentDriveFileId.isNullOrEmpty()) {
                            val intent = Intent(this, com.syncplay.ui.player.PlayerActivity::class.java).apply {
                                putExtra(Constants.EXTRA_ROOM_ID, info.roomId)
                                putExtra(Constants.EXTRA_IS_HOST, false)
                                putExtra(Constants.EXTRA_USER_ID, userId)
                                putExtra(Constants.EXTRA_USER_NAME, name)
                                putExtra(Constants.EXTRA_PHOTO_URL, selectedAvatarUri)
                                putExtra(Constants.EXTRA_DRIVE_FILE_ID, info.currentDriveFileId)
                                putExtra(Constants.EXTRA_ROOM_TYPE, Constants.ROOM_TYPE_DRIVE)
                            }
                            startActivity(intent)
                        } else {
                            val intent = Intent(this, com.syncplay.ui.drive.DrivePickerActivity::class.java).apply {
                                putExtra(Constants.EXTRA_ROOM_ID, info.roomId)
                                putExtra(Constants.EXTRA_IS_HOST, false)
                                putExtra(Constants.EXTRA_USER_ID, userId)
                                putExtra(Constants.EXTRA_USER_NAME, name)
                                putExtra(Constants.EXTRA_PHOTO_URL, selectedAvatarUri)
                                putExtra(Constants.EXTRA_ROOM_TYPE, Constants.ROOM_TYPE_DRIVE)
                            }
                            startActivity(intent)
                        }
                    } else if (info.roomType == Constants.ROOM_TYPE_OTT) {
                        openPlayer(roomId = info.roomId, isHost = false, userId = userId, roomType = Constants.ROOM_TYPE_OTT)
                    } else {
                        openPlayer(roomId = info.roomId, isHost = false, userId = userId, roomType = Constants.ROOM_TYPE_LOCAL)
                    }
                }
            } else {
                Toast.makeText(this, "Please enter a 6-digit Room ID", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.progressBar.visibility =
                        if (state.isLoading) android.view.View.VISIBLE else android.view.View.GONE

                    if (!state.isLoading) {
                        isJoining = false
                    }

                    state.errorMessage?.let {
                        Toast.makeText(this@MainActivity, it, Toast.LENGTH_SHORT).show()
                        viewModel.clearError()
                    }
                }
            }
        }
    }

    private fun showScannerBottomSheet(userId: String) {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.layout_nearby_scanner, null)
        dialog.setContentView(view)

        val recyclerView = view.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.devicesRecyclerView)
        recyclerView.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        val adapter = com.syncplay.ui.scanner.NearbyScannerAdapter { endpoint ->
            dialog.dismiss()
            val repo = com.syncplay.data.repository.RepositoryProvider.current as? com.syncplay.data.repository.NearbyRoomRepository
            repo?.stopScanning()
            // We use endpoint.id as the "roomId" to trigger the connection
            openPlayer(roomId = endpoint.id, isHost = false, userId = userId, roomType = Constants.ROOM_TYPE_OFFLINE)
        }
        recyclerView.adapter = adapter

        val repo = com.syncplay.data.repository.RepositoryProvider.current as? com.syncplay.data.repository.NearbyRoomRepository
        
        dialog.setOnDismissListener {
            repo?.stopScanning()
        }

        lifecycleScope.launch {
            repo?.discoveredEndpointsFlow?.collect { endpoints ->
                adapter.submitList(endpoints)
            }
        }

        repo?.startScanning()
        dialog.show()
    }

    private fun openPlayer(roomId: String, isHost: Boolean, userId: String, roomType: String? = null) {
        val prefs = getSharedPreferences("SyncPlayPrefs", Context.MODE_PRIVATE)
        val name = prefs.getString("PREF_DISPLAY_NAME", "User") ?: "User"
        
        val intent = when (roomType) {
            Constants.ROOM_TYPE_DRIVE -> {
                Intent(this, com.syncplay.ui.drive.DrivePickerActivity::class.java).apply {
                    putExtra(Constants.EXTRA_ROOM_ID, roomId)
                    putExtra(Constants.EXTRA_IS_HOST, isHost)
                    putExtra(Constants.EXTRA_USER_ID, userId)
                    putExtra(Constants.EXTRA_USER_NAME, name)
                    putExtra(Constants.EXTRA_PHOTO_URL, selectedAvatarUri)
                    putExtra(Constants.EXTRA_ROOM_TYPE, Constants.ROOM_TYPE_DRIVE)
                }
            }
            Constants.ROOM_TYPE_OTT -> {
                Intent(this, com.syncplay.ui.ott.OttPickerActivity::class.java).apply {
                    putExtra(Constants.EXTRA_ROOM_ID, roomId)
                    putExtra(Constants.EXTRA_IS_HOST, isHost)
                    putExtra(Constants.EXTRA_USER_ID, userId)
                    putExtra(Constants.EXTRA_USER_NAME, name)
                    putExtra(Constants.EXTRA_PHOTO_URL, selectedAvatarUri)
                    putExtra(Constants.EXTRA_ROOM_TYPE, Constants.ROOM_TYPE_OTT)
                }
            }
            else -> {
                Intent(this, com.syncplay.ui.filepicker.FilePickerActivity::class.java).apply {
                    putExtra(Constants.EXTRA_ROOM_ID, roomId)
                    putExtra(Constants.EXTRA_IS_HOST, isHost)
                    putExtra(Constants.EXTRA_USER_ID, userId)
                    putExtra(Constants.EXTRA_USER_NAME, name)
                    putExtra(Constants.EXTRA_PHOTO_URL, selectedAvatarUri)
                    putExtra(Constants.EXTRA_ROOM_TYPE, roomType ?: Constants.ROOM_TYPE_LOCAL)
                }
            }
        }
        startActivity(intent)
    }
}
