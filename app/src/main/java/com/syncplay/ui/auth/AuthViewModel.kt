package com.syncplay.ui.auth

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.syncplay.data.model.User
import com.syncplay.data.repository.UserRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AuthUiState(
    val isLoading: Boolean = false,
    val user: FirebaseUser? = null,
    val error: String? = null,
    val isSuccess: Boolean = false
)

class AuthViewModel(application: Application) : AndroidViewModel(application) {
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
    private val userRepository = UserRepository()
    
    private val _uiState = MutableStateFlow(AuthUiState(user = auth.currentUser))
    val uiState = _uiState.asStateFlow()

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    fun setLoading(loading: Boolean) {
        _uiState.value = _uiState.value.copy(isLoading = loading)
    }

    fun setError(message: String) {
        _uiState.value = _uiState.value.copy(error = message, isLoading = false)
    }

    fun setSuccess() {
        _uiState.value = _uiState.value.copy(isSuccess = true, isLoading = false, user = auth.currentUser)
    }
    
    fun onUserAuthenticated() {
        _uiState.value = _uiState.value.copy(user = auth.currentUser, isSuccess = true)
    }

    fun saveUserData(firebaseUser: FirebaseUser) {
        viewModelScope.launch {
            setLoading(true)
            try {
                val name = firebaseUser.displayName ?: ""
                val photo = firebaseUser.photoUrl?.toString() ?: ""
                
                val user = User(
                    id = firebaseUser.uid,
                    email = firebaseUser.email ?: "",
                    displayName = name,
                    photoUrl = photo
                )
                
                // Persist locally for immediate access across screens
                val prefs = getApplication<Application>().getSharedPreferences("SyncPlayPrefs", Context.MODE_PRIVATE)
                prefs.edit()
                    .putString("PREF_DISPLAY_NAME", name)
                    .putString("PREF_AVATAR_URI", photo)
                    .putString("PREF_USER_ID", firebaseUser.uid)
                    .apply()

                userRepository.saveUser(user)
                onUserAuthenticated()
            } catch (e: Exception) {
                setError("Failed to save user data: ${e.message}")
            }
        }
    }
}
