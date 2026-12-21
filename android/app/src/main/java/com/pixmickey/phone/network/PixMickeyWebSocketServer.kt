package com.pixmickey.phone.network

import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference

class PixMickeyWebSocketServer(
    private val port: Int = 8765,
    private val onClientConnected: (String) -> Unit,
    private val onClientDisconnected: () -> Unit,
    private val onTextReceived: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private var engine: ApplicationEngine? = null
    private val activeSession = AtomicReference<DefaultWebSocketServerSession?>(null)
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendChannel = Channel<String>(Channel.UNLIMITED)

    init {
        sendScope.launch {
            for (msg in sendChannel) {
                val session = activeSession.get() ?: continue
                runCatching {
                    session.send(Frame.Text(msg))
                }.onFailure { err ->
                    onError("WS send error: ${err.message}")
                }
            }
        }
    }

    fun start() {
        if (engine != null) return
        engine = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriod = Duration.ofSeconds(15)
                timeout = Duration.ofSeconds(30)
                maxFrameSize = Long.MAX_VALUE
                masking = false
            }
            routing {
                webSocket("/") {
                    val previous = activeSession.getAndSet(this)
                    if (previous != null && previous !== this) {
                        runCatching { previous.close(CloseReason(CloseReason.Codes.NORMAL, "Replaced by new Mac connection")) }
                    }
                    val remote = call.request.local.remoteHost
                    onClientConnected(remote)
                    try {
                        for (frame in incoming) {
                            if (frame is Frame.Text) {
                                onTextReceived(frame.readText())
                            }
                        }
                    } catch (_: ClosedReceiveChannelException) {
                        // Clean close
                    } catch (t: Throwable) {
                        onError("WS receive error: ${t.message}")
                    } finally {
                        if (activeSession.compareAndSet(this, null)) {
                            onClientDisconnected()
                        }
                    }
                }
            }
        }.also {
            it.start(wait = false)
        }
    }

    fun send(text: String) {
        if (activeSession.get() == null) return
        sendChannel.trySend(text)
    }

    fun stop() {
        val session = activeSession.getAndSet(null)
        if (session != null) {
            sendScope.launch {
                runCatching { session.close(CloseReason(CloseReason.Codes.GOING_AWAY, "Server stopping")) }
            }
        }
        engine?.stop(gracePeriodMillis = 200, timeoutMillis = 1000)
        engine = null
    }
}
