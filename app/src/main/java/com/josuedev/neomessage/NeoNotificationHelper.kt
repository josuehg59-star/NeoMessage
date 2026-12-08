package com.josuedev.neomessage

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat

object NeoNotificationHelper {
    private const val CHANNEL_ID = "neo_messages"
    const val KEY_QUICK_REPLY = "key_quick_reply_text"
    private var lastMessageId: String? = null

    /**
     * Muestra la notificación en el teléfono y sincroniza instantáneamente con Relojes Inteligentes
     * (Wear OS, Apple Watch, Samsung Galaxy Watch, Huawei, Xiaomi, Garmin, Amazfit).
     * Incluye respuesta por voz o teclado directamente desde la muñeca.
     */
    fun showNotification(
        context: Context,
        title: String,
        message: String,
        messageId: String,
        videoUrl: String = "",
        chatId: String = "",
        otherPhone: String = ""
    ) {
        if (messageId == lastMessageId) return
        lastMessageId = messageId

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifId = messageId.hashCode()

        // MODO PRIVACIDAD INVISIBLE: Si el chat está oculto con PIN, camuflar 100% la notificación
        val isPrivateHiddenChat = NeoHiddenChatsManager.isPhoneOrChatHidden(context, chatId, otherPhone)
        val displayTitle = if (isPrivateHiddenChat) "NeoMessage" else title
        val displayMessage = if (isPrivateHiddenChat) "Tienes una nueva notificación" else message

        // 1. Intent para abrir el chat al tocar la notificación
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (videoUrl.isNotEmpty() && !isPrivateHiddenChat) putExtra("VIDEO_URL", videoUrl)
            if (chatId.isNotEmpty() && !isPrivateHiddenChat) putExtra("CHAT_ID", chatId)
        }

        val pendingIntent = PendingIntent.getActivity(
            context, notifId, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // 2. Canal de Notificación de Alta Prioridad
        val channelId = "neo_messages_fast"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Mensajes NeoMessage",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notificaciones instantáneas de mensajes compatibles con Smartwatch"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 150, 80, 150)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }

        // 3. RESPUESTA RÁPIDA PARA RELOJES INTELIGENTES (WEAR OS / GALAXY WATCH / APPLE WATCH)
        val remoteInput = RemoteInput.Builder(KEY_QUICK_REPLY)
            .setLabel("Responder desde el reloj...")
            .setChoices(arrayOf("¡Entendido! 👍", "OK", "En un momento te llamo", "Estoy ocupado", "Voy en camino 🚗"))
            .build()

        val replyIntent = Intent(context, SmartwatchReplyReceiver::class.java).apply {
            putExtra("EXTRA_CHAT_ID", chatId)
            putExtra("EXTRA_OTHER_PHONE", otherPhone)
            putExtra("EXTRA_NOTIFICATION_ID", notifId)
        }

        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            notifId + 1,
            replyIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Responder",
            replyPendingIntent
        ).addRemoteInput(remoteInput)
         .setAllowGeneratedReplies(true)
         .build()

        // 4. Extensión para Wearable / Reloj Inteligente
        val wearableExtender = NotificationCompat.WearableExtender()
            .addAction(replyAction)
            .setHintHideIcon(false)

        // 5. Construcción de Notificación con Compatibilidad de Reloj (y modo discreto en chats privados)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(displayTitle)
            .setContentText(displayMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(displayMessage))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setOngoing(false)
            .setAutoCancel(true)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            .setVibrate(longArrayOf(0, 150, 80, 150))
            .setVisibility(if (isPrivateHiddenChat) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)

        if (!isPrivateHiddenChat) {
            builder.addAction(replyAction)
            builder.extend(wearableExtender)
        }

        notificationManager.notify(notifId, builder.build())
    }

    fun showCallNotification(
        context: Context,
        callerName: String,
        callerId: String = "",
        channelId: String = "",
        isVideo: Boolean = false
    ) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Canal de llamadas visual de alta prioridad SIN sonido duplicado
        // (El sonido y vibración limpios los gestiona únicamente NeoCallToneManager para evitar doble timbre)
        val callChannelId = "neo_calls_hd_v2"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                callChannelId,
                "Llamadas NeoMessage HD",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alertas visuales de llamadas entrantes (timbre limpio gestionado por NeoCallToneManager)"
                setSound(null, null)
                enableVibration(false)
                enableLights(true)
                lightColor = android.graphics.Color.GREEN
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }

        // Intent principal / pantalla completa para mostrar pantalla de Contestar/Rechazar
        val showIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(CallActionReceiver.EXTRA_CALL_ACTION, "SHOW")
            putExtra(CallActionReceiver.EXTRA_CALLER_NAME, callerName)
            putExtra(CallActionReceiver.EXTRA_CALLER_ID, callerId)
            putExtra(CallActionReceiver.EXTRA_CHANNEL_ID, channelId)
            putExtra(CallActionReceiver.EXTRA_IS_VIDEO, isVideo)
        }
        val showPendingIntent = PendingIntent.getActivity(
            context, 7701, showIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Botón CONTESTAR directo desde notificación o pantalla bloqueada
        val answerIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(CallActionReceiver.EXTRA_CALL_ACTION, "ANSWER")
            putExtra(CallActionReceiver.EXTRA_CALLER_NAME, callerName)
            putExtra(CallActionReceiver.EXTRA_CALLER_ID, callerId)
            putExtra(CallActionReceiver.EXTRA_CHANNEL_ID, channelId)
            putExtra(CallActionReceiver.EXTRA_IS_VIDEO, isVideo)
        }
        val answerPendingIntent = PendingIntent.getActivity(
            context, 7702, answerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Botón RECHAZAR directo sin abrir la app
        val declineIntent = Intent(context, CallActionReceiver::class.java).apply {
            action = CallActionReceiver.ACTION_DECLINE_CALL
            putExtra(CallActionReceiver.EXTRA_CHANNEL_ID, channelId)
        }
        val declinePendingIntent = PendingIntent.getBroadcast(
            context, 7703, declineIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val callTitle = if (isVideo) "📹 VIDEOLLAMADA ENTRANTE" else "📞 LLAMADA ENTRANTE"
        val builder = NotificationCompat.Builder(context, callChannelId)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(callTitle)
            .setContentText("$callerName te está llamando...")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true)
            .setFullScreenIntent(showPendingIntent, true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(showPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "❌ RECHAZAR", declinePendingIntent)
            .addAction(android.R.drawable.ic_menu_call, "✅ CONTESTAR", answerPendingIntent)
            .extend(NotificationCompat.WearableExtender()) // Vibración y aviso en el Smartwatch

        notificationManager.notify(777, builder.build())
    }

    fun cancelCallNotification(context: Context) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(777)
    }

    private var mediaPlayer: android.media.MediaPlayer? = null

    fun dispararAlarmaFuerte(context: Context) {
        try {
            if (mediaPlayer == null) {
                val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                mediaPlayer = android.media.MediaPlayer.create(context, alarmUri)
                mediaPlayer?.isLooping = true
                mediaPlayer?.setAudioStreamType(android.media.AudioManager.STREAM_ALARM)
                mediaPlayer?.start()
            }
        } catch (e: Exception) {
            android.util.Log.e("TITAN_ALARM", "Error sirena: ${e.message}")
        }
    }

    fun detenerAlarma() {
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
    }

    fun isAlarmaSonando(): Boolean = mediaPlayer?.isPlaying ?: false
}
