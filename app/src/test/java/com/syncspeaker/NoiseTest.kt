package com.syncspeaker

import com.syncspeaker.audio.Chunk
import com.syncspeaker.audio.ChunkBuffer
import com.syncspeaker.audio.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Feeds the renderer audio cut into chunks exactly like DecodeSession does (1024-frame AAC
 * frames, playAt = start + frames * 1e9 / rate with integer ns) and checks that what comes
 * out is the original signal, sample for sample: no dropped, repeated or zeroed samples.
 */
class NoiseTest {
    private fun tone(n: Int, rate: Int) = ShortArray(n * 2) { i ->
        (sin(2 * PI * 440.0 * (i / 2) / rate) * 20000).roundToInt().toShort()
    }

    private fun run(rate: Int, blockFrames: Int, seconds: Int, jitterNs: Double = 0.0): Pair<Int, Int> {
        val total = rate * seconds
        val src = tone(total, rate)
        val buf = ChunkBuffer()
        val start = 1_000_000_000_000L + 123_456_789L
        var f = 0
        while (f < total) {
            val n = minOf(1024, total - f)
            buf.add(Chunk(start + f * 1_000_000_000L / rate, rate, src.copyOfRange(f * 2, (f + n) * 2)))
            f += n
        }
        val r = Renderer(buf)
        val out = ShortArray(blockFrames * 2)
        val rendered = ShortArray(src.size)
        var pos = 0
        var b = 0
        while (pos + blockFrames <= total) {
            // the device clock: block k is heard at start + k * block duration (+ tiny measurement jitter)
            val desired = start + pos * 1e9 / rate + (if (b % 2 == 0) jitterNs else -jitterNs)
            r.render(out, blockFrames, rate, desired)
            out.copyInto(rendered, pos * 2)
            pos += blockFrames
            b++
        }
        // Playback starts wherever the first (jittered) timestamp says; after that it must be a
        // clean copy. Find that starting offset, then compare sample for sample.
        val fade = rate / 100 * 2
        val shift = (-40..40).minBy { d -> (fade until fade + 400).count { i -> rendered[i] != src.getOrElse(i + 2 * d) { 0 } } }
        var zeroed = 0
        var wrongAfterFade = 0
        for (i in fade until pos * 2 - 100) {
            val want = src.getOrElse(i + 2 * shift) { 0 }
            if (rendered[i] != want) {
                wrongAfterFade++
                if (rendered[i].toInt() == 0 && abs(want.toInt()) > 1000) zeroed++
            }
        }
        println("rate=$rate block=$blockFrames jitter=${jitterNs}ns: shift=$shift zeroed=$zeroed wrongAfterFade=$wrongAfterFade of ${pos * 2}")
        return zeroed to wrongAfterFade
    }

    @Test fun exactAt44100() = assertEquals(0 to 0, run(44100, 441, 20))
    @Test fun exactAt48000() = assertEquals(0 to 0, run(48000, 480, 20))
    @Test fun exactWithTimestampJitter() = assertEquals(0 to 0, run(44100, 441, 20, jitterNs = 300_000.0))

    @Test
    fun driftingSpeakerClockStaysInSyncWithoutDropouts() {
        val rate = 44100
        val total = rate * 60
        val src = tone(total, rate)
        val buf = ChunkBuffer()
        val start = 5_000_000_000_000L
        var f = 0
        while (f < total) {
            val n = minOf(1024, total - f)
            buf.add(Chunk(start + f * 1_000_000_000L / rate, rate, src.copyOfRange(f * 2, (f + n) * 2)))
            f += n
        }
        val r = Renderer(buf)
        val out = ShortArray(441 * 2)
        var maxErr = 0.0
        var dropouts = 0
        var maxJump = 0
        var prev = 0
        for (b in 0 until total / 441 - 10) {
            val desired = start + b * 441 * 1e9 / rate * (1 + 80e-6) // this phone's speaker runs 80 ppm fast
            r.render(out, 441, rate, desired)
            if (b > 100) {
                maxErr = maxOf(maxErr, abs(r.lastErrorNs))
                for (k in 0 until 441) {
                    val v = out[2 * k].toInt()
                    if (v == 0 && abs(prev) > 3000) dropouts++
                    maxJump = maxOf(maxJump, abs(v - prev))
                    prev = v
                }
            } else prev = out[2 * 440].toInt()
        }
        println("drift 80ppm: maxErr=${maxErr / 1e6} ms dropouts=$dropouts maxSampleJump=$maxJump")
        assertEquals(0, dropouts)
        assertTrue("stays within 1.5 ms (was ${maxErr / 1e6})", maxErr < 1_500_000)
        // a 440 Hz tone at amplitude 20000 changes by at most ~1260 per sample; anything bigger is a click
        assertTrue("no clicks (max jump $maxJump)", maxJump < 1400)
    }
}
