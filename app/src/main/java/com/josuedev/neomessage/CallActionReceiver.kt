package com.josuedev.neomessage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.database.FirebaseDatabase

/**
 * Receptor para rechazar llamadas directamente desde la notificación o pantalla de bloqueo
 * sin necesidad de abrir la aplicación (estilo WhatsApp / Teléfono normal).
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action == ACTION_DECLINE_CALL) {
            val channelId = intent.getStringExtra(EXTRA_CHANNEL_ID) ?: ""
            NeoCallToneManager.stopAllTones(context)
            NeoNotificationHelper.cancelCallNotification(context)
            NeoCallStateHolder.incomingCall.value = null
            NeoCallStateHolder.pendingAutoAnswer.value = null

            try {
                val sp = context.getSharedPreferences("NeoPrefs", Context.MODE_PRIVATE)
                val rawPhone = sp.getString("user_phone", "") ?: ""
                val cleanMy = NeoUtils.sanitizeId(rawPhone)
                val db = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                if (cleanMy.isNotEmpty()) db.getReference("calls").child(cleanMy).removeValue()
                if (rawPhone.isNotEmpty() && rawPhone != cleanMy) db.getReference("calls").child(rawPhone).removeValue()
                if (channelId.isNotEmpty()) {
                    db.getReference("calls_live").child(channelId).child("ended").setValue(true)
                }
            } catch (_: Exception) {}
        }
    }

    companion object {
        const val ACTION_DECLINE_CALL = "com.josuedev.neomessage.ACTION_DECLINE_CALL"
        const val EXTRA_CALL_ACTION = "EXTRA_CALL_ACTION"
        const val EXTRA_CALLER_NAME = "EXTRA_CALLER_NAME"
        const val EXTRA_CALLER_ID = "EXTRA_CALLER_ID"
        const val EXTRA_CHANNEL_ID = "EXTRA_CHANNEL_ID"
        const val EXTRA_IS_VIDEO = "EXTRA_IS_VIDEO"
    }
}
