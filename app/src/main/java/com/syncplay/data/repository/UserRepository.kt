package com.syncplay.data.repository

import com.google.firebase.database.FirebaseDatabase
import com.syncplay.data.model.User
import com.syncplay.util.Constants
import kotlinx.coroutines.tasks.await

class UserRepository {
    private val database = FirebaseDatabase.getInstance(Constants.REALTIME_DATABASE_URL)
    private val usersRef = database.reference.child("users")

    suspend fun saveUser(user: User) {
        usersRef.child(user.id).setValue(user).await()
    }
}
