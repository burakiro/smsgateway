package com.example.websockettest

import android.os.Handler
import android.os.Looper
import okhttp3.*
import okio.ByteString
import java.util.concurrent.TimeUnit

class WsClient(
    private val url: String,
    private val onMessage: (String) -> Unit,
    private val onState: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var ws: WebSocket? = null
    private val main = Handler(Looper.getMainLooper())

    fun connect() {
        onState("connecting → $url")
        val req = Request.Builder().url(url).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onState("connected (code=${response.code})")
                // İstersen burada bir başlangıç “ping”i atabilirsin:
                // send("""{"action":"ping"}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                onMessage(text)
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                onMessage("BINARY ${bytes.size} bytes")
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                onState("closing: $code $reason")
                webSocket.close(code, reason)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onState("closed: $code $reason")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val rc = response?.code?.toString() ?: "-"
                onState("failed: $rc, ${t.message ?: t.javaClass.simpleName}")
                reconnect()
            }
        })
    }

    private fun reconnect() {
        main.postDelayed({ connect() }, 2000)
    }

    fun send(text: String): Boolean {
        val ok = ws?.send(text) ?: false
        if (!ok) onState("send failed (socket not open)")
        return ok
    }

    fun close() {
        ws?.close(1000, "bye")
        ws = null
    }
}
