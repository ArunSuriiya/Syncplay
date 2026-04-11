package com.syncplay.data.model

data class IncomingSignal(
    val messageId: String = "",
    val payload: SignalPayload = SignalPayload()
)
