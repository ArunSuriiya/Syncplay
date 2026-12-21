package com.syncplay.data.repository

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import com.google.gson.Gson
import com.syncplay.data.model.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import java.nio.charset.StandardCharsets

class NearbyRoomRepository(context: Context) : RoomRepository {

    private val connectionsClient = Nearby.getConnectionsClient(context)
    private val gson = Gson()
    
    private val SERVICE_ID = "com.syncplay.LOCAL_SYNC"
    
    // Flows to hold state
    private val roomInfoFlow = MutableStateFlow<RoomInfo?>(null)
    private val participantsFlow = MutableStateFlow<List<Participant>>(emptyList())
    private val playbackFlow = MutableStateFlow(PlaybackEvent())
    private val volumeFlow = MutableStateFlow(VolumeEvent())
    
    data class DiscoveredEndpoint(val id: String, val name: String)
    val discoveredEndpointsFlow = MutableStateFlow<List<DiscoveredEndpoint>>(emptyList())
    
    // Connected endpoints
    private val connectedEndpoints = mutableSetOf<String>()
    private var hostEndpointId: String? = null
    
    // To distinguish message types
    enum class PayloadType {
        ROOM_INFO, PARTICIPANTS, PLAYBACK_EVENT, VOLUME_EVENT, CHAT_MESSAGE
    }
    
    data class WrappedPayload(
        val type: PayloadType,
        val json: String
    )

    override suspend fun getRoomInfo(roomId: String): RoomInfo? = roomInfoFlow.value

    override suspend fun createRoom(roomId: String, hostId: String, roomType: String) {
        val info = RoomInfo(roomId, hostId, System.currentTimeMillis(), roomType)
        roomInfoFlow.value = info
        
        // Host starts advertising
        val options = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_STAR).build()
        connectionsClient.startAdvertising(
            "SyncPlay Room $roomId", SERVICE_ID, connectionLifecycleCallback, options
        )
    }

    override suspend fun updateRoomInfo(roomId: String, info: RoomInfo) {
        roomInfoFlow.value = info
        broadcastPayload(PayloadType.ROOM_INFO, gson.toJson(info))
    }

    override suspend fun joinRoom(roomId: String, participant: Participant) {
        val currentList = participantsFlow.value.toMutableList()
        currentList.removeIf { it.userId == participant.userId }
        currentList.add(participant)
        participantsFlow.value = currentList
        
        broadcastPayload(PayloadType.PARTICIPANTS, gson.toJson(participantsFlow.value))
        
        // Request connection to the selected endpoint (roomId is used as endpointId here)
        connectionsClient.requestConnection("SyncPlay Client", roomId, connectionLifecycleCallback)
    }

    fun startScanning() {
        val options = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build()
        connectionsClient.startDiscovery(SERVICE_ID, endpointDiscoveryCallback, options)
    }

    fun stopScanning() {
        connectionsClient.stopDiscovery()
        discoveredEndpointsFlow.value = emptyList()
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val list = discoveredEndpointsFlow.value.toMutableList()
            list.removeIf { it.id == endpointId }
            list.add(DiscoveredEndpoint(endpointId, info.endpointName))
            discoveredEndpointsFlow.value = list
        }
        override fun onEndpointLost(endpointId: String) {
            val list = discoveredEndpointsFlow.value.toMutableList()
            list.removeIf { it.id == endpointId }
            discoveredEndpointsFlow.value = list
        }
    }

    override suspend fun updateSpecificRoomVideo(roomId: String, fileId: String, videoLabel: String) {
        val info = roomInfoFlow.value?.copy(
            currentDriveFileId = fileId,
            currentVideoLabel = videoLabel
        ) ?: return
        updateRoomInfo(roomId, info)
    }

    override suspend fun updateBufferingState(roomId: String, userId: String, isBuffering: Boolean) {
        // Update participant state locally and broadcast
        val currentList = participantsFlow.value.toMutableList()
        val index = currentList.indexOfFirst { it.userId == userId }
        if (index != -1) {
            currentList[index] = currentList[index].copy(isBuffering = isBuffering)
            participantsFlow.value = currentList
            broadcastPayload(PayloadType.PARTICIPANTS, gson.toJson(currentList))
        }
    }

    override suspend fun updateReadyStatus(roomId: String, userId: String, isReady: Boolean) {
        val currentList = participantsFlow.value.toMutableList()
        val index = currentList.indexOfFirst { it.userId == userId }
        if (index != -1) {
            currentList[index] = currentList[index].copy(isReady = isReady)
            participantsFlow.value = currentList
            broadcastPayload(PayloadType.PARTICIPANTS, gson.toJson(currentList))
        }
    }

    override suspend fun updateParticipantPosition(roomId: String, userId: String, positionMs: Long, isPlaying: Boolean, serverTimeOffset: Long) {
        // In local mode, we broadcast the position directly
    }

    override suspend fun leaveRoom(roomId: String, userId: String) {
        connectionsClient.stopAdvertising()
        connectionsClient.stopDiscovery()
        connectionsClient.stopAllEndpoints()
        connectedEndpoints.clear()
    }

    override fun leaveRoomNow(roomId: String, userId: String) {
        connectionsClient.stopAllEndpoints()
    }

    override fun observeParticipants(roomId: String): Flow<List<Participant>> = participantsFlow
    override fun observePlayback(roomId: String): Flow<PlaybackEvent> = playbackFlow
    override suspend fun getPlaybackEvent(roomId: String): PlaybackEvent? = playbackFlow.value

    override suspend fun sendPlaybackAction(roomId: String, event: PlaybackEvent) {
        playbackFlow.value = event
        broadcastPayload(PayloadType.PLAYBACK_EVENT, gson.toJson(event))
    }

    override fun observeVolume(roomId: String): Flow<VolumeEvent> = volumeFlow

    override suspend fun sendVolumeSync(roomId: String, event: VolumeEvent) {
        volumeFlow.value = event
        broadcastPayload(PayloadType.VOLUME_EVENT, gson.toJson(event))
    }

    override fun observeChatMessages(roomId: String): Flow<List<ChatMessage>> = MutableStateFlow(emptyList())
    override suspend fun sendChatMessage(roomId: String, message: ChatMessage) {}
    override suspend fun sendSignal(roomId: String, targetUserId: String, payload: SignalPayload) {}
    override fun observeSignals(roomId: String, selfUserId: String): Flow<IncomingSignal> = MutableStateFlow(IncomingSignal("", SignalPayload()))
    override suspend fun deleteSignal(roomId: String, selfUserId: String, messageId: String) {}
    override fun observeDatabaseConnection(): Flow<Boolean> = MutableStateFlow(true)
    override fun observeServerTimeOffset(): Flow<Long> = MutableStateFlow(0L)
    override suspend fun deleteRoom(roomId: String) { leaveRoomNow(roomId, "") }
    override suspend fun transferHost(roomId: String, newHostId: String) {}
    override suspend fun updateRoomHostId(roomId: String, hostId: String) {}
    override fun observeRoomInfo(roomId: String): Flow<RoomInfo?> = roomInfoFlow

    // ---- Nearby Connections Logic ----

    private fun broadcastPayload(type: PayloadType, json: String) {
        if (connectedEndpoints.isEmpty()) return
        val wrapped = WrappedPayload(type, json)
        val bytes = gson.toJson(wrapped).toByteArray(StandardCharsets.UTF_8)
        connectionsClient.sendPayload(connectedEndpoints.toList(), Payload.fromBytes(bytes))
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            val jsonStr = String(bytes, StandardCharsets.UTF_8)
            try {
                val wrapped = gson.fromJson(jsonStr, WrappedPayload::class.java)
                when (wrapped.type) {
                    PayloadType.ROOM_INFO -> roomInfoFlow.value = gson.fromJson(wrapped.json, RoomInfo::class.java)
                    PayloadType.PARTICIPANTS -> participantsFlow.value = gson.fromJson(wrapped.json, Array<Participant>::class.java).toList()
                    PayloadType.PLAYBACK_EVENT -> playbackFlow.value = gson.fromJson(wrapped.json, PlaybackEvent::class.java)
                    PayloadType.VOLUME_EVENT -> volumeFlow.value = gson.fromJson(wrapped.json, VolumeEvent::class.java)
                    else -> {}
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            // Automatically accept connections for local room
            connectionsClient.acceptConnection(endpointId, payloadCallback)
        }
        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                connectedEndpoints.add(endpointId)
                // If I am host, send current state to new client
                if (roomInfoFlow.value?.hostId != null) {
                    broadcastPayload(PayloadType.ROOM_INFO, gson.toJson(roomInfoFlow.value))
                    broadcastPayload(PayloadType.PARTICIPANTS, gson.toJson(participantsFlow.value))
                    broadcastPayload(PayloadType.PLAYBACK_EVENT, gson.toJson(playbackFlow.value))
                }
            }
        }
        override fun onDisconnected(endpointId: String) {
            connectedEndpoints.remove(endpointId)
        }
    }
}
