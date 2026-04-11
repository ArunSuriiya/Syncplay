package com.syncplay.ui.player

import android.net.Uri
import com.syncplay.data.model.ChatMessage

data class PlayerUiState(
    val roomId: String = "",
    val isHost: Boolean = false,
    val roomType: String = com.syncplay.util.Constants.ROOM_TYPE_LOCAL,
    val connectionStatus: String = "Waiting",
    val syncStatus: String = "Waiting for sync",
    val selectedVideoUri: Uri? = null,
    val driveFileId: String? = null,
    val selectedVideoLabel: String = "",
    val chatMessages: List<ChatMessage> = emptyList(),
    val selfUserId: String = "",
    val remoteUserId: String? = null,
    val remoteDisplayName: String = "",
    val isMuted: Boolean = false,
    val isBuffering: Boolean = false,
    val isVoiceConnected: Boolean = false,
    val isDatabaseConnected: Boolean = true,
    val isVolumeSyncEnabled: Boolean = false,
    val isWaitingForBuffering: Boolean = false,
    val currentPositionMs: Long = 0L,
    val participants: List<com.syncplay.data.model.Participant> = emptyList(),
    val isJoining: Boolean = true
)
