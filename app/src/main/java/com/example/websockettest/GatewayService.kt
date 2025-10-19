package com.example.websockettest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class GatewayService : Service() {

    private lateinit var ws: WsClient
    private lateinit var smsQueue: SmsQueue

    override fun onCreate() {
        super.onCreate()
        startInForeground()

        // Basit log fonksiyonu
        fun log(line: String) {
            android.util.Log.i("GatewayService", line)
        }

        // UI yok; minimal status güncelleyici
        fun updateQueueStatus() {}

        smsQueue = SmsQueue(
            context = this,
            onSmsSent = { number, sms, objectId ->
                log("📤 SMS gönderiliyor: $number")
                SmsSender.sendText(this@GatewayService, number, sms)
                updateQueueStatus()
            },
            onResult = { result ->
                log("📥 Sonuç alındı: ${result.objectId}")
                postResult(result, ::log)
                updateQueueStatus()
            },
            onLog = { message ->
                log(message)
                updateQueueStatus()
            }
        )

        ws = WsClient(
            url = BuildConfig.WS_URL,
            onMessage = { raw ->
                log("📡 WebSocket mesajı alındı")
                parseWsJob(raw)?.let { job ->
                    log("✅ Job parse edildi: ${job.objectId}")
                    smsQueue.enqueue(job)
                    updateQueueStatus()
                } ?: log("❌ WebSocket mesajı parse edilemedi")
            },
            onState = { state ->
                log("🔗 WebSocket: $state")
            }
        )
        log("🚀 GatewayService WS bağlanıyor...")
        ws.connect()

        // SMS sonuçları için callback
        TramerBus.onResult = { result ->
            log("📱 SMS sonucu alındı: ${result.from}")
            smsQueue.handleResult(result)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Süreklilik için yeniden başlat
        startService(Intent(this, GatewayService::class.java))
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        try { ws.close() } catch (_: Exception) {}
        TramerBus.onResult = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startInForeground() {
        val channelId = "gateway_service"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "Gateway Service", NotificationManager.IMPORTANCE_LOW)
            manager.createNotificationChannel(ch)
        }
        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("SMS Gateway çalışıyor")
                .setContentText("Arkaplanda aktif")
                .setSmallIcon(R.mipmap.ic_launcher)
                .build()
        } else {
            Notification.Builder(this)
                .setContentTitle("SMS Gateway çalışıyor")
                .setContentText("Arkaplanda aktif")
                .setSmallIcon(R.mipmap.ic_launcher)
                .build()
        }
        startForeground(1001, notification)
    }

    private fun parseWsJob(raw: String): WsJob? = try {
        val o = org.json.JSONObject(raw)
        WsJob(
            number = o.getString("number"),
            sms = o.getString("sms"),
            objectId = o.getString("objectId")
        )
    } catch (_: Exception) { null }

    private fun postResult(result: TramerResult, log: (String) -> Unit) {
        // MainActivity.postResult ile aynı mantık; küçük tekrar
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()

        val plate = smsQueue.getCurrentPlate() ?: extractPlateFromMessage(result.message)
        val jsonBody = org.json.JSONObject().apply {
            put("api_key", BuildConfig.API_KEY)
            put("object_id", result.objectId)
            put("plate", plate)
            put("record", result.message)
        }

        val requestBody = jsonBody.toString().toRequestBody("application/json".toMediaType())
        val request = okhttp3.Request.Builder()
            .url(BuildConfig.CALLBACK_URL)
            .post(requestBody)
            .addHeader("Content-Type", "application/json")
            .addHeader("accept", "application/json")
            .build()

        log("🌐 Backend'e gönderiliyor...")
        log("🔗 URL: ${BuildConfig.CALLBACK_URL}")
        log("📋 Plate: $plate (${if (smsQueue.getCurrentPlate() != null) "WebSocket" else "SMS"})")
        log("🧾 Body: ${jsonBody.toString()}")

        client.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                log("❌ Bağlantı hatası: ${e.message}")
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val body = try { response.body?.string() } catch (_: Exception) { null }
                if (response.isSuccessful) {
                    log("✅ Backend başarılı: ${response.code}")
                } else {
                    log("❌ Backend hatası: ${response.code}")
                }
                if (!body.isNullOrEmpty()) log("📨 Response: $body")
                response.close()
            }
        })
    }

    private fun extractPlateFromMessage(message: String): String {
        val patterns = listOf(
            Regex("""\b\d{2,3}[A-Z]{2,3}\d{2,4}\b"""),
            Regex("""\b\d{2,3}\s+[A-Z]{2,3}\s+\d{2,4}\b"""),
            Regex("""\b\d{2,3}-[A-Z]{2,3}-\d{2,4}\b"""),
            Regex("""\b\d{2,3}\.[A-Z]{2,3}\.\d{2,4}\b"""),
            Regex("""\b\d{2,3}[A-Z]{2,3}\d{2,4}\b""")
        )
        for (p in patterns) {
            val m = p.find(message)
            if (m != null) return m.value.replace(Regex("""[\s\-\.]"""), "")
        }
        return ""
    }
}

// Modern OkHttp extension'larını kullanıyoruz (importlar yukarıda)


