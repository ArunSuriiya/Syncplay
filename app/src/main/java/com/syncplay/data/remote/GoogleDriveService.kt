package com.syncplay.data.remote

import android.content.Context
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.api.client.extensions.android.http.AndroidHttp
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.googleapis.json.GoogleJsonResponseException
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class GoogleDriveService(private val context: Context) {

    private val driveService: Drive? by lazy {
        val account = GoogleSignIn.getLastSignedInAccount(context) ?: return@lazy null
        val credential = GoogleAccountCredential.usingOAuth2(
            context,
            listOf(DriveScopes.DRIVE)
        ).apply {
            selectedAccountName = account.email
        }

        Drive.Builder(
            AndroidHttp.newCompatibleTransport(),
            GsonFactory.getDefaultInstance(),
            credential
        ).setApplicationName("SyncPlay")
            .build()
    }

    suspend fun listVideos(): List<DriveFile> = withContext(Dispatchers.IO) {
        val service = driveService ?: return@withContext emptyList()
        
        try {
            val result = service.files().list()
                .setQ("mimeType contains 'video/' and trashed = false")
                .setFields("files(id, name, mimeType, size, webContentLink, shared)")
                .execute()

            val files = result.files ?: emptyList()
            android.util.Log.d("GoogleDriveService", "Found ${files.size} videos")
            
            files.map {
                val fileId = it.id ?: ""
                DriveFile(
                    id = fileId,
                    name = it.name ?: "Unknown",
                    mimeType = it.mimeType ?: "",
                    size = it.getSize()?.toLong() ?: 0L,
                    streamUrl = "https://drive.google.com/uc?id=$fileId&export=download",
                    isShared = it.getShared() ?: false
                )
            }
        } catch (e: GoogleJsonResponseException) {
            val errorMsg = "Drive API Error (${e.statusCode}): ${e.details?.message}"
            android.util.Log.e("GoogleDriveService", errorMsg, e)
            e.printStackTrace()
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(context, errorMsg, android.widget.Toast.LENGTH_LONG).show()
            }
            emptyList()
        } catch (e: Exception) {
            val errorMsg = "Error listing videos: ${e.javaClass.simpleName} - ${e.message ?: e.localizedMessage ?: "No message"}"
            android.util.Log.e("GoogleDriveService", errorMsg, e)
            e.printStackTrace()
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(context, errorMsg, android.widget.Toast.LENGTH_LONG).show()
            }
            emptyList()
        }
    }

    suspend fun getAccessToken(): String? = withContext(Dispatchers.IO) {
        val account = GoogleSignIn.getLastSignedInAccount(context) ?: return@withContext null
        val credential = GoogleAccountCredential.usingOAuth2(
            context,
            listOf(DriveScopes.DRIVE)
        ).apply {
            selectedAccountName = account.email
        }
        try {
            credential.token
        } catch (e: Exception) {
            android.util.Log.e("GoogleDriveService", "Token fetch failed", e)
            null
        }
    }

    fun getStreamUrl(fileId: String): String {
        return "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
    }

    suspend fun shareFileWithAnyone(fileId: String): Boolean = withContext(Dispatchers.IO) {
        val service = driveService ?: return@withContext false
        try {
            val permission = com.google.api.services.drive.model.Permission()
                .setType("anyone")
                .setRole("reader")
            service.permissions().create(fileId, permission).execute()
            true
        } catch (e: Exception) {
            val errorMsg = "Error sharing file: ${e.localizedMessage}"
            android.util.Log.e("GoogleDriveService", errorMsg, e)
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(context, errorMsg, android.widget.Toast.LENGTH_LONG).show()
            }
            false
        }
    }

    data class DriveFile(
        val id: String,
        val name: String,
        val mimeType: String,
        val size: Long,
        val streamUrl: String,
        var isShared: Boolean = false
    )
}
