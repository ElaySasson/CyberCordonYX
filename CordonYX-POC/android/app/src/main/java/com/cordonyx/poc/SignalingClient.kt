package com.cordonyx.poc

import android.os.Handler
import android.os.Looper
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject

/**
 * WebSocket connection to the signaling server. Reconnects by itself every 3 seconds.
 * Use on the main thread; the listener is called on the main thread.
 */
class SignalingClient(
    address: String,
    private val code: String,
    private val role: String,
    private val listener: Listener
) {
    interface Listener {
        fun onJoined() {}
        fun onPeerJoined() {}
        fun onPeerLeft() {}
        fun onSignal(message: JSONObject)
        fun onDisconnected(reason: String) {}

        /** The server refused. Return true to keep trying. */
        fun onRefused(reason: String): Boolean
    }

    // Throws IllegalArgumentException if the address is not valid.
    private val request = Request.Builder().url(toUrl(address)).build()
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .pingInterval(5, TimeUnit.SECONDS)
        .build()
    private var socket: WebSocket? = null
    private var stopped = false

    fun start() {
        if (stopped) return
        socket = http.newWebSocket(request, SocketListener())
    }

    fun send(message: JSONObject) {
        socket?.send(message.toString())
    }

    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        socket?.close(1000, null)
        socket = null
        http.dispatcher.executorService.shutdown()
    }

    private fun handle(text: String) {
        val message = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return
        }
        when (message.optString("type")) {
            "joined" -> listener.onJoined()
            "peer-joined" -> listener.onPeerJoined()
            "peer-left" -> listener.onPeerLeft()
            "refused" -> if (!listener.onRefused(message.optString("reason"))) stop()
            "offer", "answer", "ice" -> listener.onSignal(message)
        }
    }

    private inner class SocketListener : WebSocketListener() {
        private var ended = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(
                JSONObject().put("type", "join").put("code", code).put("role", role).toString()
            )
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            main.post { if (!stopped && webSocket === socket) handle(text) }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end("closed")

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            end(t.message ?: t.javaClass.simpleName)

        private fun end(reason: String) {
            main.post {
                if (stopped || ended) return@post
                ended = true
                socket = null
                listener.onDisconnected(reason)
                main.postDelayed({ start() }, 3000)
            }
        }
    }

    private companion object {
        fun toUrl(address: String): String {
            val host = address.trim().removePrefix("ws://").removePrefix("http://").trimEnd('/')
            return if (host.contains(':')) "ws://$host" else "ws://$host:8080"
        }
    }
}
