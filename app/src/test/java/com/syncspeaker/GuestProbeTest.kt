package com.syncspeaker

import com.syncspeaker.audio.Chunk
import com.syncspeaker.audio.ChunkBuffer
import com.syncspeaker.audio.Renderer
import com.syncspeaker.net.ClockClient
import com.syncspeaker.net.Proto
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Acts as a guest phone against a running host (e.g. the emulator with port redirects) using
 * the same clock sync, buffer and renderer classes as the app. Run with:
 *   PROBE_HOST=127.0.0.1 ./gradlew :app:testDebugUnitTest --tests '*GuestProbeTest*'
 */
class GuestProbeTest {
    @Test
    fun actAsGuest() {
        val host = System.getenv("PROBE_HOST")
        assumeTrue(!host.isNullOrEmpty())
        val seconds = System.getenv("PROBE_SECONDS")?.toInt() ?: 12

        val clock = ClockClient(InetAddress.getByName(host)).apply { start() }
        val t0 = System.nanoTime()
        while (clock.estimator.offsetNs == null && System.nanoTime() - t0 < 5e9) Thread.sleep(20)
        val offset0 = clock.estimator.offsetNs
        println("clock: offset=${offset0} errorBound=${clock.estimator.errorBoundNs / 1e6} ms")
        assertTrue("clock sync over UDP works", offset0 != null)
        fun hostNow() = System.nanoTime() + clock.estimator.offsetNs!!

        val buffer = ChunkBuffer()
        val renderer = Renderer(buffer)
        val received = ArrayList<Chunk>()
        var minLeadMs = Double.MAX_VALUE
        var lateChunks = 0
        var states = 0
        var flushes = 0
        val socket = Socket().apply { connect(InetSocketAddress(host, Proto.STREAM_PORT), 4000) }
        socket.getOutputStream().write(Proto.encodeText(Proto.T_HELLO, """{"name":"Mac probe"}"""))
        val connectedAt = System.nanoTime()

        val reader = thread {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            try {
                while (true) {
                    val f = Proto.readFrame(input)
                    when (f.type) {
                        Proto.T_AUDIO -> {
                            val c = Proto.decodeAudio(f.payload)
                            buffer.add(c)
                            synchronized(received) { received.add(c) }
                            if (System.nanoTime() - connectedAt > 1e9) { // skip the late-joiner replay
                                val lead = (c.playAt - hostNow()) / 1e6
                                minLeadMs = minOf(minLeadMs, lead)
                                if (lead < 0) lateChunks++
                            }
                        }
                        Proto.T_FLUSH -> {
                            val cut = ByteBuffer.wrap(f.payload).long
                            flushes++
                            println("FLUSH: cut ${(cut - hostNow()) / 1e6} ms in the future")
                            buffer.flush(cut)
                        }
                        Proto.T_STATE -> {
                            states++
                            val s = PartyState.fromJson(String(f.payload))
                            println("STATE: '${s.current?.title}' playing=${s.playing} loading=${s.loading} pos=${s.positionMsAt(hostNow()) / 1000}s listeners=${s.listeners}")
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        // "Play" in real time, 10 ms blocks, like the phone would.
        val rate = 44100
        val out = ShortArray(441 * 2)
        var blocks = 0
        var audible = 0
        var dropouts = 0
        var prevL = 0
        val end = System.nanoTime() + seconds * 1_000_000_000L
        var next = System.nanoTime()
        while (System.nanoTime() < end) {
            renderer.render(out, 441, rate, hostNow().toDouble())
            blocks++
            if (out.any { it.toInt() != 0 }) audible++
            for (k in 0 until 441) {
                val v = out[2 * k].toInt()
                val next = out.getOrElse(2 * k + 2) { 0 }.toInt()
                // a hole between two loud samples of the same sign is a click (a zero crossing isn't)
                if (v == 0 && kotlin.math.abs(prevL) > 2000 && kotlin.math.abs(next) > 2000 && (prevL > 0) == (next > 0)) {
                    dropouts++
                    println("click at %.2f s (prev=$prevL, next=$next, renderer error ${renderer.lastErrorNs / 1e6} ms)".format(blocks * 0.01))
                }
                prevL = v
            }
            next += 10_000_000
            val sleep = (next - System.nanoTime()) / 1_000_000
            if (sleep > 0) Thread.sleep(sleep)
        }
        socket.close()
        reader.join(1000)
        clock.close()

        val sorted = synchronized(received) { received.sortedBy { it.playAt } }
        var gaps = 0
        for (i in 1 until sorted.size) {
            val d = sorted[i].playAt - sorted[i - 1].endAt
            if (d > 1000 || d < -1000) gaps++
        }
        println("chunks=${sorted.size} rate=${sorted.firstOrNull()?.sampleRate} gaps/discontinuities=$gaps states=$states flushes=$flushes")
        println("audio arrived ahead of its play time by at least %.0f ms (late chunks: %d)".format(minLeadMs, lateChunks))
        println("clicks (sample dropped to 0 mid-sound): $dropouts")
        println("rendered blocks with sound: $audible / $blocks; final clock error bound ${clock.estimator.errorBoundNs / 1e6} ms")
        assertTrue(sorted.isNotEmpty())
        assertTrue(states > 0)
    }
}
