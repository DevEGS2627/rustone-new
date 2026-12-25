package com.itsyourap.rustone.telecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.itsyourap.rustone.MainActivity
import com.itsyourap.rustone.jio.SipCredentialsStore

/**
 * Keeps the SIP registration alive while RusTone is in the background.
 * The service never exposes SIP passwords in notifications or intents.
 */
class SipRegistrationService : Service() {
    override fun onCreate() {
        super.onCreate()
        SipCallBridge.setApplicationContext(this)
        runCatching { RusTonePhoneAccount.register(this) }
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "RusTone calling", NotificationManager.IMPORTANCE_LOW)
            )
        }
        startForeground(NOTIFICATION_ID, buildNotification("Starting Jio voice registration…"))
        SipCallBridge.setBackgroundStateListener { state, detail ->
            val text = when (state) {
                SipCallBridge.State.REGISTERING -> "Connecting to Jio voice service…"
                SipCallBridge.State.REGISTERED -> "Jio voice service registered"
                SipCallBridge.State.INCOMING -> "Incoming Jio fixed-line call — tap to open RusTone"
                SipCallBridge.State.RINGING -> "Outgoing call ringing"
                SipCallBridge.State.CONNECTED -> "Call in progress"
                SipCallBridge.State.FAILED -> "Voice service error — open RusTone"
                SipCallBridge.State.ENDED -> "Jio voice service running"
            }
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val credentials = SipCredentialsStore(this).load()
        if (credentials == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        Thread {
            try {
                SipCallBridge.start(credentials)
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification("Jio voice service running"))
            } catch (e: Exception) {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification("Voice registration could not start. Open RusTone to retry."))
            }
        }.start()
        return START_STICKY
    }

    private fun buildNotification(message: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle("RusTone")
                .setContentText(message)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
                .setContentIntent(openApp)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle("RusTone")
                .setContentText(message)
                .setOngoing(true)
                .setContentIntent(openApp)
                .build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "rustone_sip"
        private const val NOTIFICATION_ID = 6811
    }
}
