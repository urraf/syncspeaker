package com.syncspeaker.host

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.syncspeaker.audio.Chunk
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** Where the compressed audio comes from. */
sealed interface MediaInput {
    fun attach(ex: MediaExtractor, ctx: Context)
    fun release() {}

    class LocalFile(private val uri: Uri) : MediaInput {
        override fun attach(ex: MediaExtractor, ctx: Context) = ex.setDataSource(ctx, uri, null)
    }

    /** Reads a YouTube stream while it is still downloading. */
    class Remote(private val dl: GrowingDownload, private val isCancelled: () -> Boolean) : MediaInput {
        private val raf = RandomAccessFile(dl.file, "r")
        override fun attach(ex: MediaExtractor, ctx: Context) = ex.setDataSource(object : MediaDataSource() {
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
                if (size == 0) 0 else dl.read(raf, position, buffer, offset, size, isCancelled)

            override fun getSize(): Long = dl.sizeOrUnknown()
            override fun close() {}
        })

        override fun release() = raf.close()
    }
}

/**
 * Decodes one song from [startPosUs] and hands out stereo PCM chunks, each stamped with the
 * host time it must be heard: [startHostNs] + samples so far. Runs ahead of real time by at
 * most [AHEAD_NS] so pause/skip stay responsive while Wi-Fi hiccups are absorbed.
 *
 * [startHostNs] is fixed when the first audio is ready (so a slow download never cuts off the
 * beginning): max([minStartHostNs], now + [START_LEAD_NS]). Passing the previous song's end
 * as [minStartHostNs] makes songs follow each other without a gap.
 */
class DecodeSession(
    private val ctx: Context,
    private val inputFactory: (isCancelled: () -> Boolean) -> MediaInput,
    val startPosUs: Long,
    private val minStartHostNs: Long,
    private val sink: (DecodeSession, Chunk) -> Unit,
    private val onEnd: (DecodeSession, endHostNs: Long) -> Unit,
    private val onError: (DecodeSession, Throwable) -> Unit,
) {
    @Volatile var cancelled = false
        private set
    @Volatile var durationUs = 0L
        private set
    /** Long.MAX_VALUE until the first audio is decoded. */
    @Volatile var startHostNs = Long.MAX_VALUE
        private set

    fun start() = thread(name = "Decoder", isDaemon = true) { run() }

    fun cancel() {
        cancelled = true
    }

    private fun run() {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var input: MediaInput? = null
        try {
            input = inputFactory { cancelled }
            input.attach(ex, ctx)
            val trackIdx = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio in this file")
            val format = ex.getTrackFormat(trackIdx)
            ex.selectTrack(trackIdx)
            if (format.containsKey(MediaFormat.KEY_DURATION)) durationUs = format.getLong(MediaFormat.KEY_DURATION)
            if (startPosUs > 0) ex.seekTo(startPosUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            var inputDone = false
            var framesOut = 0L
            var trimFrames = -1L
            val info = MediaCodec.BufferInfo()

            while (!cancelled) {
                if (!inputDone) {
                    val ii = c.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
                        if (n < 0) {
                            c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 5_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = c.outputFormat
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (oi >= 0) {
                    val ob = c.getOutputBuffer(oi)!!
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    var pcm = toStereo16(ob, channels, floatPcm)
                    c.releaseOutputBuffer(oi, false)

                    // Seeking lands on the previous sync point; drop audio before the target.
                    if (trimFrames < 0) trimFrames = maxOf(0L, (startPosUs - info.presentationTimeUs) * rate / 1_000_000)
                    if (trimFrames > 0 && pcm.isNotEmpty()) {
                        val drop = minOf(trimFrames, (pcm.size / 2).toLong()).toInt()
                        pcm = pcm.copyOfRange(drop * 2, pcm.size)
                        trimFrames -= drop
                    }
                    if (pcm.isNotEmpty()) {
                        if (startHostNs == Long.MAX_VALUE) {
                            startHostNs = maxOf(minStartHostNs, System.nanoTime() + START_LEAD_NS)
                        }
                        val playAt = startHostNs + framesOut * 1_000_000_000L / rate
                        framesOut += pcm.size / 2
                        while (!cancelled && playAt - System.nanoTime() > AHEAD_NS) Thread.sleep(5)
                        if (cancelled) break
                        sink(this, Chunk(playAt, rate, pcm))
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        val base = if (startHostNs == Long.MAX_VALUE) System.nanoTime() else startHostNs
                        onEnd(this, base + framesOut * 1_000_000_000L / rate)
                        break
                    }
                }
            }
        } catch (t: Throwable) {
            if (!cancelled) onError(this, t)
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            codec?.release()
            ex.release()
            input?.release()
        }
    }

    private fun toStereo16(buf: ByteBuffer, channels: Int, isFloat: Boolean): ShortArray {
        buf.order(ByteOrder.LITTLE_ENDIAN)
        val ch = maxOf(1, channels)
        if (isFloat) {
            val fb = buf.asFloatBuffer()
            val frames = fb.remaining() / ch
            return ShortArray(frames * 2) { i ->
                val f = i / 2
                val src = if (ch == 1) f * ch else f * ch + (i % 2)
                (fb.get(src).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
        }
        val sb = buf.asShortBuffer()
        val frames = sb.remaining() / ch
        if (ch == 2) return ShortArray(frames * 2).also { sb.get(it) }
        return ShortArray(frames * 2) { i ->
            val f = i / 2
            if (ch == 1) sb.get(f) else sb.get(f * ch + (i % 2))
        }
    }

    companion object {
        const val AHEAD_NS = 3_000_000_000L
        /** Delay between "play" and sound: time for the audio to reach every phone. */
        const val START_LEAD_NS = 500_000_000L
    }
}
