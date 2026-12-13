package com.davidsakbulut.porthole.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.davidsakbulut.porthole.MainActivity
import com.davidsakbulut.porthole.R
import com.davidsakbulut.porthole.i18n.Localized

/**
 * Keeps the phone usable as the PC's camera and microphone while PORTHOLE is
 * in the background or the screen is off. Android only lets an app use the
 * camera and microphone from the background through a foreground service that
 * was started while the app was on screen, so the app starts this as soon as
 * it connects.
 */
class MediaService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val types = grantedTypes(this)
        if (types == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Started with plain startService, so failing here only means no background
        // camera; startForegroundService would make Android kill the app instead.
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), types)
        }
        if (started.isFailure) stopSelf()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val text = Localized.context(this)
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Creating an existing channel again only renames it: keeps it in the app language.
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, text.getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                    description = text.getString(R.string.notif_channel_desc)
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text.getString(R.string.notif_title))
            .setContentText(text.getString(R.string.notif_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "porthole-link"
        private const val NOTIFICATION_ID = 7437

        /**
         * Foreground-service types for the media permissions already granted;
         * Android refuses a camera or microphone service without them.
         */
        // MANIFEST is a compile-time constant; before Android 10 the type is ignored anyway.
        @SuppressLint("InlinedApi")
        fun grantedTypes(context: Context): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                return ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
            }
            var types = 0
            if (granted(context, Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (granted(context, Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            return types
        }

        private fun granted(context: Context, permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        /**
         * Starts (or refreshes) the service. Fails quietly when Android does not
         * allow it right now, e.g. a reconnect while the app is in the background.
         */
        fun start(context: Context) {
            if (grantedTypes(context) == 0) return
            runCatching { context.startService(Intent(context, MediaService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MediaService::class.java))
        }
    }
}
