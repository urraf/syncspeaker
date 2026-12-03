package com.syncspeaker

import com.syncspeaker.host.GrowingDownload
import com.syncspeaker.host.YouTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

/** Hits the real YouTube. Run with: YT_LIVE=1 ./gradlew :app:testDebugUnitTest */
class YouTubeLiveTest {
    @Test
    fun searchResolveAndStream() {
        assumeTrue(System.getenv("YT_LIVE") == "1")
        val results = YouTube.search("arijit singh tum hi ho")
        println("search: ${results.size} results, first = ${results.firstOrNull()}")
        assertTrue(results.isNotEmpty())

        val audio = YouTube.resolveAudio(results.first().url)
        println("audio: ${audio.mime} ${audio.bitrate} kbps, ${audio.durationSec}s")

        val file = File.createTempFile("ytaudio", ".m4a")
        val dl = GrowingDownload(audio.url, file, YouTube.http).start()
        val started = System.currentTimeMillis()
        RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(8)
            val n = dl.read(raf, 0, head, 0, 8) { false }
            println("first bytes after ${System.currentTimeMillis() - started} ms")
            assertEquals(8, n)
            if (audio.mime == "audio/mp4") assertEquals("ftyp", String(head, 4, 4))
        }
        while (!dl.done) Thread.sleep(100)
        println("downloaded ${dl.downloaded} of ${dl.total} bytes in ${System.currentTimeMillis() - started} ms, failure=${dl.failure}")
        assertTrue(dl.failure == null)
        assertEquals(dl.total, dl.downloaded)
        file.delete()
    }
}
