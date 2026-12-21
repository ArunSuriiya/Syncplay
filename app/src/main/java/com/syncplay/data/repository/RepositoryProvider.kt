package com.syncplay.data.repository

import android.content.Context

object RepositoryProvider {
    
    // By default, it's the Firebase repository for backward compatibility
    var current: RoomRepository = FirebaseRoomRepository()

    /**
     * Switch to offline mode using Nearby Connections
     */
    fun switchToOffline(context: Context) {
        // current = NearbyRoomRepository(context.applicationContext)
    }

    /**
     * Switch to online mode using Firebase
     */
    fun switchToOnline() {
        current = FirebaseRoomRepository()
    }
}
