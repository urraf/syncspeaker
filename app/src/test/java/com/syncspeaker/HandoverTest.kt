package com.syncspeaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoverTest {
    private fun yt(id: String) = QueueItem(id, "Song $id", "Artist", 200_000, null, Source.YouTubeVideo("https://youtu.be/$id"))
    private fun local(id: String) = QueueItem(id, "File $id", "", 180_000, null, Source.Local("content://$id"))

    @Test
    fun keepsYouTubeSongsAndPosition() {
        val q = listOf(local("a"), yt("b"), yt("c"), local("d"), yt("e"))
        val h = Handover.build("Party", q, 2, 42_000, playing = true, autoplay = false)
        assertEquals(listOf("b", "c", "e"), h.queue.map { it.id })
        assertEquals(1, h.index) // "c" is now second
        assertEquals(42_000, h.posMs)
        assertTrue(h.playing)
    }

    @Test
    fun currentLocalSongSkipsToNextYouTubeSong() {
        val q = listOf(yt("b"), local("d"), yt("e"))
        val h = Handover.build("Party", q, 1, 30_000, playing = true, autoplay = true)
        assertEquals(1, h.index) // "e"
        assertEquals(0, h.posMs)
        assertTrue(h.playing)
    }

    @Test
    fun onlyLocalSongsLeftStopsPlayback() {
        val q = listOf(yt("b"), local("d"))
        val h = Handover.build("Party", q, 1, 30_000, playing = true, autoplay = true)
        assertEquals(-1, h.index)
        assertFalse(h.playing)
    }

    @Test
    fun jsonRoundTrip() {
        val q = listOf(yt("b"), yt("c").copy(auto = true))
        val h = Handover.build("Farhan's party", q, 1, 12_345, playing = false, autoplay = true)
        val back = Handover.fromJson(h.toJson())
        assertEquals(h, back)
    }
}
