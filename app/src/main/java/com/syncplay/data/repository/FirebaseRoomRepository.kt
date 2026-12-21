package com.syncplay.data.repository

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.google.firebase.database.ktx.getValue
import com.syncplay.data.model.ChatMessage
import com.syncplay.data.model.IncomingSignal
import com.syncplay.data.model.Participant
import com.syncplay.data.model.PlaybackEvent
import com.syncplay.data.model.RoomInfo
import com.syncplay.data.model.SignalPayload
import com.syncplay.data.model.VolumeEvent
import com.syncplay.util.Constants
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

class FirebaseRoomRepository : RoomRepository {

    private val database = FirebaseDatabase.getInstance(Constants.REALTIME_DATABASE_URL)
    private val root = database.reference

    override suspend fun getRoomInfo(roomId: String): RoomInfo? {
        return withTimeout(5000) {
            root.child(Constants.ROOMS).child(roomId).child(Constants.ROOM_INFO).get().await().getValue<RoomInfo>()
        }
    }

    override suspend fun createRoom(roomId: String, hostId: String, roomType: String) {
        withTimeout(5000) {
            val roomRef = root.child(Constants.ROOMS).child(roomId)
            val info = RoomInfo(
                roomId = roomId,
                hostId = hostId,
                roomType = roomType,
                createdAt = System.currentTimeMillis()
            )
            roomRef.child(Constants.ROOM_INFO).setValue(info).await()
        }
    }

    override suspend fun updateRoomInfo(roomId: String, info: RoomInfo) {
        withTimeout(5000) {
            root.child(Constants.ROOMS).child(roomId).child(Constants.ROOM_INFO).setValue(info).await()
        }
    }

    override suspend fun joinRoom(roomId: String, participant: Participant) {
        withTimeout(5000) {
            val participantRef = root.child(Constants.ROOMS)
                .child(roomId)
                .child(Constants.PARTICIPANTS)
                .child(participant.userId)

            participantRef.setValue(participant).await()
            participantRef.onDisconnect().removeValue()
        }
    }

    override suspend fun updateSpecificRoomVideo(roomId: String, fileId: String, videoLabel: String) {
        val updates = mapOf(
            "currentDriveFileId" to fileId,
            "currentVideoLabel" to videoLabel
        )
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.ROOM_INFO)
            .updateChildren(updates)
            .await()
    }

    override suspend fun updateBufferingState(roomId: String, userId: String, isBuffering: Boolean) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.PARTICIPANTS)
            .child(userId)
            .child("isBuffering")
            .setValue(isBuffering)
            .await()
    }

    override suspend fun updateReadyStatus(roomId: String, userId: String, isReady: Boolean) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.PARTICIPANTS)
            .child(userId)
            .child("isReady")
            .setValue(isReady)
            .await()
    }

    override suspend fun updateParticipantPosition(roomId: String, userId: String, positionMs: Long, isPlaying: Boolean, serverTimeOffset: Long) {
        val now = System.currentTimeMillis() + serverTimeOffset
        val updates = mapOf(
            "currentPosMs" to positionMs,
            "isPlaying" to isPlaying,
            "posUpdatedAt" to now
        )
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.PARTICIPANTS)
            .child(userId)
            .updateChildren(updates)
            .await()
    }

    override suspend fun leaveRoom(roomId: String, userId: String) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.PARTICIPANTS)
            .child(userId)
            .removeValue()
            .await()
    }

    override fun leaveRoomNow(roomId: String, userId: String) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.PARTICIPANTS)
            .child(userId)
            .removeValue()
    }

    override fun observeParticipants(roomId: String): Flow<List<Participant>> = callbackFlow {
        val ref = root.child(Constants.ROOMS).child(roomId).child(Constants.PARTICIPANTS)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val items = snapshot.children.mapNotNull { it.getValue<Participant>() }
                    .sortedBy { it.joinedAt }
                trySend(items)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }

        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override fun observePlayback(roomId: String): Flow<PlaybackEvent> = callbackFlow {
        val ref = root.child(Constants.ROOMS).child(roomId).child(Constants.PLAYBACK)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val event = snapshot.getValue<PlaybackEvent>() ?: return
                trySend(event)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }

        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override suspend fun getPlaybackEvent(roomId: String): PlaybackEvent? {
        return withTimeout(5000) {
            root.child(Constants.ROOMS).child(roomId).child(Constants.PLAYBACK).get().await().getValue<PlaybackEvent>()
        }
    }

    override suspend fun sendPlaybackAction(roomId: String, event: PlaybackEvent) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.PLAYBACK)
            .setValue(event)
            .await()
    }

    override fun observeVolume(roomId: String): Flow<VolumeEvent> = callbackFlow {
        val ref = root.child(Constants.ROOMS).child(roomId).child(Constants.VOLUME)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val event = snapshot.getValue<VolumeEvent>() ?: return
                trySend(event)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override suspend fun sendVolumeSync(roomId: String, event: VolumeEvent) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.VOLUME)
            .setValue(event)
            .await()
    }

    override fun observeChatMessages(roomId: String): Flow<List<ChatMessage>> = callbackFlow {
        val ref = root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.CHAT)
            .child(Constants.MESSAGES)

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val messages = snapshot.children.mapNotNull { it.getValue<ChatMessage>() }
                    .sortedBy { it.createdAt }
                trySend(messages)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }

        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override suspend fun sendChatMessage(roomId: String, message: ChatMessage) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.CHAT)
            .child(Constants.MESSAGES)
            .child(message.id)
            .setValue(message)
            .await()
    }

    override suspend fun sendSignal(roomId: String, targetUserId: String, payload: SignalPayload) {
        val signalRef = root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.SIGNALING)
            .child(targetUserId)
            .push()

        signalRef.setValue(payload).await()
    }

    override fun observeSignals(roomId: String, selfUserId: String): Flow<IncomingSignal> = callbackFlow {
        val ref = root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.SIGNALING)
            .child(selfUserId)

        val listener = object : com.google.firebase.database.ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val payload = snapshot.getValue<SignalPayload>() ?: return
                trySend(
                    IncomingSignal(
                        messageId = snapshot.key.orEmpty(),
                        payload = payload
                    )
                )
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onChildRemoved(snapshot: DataSnapshot) = Unit
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }

        ref.addChildEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override suspend fun deleteSignal(roomId: String, selfUserId: String, messageId: String) {
        root.child(Constants.ROOMS)
            .child(roomId)
            .child(Constants.SIGNALING)
            .child(selfUserId)
            .child(messageId)
            .removeValue()
            .await()
    }

    override fun observeDatabaseConnection(): Flow<Boolean> = callbackFlow {
        val ref = database.getReference(Constants.INFO_CONNECTED)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.getValue(Boolean::class.java) == true)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }

        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override fun observeServerTimeOffset(): Flow<Long> = callbackFlow {
        val ref = database.getReference(".info/serverTimeOffset")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.getValue(Long::class.java) ?: 0L)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override suspend fun deleteRoom(roomId: String) {
        root.child(Constants.ROOMS).child(roomId).removeValue().await()
    }

    override suspend fun transferHost(roomId: String, newHostId: String) {
        root.child(Constants.ROOMS).child(roomId).child(Constants.ROOM_INFO)
            .child("hostId").setValue(newHostId).await()
        root.child(Constants.ROOMS).child(roomId).child(Constants.PARTICIPANTS)
            .child(newHostId).child("role").setValue(Constants.ROLE_HOST).await()
    }

    override suspend fun updateRoomHostId(roomId: String, hostId: String) {
        root.child(Constants.ROOMS).child(roomId).child(Constants.ROOM_INFO)
            .child("hostId").setValue(hostId).await()
    }

    override fun observeRoomInfo(roomId: String): Flow<RoomInfo?> = callbackFlow {
        val ref = root.child(Constants.ROOMS).child(roomId).child(Constants.ROOM_INFO)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val info = snapshot.getValue<RoomInfo>()
                trySend(info)
            }
            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }
}
