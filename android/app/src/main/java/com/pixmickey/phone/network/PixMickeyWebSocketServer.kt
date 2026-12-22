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
    private val newHandshake: () -> PhoneHandshake,
    private val onPairingCode: (String) -> Unit,
    private val onClientConnected: (String) -> Unit,
    private val onClientDisconnected: () -> Unit,
    private val onTextReceived: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private var engine: ApplicationEngine? = null
    private class Link(
        val session: DefaultWebSocketServerSession,
        val handshake: PhoneHandshake,
        val remote: String
    )

    /** The one authenticated Mac. */
    private val active = AtomicReference<Link?>(null)
    /** A Mac waiting for the user to type its code. It never displaces the authenticated one. */
    private val pairing = AtomicReference<Link?>(null)
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendChannel = Channel<String>(Channel.UNLIMITED)

    init {
        sendScope.launch {
            for (msg in sendChannel) {
                val link = active.get() ?: continue
                runCatching {
                    // Sealed here, on the single sender, so counters match the order on the wire.
                    val channel = link.handshake.channel ?: return@runCatching
                    link.session.send(Frame.Text(channel.seal(msg)))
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
                maxFrameSize = 64 * 1024L
                masking = false
            }
            routing {
                webSocket("/") {
                    val link = Link(this, newHandshake(), call.request.local.remoteHost)
                    try {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val text = frame.readText()
                            if (active.get() === link) {
                                onTextReceived(link.handshake.channel!!.open(text))
                                continue
                            }
                            when (val step = link.handshake.receive(text)) {
                                is PhoneHandshake.Step.Send -> step.frames.forEach { send(Frame.Text(it)) }
                                is PhoneHandshake.Step.ShowCode -> {
                                    pairing.getAndSet(link)?.let { old -> close(old, "Another pairing started") }
                                    onPairingCode(step.code)
                                }
                                is PhoneHandshake.Step.Authenticated -> {
                                    step.frames.forEach { send(Frame.Text(it)) }
                                    activate(link)
                                }
                            }
                        }
                    } catch (_: ClosedReceiveChannelException) {
                        // Clean close
                    } catch (t: Throwable) {
                        onError("WS receive error: ${t.message}")
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Rejected"))
                    } finally {
                        val wasPairing = pairing.compareAndSet(link, null)
                        if (active.compareAndSet(link, null) || (wasPairing && active.get() == null)) {
                            onClientDisconnected()
                        }
                    }
                }
            }
        }.also {
            it.start(wait = false)
        }
    }

    private fun activate(link: Link) {
        pairing.compareAndSet(link, null)
        val previous = active.getAndSet(link)
        if (previous != null && previous !== link) close(previous, "Replaced by new Mac connection")
        onClientConnected(link.remote)
    }

    private fun close(link: Link, reason: String) {
        sendScope.launch {
            runCatching { link.session.close(CloseReason(CloseReason.Codes.NORMAL, reason)) }
        }
    }

    /** The user typed `code`: finish pairing with the Mac that is showing it. */
    fun approve(code: String) {
        val link = pairing.get() ?: return
        val frame = link.handshake.approve(code) ?: return
        sendScope.launch {
            runCatching {
                link.session.send(Frame.Text(frame))
                activate(link)
            }.onFailure { onError("Pairing failed: ${it.message}") }
        }
    }

    fun send(text: String) {
        if (active.get() == null) return
        sendChannel.trySend(text)
    }

    fun disconnectAll() {
        pairing.get()?.let { close(it, "Unpaired") }
        active.get()?.let { close(it, "Unpaired") }
    }

    fun stop() {
        disconnectAll()
        active.set(null)
        pairing.set(null)
        engine?.stop(gracePeriodMillis = 200, timeoutMillis = 1000)
        engine = null
    }
}
