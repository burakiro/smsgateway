package com.example.websockettest

import android.Manifest
import android.os.Bundle
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import org.json.JSONObject
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {

	// ▶️ CANLI: gerçek SMS göndersin (sandbox kapalı)
	private val SANDBOX = false

	// 🛡️ Güvenli test: sadece şu numaralara SMS at (istenmeyen ücretleri engelle)
	// - İstersen buraya test cihazının numarasını ve/veya 5664'ü ekleyebilirsin.
	// - SAFE_MODE=false yaparsan whitelist devre dışı olur.
	private val SAFE_MODE = false
	private val ALLOWLIST = setOf(
		"+905551234567",   // ← sahte test numarası
		"5664",            // ← TRAMER kısa kodu
		"+905386472171"    // ← TRAMER kısa kodu (orijinal)
	)

	// Endpoint aktif → POST'u açıyoruz
	private val CALLBACK_ENABLED = true
	private val CALLBACK_URL = "https://api.eksperden.com/accountManager/platequeryanswer"
	
	// API Key - gerçek key'i buraya koy
	private val API_KEY = "hQA7P48iDmM3uZZXN/XgdbURYB9xSCLs1Cezzech5R8="

	private lateinit var smsQueue: SmsQueue

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		// Runtime permissions
		ActivityCompat.requestPermissions(
			this,
			arrayOf(
				Manifest.permission.SEND_SMS,
				Manifest.permission.RECEIVE_SMS,
				Manifest.permission.READ_SMS,
				Manifest.permission.INTERNET
			),
			101
		)

		// Basit UI
		val root = LinearLayout(this).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(24, 24, 24, 24)
		}
		val tvState = TextView(this).apply { text = "Durum: Başlatılıyor..." }
		val tvQueueStatus = TextView(this).apply { text = "Queue: Hazır" }
		val tvLog = TextView(this).apply { textSize = 12f }

		root.addView(tvState)
		root.addView(tvQueueStatus)
		root.addView(ScrollView(this).apply { addView(tvLog) })
		setContentView(root)

		fun log(line: String) {
			runOnUiThread {
				val timestamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
				tvLog.append("[$timestamp] $line\n")
				(tvLog.parent as? ScrollView)?.post {
					(tvLog.parent as ScrollView).fullScroll(ScrollView.FOCUS_DOWN)
				}
			}
		}
		
		// Queue durumu güncelleme fonksiyonu
		fun updateQueueStatus() {
			runOnUiThread {
				tvQueueStatus.text = "Queue: ${smsQueue.getStatus()}"
			}
		}

		// SMS Queue initialize et (UI logları için)
		smsQueue = SmsQueue(
			context = this,
			onSmsSent = { number, sms, objectId ->
				log("📤 SMS gönderiliyor: $number")
				SmsSender.sendText(this@MainActivity, number, sms)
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

		// Foreground service'i başlat
		androidx.core.content.ContextCompat.startForegroundService(
			this,
			android.content.Intent(this, GatewayService::class.java)
		)
		log("🚀 GatewayService başlatıldı")
	}

	override fun onDestroy() {
		super.onDestroy()
		TramerBus.onResult = null
	}

	private fun postResult(result: TramerResult, log: (String) -> Unit) {
		// OkHttp client oluştur
		val client = OkHttpClient.Builder()
			.connectTimeout(10, TimeUnit.SECONDS)
			.writeTimeout(10, TimeUnit.SECONDS)
			.readTimeout(10, TimeUnit.SECONDS)
			.build()

		// Backend'in beklediği JSON parametreleri hazırla
		val plate = smsQueue.getCurrentPlate() ?: extractPlateFromMessage(result.message)
		val jsonBody = JSONObject().apply {
			put("api_key", API_KEY)
			put("object_id", result.objectId)
			put("plate", plate) // WebSocket'ten çıkarılan plaka
			put("record", result.message) // Gelen SMS'in tamamı
		}

		val requestBody = jsonBody.toString().toRequestBody("application/json".toMediaType())

		val request = Request.Builder()
			.url(CALLBACK_URL)
			.post(requestBody)
			.addHeader("Content-Type", "application/json")
			.addHeader("accept", "application/json")
			.build()

		log("🌐 Backend'e gönderiliyor...")
		log("🔗 URL: $CALLBACK_URL")
		log("📋 Plate: $plate (${if (smsQueue.getCurrentPlate() != null) "WebSocket" else "SMS"})")
		log("🧾 Body: ${jsonBody.toString()}")

		client.newCall(request).enqueue(object : Callback {
			override fun onFailure(call: Call, e: IOException) {
				log("❌ Bağlantı hatası: ${e.message}")
			}

			override fun onResponse(call: Call, response: Response) {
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

	/**
	 * SMS mesajından plaka numarasını çıkarır
	 * Örnek: "HASAR 34ABC123" -> "34ABC123"
	 */
	private fun extractPlateFromMessage(message: String): String {
		// Debug log'u ekle
		android.util.Log.d("PLATE_EXTRACT", "Original message: '$message'")
		
		// Farklı plaka pattern'leri dene
		val patterns = listOf(
			Regex("""\b\d{2,3}[A-Z]{2,3}\d{2,4}\b"""),
			Regex("""\b\d{2,3}\s+[A-Z]{2,3}\s+\d{2,4}\b"""),
			Regex("""\b\d{2,3}-[A-Z]{2,3}-\d{2,4}\b"""),
			Regex("""\b\d{2,3}\.[A-Z]{2,3}\.\d{2,4}\b"""),
			Regex("""\b\d{2,3}[A-Z]{2,3}\d{2,4}\b""")
		)
		
		for (pattern in patterns) {
			val match = pattern.find(message)
			if (match != null) {
				val extractedPlate = match.value.replace(Regex("""[\s\-\.]"""), "")
				android.util.Log.d("PLATE_EXTRACT", "Found plate with pattern: '$extractedPlate'")
				return extractedPlate
			}
		}
		
		android.util.Log.d("PLATE_EXTRACT", "No plate found in message")
		return ""
	}
}
