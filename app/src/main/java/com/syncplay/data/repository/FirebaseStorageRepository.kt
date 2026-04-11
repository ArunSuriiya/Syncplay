package com.syncplay.data.repository

import android.net.Uri
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.tasks.await

class FirebaseStorageRepository {
    private val storage = FirebaseStorage.getInstance()
    private val avatarsRef = storage.reference.child("avatars")

    suspend fun uploadAvatar(userId: String, uri: Uri): String {
        val fileRef = avatarsRef.child("$userId.jpg")
        fileRef.putFile(uri).await()
        return fileRef.downloadUrl.await().toString()
    }
}
