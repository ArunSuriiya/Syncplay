package com.syncplay.data.model

data class Participant(
    val userId: String = "",
    val role: String = "",
    val joinedAt: Long = 0L,
    val displayName: String = "",
    val online: Boolean = true,
    val profilePhotoUri: String? = null,
    val isBuffering: Boolean = false,
    val currentPosMs: Long = 0L,
    val posUpdatedAt: Long = 0L,
    val isPlaying: Boolean = false,
    val isReady: Boolean = false
)
