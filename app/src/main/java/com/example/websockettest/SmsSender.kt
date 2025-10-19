package com.example.websockettest

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager

object SmsSender {
    fun sendText(context: Context, dest: String, body: String) {
        val sentPI = PendingIntent.getBroadcast(
            context, 0, Intent("SMS_SENT"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val deliveredPI = PendingIntent.getBroadcast(
            context, 0, Intent("SMS_DELIVERED"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val mgr = SmsManager.getDefault()
        val parts = mgr.divideMessage(body)

        if (parts.size > 1) {
            // SmsManager#sendMultipartTextMessage -> ArrayList<String>, ArrayList<PendingIntent>
            val arrParts = ArrayList(parts)  // ArrayList<String>
            val sentIntents = ArrayList<PendingIntent>(arrParts.size).apply {
                repeat(arrParts.size) { add(sentPI) }
            }
            val deliveredIntents = ArrayList<PendingIntent>(arrParts.size).apply {
                repeat(arrParts.size) { add(deliveredPI) }
            }

            mgr.sendMultipartTextMessage(dest, null, arrParts, sentIntents, deliveredIntents)
        } else {
            mgr.sendTextMessage(dest, null, body, sentPI, deliveredPI)
        }
    }
}
