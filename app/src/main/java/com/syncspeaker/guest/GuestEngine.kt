package com.syncspeaker.guest

import com.syncspeaker.PartyState
import com.syncspeaker.audio.ChunkBuffer
import com.syncspeaker.audio.SyncPlayer
import com.syncspeaker.net.ClockClient
import com.syncspeaker.net.Proto
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** A guest phone: receives the timestamped stream and plays it in sync with the host. */
class GuestEngine(
    private val hostIp: String,
    private val myName: String,
    private val onState: (PartyState) -> Unit,
    private val onStatus: (String) -> Unit,
    /** The host made this phone the new host. Gets the [com.syncspeaker.Handover] JSON. */
    private val onHandover: (String) -> Unit = {},
    /** The host handed the party to another phone at this address. */
    private val onMove: (String) -> Unit = {},
) {
    private val buffer = ChunkBuffer()
    private val clock = ClockClient(InetAddress.getByName(hostIp))
    val player = SyncPlayer(buffer) { clock.estimator.offsetNs }

    @Volatile private var running = true
    @Volatile private var socket: Socket? = null

    fun hostNow(): Long = System.nanoTime() + (clock.estimator.offsetNs ?: 0L)

    /** Upper bound of the clock error in ms, or null before the first measurement. */
    fun clockErrorMs(): Double? = clock.estimator.errorBoundNs.takeIf { it != Long.MAX_VALUE }?.let { it / 1e6 }

    fun start() {
        clock.start()
        player.start()
        thread(name = "GuestNet", isDaemon = true) { netLoop() }
    }

    fun stop() {
        running = false
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        clock.close()
        player.stop()
    }

    private fun netLoop() {
        var everConnected = false
        while (running) {
            try {
                onStatus(if (everConnected) "Reconnecting…" else "Connecting…")
                val s = Socket()
                socket = s
                s.tcpNoDelay = true
                s.receiveBufferSize = 512 * 1024
                s.connect(InetSocketAddress(hostIp, Proto.STREAM_PORT), 4000)
                s.getOutputStream().apply {
                    write(Proto.encodeText(Proto.T_HELLO, JSONObject().put("name", myName).toString()))
                    flush()
                }
                everConnected = true
                onStatus("")
                val input = DataInputStream(BufferedInputStream(s.getInputStream(), 256 * 1024))
                while (running) {
                    val f = Proto.readFrame(input)
                    when (f.type) {
                        Proto.T_AUDIO -> buffer.add(Proto.decodeAudio(f.payload))
                        Proto.T_FLUSH -> buffer.flush(ByteBuffer.wrap(f.payload).long)
                        Proto.T_STATE -> onState(PartyState.fromJson(String(f.payload, Charsets.UTF_8)))
                        Proto.T_HANDOVER -> {
                            running = false
                            onHandover(String(f.payload, Charsets.UTF_8))
                        }
                        Proto.T_MOVE -> {
                            running = false
                            onMove(JSONObject(String(f.payload, Charsets.UTF_8)).getString("ip"))
                        }
                    }
                }
            } catch (_: Exception) {
                if (!running) break
                // We may have missed a pause/skip while disconnected: drop what we have.
                buffer.clear()
                onStatus(if (everConnected) "Lost the host. Reconnecting…" else "Can't reach the host. Retrying…")
                try {
                    Thread.sleep(1500)
                } catch (_: InterruptedException) {
                }
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
            }
        }
    }
}
