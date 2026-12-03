package com.syncspeaker.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import kotlin.math.abs

/**
 * Plays the shared stream on this phone's speaker at exactly the right moment.
 *
 * AudioTrack.getTimestamp() tells us when a given frame actually left the speaker, so we know
 * the real output delay of this particular phone. Combined with the clock offset to the host,
 * we know which host-time sample must be written next. The [Renderer] does the rest.
 *
 * @param hostOffset returns (hostClock - localClock) in ns, or null while not yet known.
 */
class SyncPlayer(private val buffer: ChunkBuffer, private val hostOffset: () -> Long?) {

    /** Per-phone manual correction. Positive = this phone plays later. */
    @Volatile var userDelayMs: Int = 0

    @Volatile private var running = true
    private val thread = Thread(::loop, "SyncPlayer")
    private val renderer = Renderer(buffer)

    private var track: AudioTrack? = null
    private var rate = 0
    private var written = 0L
    private var anchor = Double.NaN // local ns at which frame 0 of the track was heard
    private var lastTsNano = 0L
    private var createdAt = 0L
    private val ts = AudioTimestamp()
    private var out = ShortArray(0) // reused: allocating 100 blocks a second invites GC pauses

    val lastErrorMs: Double get() = renderer.lastErrorNs / 1e6

    fun start() = thread.start()

    fun stop() {
        running = false
        thread.interrupt()
        thread.join(1000)
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            while (running) step()
        } catch (t: Throwable) {
            Log.e(TAG, "player stopped", t)
        } finally {
            track?.run { pause(); flush(); release() }
            track = null
        }
    }

    private fun step() {
        val offset = hostOffset()

        // Follow the sample rate of the music; recreate the output when a new song differs.
        var wantRate = if (rate == 0) 48000 else rate
        if (offset != null) {
            val h = (System.nanoTime() + offset).toDouble()
            (buffer.find(h) ?: buffer.nextAfter(h))?.let { wantRate = it.sampleRate }
        }
        if (track == null || wantRate != rate) createTrack(wantRate)
        val t = track ?: return

        val frames = rate / 100 // 10 ms blocks
        if (out.size != frames * 2) out = ShortArray(frames * 2)
        val heardAt = nextFrameHeardAt(t)
        if (offset == null || heardAt.isNaN()) {
            renderer.reset() // keep the device running on silence until we know the timing
            out.fill(0)
        } else {
            val desired = heardAt + offset - userDelayMs * 1e6
            renderer.render(out, frames, rate, desired)
            if ((written / frames) % 200 == 0L) buffer.dropBefore((desired - 2e9).toLong())
        }
        val n = t.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING)
        if (n < 0) {
            Log.w(TAG, "write failed $n, recreating output")
            releaseTrack()
            return
        }
        written += n / 2
    }

    /** Local nanoTime at which the next frame we write will be heard. NaN while unknown. */
    private fun nextFrameHeardAt(t: AudioTrack): Double {
        if (t.getTimestamp(ts) && ts.framePosition > 0 && ts.nanoTime != lastTsNano) {
            lastTsNano = ts.nanoTime
            val e = ts.nanoTime - ts.framePosition * 1e9 / rate
            anchor = if (anchor.isNaN() || abs(e - anchor) > 4e6) e else anchor + (e - anchor) * 0.05
        }
        if (anchor.isNaN()) {
            // Some devices are slow to report timestamps; fall back to the play head after 1.5 s.
            if (System.nanoTime() - createdAt < 1_500_000_000L) return Double.NaN
            return System.nanoTime() + (written - t.playbackHeadPosition.toLong()) * 1e9 / rate
        }
        return anchor + written * 1e9 / rate
    }

    private fun createTrack(sampleRate: Int) {
        releaseTrack()
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            // >= 80 ms so a busy phone doesn't run the speaker dry (that crackles). The extra
            // delay is measured by getTimestamp(), so sync is unaffected.
            .setBufferSizeInBytes(maxOf(minBuf * 2, sampleRate * 4 * 80 / 1000))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        track = t
        rate = sampleRate
        written = 0
        anchor = Double.NaN
        lastTsNano = 0
        createdAt = System.nanoTime()
        renderer.reset()
    }

    private fun releaseTrack() {
        track?.run {
            try {
                pause(); flush(); release()
            } catch (_: Exception) {
            }
        }
        track = null
    }

    companion object {
        private const val TAG = "SyncPlayer"
    }
}
