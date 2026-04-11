package com.syncplay.service

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class SyncNotificationListenerService : NotificationListenerService() {

    companion object {
        private var instance: SyncNotificationListenerService? = null
        
        fun getMediaController(context: Context, packageName: String): MediaController? {
            val sessions = instance?.let { 
                val mm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as android.media.session.MediaSessionManager
                mm.getActiveSessions(ComponentName(context, SyncNotificationListenerService::class.java))
            }
            return sessions?.find { it.packageName == packageName }
        }
        
        fun isRunning(): Boolean = instance != null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        Log.d("SyncNotifListener", "Connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        instance = null
        Log.d("SyncNotifListener", "Disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // We don't necessarily need to monitor notifications reactively, 
        // as we can query active sessions when needed.
    }
}
