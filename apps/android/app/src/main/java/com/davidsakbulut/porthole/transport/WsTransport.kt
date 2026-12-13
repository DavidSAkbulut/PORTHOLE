package com.davidsakbulut.porthole.transport

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/**
 * Thin OkHttp WebSocket wrapper. Each [connect] opens a fresh socket; callbacks
 * from a socket that has since been replaced or closed are ignored, so a stale
 * failure can never clobber the state of a newer connection. [invalidAddress]
 * gives the (localized) reason reported for a URL OkHttp cannot parse.
 */
class WsTransport(private val invalidAddress: () -> String) {
    interface Listener {
        fun onOpen()
        fun onMessage(text: String)
        fun onBinary(bytes: ByteArray)
        /** [error] is null for a clean close; [httpCode] is set when the upgrade was refused. */
        fun onClosed(error: String?, httpCode: Int?)
    }

    private val client = OkHttpClient.Builder()
        // A busy Bluetooth link can hold a pong back for a few seconds.
        .pingInterval(30, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var ws: WebSocket? = null

    fun connect(url: String, listener: Listener) {
        close()
        val request = runCatching { Request.Builder().url(url).build() }.getOrElse {
            listener.onClosed(invalidAddress(), null)
            return
        }
        ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket === ws) listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket === ws) listener.onMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (webSocket === ws) listener.onBinary(bytes.toByteArray())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === ws) {
                    ws = null
                    listener.onClosed(t.message ?: t.javaClass.simpleName, response?.code)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket === ws) {
                    ws = null
                    listener.onClosed(null, null)
                }
            }
        })
    }

    fun send(json: String): Boolean = ws?.send(json) ?: false

    /**
     * Sends one media message, or drops it (false) while more than [maxQueued]
     * bytes still wait to go out. Camera and microphone are live streams: on a
     * slow link (Bluetooth) old frames are worthless, and OkHttp closes the
     * socket once 16 MB pile up.
     */
    fun sendBinary(prefix: Byte, data: ByteArray, maxQueued: Long = MAX_QUEUED): Boolean {
        val current = ws ?: return false
        if (current.queueSize() > maxQueued) return false
        val payload = ByteArray(data.size + 1).also { it[0] = prefix; data.copyInto(it, 1) }
        return current.send(okio.ByteString.of(*payload))
    }

    companion object {
        /** About half a second of camera over Wi-Fi; a few frames over Bluetooth. */
        const val MAX_QUEUED = 512L * 1024
    }

    fun close() {
        val current = ws
        ws = null
        current?.close(1000, "user_disconnect")
    }
}
