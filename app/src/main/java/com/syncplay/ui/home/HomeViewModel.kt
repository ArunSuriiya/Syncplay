package com.syncplay.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.syncplay.data.repository.RoomRepository
import com.syncplay.data.repository.RepositoryProvider
import com.syncplay.util.IdGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException

class HomeViewModel(
    private val repository: RoomRepository = RepositoryProvider.current
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        repository.observeDatabaseConnection()
            .onEach { isConnected ->
                _uiState.update { it.copy(isDatabaseConnected = isConnected) }
            }
            .launchIn(viewModelScope)
    }

    fun createRoom(hostId: String, roomType: String, onReady: (String) -> Unit) {
        // Allow user to try even if connection status is uncertain
        val roomId = IdGenerator.roomId()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                repository.createRoom(roomId, hostId, roomType)
                _uiState.update { it.copy(isLoading = false) }
                onReady(roomId)
            } catch (e: TimeoutCancellationException) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Server timed out. Please try again.") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Could not create room: ${e.message}") }
            }
        }
    }

    fun joinRoom(roomId: String, onSuccess: (com.syncplay.data.model.RoomInfo) -> Unit) {
        if (roomId.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Please enter a room ID.") }
            return
        }

        // Allow user to try even if connection status is uncertain
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }

            val trimmedId = roomId.trim().uppercase()
            var roomInfo: com.syncplay.data.model.RoomInfo? = null
            var lastError: String? = null
            var isTimeout = false

            try {
                // Retry loop for the host's sync
                repeat(6) { attempt ->
                    if (roomInfo == null) {
                        if (attempt > 0) kotlinx.coroutines.delay(1000L)
                        try {
                            roomInfo = repository.getRoomInfo(trimmedId)
                        } catch (e: TimeoutCancellationException) {
                            isTimeout = true
                        } catch (e: Exception) {
                            lastError = e.message
                        }
                    }
                }

                val info = roomInfo
                when {
                    info != null -> onSuccess(info)
                    isTimeout -> _uiState.update { it.copy(errorMessage = "Server timed out. Please try again.") }
                    lastError != null -> _uiState.update { it.copy(errorMessage = "Connection error: $lastError") }
                    else -> _uiState.update { it.copy(errorMessage = "Room not found. Check the room code and try again.") }
                }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}
