package com.example.websockettest

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (msgs.isEmpty()) return

        val from = msgs[0].displayOriginatingAddress ?: return
        val body = msgs.joinToString(separator = "") { it.displayMessageBody ?: "" }

        val normFrom = PhoneUtil.normalize(from)
        // Artık tek parça filtrelemesi yok; eşleşen objectId varsa tüm mesajları iletiriz
        val objectId = PendingStore.peek(context, normFrom)

        Log.i("SMS", "IN from=$from objId=$objectId")

        if (objectId != null) {
            // Tüm mesajları akışa ilet (agregasyon SmsQueue içinde yapılacak)
            TramerBus.onResult?.invoke(
                TramerResult(
                    from = normFrom,
                    message = body,
                    objectId = objectId
                )
            )
        }
    }
}

/**
 * Mesajın önemli olup olmadığını kontrol eder
 * Sadece (1/2) mesajları önemli kabul edilir
 */
private fun isImportantMessage(message: String): Boolean {
    // Eski davranış geriye dönük: her zaman true kabul et (artık filtre yok)
    return true
}

/**
 * Mesaj tipini döndürür
 */
private fun getMessageType(message: String): String {
    return when {
        Regex("""\(1/2\)""", RegexOption.IGNORE_CASE).containsMatchIn(message) -> "(1/2) - Important"
        Regex("""\(2/2\)""", RegexOption.IGNORE_CASE).containsMatchIn(message) -> "(2/2) - Legal Warning"
        Regex("""\(1/3\)""", RegexOption.IGNORE_CASE).containsMatchIn(message) -> "(1/3) - Important"
        Regex("""\(2/3\)""", RegexOption.IGNORE_CASE).containsMatchIn(message) -> "(2/3) - Continuation"
        Regex("""\(3/3\)""", RegexOption.IGNORE_CASE).containsMatchIn(message) -> "(3/3) - Legal Warning"
        else -> "Single message"
    }
}

/** Basit process-içi callback */
object TramerBus {
    var onResult: ((TramerResult) -> Unit)? = null
}
