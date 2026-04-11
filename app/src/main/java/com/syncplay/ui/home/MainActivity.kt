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
        binding.createRoomButton.setOnClickListener {
            val userId = saveProfile()
            val isDriveMode = binding.modeToggleGroup.checkedButtonId == R.id.driveModeButton
            val isOttMode = binding.modeToggleGroup.checkedButtonId == R.id.ottModeButton
            
            val roomType = when {
                isDriveMode -> Constants.ROOM_TYPE_DRIVE
                isOttMode -> Constants.ROOM_TYPE_OTT
                else -> Constants.ROOM_TYPE_LOCAL
            }

            viewModel.createRoom(userId, roomType) { roomId ->
                openPlayer(roomId = roomId, isHost = true, userId = userId, roomType = roomType)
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
                viewModel.joinRoom(roomInput) { info ->
                    // Callback continues here if success
                    // 1. Sync the UI toggle
                    // 1. Sync the UI toggle
                    when (info.roomType) {
                        Constants.ROOM_TYPE_DRIVE -> binding.modeToggleGroup.check(R.id.driveModeButton)
                        Constants.ROOM_TYPE_OTT -> binding.modeToggleGroup.check(R.id.ottModeButton)
                        else -> binding.modeToggleGroup.check(R.id.localModeButton)
                    }

                    // 2. Smart routing
                    if (info.roomType == Constants.ROOM_TYPE_DRIVE) {
                        val name = binding.displayNameInput.text.toString()
                        if (!info.currentDriveFileId.isNullOrEmpty()) {
                            // Video already selected -> Jump straight to player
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
                            // No video selected -> Go to Drive picker to wait or select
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
                        // OTT room -> OTT selection
                        openPlayer(roomId = info.roomId, isHost = false, userId = userId, roomType = Constants.ROOM_TYPE_OTT)
                    } else {
                        // Local room -> File picker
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
                    putExtra(Constants.EXTRA_ROOM_TYPE, Constants.ROOM_TYPE_LOCAL)
                }
            }
        }
        startActivity(intent)
    }
}
