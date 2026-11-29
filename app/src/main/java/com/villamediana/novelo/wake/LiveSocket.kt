package com.villamediana.novelo.wake

import com.villamediana.novelo.server.NoveloServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * The socket to the server's "ao vivo", by OkHttp: signed by the phone's key (the same as every request), and
 * once more after the server's word that it doesn't know this phone or its clock is off (registered again /
 * clock put right). The server says "no" as an ordinary HTTP answer before opening: its code goes to the call.
 */
class LiveSocket(
    http: OkHttpClient,
    private val server: NoveloServer,
    private val scope: CoroutineScope,
) : LiveDialer {
    private val client = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    override fun dial(events: LiveEvents): LiveLink {
        val link = Link()
        scope.launch { open(events, link, again = true) }
        return link
    }

    private suspend fun open(events: LiveEvents, link: Link, again: Boolean) {
        val request = runCatching { server.liveRequest() }.getOrElse { e ->
            events.closed((e as? com.villamediana.novelo.server.ServerException)?.code ?: "offline", e.message)
            return
        }
        if (link.closed) return
        link.ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = events.opened()
            override fun onMessage(webSocket: WebSocket, text: String) = events.text(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = events.binary(bytes.toByteArray())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = events.closed(null, reason.ifBlank { null })
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (response == null) {
                    events.closed(if (link.opened) null else "offline", t.message)
                    return
                }
                val status = response.code
                val body = runCatching { response.body.string() }.getOrDefault("")
                scope.launch {
                    val (retry, code) = server.liveRefused(status, body)
                    if (retry && again && !link.closed) open(events, link, again = false) else events.closed(code, null)
                }
            }
        })
    }

    private class Link : LiveLink {
        @Volatile var ws: WebSocket? = null
        @Volatile var closed = false
        val opened: Boolean get() = ws != null

        override fun send(text: String): Boolean = ws?.send(text) ?: false
        override fun send(bytes: ByteArray): Boolean = ws?.send(bytes.toByteString()) ?: false
        override fun close() {
            closed = true
            ws?.close(1000, null)
        }
    }
}
