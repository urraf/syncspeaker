package com.syncspeaker.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Estimates (hostClock - localClock) from NTP-style ping samples.
 *
 * Wi-Fi delay is noisy and asymmetric only when packets get queued, so the samples with the
 * smallest round-trip time are the most trustworthy. We keep a sliding window, take the
 * fastest quarter and use the median of their offsets.
 */
class ClockEstimator(private val window: Int = 40) {
    private class Sample(val offset: Long, val rtt: Long)

    private val samples = ArrayDeque<Sample>()

    @Volatile var offsetNs: Long? = null
        private set

    /** Half of the best round trip: an upper bound on the error of the estimate. */
    @Volatile var errorBoundNs: Long = Long.MAX_VALUE
        private set

    @Synchronized
    fun add(t1: Long, t2: Long, t3: Long, t4: Long) {
        val rtt = (t4 - t1) - (t3 - t2)
        if (rtt < 0) return
        val offset = ((t2 - t1) + (t3 - t4)) / 2
        samples.addLast(Sample(offset, rtt))
        while (samples.size > window) samples.removeFirst()

        val best = samples.sortedBy { it.rtt }.take(maxOf(3, samples.size / 4))
        val candidate = best.map { it.offset }.sorted()[best.size / 2]
        errorBoundNs = best.first().rtt / 2

        val current = offsetNs
        offsetNs = when {
            current == null || abs(candidate - current) > 2_000_000 -> candidate
            else -> current + (candidate - current) / 5 // gentle smoothing, no audible jumps
        }
    }

    @Synchronized
    fun reset() {
        samples.clear()
        offsetNs = null
        errorBoundNs = Long.MAX_VALUE
    }
}

/** Host side: answers pings with its own receive/send timestamps. */
class ClockServer : Thread("ClockServer") {
    private val socket = DatagramSocket(null).apply {
        reuseAddress = true
        bind(InetSocketAddress(Proto.CLOCK_PORT))
    }

    init {
        isDaemon = true
    }

    override fun run() {
        val buf = ByteArray(64)
        val packet = DatagramPacket(buf, buf.size)
        while (!socket.isClosed) {
            try {
                packet.length = buf.size
                socket.receive(packet)
                val t2 = System.nanoTime()
                val req = ByteBuffer.wrap(buf, 0, packet.length)
                if (packet.length < 12 || req.int != Proto.CLOCK_MAGIC) continue
                val t1 = req.long
                val reply = ByteBuffer.allocate(28).putInt(Proto.CLOCK_MAGIC).putLong(t1).putLong(t2)
                reply.putLong(System.nanoTime())
                socket.send(DatagramPacket(reply.array(), 28, packet.socketAddress))
            } catch (_: Exception) {
                if (socket.isClosed) break
            }
        }
    }

    fun close() = socket.close()
}

/** Guest side: pings the host continuously and keeps [estimator] up to date. */
class ClockClient(private val host: InetAddress) : Thread("ClockClient") {
    val estimator = ClockEstimator()
    @Volatile private var running = true
    private val socket = DatagramSocket().apply { soTimeout = 300 }

    init {
        isDaemon = true
    }

    override fun run() {
        val inBuf = ByteArray(64)
        val inPacket = DatagramPacket(inBuf, inBuf.size)
        var sent = 0
        while (running) {
            try {
                val t1 = System.nanoTime()
                val req = ByteBuffer.allocate(12).putInt(Proto.CLOCK_MAGIC).putLong(t1).array()
                socket.send(DatagramPacket(req, req.size, host, Proto.CLOCK_PORT))
                sent++
                while (true) {
                    inPacket.length = inBuf.size
                    socket.receive(inPacket)
                    val t4 = System.nanoTime()
                    val bb = ByteBuffer.wrap(inBuf, 0, inPacket.length)
                    if (inPacket.length < 28 || bb.int != Proto.CLOCK_MAGIC) continue
                    if (bb.long != t1) continue // stale reply of an earlier ping
                    estimator.add(t1, bb.long, bb.long, t4)
                    break
                }
            } catch (_: SocketTimeoutException) {
            } catch (_: Exception) {
                if (!running) break
            }
            // Fast at the start so we lock on quickly, then a steady trickle to track drift.
            sleepQuietly(if (sent < 40) 40 else 250)
        }
    }

    fun close() {
        running = false
        socket.close()
    }

    private fun sleepQuietly(ms: Long) = try {
        sleep(ms)
    } catch (_: InterruptedException) {
    }
}
