package com.syncplay.ui.drive

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.syncplay.data.remote.GoogleDriveService
import com.syncplay.databinding.ActivityDrivePickerBinding
import com.syncplay.ui.player.PlayerActivity
import com.syncplay.util.Constants
import kotlinx.coroutines.launch

class DrivePickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDrivePickerBinding
    private lateinit var driveService: GoogleDriveService
    private lateinit var adapter: DriveFileAdapter

    private var roomId: String = ""
    private var isHost: Boolean = false
    private var userId: String = ""
    private var userName: String = ""
    private var photoUrl: String? = null
    private var roomType: String = ""
    private var isUpdateMode: Boolean = false
    private var allFiles: List<com.syncplay.data.remote.GoogleDriveService.DriveFile> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDrivePickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        roomId = intent.getStringExtra(Constants.EXTRA_ROOM_ID).orEmpty()
        isHost = intent.getBooleanExtra(Constants.EXTRA_IS_HOST, false)
        userId = intent.getStringExtra(Constants.EXTRA_USER_ID).orEmpty()
        userName = intent.getStringExtra(Constants.EXTRA_USER_NAME).orEmpty()
        photoUrl = intent.getStringExtra(Constants.EXTRA_PHOTO_URL)
        roomType = intent.getStringExtra(Constants.EXTRA_ROOM_TYPE).orEmpty()
        isUpdateMode = intent.getBooleanExtra("EXTRA_UPDATE_MODE", false)

        driveService = GoogleDriveService(this)
        setupRecyclerView()
        setupSearch()
        loadDriveFiles()
        binding.roomIdDisplay.text = "ID: $roomId"
        
        listenForVideoSelection()
    }

    private fun listenForVideoSelection() {
        if (isUpdateMode) return

        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                val repository = com.syncplay.data.repository.RepositoryProvider.current
                repository.observeRoomInfo(roomId).collect { info ->
                    if (info != null && !info.currentDriveFileId.isNullOrEmpty()) {
                        val intent = Intent(this@DrivePickerActivity, PlayerActivity::class.java).apply {
                            putExtra(Constants.EXTRA_ROOM_ID, roomId)
                            putExtra(Constants.EXTRA_IS_HOST, isHost)
                            putExtra(Constants.EXTRA_USER_ID, userId)
                            putExtra(Constants.EXTRA_USER_NAME, userName)
                            putExtra(Constants.EXTRA_PHOTO_URL, photoUrl)
                            putExtra(Constants.EXTRA_DRIVE_FILE_ID, info.currentDriveFileId)
                            putExtra(Constants.EXTRA_ROOM_TYPE, Constants.ROOM_TYPE_DRIVE)
                            putExtra("EXTRA_VIDEO_LABEL", info.currentVideoLabel)
                        }
                        startActivity(intent)
                        finish()
                    }
                }
            }
        }
    }

    private fun setupSearch() {
        binding.searchEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterFiles(s.toString())
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
    }

    private fun filterFiles(query: String) {
        if (query.isBlank()) {
            adapter.files = allFiles
        } else {
            adapter.files = allFiles.filter { it.name.contains(query, ignoreCase = true) }
        }
    }

    private fun setupRecyclerView() {
        adapter = DriveFileAdapter { file ->
            updateRoomVideo(file)
        }
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
    }

    private fun updateRoomVideo(file: com.syncplay.data.remote.GoogleDriveService.DriveFile) {
        lifecycleScope.launch {
            val repository = com.syncplay.data.repository.RepositoryProvider.current
            try {
                repository.updateSpecificRoomVideo(roomId, file.id, file.name)
                if (isUpdateMode) {
                    finish()
                }
            } catch (e: Exception) {
                Toast.makeText(this@DrivePickerActivity, "Error updating video: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadDriveFiles() {
        binding.progressBar.visibility = View.VISIBLE
        binding.errorText.visibility = View.GONE

        lifecycleScope.launch {
            val files = driveService.listVideos()
            binding.progressBar.visibility = View.GONE
            allFiles = files
            
            if (files.isEmpty()) {
                binding.errorText.visibility = View.VISIBLE
            } else {
                adapter.files = files
            }
        }
    }
}
