package com.example.websockettest

data class WsJob(
    val number: String,   // SMS gönderilecek numara (ör. +90555..., 5664)
    val sms: String,      // Gönderilecek metin
    val objectId: String  // Korelasyon için ID
)

data class TramerResult(
    val from: String,     // Gelen SMS'in numarası
    val message: String,  // Gelen SMS içeriği (aynen)
    val objectId: String, // Eşleştirilen objectId
    val ts: Long = System.currentTimeMillis()
)

object PhoneUtil {
    /** + ve rakamlar kalsın; boşluk, parantez, tireleri at. Kısa kodlar (5664) korunur. */
    fun normalize(num: String): String =
        num.trim().replace(Regex("""[\s\-\(\)]"""), "")
}
