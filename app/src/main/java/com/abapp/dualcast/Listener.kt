package com.abapp.dualcast

import android.content.Context
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Makes THIS phone able to receive a cast while the app is open:
 * it listens on [Protocol.PORT], advertises itself over mDNS and hands every incoming
 * connection to [onIncoming]. The phone can send and receive - there are no separate modes.
 */
object Listener {

    @Volatile private var pending: Socket? = null
    private var server: ServerSocket? = null
    private var thread: Thread? = null
    private var registration: Discovery.Registration? = null

    val isListening: Boolean get() = thread != null

    /** Called by MainActivity for an incoming connection; the viewer picks it up with [takePending]. */
    fun offer(socket: Socket) {
        val old = pending
        pending = socket
        try { old?.close() } catch (_: Exception) {}
    }

    fun takePending(): Socket? {
        val s = pending
        pending = null
        return s
    }

    @Synchronized
    fun start(context: Context, onIncoming: (Socket) -> Unit) {
        if (thread != null) return
        val ss = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(Protocol.PORT))
            }
        } catch (_: Exception) {
            return
        }
        server = ss
        registration = Discovery.register(context, Protocol.PORT)
        thread = Thread({
            try {
                while (!ss.isClosed) {
                    val s = ss.accept()
                    s.tcpNoDelay = true
                    onIncoming(s)
                }
            } catch (_: Exception) {
                // closed by stop()
            }
        }, "dualcast-listener").also { it.start() }
    }

    @Synchronized
    fun stop() {
        registration?.stop()
        registration = null
        try { server?.close() } catch (_: Exception) {}
        server = null
        thread = null
    }
}
