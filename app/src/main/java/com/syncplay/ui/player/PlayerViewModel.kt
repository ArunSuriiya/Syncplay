package com.syncplay.ui.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.syncplay.data.model.ChatMessage
import com.syncplay.data.model.Participant
import com.syncplay.data.model.PlaybackEvent
import com.syncplay.data.model.SignalPayload
import com.syncplay.data.model.VolumeEvent
import com.syncplay.data.repository.FirebaseRoomRepository
import com.syncplay.util.Constants
import com.syncplay.data.model.RoomInfo
import com.syncplay.util.IdGenerator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
class PlayerViewModel(
    application: Application
) : AndroidViewModel(application) {

    private val repository = FirebaseRoomRepository()

    private var roomId: String = ""
    private var isHost: Boolean = false
    private var roomType: String = Constants.ROOM_TYPE_LOCAL
    private var selfUserId: String = ""
    private var currentVideoLabel: String = ""
    private var participantRecord: Participant? = null
    private var lastVolumeSentTime: Long = 0L
    private val VOLUME_THROTTLE_MS = 200L
    private var hasReceivedInitialInfo = false
    private var serverTimeOffset: Long = 0L
    private var isOffsetSynced: Boolean = false

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _remotePlaybackEvents = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 1)
    val remotePlaybackEvents: SharedFlow<PlaybackEvent> = _remotePlaybackEvents.asSharedFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 5)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val _roomEndedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val roomEndedEvents: SharedFlow<Unit> = _roomEndedEvents.asSharedFlow()

    private val _volumeSyncEvents = MutableSharedFlow<Float>(extraBufferCapacity = 5)
    val volumeSyncEvents: SharedFlow<Float> = _volumeSyncEvents.asSharedFlow()

    private val _reactionEvents = MutableSharedFlow<String>(extraBufferCapacity = 5)
    val reactionEvents: SharedFlow<String> = _reactionEvents.asSharedFlow()

    private val _driveFileEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val driveFileEvents: SharedFlow<String> = _driveFileEvents.asSharedFlow()

    fun setup(roomId: String, isHost: Boolean, userId: String, displayName: String, profilePhotoUri: String?, driveFileId: String? = null, initialRoomType: String? = null) {
        if (this.roomId.isNotBlank()) return

        this.roomId = roomId
        this.isHost = isHost
        this.roomType = initialRoomType ?: Constants.ROOM_TYPE_LOCAL
        this.selfUserId = if (userId.isNotBlank()) userId else IdGenerator.userId()
        
        _uiState.update {
            it.copy(
                roomId = roomId,
                isHost = isHost,
                roomType = roomType,
                selfUserId = selfUserId,
                isJoining = !isHost, // Hosts start unlocked; Guests wait for first sync
                connectionStatus = if (isHost) "Waiting for guest" else "Connecting"
            )
        }

        viewModelScope.launch {
            // ... (rest of join logic)
            
            participantRecord = Participant(
                userId = selfUserId,
                role = if (isHost) Constants.ROLE_HOST else Constants.ROLE_GUEST,
                joinedAt = System.currentTimeMillis(),
                displayName = displayName,
                online = true,
                profilePhotoUri = profilePhotoUri
            )
            joinCurrentParticipant()

            observeParticipants()
            observePlayback()
            observeChat()
            observeSignals()
            observeDatabaseState()
            observeRoomInfo()
            observeVolume()
            observeServerTimeOffset()
            
            if (isHost) {
                repository.updateRoomInfo(roomId, RoomInfo(
                    roomId = roomId,
                    hostId = selfUserId,
                    createdAt = System.currentTimeMillis(),
                    roomType = roomType,
                    currentDriveFileId = driveFileId,
                    currentVideoLabel = if (!driveFileId.isNullOrEmpty()) displayName else null
                ))
            } else {
                // For Guests: Fetch initial sync position
                viewModelScope.launch {
                    val initialPlayback = repository.getPlaybackEvent(roomId)
                    if (initialPlayback != null) {
                        try {
                            // Wait up to 3 seconds for UI to be ready
                            withTimeout(3000) {
                                _remotePlaybackEvents.subscriptionCount.first { it > 0 }
                            }
                        } catch (e: Exception) {
                            // If it times out, we still emit; the collector will miss it 
                            // but finishJoining() in Activity will handle unlocking.
                        }
                        _remotePlaybackEvents.tryEmit(initialPlayback)
                    } else {
                        // If no playback event exists yet (empty room), unlock immediately
                        finishJoining()
                    }
                }
            }
        }
    }

    private suspend fun joinCurrentParticipant() {
        val participant = participantRecord ?: return
        repository.joinRoom(roomId = roomId, participant = participant)
    }

    private var isWaitingForBuffering = false

    private fun observeParticipants() {
        repository.observeParticipants(roomId)
            .onEach { participants ->
                val remote = participants.firstOrNull { it.userId != selfUserId }
                _uiState.update {
                    it.copy(
                        connectionStatus = when {
                            participants.size >= 2 && uiState.value.isDatabaseConnected -> "Connected"
                            uiState.value.isDatabaseConnected -> "Waiting"
                            else -> "Offline"
                        },
                        remoteUserId = remote?.userId,
                        remoteDisplayName = remote?.displayName.orEmpty(),
                        participants = participants
                    )
                }

                // Coordinated Buffering Logic (Host only)
                if (isHost && participants.size >= 2) {
                    val anyoneBuffering = participants.any { it.isBuffering }
                    if (anyoneBuffering && !isWaitingForBuffering) {
                        isWaitingForBuffering = true
                        _uiState.update { it.copy(isWaitingForBuffering = true) }
                        _toastEvents.tryEmit("Waiting for others to buffer...")
                        // Note: The buffering client pauses the room itself to prevent forward-seeking
                    } else if (!anyoneBuffering && isWaitingForBuffering) {
                        isWaitingForBuffering = false
                        _uiState.update { it.copy(isWaitingForBuffering = false) }
                        _toastEvents.tryEmit("Everyone ready! Resuming...")
                        sendPlaybackAction(Constants.ACTION_PLAY, uiState.value.currentPositionMs)
                    }
                } else if (!isHost) {
                    // Guests also update their UI state based on participants list
                    val anyoneBuffering = participants.any { it.isBuffering }
                    _uiState.update { it.copy(isWaitingForBuffering = anyoneBuffering) }
                }
            }
            .launchIn(viewModelScope)
    }

    private var roomCheckJob: Job? = null

    private fun observeRoomInfo() {
        repository.observeRoomInfo(roomId)
            .onEach { info ->
                if (info == null) {
                    // Host should never be kicked out by a null info; only guests should follow host's room deletion
                    if (hasReceivedInitialInfo && roomCheckJob == null && !isHost) {
                        roomCheckJob = viewModelScope.launch {
                            delay(5000L) // Increased stabilization period
                            _roomEndedEvents.tryEmit(Unit)
                            _toastEvents.tryEmit("The room was ended by the host.")
                        }
                    }
                } else {
                    roomCheckJob?.cancel()
                    roomCheckJob = null
                    hasReceivedInitialInfo = true
                    if (info.roomType != roomType) {
                        roomType = info.roomType
                        _uiState.update { it.copy(roomType = info.roomType) }
                    }
                    if (info.hostId == selfUserId && !isHost) {
                        isHost = true
                        _uiState.update { it.copy(isHost = true) }
                        _toastEvents.tryEmit("You are now the host!")
                        participantRecord = participantRecord?.copy(role = Constants.ROLE_HOST)
                        joinCurrentParticipant()
                    }

                    if (info.currentDriveFileId != null && info.currentDriveFileId != uiState.value.driveFileId) {
                        currentVideoLabel = info.currentVideoLabel.orEmpty()
                        _uiState.update { it.copy(
                            driveFileId = info.currentDriveFileId,
                            // NOTE: selectedVideoUri is intentionally NOT set here.
                            // It is set by onVideoSelected() only after the Drive stream is
                            // fully authenticated and the ExoPlayer has loaded the media.
                            // Setting it here early causes a race where applyRemotePlayback
                            // thinks the player is ready but ExoPlayer is still IDLE.
                            selectedVideoLabel = currentVideoLabel,
                            syncStatus = "Cloud Video Ready"
                        ) }
                        _driveFileEvents.tryEmit(info.currentDriveFileId)
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    fun endRoom() {
        if (!isHost) return
        viewModelScope.launch {
            repository.deleteRoom(roomId)
        }
    }

    fun leaveRoom() {
        viewModelScope.launch {
            if (isHost) {
                repository.deleteRoom(roomId)
            } else {
                repository.leaveRoom(roomId, selfUserId)
            }
            _roomEndedEvents.tryEmit(Unit)
        }
    }

    fun transferHost(newHostId: String) {
        if (!isHost) return
        viewModelScope.launch {
            repository.transferHost(roomId, newHostId)
            isHost = false
            _uiState.update { it.copy(isHost = false) }
            participantRecord = participantRecord?.copy(role = Constants.ROLE_GUEST)
            joinCurrentParticipant()
            _toastEvents.tryEmit("Host transferred.")
        }
    }

    fun toggleVolumeSync() {
        _uiState.update { it.copy(isVolumeSyncEnabled = !it.isVolumeSyncEnabled) }
        _toastEvents.tryEmit(if (uiState.value.isVolumeSyncEnabled) "Volume Sync: ON" else "Volume Sync: OFF")
    }

    fun forceSyncWithHost() {
        viewModelScope.launch {
            val event = repository.getPlaybackEvent(roomId)
            if (event != null) {
                _remotePlaybackEvents.tryEmit(event)
                _toastEvents.tryEmit("Syncing with Host...")
            } else {
                _toastEvents.tryEmit("Could not find host timestamp")
            }
        }
    }

    fun sendVolumeSync(volumePct: Float) {
        if (!uiState.value.isVolumeSyncEnabled) return
        
        val now = System.currentTimeMillis()
        if (now - lastVolumeSentTime < VOLUME_THROTTLE_MS) return
        
        lastVolumeSentTime = now
        viewModelScope.launch {
            repository.sendVolumeSync(roomId, VolumeEvent(volumePct, selfUserId))
        }
    }

    private fun observePlayback() {
        repository.observePlayback(roomId)
            .onEach { event ->
                if (event.senderId == selfUserId) return@onEach
                _uiState.update { it.copy(syncStatus = "Synced: ${event.action.uppercase()}") }
                _remotePlaybackEvents.tryEmit(event)
            }
            .launchIn(viewModelScope)
    }

    private fun observeChat() {
        repository.observeChatMessages(roomId)
            .onEach { messages ->
                _uiState.update { it.copy(chatMessages = messages) }
            }
            .launchIn(viewModelScope)
    }

    private fun observeSignals() {
        repository.observeSignals(roomId, selfUserId)
            .onEach { incoming ->
                handleIncomingSignal(incoming.payload)
                repository.deleteSignal(roomId, selfUserId, incoming.messageId)
            }
            .launchIn(viewModelScope)
    }

    private fun observeVolume() {
        repository.observeVolume(roomId)
            .onEach { event ->
                if (event.senderId == selfUserId) return@onEach
                _volumeSyncEvents.tryEmit(event.volumePct)
            }
            .launchIn(viewModelScope)
    }

    fun getServerTime(): Long {
        return System.currentTimeMillis() + serverTimeOffset
    }

    private fun observeServerTimeOffset() {
        repository.observeServerTimeOffset()
            .onEach { offset ->
                serverTimeOffset = offset
                isOffsetSynced = true
            }
            .launchIn(viewModelScope)
    }

    private fun observeDatabaseState() {
        repository.observeDatabaseConnection()
            .onEach { isConnected ->
                if (isConnected) {
                    runCatching { joinCurrentParticipant() }
                }
                _uiState.update {
                    it.copy(
                        isDatabaseConnected = isConnected,
                        connectionStatus = when {
                            !isConnected -> "Offline"
                            it.remoteUserId != null -> "Connected"
                            isHost -> "Waiting for guest"
                            else -> "Waiting"
                        }
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    fun updateBufferingState(isBuffering: Boolean) {
        viewModelScope.launch {
            repository.updateBufferingState(roomId, selfUserId, isBuffering)
        }
    }

    fun updatePosition(positionMs: Long) {
        _uiState.update { it.copy(currentPositionMs = positionMs) }
    }

    fun onVideoSelected(uri: Uri, label: String) {
        currentVideoLabel = label
        _uiState.update {
            it.copy(
                selectedVideoUri = uri,
                selectedVideoLabel = label,
                syncStatus = "Video ready"
            )
        }
    }

    fun finishJoining() {
        if (uiState.value.isJoining) {
            _uiState.update { it.copy(isJoining = false) }
            _toastEvents.tryEmit("Synchronized with room")
        }
    }

    fun sendPlaybackAction(action: String, positionMs: Long) {
        if (uiState.value.isJoining) return
        viewModelScope.launch {
            runCatching {
                val nowServer = System.currentTimeMillis() + serverTimeOffset
                // This app keeps the latest playback command in one Firebase node.
                repository.sendPlaybackAction(
                    roomId,
                    PlaybackEvent(
                        action = action,
                        positionMs = positionMs,
                        senderId = selfUserId,
                        serverTimestamp = nowServer,
                        createdAt = System.currentTimeMillis(),
                        videoLabel = currentVideoLabel
                    )
                )
            }.onFailure {
                _toastEvents.emit("Could not sync playback: ${it.message}")
            }
        }
    }

    fun setBuffering(isBuffering: Boolean) {
        _uiState.update { it.copy(isBuffering = isBuffering) }
    }

    fun reportSyncAdjustment() {
        _uiState.update { it.copy(syncStatus = "Adjusted to stay in sync") }
    }

    fun sendChatMessage(text: String, audioBase64: String? = null, audioDurationSecs: Int? = null) {
        if (text.isBlank() && audioBase64 == null) return
        viewModelScope.launch {
            runCatching {
                repository.sendChatMessage(
                    roomId = roomId,
                    message = ChatMessage(
                        id = IdGenerator.messageId(),
                        senderId = selfUserId,
                        senderLabel = participantRecord?.displayName ?: if (isHost) "Host" else "Guest",
                        text = text.trim(),
                        createdAt = System.currentTimeMillis(),
                        profilePhotoUri = participantRecord?.profilePhotoUri,
                        isHost = isHost,
                        audioBase64 = audioBase64,
                        audioDurationSecs = audioDurationSecs
                    )
                )
            }.onFailure {
                _toastEvents.emit("Could not send message: ${it.message}")
            }
        }
    }

    fun setMuted(muted: Boolean) {
        _uiState.update { it.copy(isMuted = muted) }
    }

    fun toggleMute() {
        setMuted(!uiState.value.isMuted)
    }

    fun sendReaction(emoji: String) {
        val targetId = uiState.value.remoteUserId ?: return
        viewModelScope.launch {
            repository.sendSignal(
                roomId = roomId,
                targetUserId = targetId,
                payload = SignalPayload(
                    type = Constants.SIGNAL_REACTION,
                    fromUserId = selfUserId,
                    sdp = emoji,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    private fun handleIncomingSignal(payload: SignalPayload) {
        when (payload.type) {
            Constants.SIGNAL_REACTION -> {
                payload.sdp?.let { _reactionEvents.tryEmit(it) }
            }
        }
    }
}
