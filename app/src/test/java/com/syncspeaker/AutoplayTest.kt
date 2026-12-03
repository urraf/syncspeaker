package com.syncspeaker

import com.syncspeaker.host.YouTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplayTest {
    private fun same(a: String, b: String) = YouTube.sameSong(YouTube.titleWords(a), YouTube.titleWords(b))

    @Test
    fun detectsReuploadsOfTheSameSong() {
        assertTrue(same("Aashiqui 2: Tum Hi Ho 8K Full Song", "\"Tum Hi Ho\" Aashiqui 2 Full Song With Lyrics | Aditya Roy Kapur, Shraddha Kapoor"))
        assertTrue(same("Kesariya (Official Video) | Brahmastra", "Kesariya - Brahmāstra | Ranbir Kapoor, Alia Bhatt | Pritam | Arijit Singh"))
    }

    @Test
    fun keepsDifferentSongs() {
        assertFalse(same("Channa Mereya | Ae Dil Hai Mushkil", "\"Tum Hi Ho\" Aashiqui 2 Full Song With Lyrics"))
        assertFalse(same("Apna Bana Le | Bhediya", "Kesariya - Brahmāstra | Arijit Singh"))
    }

    @Test
    fun findsLinksInSharedText() {
        assertEquals("https://youtu.be/Umqb9KENgmk?si=x", YouTube.findUrl("Check this out https://youtu.be/Umqb9KENgmk?si=x"))
        assertEquals("https://music.youtube.com/watch?v=abc", YouTube.findUrl("https://music.youtube.com/watch?v=abc"))
        assertEquals("Umqb9KENgmk", YouTube.videoId("https://www.youtube.com/watch?v=Umqb9KENgmk&list=RD"))
    }
}
