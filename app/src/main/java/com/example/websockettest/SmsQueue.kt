package com.example.websockettest

import android.util.Log
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

/**
 * SMS işlemleri için thread-safe queue sistemi
 * Sıralı işlem garantisi sağlar - aynı anda sadece 1 SMS işlenir
 */
class SmsQueue(
    private val context: android.content.Context,
    private val onSmsSent: (String, String, String) -> Unit, // (number, sms, objectId)
    private val onResult: (TramerResult) -> Unit,
    private val onLog: (String) -> Unit
) {
    
    private val queue = ConcurrentLinkedQueue<WsJob>()
    private val isProcessing = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()
    private val coroutineScope = CoroutineScope(Dispatchers.IO)
    
    // Aktif işlem bilgileri
    private var currentJob: WsJob? = null
    private var currentObjectId: String? = null
    private var currentPlate: String? = null

    // Çoklu SMS cevabı için agregasyon durumu
    private val aggregationWindowMs = 2500L
	private val aggregationSeparator = "" // "" = uç uca; "\n" = satır satır
    private var aggregatedMessages = mutableListOf<String>()
    private var aggregationTimer: Job? = null
    private var lastFromNumber: String? = null
    
    /**
     * Queue'ya yeni job ekler
     */
    fun enqueue(job: WsJob) {
        queue.offer(job)
        onLog("📋 Job eklendi: ${job.objectId} - Kuyruk: ${queue.size}")
        
        // Eğer işlem yapılmıyorsa başlat
        if (!isProcessing.get()) {
            startProcessing()
        }
    }
    
    /**
     * Queue işlemini başlatır
     */
    private fun startProcessing() {
        if (isProcessing.compareAndSet(false, true)) {
            onLog("⚡ Queue işlemi başlatıldı")
            coroutineScope.launch { processQueue() }
        }
    }
    
    /**
     * Queue'yu sıralı olarak işler
     */
    private suspend fun processQueue() {
        val job = queue.poll()
        if (job == null) {
            // İş kalmadı, temizle ve dur
            isProcessing.set(false)
            aggregatedMessages.clear()
            aggregationTimer?.cancel()
            aggregationTimer = null
            lastFromNumber = null
            currentJob = null
            currentObjectId = null
            currentPlate = null
            onLog("✅ Tüm işlemler tamamlandı")
            return
        }
        
        try {
            currentJob = job
            currentObjectId = job.objectId
            currentPlate = extractPlateFromMessage(job.sms) // WebSocket'ten plaka çıkar
            // Yeni job için agregasyon durumunu sıfırla
            aggregatedMessages.clear()
            aggregationTimer?.cancel()
            aggregationTimer = null
            lastFromNumber = null
            
            onLog("🔄 İşleniyor: ${job.objectId}")
            onLog("🚗 Plaka: $currentPlate")
            
            // PendingStore'a objectId'yi kaydet
            val dest = PhoneUtil.normalize(job.number)
            PendingStore.put(context, dest, job.objectId)
            
            // SMS gönder
            onSmsSent(job.number, job.sms, job.objectId)
            onLog("⏳ Cevap bekleniyor...")
            
            // Not: Temizlik ve bir sonrakine geçiş finalizeAggregation içinde yapılır
        } catch (e: Exception) {
            onLog("❌ Hata: ${e.message}")
            // Hata durumunda sıradaki işe geçmeyi dene
            coroutineScope.launch { processQueue() }
        }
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
            // Standart Türk plakası: 34ABC123
            Regex("""\b\d{2,3}[A-Z]{2,3}\d{2,4}\b"""),
            // Boşluklu: 34 ABC 123
            Regex("""\b\d{2,3}\s+[A-Z]{2,3}\s+\d{2,4}\b"""),
            // Tireli: 34-ABC-123
            Regex("""\b\d{2,3}-[A-Z]{2,3}-\d{2,4}\b"""),
            // Noktalı: 34.ABC.123
            Regex("""\b\d{2,3}\.[A-Z]{2,3}\.\d{2,4}\b"""),
            // Sadece rakam ve harf: 34ABC123 (boşluksuz)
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
    
    /**
     * Gelen SMS sonucunu işler ve queue'yu devam ettirir
     */
    fun handleResult(result: TramerResult) {
        if (currentObjectId != result.objectId) {
            onLog("⚠️ Beklenmeyen objectId: ${result.objectId}")
            return
        }

        // Agregasyon: tüm parçaları topla, ya tam parça sayısı tamamlanınca ya da debounce süresi bitince gönder
        lastFromNumber = result.from
        aggregatedMessages.add(result.message)

        val partInfo = extractPartInfo(result.message)
        val expectedTotal = partInfo?.second
        val currentCount = aggregatedMessages.size

        onLog("🧩 Parça alındı ($currentCount${expectedTotal?.let { "/$it" } ?: ""})")

        // Eğer toplam parça sayısı belliyse ve tamamlandıysa hemen finalize et
        if (expectedTotal != null && currentCount >= expectedTotal) {
            finalizeAggregation()
            return
        }

        // Aksi halde debounce penceresini sıfırla
        aggregationTimer?.cancel()
        aggregationTimer = coroutineScope.launch {
            delay(aggregationWindowMs)
            finalizeAggregation()
        }
    }

    private fun finalizeAggregation() {
		val combined = aggregatedMessages.joinToString(separator = aggregationSeparator).trim()
        onLog("🧷 ${aggregatedMessages.size} parça birleştirildi (${combined.length} ch)")

        val result = TramerResult(
            from = lastFromNumber ?: "",
            message = combined,
            objectId = currentObjectId ?: ""
        )

        try {
            onResult(result)
            onLog("🌐 Backend'e gönderildi")
        } catch (e: Exception) {
            onLog("❌ Backend hatası: ${e.message}")
        }

        // Cleanup: bu numara için pending kaydı kaldır
        lastFromNumber?.let { PendingStore.remove(context, it) }

        // Sıradaki job'a geç ve agregasyonu temizle
        aggregatedMessages.clear()
        aggregationTimer?.cancel()
        aggregationTimer = null
        lastFromNumber = null
        currentJob = null
        currentObjectId = null
        currentPlate = null

        if (queue.isEmpty()) {
            isProcessing.set(false)
            onLog("✅ Tüm işlemler tamamlandı")
        } else {
            coroutineScope.launch { processQueue() }
        }
    }

    /** Mesaj içinde (x/y) formatındaki parça bilgisini çıkarır */
    private fun extractPartInfo(message: String): Pair<Int, Int>? {
        val m = Regex("""\((\d+)\/(\d+)\)""", RegexOption.IGNORE_CASE).find(message)
        return if (m != null) {
            val (a, b) = m.destructured
            val cur = a.toIntOrNull() ?: return null
            val tot = b.toIntOrNull() ?: return null
            Pair(cur, tot)
        } else null
    }
    
    /**
     * Mesaj tipini döndürür (SmsReceiver'dan kopyalandı)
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
    
    /**
     * Queue durumunu döndürür
     */
    fun getStatus(): String {
        val size = queue.size
        val processing = isProcessing.get()
        val current = currentObjectId ?: "Yok"
        
        return "Kuyruk: $size, İşleniyor: $processing, Aktif: $current"
    }
    
    /**
     * Queue'yu temizler ve durdurur
     */
    fun clear() {
        queue.clear()
        isProcessing.set(false)
        currentJob = null
        currentObjectId = null
        onLog("🧹 Queue temizlendi")
    }
    
    /**
     * Queue boyutunu döndürür
     */
    fun size(): Int = queue.size
    
    /**
     * İşlem yapılıp yapılmadığını döndürür
     */
    fun isProcessing(): Boolean = isProcessing.get()
    
    /**
     * Şu anda işlenen job'un plaka bilgisini döndürür
     */
    fun getCurrentPlate(): String? = currentPlate
}
