package com.syncspeaker

import com.syncspeaker.net.ClockServer
import com.syncspeaker.net.Proto
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Exercises the host handover against the app on an emulator.
 *
 *  HANDOVER_MODE=receive PROBE_HOST=127.0.0.1  act as a guest of the app's party and wait to be made host
 *  HANDOVER_MODE=give                          act as a host on this machine; when the app joins, hand it the party
 */
class HandoverProbeTest {
    @Test
    fun probe() {
        val mode = System.getenv("HANDOVER_MODE")
        assumeTrue(!mode.isNullOrEmpty())
        val seconds = System.getenv("PROBE_SECONDS")?.toInt() ?: 60
        if (mode == "receive") receive(System.getenv("PROBE_HOST") ?: "127.0.0.1", seconds) else give(seconds)
    }

    private fun receive(host: String, seconds: Int) {
        val s = Socket().apply { connect(InetSocketAddress(host, Proto.STREAM_PORT), 4000); soTimeout = seconds * 1000 }
        s.getOutputStream().write(Proto.encodeText(Proto.T_HELLO, """{"name":"Mac probe"}"""))
        val input = DataInputStream(BufferedInputStream(s.getInputStream()))
        println("connected; waiting up to ${seconds}s to be made host")
        while (true) {
            val f = Proto.readFrame(input)
            when (f.type) {
                Proto.T_HANDOVER -> {
                    val h = Handover.fromJson(String(f.payload))
                    println("HANDOVER: party='${h.partyName}' index=${h.index} pos=${h.posMs}ms playing=${h.playing} autoplay=${h.autoplay}")
                    h.queue.forEachIndexed { i, q -> println("  $i ${q.title} ${(q.source as Source.YouTubeVideo).url}") }
                    assertTrue(h.queue.isNotEmpty())
                    s.close()
                    return
                }
                Proto.T_MOVE -> error("got MOVE, expected HANDOVER")
            }
        }
    }

    private fun give(seconds: Int) {
        val clock = ClockServer().apply { start() }
        val server = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(Proto.STREAM_PORT)) }
        server.soTimeout = seconds * 1000
        println("fake host listening; join 10.0.2.2 from the emulator")
        val s = server.accept()
        val input = DataInputStream(BufferedInputStream(s.getInputStream()))
        val hello = Proto.readFrame(input)
        println("guest joined: ${String(hello.payload)}")
        val queue = listOf(
            QueueItem("h1", "Handed-over song", "Probe", 0, null, Source.YouTubeVideo("https://www.youtube.com/watch?v=Umqb9KENgmk")),
        )
        val out = s.getOutputStream()
        out.write(Proto.encodeText(Proto.T_STATE, PartyState("Probe's party", queue, 0, false, false, 30_000, System.nanoTime()).toJson()))
        Thread.sleep(3000)
        out.write(Proto.encodeText(Proto.T_HANDOVER, Handover("Probe's party", queue, 0, 30_000, true, true).toJson()))
        out.flush()
        println("sent HANDOVER")
        Thread.sleep(1500)
        s.close(); server.close(); clock.close()
    }
}
