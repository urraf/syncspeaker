package com.syncspeaker.host

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.concurrent.thread

/**
 * Downloads a YouTube audio stream into a file in 1 MB pieces, the same way YouTube's own
 * clients do (POST + range parameter). Readers can start reading the first bytes while the
 * rest is still downloading, so the song starts in about a second instead of waiting for
 * the whole file.
 */
class GrowingDownload(private val url: String, val file: File, private val client: OkHttpClient) {
    private val lock = Object()
    @Volatile var downloaded = 0L
        private set
    @Volatile var done = false
        private set
    @Volatile var failure: Throwable? = null
        private set
    @Volatile private var cancelled = false

    /** Total size from the URL's `clen` parameter, or -1 if unknown. */
    val total: Long = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: -1L

    fun start(): GrowingDownload {
        file.parentFile?.mkdirs()
        file.delete()
        file.createNewFile() // readers open the file right away
        thread(name = "Download", isDaemon = true) { run() }
        return this
    }

    fun cancel() {
        cancelled = true
        synchronized(lock) { lock.notifyAll() }
    }

    private fun run() {
        try {
            RandomAccessFile(file, "rw").use { raf ->
                var pos = 0L
                var requestNo = 0
                while (!cancelled) {
                    if (total in 1..pos) break
                    val start = pos
                    val end = if (total > 0) minOf(start + CHUNK, total) - 1 else start + CHUNK - 1
                    val got = fetch(start, end, ++requestNo, raf)
                    pos += got
                    if (got == 0L || got < end - start + 1) break // short read = end of file
                }
            }
        } catch (t: Throwable) {
            failure = t
        } finally {
            done = true
            synchronized(lock) { lock.notifyAll() }
        }
    }

    private fun fetch(start: Long, end: Long, requestNo: Int, raf: RandomAccessFile): Long {
        val requestUrl = "$url&rn=$requestNo&range=$start-$end"
        val builder = Request.Builder()
            .url(requestUrl)
            .post(byteArrayOf(0x78, 0).toRequestBody())
            .header("Accept-Encoding", "identity")
            .header(
                "User-Agent",
                if (YoutubeParsingHelper.isVisionOsStreamingUrl(requestUrl)) YoutubeParsingHelper.getVisionOsUserAgent(null)
                else YouTube.USER_AGENT
            )
        if (YoutubeParsingHelper.isWebStreamingUrl(requestUrl)) {
            builder.header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "cross-site")
        }
        client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("YouTube returned HTTP ${resp.code}")
            val input = resp.body?.byteStream() ?: throw IOException("Empty response")
            val buf = ByteArray(64 * 1024)
            var got = 0L
            while (!cancelled) {
                val n = input.read(buf)
                if (n < 0) break
                raf.seek(start + got)
                raf.write(buf, 0, n)
                got += n
                synchronized(lock) {
                    downloaded = start + got
                    lock.notifyAll()
                }
            }
            return got
        }
    }

    /**
     * Blocking read used by the decoder. Waits for bytes that are not downloaded yet.
     * Returns -1 at end of file.
     */
    fun read(raf: RandomAccessFile, position: Long, buffer: ByteArray, offset: Int, size: Int, isCancelled: () -> Boolean): Int {
        synchronized(lock) {
            while (downloaded <= position && !done && !cancelled && !isCancelled()) lock.wait(200)
        }
        if (isCancelled() || cancelled) throw IOException("cancelled")
        val available = downloaded - position
        if (available <= 0) {
            failure?.let { throw IOException("Download failed: ${it.message}", it) }
            return -1
        }
        val n = minOf(size.toLong(), available).toInt()
        raf.seek(position)
        return raf.read(buffer, offset, n)
    }

    /** Size for the decoder: exact when known. */
    fun sizeOrUnknown(): Long = if (total > 0) total else if (done) downloaded else -1L

    companion object {
        private const val CHUNK = 1L shl 20 // 1 MB
    }
}
