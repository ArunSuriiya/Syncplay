package com.syncplay.ui.filepicker

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.syncplay.ui.auth.ProfileManager
import com.syncplay.databinding.ActivityFilePickerBinding
import com.syncplay.ui.player.PlayerActivity
import com.syncplay.util.Constants

class FilePickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFilePickerBinding
    private lateinit var adapter: FilePickerAdapter

    private var roomId: String = ""
    private var isHost: Boolean = false
    private var userId: String = ""
    private var userName: String = ""
    private var photoUrl: String? = null

    // State
    private var allVideos = mutableListOf<FileItem.Video>()
    private var allFolders = mutableMapOf<String, MutableList<FileItem.Video>>() // bucketId -> videos
    private var folderNames = mutableMapOf<String, String>() // bucketId -> folderName
    
    private var currentBucketId: String? = null
    private var currentSearchQuery: String = ""

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            val granted = permissions.entries.all { it.value }
            if (granted) {
                loadMedia()
            } else {
                Toast.makeText(this, "Permission required to scan local videos", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFilePickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Initialize Global Profile Header
        ProfileManager.setupProfileHeader(this, binding.profileHeader.profileAvatar)

        roomId = intent.getStringExtra(Constants.EXTRA_ROOM_ID).orEmpty()
        isHost = intent.getBooleanExtra(Constants.EXTRA_IS_HOST, false)
        userId = intent.getStringExtra(Constants.EXTRA_USER_ID).orEmpty()
        userName = intent.getStringExtra(Constants.EXTRA_USER_NAME) ?: "User"
        photoUrl = intent.getStringExtra(Constants.EXTRA_PHOTO_URL)

        binding.roomIdDisplay.text = roomId
        binding.copyButton.setOnClickListener {
            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = android.content.ClipData.newPlainText("Room ID", roomId)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "Room ID copied", Toast.LENGTH_SHORT).show()
        }

        setupRecyclerView()
        setupSearch()
        checkPermissionsAndLoad()
    }

    private fun setupRecyclerView() {
        var isSelectingVideo = false
        adapter = FilePickerAdapter(
            onFolderClick = { folder ->
                currentBucketId = folder.bucketId
                binding.titleText.text = folder.name
                binding.searchInput.text?.clear()
                updateList()
            },
            onVideoClick = { video ->
                if (isSelectingVideo) return@FilePickerAdapter
                isSelectingVideo = true

                // Launch PlayerActivity
                val intent = Intent(this, PlayerActivity::class.java).apply {
                    putExtra(Constants.EXTRA_ROOM_ID, roomId)
                    putExtra(Constants.EXTRA_IS_HOST, isHost)
                    putExtra(Constants.EXTRA_USER_ID, userId)
                    putExtra(Constants.EXTRA_USER_NAME, userName)
                    putExtra(Constants.EXTRA_PHOTO_URL, photoUrl)
                    putExtra("EXTRA_VIDEO_URI", video.uri.toString())
                }
                startActivity(intent)
                finish()
            }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
    }

    private fun setupSearch() {
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentSearchQuery = s?.toString()?.trim() ?: ""
                updateList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun checkPermissionsAndLoad() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        val notGranted = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (notGranted.isEmpty()) {
            loadMedia()
        } else {
            requestPermissionLauncher.launch(notGranted.toTypedArray())
        }
    }

    private fun loadMedia() {
        allVideos.clear()
        allFolders.clear()
        folderNames.clear()

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME
        )
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
            val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "Unknown"
                val size = cursor.getLong(sizeCol)
                val bucketId = cursor.getString(bucketIdCol)
                val bucketName = cursor.getString(bucketNameCol) ?: "Unknown Folder"

                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                val video = FileItem.Video(name, size, uri)
                
                allVideos.add(video)
                allFolders.getOrPut(bucketId) { mutableListOf() }.add(video)
                folderNames[bucketId] = bucketName
            }
        }

        updateList()
    }

    private fun updateList() {
        val displayItems = mutableListOf<FileItem>()

        if (currentSearchQuery.isNotEmpty()) {
            // Global file search
            for (video in allVideos) {
                if (video.name.contains(currentSearchQuery, ignoreCase = true)) {
                    displayItems.add(video)
                }
            }
        } else if (currentBucketId == null) {
            // Show folders
            for ((bucketId, videos) in allFolders) {
                val folderName = folderNames[bucketId] ?: "Folder"
                displayItems.add(FileItem.Folder(folderName, videos.size, bucketId))
            }
        } else {
            // Show videos in specific folder
            val videosInFolder = allFolders[currentBucketId] ?: emptyList()
            displayItems.addAll(videosInFolder)
        }

        adapter.items = displayItems
    }

    override fun onBackPressed() {
        if (currentBucketId != null) {
            currentBucketId = null
            binding.titleText.text = "Please choose a file"
            binding.searchInput.text?.clear()
            updateList()
        } else {
            super.onBackPressed()
        }
    }
}
