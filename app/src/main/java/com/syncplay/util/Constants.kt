package com.syncplay.util

object Constants {
    const val REALTIME_DATABASE_URL =
        "https://syncplay-4348b-default-rtdb.asia-southeast1.firebasedatabase.app/"
    const val EXTRA_ROOM_ID = "extra_room_id"
    const val EXTRA_IS_HOST = "extra_is_host"
    const val EXTRA_USER_ID = "extra_user_id"
    const val EXTRA_USER_NAME = "extra_user_name"
    const val EXTRA_PHOTO_URL = "extra_photo_url"
    const val EXTRA_DRIVE_FILE_ID = "extra_drive_file_id"
    const val EXTRA_ROOM_TYPE = "extra_room_type"

    // Room Types
    const val ROOM_TYPE_LOCAL = "local"
    const val ROOM_TYPE_DRIVE = "drive"
    const val ROOM_TYPE_OTT = "ott"
    const val ROOM_TYPE_OFFLINE = "offline"

    // OTT Platforms
    const val OTT_NETFLIX = "NETFLIX"
    const val OTT_PRIME = "PRIME"
    const val OTT_HOTSTAR = "HOTSTAR"
    const val EXTRA_OTT_PLATFORM = "extra_ott_platform"

    const val ROOMS = "rooms"
    const val ROOM_INFO = "info"
    const val PARTICIPANTS = "participants"
    const val PLAYBACK = "playback"
    const val CHAT = "chat"
    const val VOLUME = "volume"
    const val SIGNALING = "signaling"
    const val MESSAGES = "messages"
    const val INFO_CONNECTED = ".info/connected"

    const val ACTION_PLAY = "play"
    const val ACTION_PAUSE = "pause"
    const val ACTION_SEEK = "seek"

    const val SIGNAL_OFFER = "offer"
    const val SIGNAL_ANSWER = "answer"
    const val SIGNAL_ICE = "ice"
    const val SIGNAL_REACTION = "reaction"

    const val ROLE_HOST = "HOST"
    const val ROLE_GUEST = "GUEST"

    const val SYNC_TOLERANCE_MS = 1_000L
    const val SYNC_TOLERANCE_DRIVE_MS = 2_000L
}
