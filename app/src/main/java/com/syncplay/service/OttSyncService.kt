package com.syncplay.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.*
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.app.NotificationCompat
import com.syncplay.R
import com.syncplay.data.repository.FirebaseRoomRepository
import android.media.session.MediaController
import android.media.session.PlaybackState
import com.syncplay.util.Constants
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit
import com.syncplay.data.model.PlaybackEvent

class OttSyncService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: View
    private lateinit var params: WindowManager.LayoutParams
    
    private val repository = FirebaseRoomRepository()
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    
    private var roomId: String = ""
    private var userId: String = ""
    private var isHost: Boolean = false
    private var platform: String = ""
    
    // Playback state
    private var roomCurrentTimeMs: Long = 0L
    private var isPlaying: Boolean = false
    private var lastUpdateTimestamp: Long = 0L
    private var isLocalBuffering: Boolean = false
    private var waitList: MutableList<String> = mutableListOf()
    private var mediaCallback: MediaController.Callback? = null
    private var serverTimeOffset: Long = 0L
    private val hideHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hideRunnable = Runnable { setGhostMode(true) }
    private var isGhostMode: Boolean = false
    
    private var bufferStartTime: Long = 0L
    private var lastResumeTime: Long = 0L
    private var bufferCount: Int = 0
    private var lastBufferCountResetTime: Long = 0L
    private var isSlowNetwork: Boolean = false

    private var initialX: Int = 0
    private var initialY: Int = 0
    private var initialTouchX: Float = 0f
    private var initialTouchY: Float = 0f
    
    // CHRONOS ENGINE
    private var measuredLatencyMs: Long = 450L
    private var lastCommandSentTime: Long = 0L
    private var isWaitingForLatencyMeasure: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_SERVICE") {
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }

        roomId = intent?.getStringExtra(Constants.EXTRA_ROOM_ID).orEmpty()
        userId = intent?.getStringExtra(Constants.EXTRA_USER_ID).orEmpty()
        isHost = intent?.getBooleanExtra(Constants.EXTRA_IS_HOST, false) ?: false
        platform = intent?.getStringExtra(Constants.EXTRA_OTT_PLATFORM).orEmpty()

        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(101, notification)
        }

        if (!::floatingView.isInitialized) {
            setupFloatingView()
            observeRoom()
            observeParticipants()
            observeServerTime()
            registerMediaControllerCallbacks()
            startTimeTracker()
            resetHideTimer()
        }

        return START_NOT_STICKY
    }

    private fun setupFloatingView() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_SyncPlay)
        floatingView = LayoutInflater.from(themedContext).inflate(R.layout.layout_floating_sync, null)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 100
        }

        windowManager.addView(floatingView, params)

        val bubbleView = floatingView.findViewById<View>(R.id.bubbleView)
        val btnClose = floatingView.findViewById<View>(R.id.btnClose)
        val btnBroadcast = floatingView.findViewById<View>(R.id.btnBroadcast)

        floatingView.findViewById<TextView>(R.id.roomIdText).text = "Room: $roomId"

        btnClose.setOnClickListener { collapsePanel() }

        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(floatingView, params)
                    resetHideTimer()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val diffX = Math.abs(event.rawX - initialTouchX)
                    val diffY = Math.abs(event.rawY - initialTouchY)
                    if (diffX < 10 && diffY < 10) {
                        togglePanel()
                    }
                    true
                }
                else -> false
            }
        }

        btnBroadcast.setOnClickListener {
            if (isHost) {
                serviceScope.launch {
                    val currentPos = getActualVideoPosition()
                    broadcastPlaybackChange(if (isPlaying) Constants.ACTION_PLAY else Constants.ACTION_PAUSE, currentPos)
                    android.widget.Toast.makeText(this@OttSyncService, "Broadcasted time: ${formatTime(currentPos)}", android.widget.Toast.LENGTH_SHORT).show()
                }
            } else {
                commandMediaController(if (isPlaying) Constants.ACTION_PLAY else Constants.ACTION_PAUSE, roomCurrentTimeMs)
            }
            resetHideTimer()
        }
    }

    private fun expandPanel() {
        if (!::floatingView.isInitialized) return
        val panelView = floatingView.findViewById<View>(R.id.panelView)
        panelView.visibility = View.VISIBLE
        
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()
        windowManager.updateViewLayout(floatingView, params)
        
        updateStatusUI()
        resetHideTimer()
    }

    private fun collapsePanel() {
        if (!::floatingView.isInitialized) return
        val panelView = floatingView.findViewById<View>(R.id.panelView)
        panelView.visibility = View.GONE
    }

    private fun togglePanel() {
        if (!::floatingView.isInitialized) return
        val panelView = floatingView.findViewById<View>(R.id.panelView)
        if (panelView.visibility == View.VISIBLE) {
            collapsePanel()
        } else {
            expandPanel()
        }
    }

    private fun resetHideTimer() {
        if (!::floatingView.isInitialized) return
        hideHandler.removeCallbacks(hideRunnable)
        val bubbleView = floatingView.findViewById<View>(R.id.bubbleView)
        if (bubbleView.visibility == View.VISIBLE) {
            hideHandler.postDelayed(hideRunnable, 3000)
        }
        if (isGhostMode) setGhostMode(false)
    }

    private fun setGhostMode(isGhost: Boolean) {
        if (!::floatingView.isInitialized) return
        val bubbleView = floatingView.findViewById<View>(R.id.bubbleView)
        isGhostMode = isGhost
        if (isGhost) {
            bubbleView.animate().alpha(0.15f).scaleX(0.7f).scaleY(0.7f).setDuration(500).start()
        } else {
            bubbleView.animate().alpha(1.0f).scaleX(1.0f).scaleY(1.0f).setDuration(200).start()
        }
    }

    private fun getActualVideoPosition(): Long {
        val packageNames = getTargetPackageNames()
        for (pkg in packageNames) {
            val controller = SyncNotificationListenerService.getMediaController(this, pkg)
            if (controller != null) {
                val pos = controller.playbackState?.position ?: -1L
                if (pos >= 0) return pos
            }
        }
        return roomCurrentTimeMs
    }

    private fun getTargetPackageNames(): List<String> {
        val packageNames = mutableListOf<String>()
        when(platform) {
            Constants.OTT_NETFLIX -> packageNames.add("com.netflix.mediaclient")
            Constants.OTT_PRIME -> packageNames.add("com.amazon.avod.thirdpartyclient")
            Constants.OTT_HOTSTAR -> {
                packageNames.add("in.startv.hotstar")
                packageNames.add("com.hotstar")
            }
        }
        packageNames.add("com.android.chrome")
        packageNames.add("org.chromium.chrome")
        packageNames.add("com.android.browser")
        return packageNames
    }

    private fun observeRoom() {
        serviceScope.launch {
            repository.observePlayback(roomId).collect { event ->
                val fromOtherUser = event.senderId != userId
                
                roomCurrentTimeMs = event.positionMs
                lastUpdateTimestamp = System.currentTimeMillis()

                if (fromOtherUser) {
                    val now = System.currentTimeMillis() + serverTimeOffset
                    val latency = if (event.createdAt > 0) now - event.createdAt else 0L
                    var targetPos = event.positionMs
                    if (event.action == Constants.ACTION_PLAY) {
                        targetPos += latency
                    }
                    commandMediaController(event.action, targetPos)
                }
                updateStatusUI()
            }
        }
    }

    private fun observeServerTime() {
        serviceScope.launch {
            repository.observeServerTimeOffset().collect {
                serverTimeOffset = it
            }
        }
    }

    private fun observeParticipants() {
        serviceScope.launch {
            repository.observeParticipants(roomId).collect { participants ->
                val currentlyBuffering = participants.filter { it.isBuffering && it.userId != userId && it.online }
                    .map { it.displayName.ifEmpty { "User" } }
                
                waitList.clear()
                waitList.addAll(currentlyBuffering)
                
                if (waitList.isNotEmpty() && isPlaying) {
                    pauseLocally()
                } else if (waitList.isEmpty() && !isPlaying) {
                    // Only resume if we were playing before we paused for buffering
                    // Note: This relies on the core user hitting Play if it's meant to play
                }
                
                updateStatusUI()
            }
        }
    }

    private fun pauseLocally() {
        try {
            val packageNames = getTargetPackageNames()
            for (pkg in packageNames) {
                val controller = SyncNotificationListenerService.getMediaController(this, pkg)
                controller?.transportControls?.pause()
            }
        } catch (e: Exception) {
        }
    }

    private fun registerMediaControllerCallbacks() {
        serviceScope.launch {
            while (isActive) {
                val packageNames = getTargetPackageNames()
                var foundController = false
                for (pkg in packageNames) {
                    val controller = SyncNotificationListenerService.getMediaController(this@OttSyncService, pkg)
                    if (controller != null && mediaCallback == null) {
                        mediaCallback = object : MediaController.Callback() {
                            override fun onPlaybackStateChanged(state: PlaybackState?) {
                                if (state != null) {
                                    isPlaying = state.state == PlaybackState.STATE_PLAYING
                                }

                                if (state?.state == PlaybackState.STATE_PLAYING && isWaitingForLatencyMeasure) {
                                    val latency = System.currentTimeMillis() - lastCommandSentTime
                                    if (latency in 100..2000) {
                                        measuredLatencyMs = (measuredLatencyMs * 0.7 + latency * 0.3).toLong() 
                                    }
                                    isWaitingForLatencyMeasure = false
                                }

                                if (isHost && state != null) {
                                    val action = if (state.state == PlaybackState.STATE_PLAYING) Constants.ACTION_PLAY else Constants.ACTION_PAUSE
                                    val pos = state.position
                                    broadcastPlaybackChange(action, pos)
                                }
                            }
                        }
                        controller.registerCallback(mediaCallback!!)
                        foundController = true
                        break
                    }
                }
                if (foundController) break
                delay(2000)
            }
        }
    }

    private fun broadcastPlaybackChange(action: String, positionMs: Long) {
        serviceScope.launch {
            val nowServer = System.currentTimeMillis() + serverTimeOffset
            repository.sendPlaybackAction(roomId, com.syncplay.data.model.PlaybackEvent(
                action = action,
                positionMs = positionMs,
                senderId = userId,
                createdAt = nowServer,
                videoLabel = "OTT ($platform)"
            ))
        }
    }

    private fun commandMediaController(action: String, positionMs: Long) {
        try {
            val packageNames = getTargetPackageNames()

            var controller: MediaController? = null
            for (pkg in packageNames) {
                controller = SyncNotificationListenerService.getMediaController(this, pkg)
                if (controller != null) break
            }
            
            if (controller != null) {
                val controls = controller.transportControls
                
                val compensatedPos = if (action == Constants.ACTION_PLAY) positionMs + measuredLatencyMs else positionMs
                controls.seekTo(compensatedPos)
                
                if (action == Constants.ACTION_PLAY) {
                    lastCommandSentTime = System.currentTimeMillis()
                    isWaitingForLatencyMeasure = true
                    controls.play()
                } else {
                    controls.pause()
                }
                
            }
        } catch (e: Exception) {
        }
    }

    private fun startTimeTracker() {
        serviceScope.launch {
            var lastHostUpload = 0L
            while (isActive) {
                val now = System.currentTimeMillis()
                
                val isActuallyBufferingNow = isCurrentlyBuffering()
                val oldBuffering = isLocalBuffering
                val actualPos = getActualVideoPosition()

                if (isActuallyBufferingNow) {
                    if (bufferStartTime == 0L) {
                        bufferStartTime = now
                        bufferCount++
                        if (now - lastBufferCountResetTime > 120000) { 
                            bufferCount = 1
                            lastBufferCountResetTime = now
                        }
                        if (bufferCount >= 3) {
                            isSlowNetwork = true
                        }
                    }
                    
                    val inResumeGrace = (now - lastResumeTime) < 4000
                    if (now - bufferStartTime > 2500 && !inResumeGrace) {
                        isLocalBuffering = true
                    }
                } else {
                    bufferStartTime = 0L
                    isLocalBuffering = false
                    if (now - lastResumeTime > 15000) lastResumeTime = 0L
                }

                if (oldBuffering != isLocalBuffering) {
                    repository.updateBufferingState(roomId, userId, isLocalBuffering)
                    updateStatusUI()
                }

                if (isHost) {
                    if (Math.abs(actualPos - roomCurrentTimeMs) > 1000) {
                        roomCurrentTimeMs = actualPos
                        lastUpdateTimestamp = now
                        
                        if (now - lastHostUpload > 5000) {
                            lastHostUpload = now
                            broadcastPlaybackChange(if (isPlaying) Constants.ACTION_PLAY else Constants.ACTION_PAUSE, roomCurrentTimeMs)
                        }
                    }
                    updateTimeUI(roomCurrentTimeMs)
                } else {
                    if (isPlaying) {
                        val elapsed = now - lastUpdateTimestamp
                        val currentTime = roomCurrentTimeMs + elapsed
                        updateTimeUI(currentTime)
                    } else {
                        updateTimeUI(roomCurrentTimeMs)
                    }
                }
                delay(500)
            }
        }
    }

    private fun isCurrentlyBuffering(): Boolean {
        val packageNames = getTargetPackageNames()
        for (pkg in packageNames) {
            val controller = SyncNotificationListenerService.getMediaController(this, pkg)
            if (controller != null) {
                val state = controller.playbackState?.state ?: PlaybackState.STATE_NONE
                if (state == PlaybackState.STATE_BUFFERING) return true
            }
        }
        return false
    }

    private fun updateTimeUI(timeMs: Long) {
        if (!::floatingView.isInitialized) return
        val timeStr = formatTime(timeMs)
        floatingView.findViewById<TextView>(R.id.timeText).text = "Video Time: $timeStr"
    }

    private fun updateStatusUI() {
        if (!::floatingView.isInitialized) return
        var status = if (isPlaying) "Playing" else "Paused"
        
        if (isLocalBuffering) {
            status = "Buffering..."
        } else if (waitList.isNotEmpty()) {
            status = "Waiting for ${waitList.joinToString(", ")}..."
        }

        val netStatus = if (isSlowNetwork) " [Slow Net]" else ""
        val role = if (isHost) "HOST" else "GUEST"
        floatingView.findViewById<TextView>(R.id.syncStatus).text = "Status: $status$netStatus | $role"
        
        val btnAction = floatingView.findViewById<TextView>(R.id.btnBroadcast)
        if (isHost) {
            btnAction.text = "Set Time"
        } else {
            btnAction.text = "Sync to Host"
        }
    }

    private fun formatTime(ms: Long): String {
        val hours = TimeUnit.MILLISECONDS.toHours(ms)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(ms) % 60
        val seconds = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
        return String.format("%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "ott_sync_channel",
                "OTT Sync Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val stopIntent = Intent(this, OttSyncService::class.java).apply {
            action = "STOP_SERVICE"
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, "ott_sync_channel")
            .setContentTitle("OTT Sync Active")
            .setContentText("Syncing with Room: $roomId")
            .setSmallIcon(R.drawable.ic_sync)
            .addAction(R.drawable.ic_close, "Stop Sync", stopPendingIntent)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        hideHandler.removeCallbacks(hideRunnable)
        
        mediaCallback?.let { callback ->
            val packageNames = getTargetPackageNames()
            for (pkg in packageNames) {
                SyncNotificationListenerService.getMediaController(this, pkg)?.unregisterCallback(callback)
            }
        }

        if (::floatingView.isInitialized) {
            windowManager.removeView(floatingView)
        }
    }
}
