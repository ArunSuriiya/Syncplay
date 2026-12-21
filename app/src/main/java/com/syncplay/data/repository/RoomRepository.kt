package com.syncplay.data.repository

import com.syncplay.data.model.ChatMessage
import com.syncplay.data.model.IncomingSignal
import com.syncplay.data.model.Participant
import com.syncplay.data.model.PlaybackEvent
import com.syncplay.data.model.RoomInfo
import com.syncplay.data.model.SignalPayload
import com.syncplay.data.model.VolumeEvent
import kotlinx.coroutines.flow.Flow

interface RoomRepository {
    suspend fun getRoomInfo(roomId: String): RoomInfo?
    suspend fun createRoom(roomId: String, hostId: String, roomType: String)
    suspend fun updateRoomInfo(roomId: String, info: RoomInfo)
    suspend fun joinRoom(roomId: String, participant: Participant)
    suspend fun updateSpecificRoomVideo(roomId: String, fileId: String, videoLabel: String)
    suspend fun updateBufferingState(roomId: String, userId: String, isBuffering: Boolean)
    suspend fun updateReadyStatus(roomId: String, userId: String, isReady: Boolean)
    suspend fun updateParticipantPosition(roomId: String, userId: String, positionMs: Long, isPlaying: Boolean, serverTimeOffset: Long)
    suspend fun leaveRoom(roomId: String, userId: String)
    fun leaveRoomNow(roomId: String, userId: String)
    fun observeParticipants(roomId: String): Flow<List<Participant>>
    fun observePlayback(roomId: String): Flow<PlaybackEvent>
    suspend fun getPlaybackEvent(roomId: String): PlaybackEvent?
    suspend fun sendPlaybackAction(roomId: String, event: PlaybackEvent)
    fun observeVolume(roomId: String): Flow<VolumeEvent>
    suspend fun sendVolumeSync(roomId: String, event: VolumeEvent)
    fun observeChatMessages(roomId: String): Flow<List<ChatMessage>>
    suspend fun sendChatMessage(roomId: String, message: ChatMessage)
    suspend fun sendSignal(roomId: String, targetUserId: String, payload: SignalPayload)
    fun observeSignals(roomId: String, selfUserId: String): Flow<IncomingSignal>
    suspend fun deleteSignal(roomId: String, selfUserId: String, messageId: String)
    fun observeDatabaseConnection(): Flow<Boolean>
    fun observeServerTimeOffset(): Flow<Long>
    suspend fun deleteRoom(roomId: String)
    suspend fun transferHost(roomId: String, newHostId: String)
    suspend fun updateRoomHostId(roomId: String, hostId: String)
    fun observeRoomInfo(roomId: String): Flow<RoomInfo?>
}
