package com.syncspeaker.audio

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Turns "the next block will be heard at host time X" into PCM samples.
 *
 * It keeps a cursor in host time. Every block it compares the cursor with where we *should*
 * be (computed fresh from the clock offset and the speaker timestamp):
 *  - big error (> [HARD_JUMP_NS]): jump straight there (start, late join, after a glitch)
 *  - small error: play a tiny bit faster/slower (max 0.4%, inaudible) until it is gone
 * Pure Kotlin, no Android dependencies, so it is unit tested on the JVM.
 */
class Renderer(private val buffer: ChunkBuffer) {
    var cursor = Double.NaN
        private set

    /** Smoothed difference between where we are and where we should be (ns). */
    @Volatile var lastErrorNs = 0.0
        private set

    private var cached: Chunk? = null
    private var cachedGen = -1
    private var fade = 0
    private var fadeLen = 1
    private var smoothErr = 0.0
    private var correcting = false
    private var aligning = false

    fun reset() {
        cursor = Double.NaN
        cached = null
    }

    /**
     * Fill [out] (interleaved stereo, [frames] frames) for an output device running at [outRate],
     * where the first frame will be heard at host time [desired].
     */
    fun render(out: ShortArray, frames: Int, outRate: Int, desired: Double) {
        var ratio = 1.0
        val err = desired - cursor
        if (cursor.isNaN() || abs(err) > HARD_JUMP_NS) {
            cursor = desired
            fade = 0
            fadeLen = maxOf(1, outRate / 100) // 10 ms fade-in avoids a click
            smoothErr = 0.0
            correcting = false
            aligning = false
        } else {
            // Speaker timestamps jitter by a fraction of a millisecond. Acting on every wobble
            // would resample all the time (audible as a faint warble), so react to the trend
            // only, and only once it is worth correcting (hysteresis).
            smoothErr += (err - smoothErr) * ERR_SMOOTHING
            if (!correcting && abs(smoothErr) > START_CORRECT_NS) {
                correcting = true
                aligning = false
            }
            if (correcting && abs(smoothErr) < STOP_CORRECT_NS) {
                correcting = false
                aligning = true
            }
            if (correcting) ratio = 1.0 + (smoothErr / 1e9).coerceIn(-MAX_RATE_ADJUST, MAX_RATE_ADJUST)
            else if (aligning) {
                // Back to copying exact samples, but the cursor sits between two samples. Snapping
                // would be a tiny click, so drift very slowly until it is (almost) on a sample.
                if (offGrid(cursor, outRate) < ALIGN_SNAP) aligning = false
                else ratio = 1.0 + if (smoothErr >= 0) ALIGN_RATE else -ALIGN_RATE
            }
        }
        lastErrorNs = smoothErr

        val exact = ratio == 1.0
        val half = 0.5e9 / outRate
        if (exact) {
            // Snap onto the chunk's sample grid so we copy samples exactly (no interpolation blur).
            chunkAt(cursor + half)?.let { c ->
                val idx = ((cursor - c.playAt) * c.sampleRate / 1e9).roundToLong()
                cursor = c.playAt + idx * 1e9 / c.sampleRate
            }
        }

        val step = ratio * 1e9 / outRate
        for (i in 0 until frames) {
            val h = cursor + i * step
            var l = 0
            var r = 0
            // Chunk times are whole nanoseconds, so neighbouring chunks can be up to 1 ns apart.
            // Looking up half a sample ahead makes those gaps irrelevant.
            val c = if (exact) chunkAt(h + half) else chunkAt(h) ?: chunkAt(h + GAP_TOLERANCE_NS)
            if (c != null) {
                val pos = (h - c.playAt) * c.sampleRate / 1e9
                if (exact && c.sampleRate == outRate) {
                    val k = pos.roundToLong().toInt().coerceIn(0, c.frames - 1)
                    l = c.pcm[2 * k].toInt()
                    r = c.pcm[2 * k + 1].toInt()
                } else {
                    val k = pos.toInt().coerceIn(0, c.frames - 1)
                    val f = (pos - k).coerceIn(0.0, 1.0)
                    // The sample after the last one of this chunk is the first of the next.
                    val next = if (k + 1 < c.frames) null else following(c)
                    val src = next ?: c
                    val k1 = if (k + 1 < c.frames) k + 1 else if (next != null) 0 else k
                    l = (c.pcm[2 * k] * (1 - f) + src.pcm[2 * k1] * f).toInt()
                    r = (c.pcm[2 * k + 1] * (1 - f) + src.pcm[2 * k1 + 1] * f).toInt()
                }
                if (fade < fadeLen) {
                    l = l * fade / fadeLen
                    r = r * fade / fadeLen
                    fade++
                }
            }
            out[2 * i] = l.toShort()
            out[2 * i + 1] = r.toShort()
        }
        cursor += frames * step
    }

    /** Distance (in samples, 0..0.5) between host time [h] and the nearest sample of its chunk. */
    private fun offGrid(h: Double, outRate: Int): Double {
        val c = chunkAt(h + 0.5e9 / outRate) ?: return 0.0
        val pos = (h - c.playAt) * c.sampleRate / 1e9
        return abs(pos - Math.round(pos))
    }

    /** The chunk that continues [c] without a gap, if it has arrived. */
    private fun following(c: Chunk): Chunk? =
        buffer.find(c.endAt + GAP_TOLERANCE_NS)?.takeIf { it !== c && it.sampleRate == c.sampleRate }

    private fun chunkAt(h: Double): Chunk? {
        val gen = buffer.generation
        val c = cached
        if (c != null && gen == cachedGen && h >= c.playAt && h < c.endAt) return c
        val found = buffer.find(h)
        if (found != null) {
            cached = found
            cachedGen = gen
        }
        return found
    }

    companion object {
        const val HARD_JUMP_NS = 25_000_000.0 // 25 ms
        const val START_CORRECT_NS = 1_000_000.0 // start gliding when 1 ms off
        const val STOP_CORRECT_NS = 200_000.0 // stop once within 0.2 ms
        const val ERR_SMOOTHING = 0.05 // per 10 ms block: ~200 ms time constant
        const val MAX_RATE_ADJUST = 0.004 // 0.4 % speed change, not noticeable
        const val GAP_TOLERANCE_NS = 2.0
        const val ALIGN_RATE = 0.0001 // 0.01 % : moves ~0.04 samples per 10 ms block
        const val ALIGN_SNAP = 0.05 // samples
    }
}
