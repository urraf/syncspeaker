package com.syncspeaker

import com.syncspeaker.audio.Chunk
import com.syncspeaker.audio.ChunkBuffer
import com.syncspeaker.audio.Renderer
import com.syncspeaker.net.ClockEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SyncLogicTest {
    private val rate = 48000
    private val t0 = 1_000_000_000_000L // host time of frame 0
    private fun frameValue(i: Long) = (i % 30000).toInt()

    /** 20 s of a ramp signal: the sample value tells us exactly which frame was played. */
    private fun rampBuffer(): ChunkBuffer {
        val b = ChunkBuffer()
        var frame = 0L
        while (frame < rate * 20L) {
            val n = 960
            val pcm = ShortArray(n * 2)
            for (k in 0 until n) {
                pcm[2 * k] = frameValue(frame + k).toShort()
                pcm[2 * k + 1] = (-frameValue(frame + k)).toShort()
            }
            b.add(Chunk(t0 + frame * 1_000_000_000L / rate, rate, pcm))
            frame += n
        }
        return b
    }

    private fun nsOfFrame(f: Long) = t0 + f * 1e9 / rate

    @Test
    fun playsExactSamplesWhenInSync() {
        val r = Renderer(rampBuffer())
        val out = ShortArray(480 * 2)
        val startFrame = 12_345L
        for (block in 0 until 50) {
            val first = startFrame + block * 480L
            r.render(out, 480, rate, nsOfFrame(first))
            if (block == 0) continue // fade-in block
            for (k in 0 until 480) {
                assertEquals("block $block sample $k", frameValue(first + k), out[2 * k].toInt())
                assertEquals(-frameValue(first + k), out[2 * k + 1].toInt())
            }
        }
    }

    @Test
    fun smallErrorIsCorrectedSmoothly() {
        val r = Renderer(rampBuffer())
        val out = ShortArray(480 * 2)
        var frame = 0L
        repeat(10) { r.render(out, 480, rate, nsOfFrame(frame)); frame += 480 }
        // The speaker timing estimate suddenly says we are 8 ms behind: no jump, glide in.
        val shift = (0.008 * rate).toLong()
        var maxStep = 0
        var prev = out[2 * 479].toInt()
        repeat(400) {
            r.render(out, 480, rate, nsOfFrame(frame + shift))
            for (k in 0 until 480) {
                val v = out[2 * k].toInt()
                if (v > prev) maxStep = maxOf(maxStep, v - prev)
                prev = v
            }
            frame += 480
        }
        assertTrue("never jumped more than 2 frames at once (was $maxStep)", maxStep <= 2)
        assertTrue("error corrected, left ${r.lastErrorNs / 1e6} ms", abs(r.lastErrorNs) < 1_000_000)
    }

    @Test
    fun bigErrorJumpsImmediately() {
        val r = Renderer(rampBuffer())
        val out = ShortArray(480 * 2)
        r.render(out, 480, rate, nsOfFrame(0))
        r.render(out, 480, rate, nsOfFrame(480))
        val target = 48_000L // 1 s later: a late joiner / big glitch
        r.render(out, 480, rate, nsOfFrame(target))
        r.render(out, 480, rate, nsOfFrame(target + 480))
        assertEquals(frameValue(target + 480), out[0].toInt())
    }

    @Test
    fun flushSilencesFutureAudio() {
        val b = rampBuffer()
        val r = Renderer(b)
        val out = ShortArray(480 * 2)
        r.render(out, 480, rate, nsOfFrame(0))
        b.flush(nsOfFrame(960).toLong())
        r.render(out, 480, rate, nsOfFrame(480))
        assertTrue(out.any { it.toInt() != 0 }) // still before the cut
        r.render(out, 480, rate, nsOfFrame(960))
        assertTrue(out.all { it.toInt() == 0 }) // after the cut: silence
    }

    @Test
    fun clockEstimatorIgnoresWifiSpikes() {
        val rnd = Random(42)
        val trueOffset = 7_654_321_987L // host clock is ahead of ours by this much
        val est = ClockEstimator()
        var local = 5_000_000_000L
        repeat(200) {
            val up = 1_500_000L + rnd.nextLong(0, 1_000_000) + if (rnd.nextInt(4) == 0) rnd.nextLong(0, 80_000_000) else 0
            val down = 1_500_000L + rnd.nextLong(0, 1_000_000) + if (rnd.nextInt(4) == 0) rnd.nextLong(0, 80_000_000) else 0
            val t1 = local
            val t2 = t1 + up + trueOffset
            val t3 = t2 + 50_000
            val t4 = t3 - trueOffset + down
            est.add(t1, t2, t3, t4)
            local = t4 + 40_000_000
        }
        val err = abs(est.offsetNs!! - trueOffset)
        assertTrue("offset error ${err / 1e6} ms", err < 500_000)
    }
}
