package com.chip.notifier

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class CallMessagingService : FirebaseMessagingService() {

    private val dbUrl = "https://chip-fcd53-default-rtdb.europe-west1.firebasedatabase.app"

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val prefs = getSharedPreferences("chip_notifier_prefs", MODE_PRIVATE)
        val username = prefs.getString("username", null) ?: return
        if (FirebaseAuth.getInstance().currentUser == null) return
        FirebaseDatabase.getInstance(dbUrl)
            .getReference("fcmTokens/$username")
            .setValue(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val type = data["type"]

        if (type == "cancel_call") {
            cancelIncomingCallNotification(this)
            return
        }

        if (type != "incoming_call") return

        val callId = data["callId"] ?: ""
        if (callId.isNotEmpty() && FirebaseAuth.getInstance().currentUser != null) {
            val callRef = FirebaseDatabase.getInstance(dbUrl).getReference("calls/$callId")
            callRef.get().addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    cancelIncomingCallNotification(this)
                    return@addOnSuccessListener
                }
                val status = snap.child("status").value?.toString()
                if (status == "offered") {
                    callRef.child("status").setValue("ringing")
                }
                if (status == "offered" || status == "ringing") {
                    showPromoCallNotification(this)
                }
            }.addOnFailureListener {
                showPromoCallNotification(this)
            }
        } else {
            showPromoCallNotification(this)
        }
    }

    companion object {
        const val CHANNEL_ID = "chip_moda_alerts_v1"
        const val NOTIFICATION_ID = 9001
        const val NOTIFICATION_TEXT = "CHIP Moda - Saatlik fırsat indirimler"

        fun cancelIncomingCallNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFICATION_ID)
        }

        fun showPromoCallNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()

                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "CHIP Moda Bildirimleri",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "CHIP Moda bildirimleri"
                    setSound(ringtoneUri, audioAttrs)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
                    lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
                }
                manager.createNotificationChannel(channel)
            }

            val dismissIntent = Intent(context, NotificationDismissReceiver::class.java).apply {
                putExtra("notification_id", NOTIFICATION_ID)
            }

            val dismissPendingIntent = PendingIntent.getBroadcast(
                context,
                NOTIFICATION_ID,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(NOTIFICATION_TEXT)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setSound(ringtoneUri)
                .setVibrate(longArrayOf(0, 800, 400, 800, 400, 800))
                .setAutoCancel(true)
                .setTimeoutAfter(60_000)
                .setContentIntent(dismissPendingIntent)
                .build()

            manager.notify(NOTIFICATION_ID, notification)
        }
    }
}
