package com.syncplay.data.model

data class SignalPayload(
    val type: String = "",
    val fromUserId: String = "",
    val sdp: String? = null,
    val candidate: String? = null,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null,
    val createdAt: Long = 0L
)
