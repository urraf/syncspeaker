package com.syncspeaker.net

import com.syncspeaker.audio.Chunk
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wire protocol between host and guests. Everything stays on the local network.
 *
 *  UDP 45454  discovery beacons   host -> broadcast   "SYNCSPK1|<tcpPort>|<party name>"
 *  UDP 45455  clock sync          guest -> host ping, host -> guest pong (NTP style)
 *  TCP 45456  stream              framed messages: [type:1][length:4][payload]
 *
 * All timestamps are the HOST's System.nanoTime(). Guests convert using the clock offset.
 */
object Proto {
    const val DISCOVERY_PORT = 45454
    const val CLOCK_PORT = 45455
    const val STREAM_PORT = 45456

    const val BEACON_PREFIX = "SYNCSPK1"
    const val CLOCK_MAGIC = 0x53594E43

    const val T_HELLO = 1 // guest -> host: JSON {"name": ...}
    const val T_STATE = 2 // host -> guest: JSON party state
    const val T_AUDIO = 3 // host -> guest: [playAtHostNs:8][sampleRate:4][stereo pcm16 little endian]
    const val T_FLUSH = 4 // host -> guest: [cutAtHostNs:8] drop audio scheduled at/after this time
    const val T_HANDOVER = 5 // host -> chosen guest: JSON [com.syncspeaker.Handover], "you are the host now"
    const val T_MOVE = 6 // host -> other guests: JSON {"ip": new host}, reconnect there

    fun encodeAudio(c: Chunk): ByteArray {
        val payload = 8 + 4 + c.pcm.size * 2
        val bb = ByteBuffer.allocate(5 + payload)
        bb.put(T_AUDIO.toByte()).putInt(payload).putLong(c.playAt).putInt(c.sampleRate)
        bb.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(c.pcm)
        return bb.array()
    }

    fun decodeAudio(payload: ByteArray): Chunk {
        val bb = ByteBuffer.wrap(payload)
        val playAt = bb.long
        val rate = bb.int
        val pcm = ShortArray((payload.size - 12) / 2)
        bb.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
        return Chunk(playAt, rate, pcm)
    }

    fun encodeFlush(cutAt: Long): ByteArray =
        ByteBuffer.allocate(13).put(T_FLUSH.toByte()).putInt(8).putLong(cutAt).array()

    fun encodeText(type: Int, text: String): ByteArray {
        val body = text.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(5 + body.size).put(type.toByte()).putInt(body.size).put(body).array()
    }

    class Frame(val type: Int, val payload: ByteArray)

    fun readFrame(input: DataInputStream): Frame {
        val type = input.readUnsignedByte()
        val len = input.readInt()
        require(len in 0..(8 shl 20)) { "bad frame length $len" }
        val payload = ByteArray(len)
        input.readFully(payload)
        return Frame(type, payload)
    }
}
