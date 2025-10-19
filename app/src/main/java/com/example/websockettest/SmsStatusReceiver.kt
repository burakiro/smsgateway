package com.example.websockettest

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.util.Log

class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "SMS_SENT" -> {
                val msg = when (resultCode) {
                    Activity.RESULT_OK -> "SMS sent"
                    SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "SMS generic failure"
                    SmsManager.RESULT_ERROR_NO_SERVICE -> "No service"
                    SmsManager.RESULT_ERROR_NULL_PDU -> "Null PDU"
                    SmsManager.RESULT_ERROR_RADIO_OFF -> "Radio off"
                    else -> "Unknown"
                }
                Log.i("SMS", msg)
            }
            "SMS_DELIVERED" -> {
                Log.i("SMS", "delivered=${resultCode == Activity.RESULT_OK}")
            }
        }
    }
}
