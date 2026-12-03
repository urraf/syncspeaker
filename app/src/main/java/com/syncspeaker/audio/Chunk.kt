package com.syncspeaker.audio

/**
 * A short piece of decoded audio (interleaved stereo, 16 bit) that must come out of the
 * speaker starting exactly at [playAt] (host clock, nanoseconds).
 */
class Chunk(val playAt: Long, val sampleRate: Int, val pcm: ShortArray) {
    val frames: Int get() = pcm.size / 2
    val endAt: Long = playAt + frames * 1_000_000_000L / sampleRate
}

/** Time-ordered store of upcoming audio. Shared between the network thread and the player. */
class ChunkBuffer {
    private val chunks = ArrayList<Chunk>()

    /** Bumped on every flush so readers drop cached chunk references. */
    @Volatile var generation = 0
        private set

    @Synchronized
    fun add(c: Chunk) {
        var i = chunks.size
        while (i > 0 && chunks[i - 1].playAt > c.playAt) i--
        if (i > 0 && chunks[i - 1].playAt == c.playAt) return // duplicate (e.g. resent after reconnect)
        chunks.add(i, c)
        if (chunks.size > 6000) chunks.removeAt(0)
    }

    /** Stop everything scheduled at or after [cutAt] (pause / skip / seek). */
    @Synchronized
    fun flush(cutAt: Long) {
        val it = chunks.listIterator()
        while (it.hasNext()) {
            val c = it.next()
            if (c.playAt >= cutAt) {
                it.remove()
            } else if (c.endAt > cutAt) {
                val keep = ((cutAt - c.playAt) * c.sampleRate / 1_000_000_000L).toInt().coerceIn(0, c.frames)
                it.set(Chunk(c.playAt, c.sampleRate, c.pcm.copyOf(keep * 2)))
            }
        }
        generation++
    }

    @Synchronized
    fun clear() {
        chunks.clear()
        generation++
    }

    @Synchronized
    fun dropBefore(t: Long) {
        var n = 0
        while (n < chunks.size && chunks[n].endAt < t) n++
        if (n > 0) chunks.subList(0, n).clear()
    }

    /** Chunk that is playing at host time [t], or null if [t] falls in silence. */
    @Synchronized
    fun find(t: Double): Chunk? {
        for (c in chunks) {
            if (t < c.playAt) return null
            if (t < c.endAt) return c
        }
        return null
    }

    @Synchronized
    fun nextAfter(t: Double): Chunk? = chunks.firstOrNull { it.endAt > t }
}
