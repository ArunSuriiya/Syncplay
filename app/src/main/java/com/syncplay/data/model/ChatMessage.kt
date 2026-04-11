package com.syncplay.data.model

data class ChatMessage(
    val id: String = "",
    val senderId: String = "",
    val senderLabel: String = "",
    val text: String = "",
    val createdAt: Long = 0L,
    val profilePhotoUri: String? = null,
    val isHost: Boolean = false,
    val audioBase64: String? = null,
    val audioDurationSecs: Int? = null
)
