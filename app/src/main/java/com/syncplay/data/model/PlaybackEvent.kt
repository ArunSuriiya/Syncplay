package com.syncplay.data.model

data class PlaybackEvent(
    val action: String = "",
    val positionMs: Long = 0L,
    val senderId: String = "",
    val createdAt: Long = 0L,
    val serverTimestamp: Long = 0L,
    val videoLabel: String = "",
    val scheduledAt: Long = 0L
)
