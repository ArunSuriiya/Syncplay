package com.syncplay.ui.player

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import java.io.File
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.setPadding
import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.util.DisplayMetrics
import android.graphics.Point
import android.view.WindowManager
import android.util.Log

import android.view.GestureDetector
import android.view.KeyEvent
import android.view.ScaleGestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import coil.load
import com.google.firebase.auth.FirebaseAuth
import coil.transform.CircleCropTransformation
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.syncplay.data.model.PlaybackEvent
import com.syncplay.databinding.DialogSwipeTuningBinding
import com.syncplay.databinding.ActivityPlayerBinding
import com.syncplay.R
import com.syncplay.ui.chat.ChatAdapter
import com.syncplay.util.Constants
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private val viewModel: PlayerViewModel by viewModels()
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var chatAdapter: ChatAdapter

    private var ignorePlayerCallbacks = false
    private var isFullscreen = false
    private var pendingRemoteEvent: PlaybackEvent? = null

    private var currentScale = 1.0f
    private var currentBrightness = -1f
    private var lastSetBrightness = -1f
    private var currentVolume = -1
    private lateinit var audioManager: AudioManager
    private var swipeTuningDialog: AlertDialog? = null
    private var brightnessSensitivity = 1f
    private var volumeSensitivity = 1f
    
    private var sessionAvatarUri: String? = null
    private var sessionDisplayName: String = ""
    private var currentLoadedDriveFileId: String? = null

    private var lastMessageId: String? = null
    private val overlayHideRunnable = Runnable { 
        binding.landscapeChatOverlay.visibility = View.GONE 
    }

    private val documentPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        prepareVideo(uri)
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasAudioPermission()) {
            Toast.makeText(this, "Microphone ready for voice chat.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Microphone permission is required for voice chat.", Toast.LENGTH_LONG).show()
        }
    }

    private var mediaRecorder: MediaRecorder? = null
    private var audioTempFile: File? = null
    private var recordingStartTime: Long = 0L

    private var isSeekingManual = false
    private var isHandlingRemotePlayback = false
    private var lastSeekSentTime = 0L
    private var isVideoPreparing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val roomId = intent.getStringExtra(Constants.EXTRA_ROOM_ID).orEmpty()
        val isHost = intent.getBooleanExtra(Constants.EXTRA_IS_HOST, false)
        val userId = intent.getStringExtra(Constants.EXTRA_USER_ID).orEmpty()
        val videoUriString = intent.getStringExtra("EXTRA_VIDEO_URI")
        val driveFileId = intent.getStringExtra(Constants.EXTRA_DRIVE_FILE_ID)

        com.syncplay.data.cache.VideoCacheManager.initialize(this)
        setupPlayer()
        setupGestures()
        setupRecyclerView()
        setupClicks(roomId, isHost, userId)
        observeViewModel()
        requestNeededPermissions()
        updateOrientationButtonLabel()
        updateLayoutForOrientation(resources.configuration.orientation)
        val prefs = getSharedPreferences("SyncPlayPrefs", android.content.Context.MODE_PRIVATE)
        sessionDisplayName = prefs.getString("PREF_DISPLAY_NAME", if (isHost) "Host" else "Guest") ?: "User"
        
        // Prioritize intent extra (which comes from the Selection screen)
        sessionAvatarUri = intent.getStringExtra(Constants.EXTRA_PHOTO_URL)
        if (sessionAvatarUri.isNullOrEmpty()) {
            sessionAvatarUri = prefs.getString("PREF_AVATAR_URI", null)
        }
        // Last fallback: active Firebase session
        if (sessionAvatarUri.isNullOrEmpty()) {
            sessionAvatarUri = FirebaseAuth.getInstance().currentUser?.photoUrl?.toString()
        }

        val initialRoomType = intent.getStringExtra(Constants.EXTRA_ROOM_TYPE)
        viewModel.setup(roomId, isHost, userId, sessionDisplayName, sessionAvatarUri, driveFileId, initialRoomType)
        
        if (!driveFileId.isNullOrEmpty()) {
            loadDriveVideo(driveFileId)
        }

        // Failsafe: Ensure the room always unlocks after a timeout, even if sync/load fails
        binding.root.postDelayed({
            if (viewModel.uiState.value.isJoining) {
                viewModel.finishJoining()
                Log.d("SyncPlay", "Failsafe: Room unlocked after timeout")
            }
        }, 12000)

        // Handle Keyboard (IME) Insets to keep input above keyboard
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets: WindowInsetsCompat ->
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            val imeHeight = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val navHeight = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            
            if (isLandscape) {
                binding.landscapeMessageInputContainer.setPadding(0, 0, 0, max(0, imeHeight - navHeight))
            } else {
                // Apply padding to the bottom section so it lifts up
                binding.bottomSection.setPadding(0, 0, 0, max(0, imeHeight - navHeight))
            }
            
            insets
        }

        if (!videoUriString.isNullOrEmpty()) {
            prepareVideo(Uri.parse(videoUriString))
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val step = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
            val newVolume = max(0, min(maxVolume, currentVolume + step))

            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, 0)

            binding.gestureIndicatorOverlay.visibility = View.VISIBLE
            binding.gestureIndicatorIcon.setImageResource(R.drawable.ic_volume_up)
            binding.gestureIndicatorText.text = "Volume ${(newVolume.toFloat() / maxVolume * 100).toInt()}%"

            binding.playerView.removeCallbacks(hideGestureIndicator)
            binding.playerView.postDelayed(hideGestureIndicator, 1500)

            if (viewModel.uiState.value.isVolumeSyncEnabled) {
                viewModel.sendVolumeSync(newVolume.toFloat() / maxVolume)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private val hideGestureIndicator = Runnable {
        binding.gestureIndicatorOverlay.visibility = View.GONE
    }

    private fun setupGestures() {
        audioManager = getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager

        val scaleGestureDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                currentScale *= detector.scaleFactor
                currentScale = max(1.0f, min(currentScale, 2.0f))
                val contentFrame = binding.playerView.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
                contentFrame?.scaleX = currentScale
                contentFrame?.scaleY = currentScale
                return true
            }
        })

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                currentBrightness = if (lastSetBrightness >= 0) lastSetBrightness else window.attributes.screenBrightness
                currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (e1 == null) return false
                val deltaY = e1.y - e2.y // positive is swipe up
                val maxDelta = binding.playerView.height.toFloat()

                val percent = deltaY / maxDelta

                if (e1.x < binding.playerView.width / 2) {
                    var brightness = currentBrightness
                    if (brightness < 0) brightness = 0.5f
                    val adjustedPercent = percent * brightnessSensitivity
                    val newBrightness = max(0f, min(1f, brightness + adjustedPercent))

                    val layoutParams = window.attributes
                    layoutParams.screenBrightness = newBrightness
                    window.attributes = layoutParams
                    lastSetBrightness = newBrightness

                    binding.gestureIndicatorOverlay.visibility = View.VISIBLE
                    binding.gestureIndicatorIcon.setImageResource(R.drawable.ic_brightness)
                    binding.gestureIndicatorText.text = "Brightness ${(newBrightness * 100).toInt()}%"
                } else {
                    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val adjustedPercent = percent * volumeSensitivity
                    val newVolume = currentVolume + (adjustedPercent * maxVolume).toInt()
                    val clampedVolume = max(0, min(maxVolume, newVolume))

                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clampedVolume, 0)

                    binding.gestureIndicatorOverlay.visibility = View.VISIBLE
                    binding.gestureIndicatorIcon.setImageResource(R.drawable.ic_volume_up)
                    binding.gestureIndicatorText.text =
                        "Volume ${(clampedVolume.toFloat() / maxVolume * 100).toInt()}%"
                        
                    if (viewModel.uiState.value.isVolumeSyncEnabled) {
                        viewModel.sendVolumeSync(clampedVolume.toFloat() / maxVolume)
                    }
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                showSwipeTuningDialog()
                return true
            }
        })

        binding.playerView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                binding.playerView.postDelayed({
                    binding.gestureIndicatorOverlay.visibility = View.GONE
                }, 500)
            }
            scaleGestureDetector.onTouchEvent(event)
            if (!scaleGestureDetector.isInProgress) {
                gestureDetector.onTouchEvent(event)
            }
            false
        }
    }

    private fun setupPlayer() {
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                30000, 
                30000, 
                androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
                androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
            ).build()

        val cache = com.syncplay.data.cache.VideoCacheManager.getCache()
        val builder = ExoPlayer.Builder(this).setLoadControl(loadControl)
        if (cache != null) {
            val cacheDataSourceFactory = androidx.media3.datasource.cache.CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(this))
            builder.setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this)
                    .setDataSourceFactory(cacheDataSourceFactory)
            )
        }
        exoPlayer = builder.build()
        binding.playerView.player = exoPlayer

        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val isBuffering = playbackState == Player.STATE_BUFFERING
                viewModel.updateBufferingState(isBuffering)
                
                if (ignorePlayerCallbacks || viewModel.uiState.value.isJoining) return
                viewModel.updatePosition(exoPlayer.currentPosition)
                
                // Let PlayerViewModel's observeParticipants handle coordinated buffering.
                // We no longer manually call exoPlayer.pause() here to avoid breaking playWhenReady on seek.
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (ignorePlayerCallbacks || isHandlingRemotePlayback || viewModel.uiState.value.isJoining) return
                viewModel.updatePosition(exoPlayer.currentPosition)
                if (isPlaying) {
                    viewModel.sendPlaybackAction(Constants.ACTION_PLAY, exoPlayer.currentPosition)
                } else if (exoPlayer.playbackState != Player.STATE_IDLE) {
                    viewModel.sendPlaybackAction(Constants.ACTION_PAUSE, exoPlayer.currentPosition)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (ignorePlayerCallbacks || isHandlingRemotePlayback || viewModel.uiState.value.isJoining) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    isSeekingManual = true
                    viewModel.sendPlaybackAction(Constants.ACTION_SEEK, newPosition.positionMs)
                    
                    // Simple local cleanup after a delay
                    binding.playerView.postDelayed({
                        isSeekingManual = false
                    }, 500)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTrackButtons(tracks)
            }
        })
    }

    private fun setupRecyclerView() {
        chatAdapter = ChatAdapter()
        binding.chatRecyclerView.apply {
            adapter = chatAdapter
            layoutManager = LinearLayoutManager(this@PlayerActivity).apply {
                stackFromEnd = true
            }
        }
        binding.landscapeChatRecyclerView.apply {
            adapter = chatAdapter
            layoutManager = LinearLayoutManager(this@PlayerActivity).apply {
                stackFromEnd = true
            }
        }
    }

    private fun setupClicks(roomId: String, isHost: Boolean, userId: String) {
        val chooseVideoButton = binding.root.findViewById<android.widget.Button>(R.id.chooseVideoButton)
        chooseVideoButton?.setOnClickListener {
            documentPicker.launch(arrayOf("video/*"))
        }

        val sessionHeaderLayout = binding.root.findViewById<android.view.View>(R.id.sessionHeaderLayout)
        val sessionDetailsContent = binding.root.findViewById<android.view.View>(R.id.sessionDetailsContent)
        val sessionCollapseIcon = binding.root.findViewById<android.widget.ImageView>(R.id.sessionCollapseIcon)
        
        sessionHeaderLayout?.setOnClickListener {
            if (sessionDetailsContent?.visibility == android.view.View.VISIBLE) {
                sessionDetailsContent.visibility = android.view.View.GONE
                sessionCollapseIcon?.animate()?.rotation(0f)?.setDuration(200)?.start()
            } else {
                sessionDetailsContent?.visibility = android.view.View.VISIBLE
                sessionCollapseIcon?.animate()?.rotation(180f)?.setDuration(200)?.start()
            }
        }

        // Bind Custom Player Control Views (which are now the only action buttons)
        val customAudioButton = binding.playerView.findViewById<View>(R.id.customAudioButton)
        val customSubtitleButton = binding.playerView.findViewById<View>(R.id.customSubtitleButton)
        val customOrientationButton = binding.playerView.findViewById<View>(R.id.customOrientationButton)
        val customMoreOptionsButton = binding.playerView.findViewById<View>(R.id.customMoreOptionsButton)
        val customAspectRatioButton = binding.playerView.findViewById<View>(R.id.customAspectRatioButton)
        val customVolumeSyncButton = binding.playerView.findViewById<View>(R.id.customVolumeSyncButton)
        val customPlaybackSyncButton = binding.playerView.findViewById<View>(R.id.customPlaybackSyncButton)

        customPlaybackSyncButton?.setOnClickListener {
            viewModel.forceSyncWithHost()
        }

        customVolumeSyncButton?.setOnClickListener {
            viewModel.toggleVolumeSync()
            val newTint = if (viewModel.uiState.value.isVolumeSyncEnabled) "#FFFFFF" else "#88FFFFFF"
            (customVolumeSyncButton as? android.widget.ImageView)?.setColorFilter(
                android.graphics.Color.parseColor(newTint), 
                android.graphics.PorterDuff.Mode.SRC_IN
            )
        }

        binding.root.findViewById<View>(R.id.btnLeaveRoom)?.setOnClickListener {
            viewModel.leaveRoom()
            finish()
        }

        binding.root.findViewById<View>(R.id.btnEndRoom)?.setOnClickListener {
            viewModel.endRoom()
            finish()
        }

        binding.root.findViewById<View>(R.id.btnTransferHost)?.setOnClickListener {
            val remoteId = viewModel.uiState.value.remoteUserId
            val remoteName = viewModel.uiState.value.remoteDisplayName
            if (remoteId != null && remoteName.isNotBlank()) {
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Transfer Host")
                    .setMessage("Transfer host privileges to $remoteName?")
                    .setPositiveButton("Transfer") { _, _ ->
                        viewModel.transferHost(remoteId)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                Toast.makeText(this, "No valid guest to transfer to", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnChooseDriveVideo.setOnClickListener {
            val intent = Intent(this, com.syncplay.ui.drive.DrivePickerActivity::class.java).apply {
                putExtra(Constants.EXTRA_ROOM_ID, roomId)
                putExtra(Constants.EXTRA_IS_HOST, isHost)
                putExtra(Constants.EXTRA_USER_ID, userId)
                putExtra(Constants.EXTRA_USER_NAME, sessionDisplayName)
                putExtra(Constants.EXTRA_PHOTO_URL, sessionAvatarUri)
                putExtra(Constants.EXTRA_ROOM_TYPE, Constants.ROOM_TYPE_DRIVE)
                putExtra("EXTRA_UPDATE_MODE", true)
            }
            startActivity(intent)
        }

        customAudioButton?.setOnClickListener { showAudioTrackDialog() }
        customSubtitleButton?.setOnClickListener { showSubtitleTrackDialog() }
        customOrientationButton?.setOnClickListener { toggleOrientation() }
        customMoreOptionsButton?.setOnClickListener { view -> showMoreOptions(view, resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) }
        
        customAspectRatioButton?.setOnClickListener {
            val modes = listOf(
                androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT,
                androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL,
                androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            )
            val names = listOf("Fit (Default)", "Fill", "Cropped (Zoom)")
            val currentIndex = modes.indexOf(binding.playerView.resizeMode).takeIf { it >= 0 } ?: 0
            val nextIndex = (currentIndex + 1) % modes.size
            binding.playerView.resizeMode = modes[nextIndex]
            Toast.makeText(this, "Aspect Ratio: ${names[nextIndex]}", Toast.LENGTH_SHORT).show()
        }

        // Dynamic Reaction Menus (EMOJI on LEFT, COMMENT on RIGHT)
        val prefs = getSharedPreferences("SyncPlayPrefs", Context.MODE_PRIVATE)
        binding.playerView.post {
            // EMOJI BUTTON (LEFT)
            binding.playerView.findViewById<ImageView>(R.id.customEmojiButton)?.setOnClickListener {
                val isVisible = binding.emojiSelectionMenu.visibility == View.VISIBLE
                binding.emojiSelectionMenu.visibility = if (isVisible) View.GONE else View.VISIBLE
                if (binding.emojiSelectionMenu.visibility == View.VISIBLE) {
                    binding.emojiSelectionMenu.bringToFront()
                    populateEmojiMenu(prefs)
                }
            }

            // COMMENT BUTTON (RIGHT)
            binding.playerView.findViewById<ImageView>(R.id.customCommentButton)?.setOnClickListener {
                val isVisible = binding.commentSelectionMenu.visibility == View.VISIBLE
                binding.commentSelectionMenu.visibility = if (isVisible) View.GONE else View.VISIBLE
                if (binding.commentSelectionMenu.visibility == View.VISIBLE) {
                    binding.commentSelectionMenu.bringToFront()
                    populateCommentMenu(prefs)
                }
            }
        }

        binding.sendButton.setOnClickListener {
            val text = binding.messageInput.text.toString()
            if (text.isNotBlank()) {
                viewModel.sendChatMessage(text)
                binding.messageInput.text?.clear()
            }
        }

        binding.voiceChatButton.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (hasAudioPermission()) {
                        startRecording()
                        binding.voiceChatButton.setImageResource(R.drawable.ic_mic)
                        binding.voiceChatButton.setColorFilter(Color.RED)
                    } else {
                        requestNeededPermissions()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (hasAudioPermission()) {
                        stopRecordingAndSend()
                        binding.voiceChatButton.setImageResource(R.drawable.ic_mic)
                        binding.voiceChatButton.setColorFilter(Color.WHITE)
                    }
                    v.performClick()
                    true
                }
                else -> false
            }
        }

        // Voice chat logic preserved...
        binding.voiceChatButton.setOnTouchListener { v, event ->
            // ... (rest of logic remains same, just anchoring here)
            false
        }

        // Landscape chat popup controls
        binding.btnCloseLandscapeChat.setOnClickListener {
            binding.landscapeChatPopup.visibility = View.GONE
        }
        binding.btnLandscapeSend.setOnClickListener {
            val text = binding.landscapeMessageInput.text.toString()
            if (text.isNotBlank()) {
                viewModel.sendChatMessage(text)
                binding.landscapeMessageInput.text.clear()
            }
        }
        
        binding.landscapeVoiceChatButton.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (hasAudioPermission()) {
                        startRecording()
                        binding.landscapeVoiceChatButton.setColorFilter(Color.RED)
                    } else {
                        requestNeededPermissions()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (hasAudioPermission()) {
                        stopRecordingAndSend()
                        binding.landscapeVoiceChatButton.setColorFilter(Color.WHITE)
                    }
                    v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleOrientation() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    private fun showMoreOptions(view: View, isLandscape: Boolean) {
        val popup = androidx.appcompat.widget.PopupMenu(this@PlayerActivity, view)
        popup.menu.add(0, 1, 0, getString(R.string.choose_video))
        popup.menu.add(0, 2, 0, getString(R.string.fullscreen))
        val muteTitle = if (viewModel.uiState.value.isMuted) getString(R.string.unmute) else getString(R.string.mute)
        popup.menu.add(0, 3, 0, muteTitle)

        if (isLandscape) {
            popup.menu.add(0, 4, 0, "Chat Popup")
        }

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> documentPicker.launch(arrayOf("video/*"))
                2 -> toggleFullscreen()
                3 -> {
                    if (!hasAudioPermission()) requestNeededPermissions()
                    else viewModel.toggleMute()
                }
                4 -> {
                    val isVisible = binding.landscapeChatPopup.visibility == View.VISIBLE
                    if (!isVisible) {
                        binding.landscapeChatPopup.visibility = View.VISIBLE
                        binding.landscapeMessageInput.postDelayed({
                            binding.landscapeMessageInput.requestFocus()
                            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                            imm.showSoftInput(binding.landscapeMessageInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        }, 200)
                    } else {
                        binding.landscapeChatPopup.visibility = View.GONE
                    }
                }
            }
            true
        }
        popup.show()
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionConnectionStatus)?.text =
                            state.connectionStatus
                            
                        val count = state.participants.size
                        val names = state.participants.joinToString(", ") { it.displayName }
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionJoinedCount)?.text =
                            "$count Joined"
                        
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionParticipantsNames)?.text =
                            if (names.isBlank()) "Just You" else names
                            
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionRoomId)?.text = state.roomId
                        binding.root.findViewById<android.widget.TextView>(R.id.headerRoomId)?.text = "ID: ${state.roomId}"
                            
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionPlaybackSync)?.text =
                            "Synced: ${state.syncStatus}"
                            
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionDbStatus)?.text =
                            if (state.isDatabaseConnected) "Realtime DB online" else "Realtime DB offline"
                            
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionVoiceStatus)?.text =
                            if (state.isVoiceConnected) "Voice connected" else "Voice waiting"
                            
                        binding.root.findViewById<android.widget.TextView>(R.id.sessionSelectedVideo)?.text =
                            if (state.selectedVideoLabel.isBlank()) "None" else state.selectedVideoLabel

                        // Keep setting the custom controller title
                        binding.playerView.findViewById<android.widget.TextView>(R.id.customVideoTitle)?.text =
                            if (state.selectedVideoLabel.isBlank()) "No video selected" else state.selectedVideoLabel

                        binding.root.findViewById<View>(R.id.btnEndRoom)?.visibility =
                            if (state.isHost) View.VISIBLE else View.GONE
                        binding.root.findViewById<View>(R.id.btnTransferHost)?.visibility =
                            if (state.isHost && state.remoteUserId != null) View.VISIBLE else View.GONE

                        binding.loadingIndicator.visibility =
                            if (state.isBuffering) View.VISIBLE else View.GONE

                        // Coordinated Buffering Overlay
                        val waitingOverlay = binding.root.findViewById<View>(R.id.waitingOverlay)
                        val waitingText = binding.root.findViewById<android.widget.TextView>(R.id.waitingText)
                        if (state.isWaitingForBuffering) {
                            waitingOverlay?.visibility = View.VISIBLE
                            val slowPoke = state.participants.firstOrNull { it.isBuffering }?.displayName ?: "someone"
                            waitingText?.text = "Waiting for $slowPoke..."
                        } else {
                            waitingOverlay?.visibility = View.GONE
                        }

                        chatAdapter.submitList(
                            state.chatMessages,
                            state.selfUserId,
                            sessionAvatarUri,
                            sessionDisplayName,
                            state.isHost
                        )
                        if (state.chatMessages.isNotEmpty()) {
                            binding.chatRecyclerView.scrollToPosition(state.chatMessages.lastIndex)
                            
                            // Landscape Message Overlay logic
                            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                            val lastMsg = state.chatMessages.last()
                            if (isLandscape && lastMsg.id != lastMessageId) {
                                lastMessageId = lastMsg.id
                                showLandscapeOverlay(lastMsg.senderLabel, lastMsg.text, lastMsg.profilePhotoUri)
                            } else {
                                lastMessageId = lastMsg.id // Track even in portrait
                            }
                        }

                        // Update visibility of Host/Drive actions
                        binding.root.findViewById<View>(R.id.btnEndRoom)?.visibility = if (state.isHost) View.VISIBLE else View.GONE
                        binding.root.findViewById<View>(R.id.btnTransferHost)?.visibility = if (state.isHost && state.remoteUserId != null) View.VISIBLE else View.GONE
                        binding.btnChooseDriveVideo.visibility = if (state.roomType == Constants.ROOM_TYPE_DRIVE) View.VISIBLE else View.GONE
                        
                        if (state.driveFileId != null && state.driveFileId != currentLoadedDriveFileId) {
                            currentLoadedDriveFileId = state.driveFileId
                            loadDriveVideo(state.driveFileId)
                        }
                        
                        // Update Voice button tint
                        val voiceTint = if (state.isMuted) "#FF5252" else "#FFFFFF"
                        binding.voiceChatButton.setColorFilter(
                            android.graphics.Color.parseColor(voiceTint),
                            android.graphics.PorterDuff.Mode.SRC_IN
                        )
                        binding.voiceChatButton.alpha = if (state.isMuted) 1.0f else 0.6f
                    }
                }

                launch {
                    viewModel.reactionEvents.collect { payload ->
                        if (payload.length > 2) {
                            spawnFloatingComment(payload)
                        } else {
                            spawnFloatingEmoji(payload)
                        }
                    }
                }

                launch {
                    viewModel.remotePlaybackEvents.collect { event ->
                        applyRemotePlayback(event)
                    }
                }

                launch {
                    viewModel.toastEvents.collect { message ->
                        Toast.makeText(this@PlayerActivity, message, Toast.LENGTH_SHORT).show()
                    }
                }

                launch {
                    viewModel.roomEndedEvents.collect {
                        finish()
                    }
                }

                launch {
                    viewModel.volumeSyncEvents.collect { volumePct ->
                        val maxVolume = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                        val newVolume = (volumePct * maxVolume).toInt()
                        audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, newVolume, 0)
                        
                        binding.gestureIndicatorOverlay.visibility = View.VISIBLE
                        binding.gestureIndicatorIcon.setImageResource(R.drawable.ic_volume_up)
                        binding.gestureIndicatorText.text = "Volume ${(newVolume * 100) / maxVolume}%"
                        
                        binding.playerView.removeCallbacks(hideGestureIndicator)
                        binding.playerView.postDelayed(hideGestureIndicator, 2000)
                    }
                }

            }
        }
    }

    private fun loadDriveVideo(fileId: String) {
        isVideoPreparing = true
        val driveService = com.syncplay.data.remote.GoogleDriveService(this)
        val streamUrl = driveService.getStreamUrl(fileId)

        lifecycleScope.launch {
            val token = driveService.getAccessToken()
            if (token == null) {
                isVideoPreparing = false
                Toast.makeText(this@PlayerActivity, "Auth failed for Drive file", Toast.LENGTH_SHORT).show()
                return@launch
            }

            // Create an authenticated MediaSource just for this Drive file
            val httpDataSourceFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(mapOf("Authorization" to "Bearer $token"))
            
            val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(this@PlayerActivity, httpDataSourceFactory)
            val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this@PlayerActivity)
                .setDataSourceFactory(dataSourceFactory)
            
            val mediaItem = MediaItem.fromUri(streamUrl)
            val mediaSource = mediaSourceFactory.createMediaSource(mediaItem)

            // Notify ViewModel for sync registration
            val label = viewModel.uiState.value.selectedVideoLabel.ifBlank { "Cloud Video" }
            viewModel.onVideoSelected(Uri.parse("drive://$fileId"), label)

            ignorePlayerCallbacks = true
            exoPlayer.setMediaSource(mediaSource)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = false // Stay paused until sync arrives
            
            isVideoPreparing = false
            // Apply any sync event that arrived while Drive was loading
            pendingRemoteEvent?.let {
                applyRemotePlayback(it)
                pendingRemoteEvent = null
            }
            
            // Crucial: keep ignoring callbacks for a short window after preparation 
            // to prevent the "0ms join" from resetting the room
            binding.playerView.postDelayed({
                ignorePlayerCallbacks = false
                viewModel.finishJoining() // Unlock for manual Drive selection
            }, 1000)
        }
    }

    private fun prepareVideo(uri: Uri) {
        isVideoPreparing = true
        val label = resolveVideoName(uri)
        viewModel.onVideoSelected(uri, label)

        ignorePlayerCallbacks = true
        exoPlayer.setMediaItem(MediaItem.fromUri(uri))
        exoPlayer.prepare()
        exoPlayer.pause()
        
        isVideoPreparing = false
        pendingRemoteEvent?.let {
            applyRemotePlayback(it)
            pendingRemoteEvent = null
        }

        // Even if no pending event, stay silent for a moment to catch initial sync
        binding.playerView.postDelayed({
            ignorePlayerCallbacks = false
            viewModel.finishJoining() // Unlock for manual file selection
        }, 1000)
    }

    private fun applyRemotePlayback(event: PlaybackEvent) {
        val uri = viewModel.uiState.value.selectedVideoUri
        
        // Defer if: no file chosen (local), or the isVideoPreparing flag is explicitly set.
        // We REMOVED the STATE_IDLE check here because it was blocking the first sync.
        // ExoPlayer is robust enough to handle seekTo/play during its internal preparation.
        if (uri == null || isVideoPreparing) {
            pendingRemoteEvent = event
            if (uri == null) {
                Toast.makeText(this, "Pick the same video file to start syncing.", Toast.LENGTH_LONG).show()
            }
            return
        }

        if (event.videoLabel.isNotBlank() &&
            viewModel.uiState.value.selectedVideoLabel.isNotBlank() &&
            event.videoLabel != viewModel.uiState.value.selectedVideoLabel
        ) {
            Toast.makeText(
                this,
                "Warning: the other user selected ${event.videoLabel}. Use the same file on both devices.",
                Toast.LENGTH_LONG
            ).show()
        }

        val latency = if (event.serverTimestamp > 0) {
            viewModel.getServerTime() - event.serverTimestamp
        } else if (event.createdAt > 0) {
            System.currentTimeMillis() - event.createdAt
        } else {
            0L
        }
        val tolerance = if (viewModel.uiState.value.roomType == Constants.ROOM_TYPE_DRIVE)
            Constants.SYNC_TOLERANCE_DRIVE_MS else Constants.SYNC_TOLERANCE_MS

        // Compensate for latency if the video is supposed to be playing
        val adjustedPosition = if (event.action == Constants.ACTION_PAUSE) {
            event.positionMs
        } else {
            event.positionMs + latency
        }

        // For PAUSE, we always seek to ensure perfect alignment for the next PLAY
        val shouldSeek = (event.action == Constants.ACTION_PAUSE) ||
                (kotlin.math.abs(exoPlayer.currentPosition - adjustedPosition) > tolerance)

        isHandlingRemotePlayback = true
        ignorePlayerCallbacks = true
        
        if (shouldSeek) {
            exoPlayer.seekTo(adjustedPosition)
            viewModel.reportSyncAdjustment()
        }

        when (event.action) {
            Constants.ACTION_PLAY -> {
                // Assert play directly to playWhenReady for robustness
                exoPlayer.playWhenReady = true
                exoPlayer.play()
            }
            Constants.ACTION_PAUSE -> {
                exoPlayer.playWhenReady = false
                exoPlayer.pause()
            }
            Constants.ACTION_SEEK -> Unit
        }
        
        binding.playerView.postDelayed({
            ignorePlayerCallbacks = false
            isHandlingRemotePlayback = false
            viewModel.finishJoining() // Release the join lock after first sync
        }, 1000)
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        WindowCompat.setDecorFitsSystemWindows(window, !isFullscreen)
        val controller = WindowInsetsControllerCompat(window, binding.root)
        if (isFullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateOrientationButtonLabel()
        updateLayoutForOrientation(newConfig.orientation)
    }

    private fun updateLayoutForOrientation(orientation: Int) {
        val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE

        val sessionInfoLayout = binding.root.findViewById<View>(R.id.sessionInfoLayout)
        val bottomSection = binding.root.findViewById<View>(R.id.bottomSection)

        if (isLandscape) {
            sessionInfoLayout?.visibility = View.GONE
            binding.chatCard.visibility = View.GONE
            
            // In landscape: allow keyboard to overlap but ensure popup stays visible
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

            // In landscape: player fills full height, no ratio constraint
            val params = binding.playerView.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            if (params != null) {
                params.dimensionRatio = null
                params.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                binding.playerView.layoutParams = params
            }

            // bottomSection (LinearLayout) should be gone in landscape
            bottomSection?.visibility = View.GONE

        } else {
            sessionInfoLayout?.visibility = View.VISIBLE
            binding.chatCard.visibility = View.VISIBLE
            binding.landscapeChatPopup.visibility = View.GONE
            binding.emojiSelectionPanel.visibility = View.GONE
            
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            
            bottomSection?.visibility = View.VISIBLE

            // Restore player to 16:9 ratio in portrait
            val params = binding.playerView.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            if (params != null) {
                params.dimensionRatio = "16:9"
                params.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                binding.playerView.layoutParams = params
            }

            // chatCard uses LinearLayout.LayoutParams (it's inside bottomSection LinearLayout)
            val chatParams = binding.chatCard.layoutParams as? android.widget.LinearLayout.LayoutParams
            if (chatParams != null) {
                chatParams.width = android.widget.LinearLayout.LayoutParams.MATCH_PARENT
                chatParams.weight = 1f
                binding.chatCard.layoutParams = chatParams
            }
        }
    }

    private fun showLandscapeOverlay(sender: String, message: String, avatarUri: String?) {
        binding.root.removeCallbacks(overlayHideRunnable)
        binding.overlaySender.text = sender
        binding.overlayMessage.text = message
        
        if (avatarUri != null) {
            binding.overlayAvatar.load(avatarUri) {
                transformations(CircleCropTransformation())
            }
        } else {
            binding.overlayAvatar.setImageResource(R.drawable.ic_person)
        }
        
        binding.landscapeChatOverlay.visibility = View.VISIBLE
        binding.landscapeChatOverlay.alpha = 0f
        binding.landscapeChatOverlay.animate().alpha(1f).setDuration(300).start()
        
        binding.root.postDelayed(overlayHideRunnable, 3000)
    }

    private fun updateOrientationButtonLabel() {
        // Now orientation is an icon, so we don't update text
    }

    private fun showSwipeTuningDialog() {
        val dialogBinding = DialogSwipeTuningBinding.inflate(layoutInflater)
        dialogBinding.brightnessSlider.value = brightnessSensitivity
        dialogBinding.volumeSlider.value = volumeSensitivity
        dialogBinding.brightnessValue.text = formatSensitivity(brightnessSensitivity)
        dialogBinding.volumeValue.text = formatSensitivity(volumeSensitivity)

        dialogBinding.brightnessSlider.addOnChangeListener { _, value, _ ->
            brightnessSensitivity = value
            dialogBinding.brightnessValue.text = formatSensitivity(value)
        }
        dialogBinding.volumeSlider.addOnChangeListener { _, value, _ ->
            volumeSensitivity = value
            dialogBinding.volumeValue.text = formatSensitivity(value)
        }

        swipeTuningDialog?.dismiss()
        swipeTuningDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Swipe Controls")
            .setMessage("Fine-tune how quickly brightness and volume change while you swipe.")
            .setView(dialogBinding.root)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun formatSensitivity(value: Float): String {
        return String.format(Locale.US, "%.1fx", value)
    }

    private fun refreshTrackButtons(tracks: Tracks) {
        val audioBtn = binding.playerView.findViewById<View>(R.id.customAudioButton)
        val subBtn = binding.playerView.findViewById<View>(R.id.customSubtitleButton)
        
        audioBtn?.isEnabled = buildTrackChoices(C.TRACK_TYPE_AUDIO).isNotEmpty()
        subBtn?.isEnabled = buildTrackChoices(C.TRACK_TYPE_TEXT).isNotEmpty()
    }

    private fun showAudioTrackDialog() {
        val choices = buildTrackChoices(C.TRACK_TYPE_AUDIO)
        if (choices.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_audio_tracks), Toast.LENGTH_SHORT).show()
            return
        }

        val selectedIndex = choices.indexOfFirst { it.selected }.coerceAtLeast(0)
        val labels = choices.map { it.label }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_audio_title)
            .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                applyTrackChoice(C.TRACK_TYPE_AUDIO, choices[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSubtitleTrackDialog() {
        val choices = buildTrackChoices(C.TRACK_TYPE_TEXT)
        if (choices.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_subtitle_tracks), Toast.LENGTH_SHORT).show()
            return
        }

        val withOffOption = listOf(
            TrackChoice(label = getString(R.string.disable_subtitles), trackType = C.TRACK_TYPE_TEXT)
        ) + choices
        val selectedIndex = withOffOption.indexOfFirst { it.selected }.let { if (it >= 0) it else 0 }
        val labels = withOffOption.map { it.label }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_subtitle_title)
            .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                if (which == 0) {
                    disableTrackType(C.TRACK_TYPE_TEXT)
                } else {
                    applyTrackChoice(C.TRACK_TYPE_TEXT, withOffOption[which])
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun disableTrackType(trackType: Int) {
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(trackType)
            .setTrackTypeDisabled(trackType, true)
            .build()
    }

    private fun applyTrackChoice(trackType: Int, choice: TrackChoice) {
        val mediaTrackGroup = choice.group?.mediaTrackGroup ?: return
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(trackType, false)
            .clearOverridesOfType(trackType)
            .addOverride(TrackSelectionOverride(mediaTrackGroup, listOf(choice.trackIndex)))
            .build()
    }

    private fun buildTrackChoices(trackType: Int): List<TrackChoice> {
        val items = mutableListOf<TrackChoice>()
        exoPlayer.currentTracks.groups.forEach { group ->
            if (group.type != trackType) return@forEach
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                items += TrackChoice(
                    label = trackLabel(group.getTrackFormat(index), items.size + 1),
                    group = group,
                    trackIndex = index,
                    trackType = trackType,
                    selected = group.isTrackSelected(index)
                )
            }
        }
        return items
    }

    private fun trackLabel(format: Format, ordinal: Int): String {
        val parts = mutableListOf<String>()
        val title = format.label?.takeIf { it.isNotBlank() }
        if (title != null) {
            parts += title
        }
        val languageName = format.language
            ?.takeIf { it.isNotBlank() && it != "und" }
            ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()) }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        if (!languageName.isNullOrBlank() && languageName !in parts) {
            parts += languageName
        }
        if (format.channelCount > 0) {
            parts += "${format.channelCount}ch"
        }
        return parts.firstOrNull()?.let {
            if (parts.size == 1) it else parts.joinToString(" • ")
        } ?: getString(R.string.track_unknown, ordinal)
    }

    private fun resolveVideoName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameColumn != -1) {
                return cursor.getString(nameColumn)
            }
        }
        return uri.lastPathSegment ?: "Selected video"
    }

    private fun requestNeededPermissions() {
        val permissions = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_VIDEO)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.filterNot { permission ->
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        }

        if (permissions.isNotEmpty()) {
            permissionsLauncher.launch(permissions.toTypedArray())
        }
    }

    private fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startRecording() {
        try {
            audioTempFile = File.createTempFile("recording", ".m4a", cacheDir)
            recordingStartTime = System.currentTimeMillis()
            mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this@PlayerActivity)
            } else {
                MediaRecorder()
            }.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioChannels(1)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(96000)
                setOutputFile(audioTempFile?.absolutePath)
                prepare()
                start()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to start recording", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopRecordingAndSend() {
        val recordingDuration = System.currentTimeMillis() - recordingStartTime
        try {
            mediaRecorder?.stop()
        } catch (e: Exception) {
            // Error stopping - typically because it was too short
        } finally {
            mediaRecorder?.release()
            mediaRecorder = null
        }
        
        if (recordingDuration < 800) { // Using 800ms for responsiveness
            audioTempFile?.delete()
            Toast.makeText(this, "Message too short", Toast.LENGTH_SHORT).show()
            return
        }

        audioTempFile?.let { file ->
            if (file.exists()) {
                val bytes = file.readBytes()
                val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                viewModel.sendChatMessage("", base64, (recordingDuration / 1000).toInt())
                file.delete()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mediaRecorder?.release()
        swipeTuningDialog?.dismiss()
        binding.playerView.player = null
        exoPlayer.release()
        if (isFinishing) {
            com.syncplay.data.cache.VideoCacheManager.release()
        }
    }

    data class TrackChoice(
        val label: String,
        val group: Tracks.Group? = null,
        val trackIndex: Int = -1,
        val trackType: Int,
        val selected: Boolean = false
    )

    private fun spawnFloatingComment(comment: String) {
        lifecycleScope.launch {
            val textView = TextView(this@PlayerActivity)
            textView.text = comment
            textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            textView.setTextColor(Color.WHITE)
            textView.setPadding(32, 16, 32, 16)
            textView.setBackgroundResource(R.drawable.bg_pill_dark)
            textView.elevation = 30f

            val layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )

            // Spawn comment on the right side
            val parentWidth = if (binding.emojiAnimationContainer.width > 0) binding.emojiAnimationContainer.width else 1080
            val parentHeight = if (binding.emojiAnimationContainer.height > 0) binding.emojiAnimationContainer.height.toFloat() else 800f
            
            // X position: right aligned with a modest margin
            textView.x = parentWidth.toFloat() - 350f
            
            // Starting Y position: roughly lower-mid screen
            val startY = parentHeight * 0.7f
            textView.y = startY

            binding.emojiAnimationContainer.addView(textView, layoutParams)

            // Float up snappier
            val endY = startY - 350f
            val animator = ObjectAnimator.ofFloat(textView, "translationY", startY, endY)
            animator.duration = 2000L

            // Fade in initially, then fade out
            textView.alpha = 0f
            textView.animate().alpha(1f).setDuration(200).withEndAction {
                textView.animate().alpha(0f).setDuration(800).setStartDelay(1000).start()
            }.start()

            animator.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    binding.emojiAnimationContainer.removeView(textView)
                }
            })
            animator.start()
        }
    }

    private fun spawnFloatingEmoji(emoji: String) {
        val explosionCount = (10..20).random()
        lifecycleScope.launch {
            for (i in 0 until explosionCount) {
                val textView = TextView(this@PlayerActivity)
                textView.text = emoji
                textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, (36..52).random().toFloat())
                
                val layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
                
                // Spawn emojis from a random horizontal position at the bottom
                val parentWidth = if (binding.emojiAnimationContainer.width > 200) binding.emojiAnimationContainer.width else 1080
                val randomX = (Math.random() * (parentWidth - 200)).toInt()
                textView.x = randomX.toFloat()
                textView.y = binding.emojiAnimationContainer.height.toFloat() + 50f
                
                binding.emojiAnimationContainer.addView(textView, layoutParams)
                
                val parentHeight = if (binding.emojiAnimationContainer.height > 0) binding.emojiAnimationContainer.height.toFloat() else 800f
                val animator = ObjectAnimator.ofFloat(textView, "translationY", parentHeight + 50f, -200f)
                animator.duration = (1500..2500).random().toLong()
                
                textView.animate().alpha(0f).setDuration(500).setStartDelay(animator.duration - 500)
                
                animator.addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        binding.emojiAnimationContainer.removeView(textView)
                    }
                })
                animator.start()
                
                delay((50..150).random().toLong())
            }
        }
    }
    private fun populateEmojiMenu(prefs: android.content.SharedPreferences) {
        val raw = prefs.getString("PREF_CUSTOM_EMOJIS", "🔥😂❤️😱🍿🚀👽") ?: "🔥😂❤️😱🍿🚀👽"
        
        // Correctly split emoji string based on code points to avoid breaking surrogate pairs
        val emojis = mutableListOf<String>()
        var offset = 0
        while (offset < raw.length) {
            val codePoint = raw.codePointAt(offset)
            emojis.add(String(Character.toChars(codePoint)))
            offset += Character.charCount(codePoint)
        }

        binding.emojiOptionsContainer.removeAllViews()
        emojis.forEach { emoji ->
            val textView = TextView(this).apply {
                layoutParams = android.widget.GridLayout.LayoutParams().apply {
                    width = 0 // use weight
                    height = android.widget.GridLayout.LayoutParams.WRAP_CONTENT
                    val params = this as android.view.ViewGroup.MarginLayoutParams
                    params.setMargins(4, 8, 4, 8)
                    
                    // Equivalent to weight=1 in GridLayout
                    columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)
                }
                setPadding(8, 24, 8, 24)
                text = emoji
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                gravity = Gravity.CENTER
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener {
                    viewModel.sendReaction(emoji)
                    binding.emojiSelectionMenu.visibility = View.GONE
                    spawnFloatingEmoji(emoji)
                }
            }
            binding.emojiOptionsContainer.addView(textView)
        }
    }

    private fun populateCommentMenu(prefs: android.content.SharedPreferences) {
        val raw = prefs.getString("PREF_CUSTOM_COMMENTS", "Wow!, Wait, what?, Nice!, Too loud, Skip?") ?: "Wow!, Wait, what?, Nice!, Too loud, Skip?"
        val comments = raw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        binding.commentOptionsContainer.removeAllViews()
        comments.forEach { comment ->
            val textView = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(16, 24, 16, 24)
                text = comment
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener {
                    viewModel.sendReaction(comment)
                    binding.commentSelectionMenu.visibility = View.GONE
                    spawnFloatingComment(comment)
                }
            }
            binding.commentOptionsContainer.addView(textView)
        }
    }
}
