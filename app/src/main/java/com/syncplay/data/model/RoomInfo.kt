package com.syncplay.data.model
 
import com.syncplay.util.Constants

data class RoomInfo(
    val roomId: String = "",
    val hostId: String = "",
    val createdAt: Long = 0L,
    val roomType: String = Constants.ROOM_TYPE_LOCAL,
    val currentDriveFileId: String? = null,
    val currentVideoLabel: String? = null
)
