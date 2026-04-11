package com.syncplay.util

import java.util.UUID

object IdGenerator {
    fun roomId(): String {
        val numbers = "0123456789"
        return (1..6).map { numbers.random() }.joinToString("")
    }
    fun userId(): String = UUID.randomUUID().toString().replace("-", "").take(12)
    fun messageId(): String = UUID.randomUUID().toString()
}
