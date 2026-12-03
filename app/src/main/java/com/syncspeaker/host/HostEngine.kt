package com.syncspeaker.host

import android.content.Context
import android.net.Uri
import android.util.Log
import com.syncspeaker.Handover
import com.syncspeaker.PartyState
import com.syncspeaker.QueueItem
import com.syncspeaker.Source
import com.syncspeaker.audio.Chunk
import com.syncspeaker.audio.ChunkBuffer
import com.syncspeaker.audio.SyncPlayer
import com.syncspeaker.net.Beacon
import com.syncspeaker.net.ClockServer
import com.syncspeaker.net.Proto
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The party host: owns the queue, decodes songs, timestamps the audio and sends it to every
 * guest over the local network. It also plays the same stream on its own speaker.
 *
 * All queue/playback state is touched only on the single [control] thread.
 */
class HostEngine(
    private val ctx: Context,
    private val partyName: String,
    private var autoplay: Boolean,
    private val onState: (PartyState) -> Unit,
) {
    private val control = Executors.newSingleThreadScheduledExecutor { Thread(it, "HostControl") }
    private val background = Executors.newSingleThreadExecutor { Thread(it, "HostPrefetch").apply { isDaemon = true } }
    private val sendLock = Any()
    private val buffer = ChunkBuffer()
    val player = SyncPlayer(buffer) { 0L } // the host clock *is* the reference

    private val conns = CopyOnWriteArrayList<Conn>()
    private val recent = ArrayDeque<Pair<Chunk, ByteArray>>() // guarded by sendLock; replayed to late joiners
    @Volatile private var lastStateMsg: ByteArray = Proto.encodeText(Proto.T_STATE, PartyState(partyName).toJson())

    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(Proto.STREAM_PORT))
    }
    private val clockServer = ClockServer()
    private val beacon = Beacon(partyName)
    private val cacheDir = File(ctx.cacheDir, "yt").apply { deleteRecursively(); mkdirs() }

    // ---- control-thread state ----
    private val queue = ArrayList<QueueItem>()
    private var index = -1
    private var playing = false
    private var loading = false
    private var finished = false
    private var pausedPosUs = 0L
    private var error: String? = null
    private var active: Segment? = null
    private var pending: Segment? = null // next song, already decoding for a gapless change
    private val downloads = HashMap<String, GrowingDownload>()
    private var lastPublished = 0L
    @Volatile private var handedOver = false // after a handover this engine only waits to be stopped

    private class Segment(val item: QueueItem, val session: DecodeSession) {
        @Volatile var endHostNs = Long.MAX_VALUE
    }

    fun start() {
        player.start()
        clockServer.start()
        beacon.start()
        thread(name = "Accept", isDaemon = true) { acceptLoop() }
        control.scheduleWithFixedDelay({ safe { tick() } }, 200, 200, TimeUnit.MILLISECONDS)
        post { publish() }
    }

    fun stop() {
        try {
            control.submit {
                cutAll()
                downloads.values.forEach { it.cancel() }
            }.get(2, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
        control.shutdownNow()
        background.shutdownNow()
        try {
            server.close()
        } catch (_: Exception) {
        }
        clockServer.close()
        beacon.close()
        conns.forEach { it.close() }
        player.stop()
        cacheDir.deleteRecursively()
    }

    // ------------------------------------------------------------------ commands (any thread)

    fun add(items: List<QueueItem>, playNow: Boolean) = post {
        if (items.isEmpty()) return@post
        val first = queue.size
        queue.addAll(items)
        if (playNow || index < 0 || finished || (!playing && active == null && index >= queue.size)) startAt(first, 0)
        else publish()
    }

    fun playIndex(i: Int) = post { startAt(i, 0) }

    fun setAutoplay(on: Boolean) = post {
        autoplay = on
        publish()
    }

    fun toggle() = post {
        when {
            playing -> pause()
            index in queue.indices -> startAt(index, pausedPosUs)
            queue.isNotEmpty() -> startAt(0, 0)
        }
    }

    fun next() = post {
        if (index + 1 < queue.size) startAt(index + 1, 0)
        else {
            cutAll(); playing = false; loading = false; pausedPosUs = 0; publish()
        }
    }

    fun prev() = post {
        if (positionUs(System.nanoTime()) > 3_000_000 || index <= 0) startAt(maxOf(index, 0), 0)
        else startAt(index - 1, 0)
    }

    fun seekTo(ms: Long) = post {
        val us = maxOf(0L, ms) * 1000
        if (playing) startAt(index, us) else {
            pausedPosUs = us; publish()
        }
    }

    fun remove(i: Int) = post {
        if (i !in queue.indices) return@post
        val item = queue.removeAt(i)
        if (pending?.item?.id == item.id) {
            val p = pending!!
            pending = null
            synchronized(sendLock) {
                p.session.cancel()
                val start = p.session.startHostNs
                if (start != Long.MAX_VALUE) flushLocked(maxOf(start, System.nanoTime() + CUT_LEAD_NS))
            }
        }
        dropDownload(item)
        when {
            i == index -> {
                val wasPlaying = playing
                cutAll(); playing = false; loading = false; pausedPosUs = 0
                index = if (queue.isEmpty()) -1 else minOf(i, queue.size - 1)
                if (wasPlaying && i < queue.size) startAt(i, 0) else publish()
            }
            else -> {
                if (i < index) index--
                publish()
            }
        }
    }

    /** Connected guests as (connection id, name). */
    fun guests(): List<Pair<String, String>> = conns.map { it.id to it.name }

    /**
     * Make another phone the host. Stops the music here, sends the queue and position to [connId],
     * and tells every other guest to reconnect to it. [onDone] gets the new host's address, or
     * null if that phone is no longer connected.
     */
    fun handover(connId: String, onDone: (String?) -> Unit) = post {
        val target = conns.firstOrNull { it.id == connId }
        if (target == null) {
            onDone(null)
            return@post
        }
        val posMs = positionUs(System.nanoTime()) / 1000
        val h = Handover.build(partyName, queue, index, posMs, playing, autoplay)
        cutAll()
        playing = false
        loading = false
        pausedPosUs = posMs * 1000
        publish()
        handedOver = true
        synchronized(sendLock) {
            target.send(Proto.encodeText(Proto.T_HANDOVER, h.toJson()))
            val move = Proto.encodeText(Proto.T_MOVE, JSONObject().put("ip", target.ip).toString())
            conns.filter { it !== target }.forEach { it.send(move) }
        }
        onDone(target.ip)
    }

    /** Continue a party handed over by the previous host. */
    fun restore(h: Handover) = post {
        queue.clear()
        queue.addAll(h.queue)
        if (h.index !in queue.indices) {
            publish()
            return@post
        }
        if (h.playing) startAt(h.index, h.posMs * 1000)
        else {
            index = h.index
            pausedPosUs = h.posMs * 1000
            publish()
        }
    }

    // ------------------------------------------------------------------ playback (control thread)

    private fun startAt(i: Int, posUs: Long) {
        if (i !in queue.indices) return
        cutAll()
        index = i
        playing = true
        loading = true
        finished = false
        error = null
        pausedPosUs = posUs
        publish()
        try {
            active = openSegment(queue[i], posUs, 0L)
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            playing = false
            loading = false
            error = "Couldn't play \"${queue[i].title}\": ${t.message ?: t.javaClass.simpleName}"
            dropDownload(queue[i])
        }
        publish()
    }

    private fun pause() {
        if (!playing) return
        val pos = positionUs(System.nanoTime() + CUT_LEAD_NS)
        cutAll()
        playing = false
        loading = false
        pausedPosUs = pos
        publish()
    }

    /** Stop all audio from a moment just in the future, on every phone at the same instant. */
    private fun cutAll() {
        synchronized(sendLock) {
            active?.session?.cancel()
            pending?.session?.cancel()
            flushLocked(System.nanoTime() + CUT_LEAD_NS)
        }
        active = null
        pending = null
    }

    private fun flushLocked(cutAt: Long) {
        buffer.flush(cutAt)
        recent.removeAll { it.first.playAt >= cutAt }
        val msg = Proto.encodeFlush(cutAt)
        conns.forEach { it.send(msg) }
    }

    private fun openSegment(item: QueueItem, posUs: Long, minStartHostNs: Long): Segment {
        val factory: (() -> Boolean) -> MediaInput = when (val s = item.source) {
            is Source.Local -> { _ -> MediaInput.LocalFile(Uri.parse(s.uri)) }
            is Source.YouTubeVideo -> {
                val dl = downloadFor(item, s.url);
                { cancelled -> MediaInput.Remote(dl, cancelled) }
            }
        }
        val session = DecodeSession(
            ctx, factory, posUs, minStartHostNs,
            sink = ::sendAudio,
            onEnd = { sess, end -> post { onSessionEnd(sess, end) } },
            onError = { sess, e -> post { onSessionError(sess, e) } },
        )
        val seg = Segment(item, session)
        session.start()
        return seg
    }

    private fun downloadFor(item: QueueItem, url: String): GrowingDownload {
        downloads[item.id]?.let { if (it.failure == null) return it }
        val r = YouTube.resolveAudio(url)
        val dl = GrowingDownload(r.url, File(cacheDir, item.id), YouTube.http).start()
        downloads[item.id] = dl
        // Keep only what is playing or about to play.
        val keep = setOfNotNull(item.id, active?.item?.id, pending?.item?.id, queue.getOrNull(index + 1)?.id)
        downloads.keys.filter { it !in keep }.forEach { id -> downloads.remove(id)?.let { it.cancel(); it.file.delete() } }
        return dl
    }

    private fun dropDownload(item: QueueItem) {
        downloads.remove(item.id)?.let { it.cancel(); it.file.delete() }
        (item.source as? Source.YouTubeVideo)?.let { YouTube.forget(it.url) }
    }

    private var prefetchedUrl: String? = null

    /**
     * Resolve the next YouTube song in the background so the change is gapless. Called on
     * every tick, so songs added later are covered too; each URL is resolved once.
     */
    private fun prefetchNext() {
        val next = queue.getOrNull(index + 1)?.source as? Source.YouTubeVideo ?: return
        if (next.url == prefetchedUrl) return
        prefetchedUrl = next.url
        background.execute {
            try {
                YouTube.resolveAudio(next.url)
            } catch (_: Exception) {
            }
        }
    }

    private var autoplayFor: String? = null

    /**
     * When the last song in the queue starts, ask YouTube for a similar song and append it,
     * so the music never stops. Seeds from the last YouTube song in the queue.
     */
    private fun maybeAutoplay() {
        if (index != queue.size - 1) return
        val last = queue[index]
        if (autoplayFor == last.id) return
        autoplayFor = last.id
        val seed = queue.lastOrNull { it.source is Source.YouTubeVideo }?.source as? Source.YouTubeVideo ?: return
        val exclude = queue.mapNotNull { (it.source as? Source.YouTubeVideo)?.url?.let(YouTube::videoId) }.toSet()
        val titles = queue.map { it.title }
        background.execute {
            val next = try {
                YouTube.related(seed.url, exclude, titles)
            } catch (e: Exception) {
                Log.w(TAG, "autoplay lookup failed", e)
                null
            } ?: return@execute
            post {
                if (autoplay && queue.lastOrNull()?.id == last.id) {
                    queue.add(next.toQueueItem(auto = true))
                    publish()
                }
            }
        }
    }

    private fun sendAudio(sess: DecodeSession, chunk: Chunk) {
        synchronized(sendLock) {
            if (sess.cancelled) return
            val bytes = Proto.encodeAudio(chunk)
            buffer.add(chunk)
            recent.addLast(chunk to bytes)
            val horizon = System.nanoTime() - 500_000_000L
            while (recent.isNotEmpty() && recent.first().first.endAt < horizon) recent.removeFirst()
            conns.forEach { it.send(bytes) }
        }
    }

    private fun onSessionEnd(sess: DecodeSession, endHostNs: Long) {
        val a = active ?: return
        if (a.session !== sess) return
        a.endHostNs = endHostNs
        val i = queue.indexOfFirst { it.id == a.item.id }
        if (i >= 0 && i + 1 < queue.size && pending == null) {
            try {
                pending = openSegment(queue[i + 1], 0, endHostNs)
            } catch (t: Throwable) {
                error = "Couldn't load \"${queue[i + 1].title}\": ${t.message}"
                publish()
            }
        }
    }

    private fun onSessionError(sess: DecodeSession, e: Throwable) {
        Log.e(TAG, "decode error", e)
        val seg = when {
            active?.session === sess -> active!!
            pending?.session === sess -> pending!!
            else -> return
        }
        dropDownload(seg.item)
        error = "Couldn't play \"${seg.item.title}\" (${e.message ?: e.javaClass.simpleName})"
        if (seg === pending) {
            pending = null
            publish()
            return
        }
        val i = queue.indexOfFirst { it.id == seg.item.id }
        if (i >= 0 && i + 1 < queue.size) startAt(i + 1, 0)
        else {
            cutAll(); playing = false; loading = false; publish()
        }
    }

    private fun tick() {
        if (handedOver) return
        val now = System.nanoTime()
        var changed = false
        val a = active
        if (a != null && loading && a.session.startHostNs != Long.MAX_VALUE && now >= a.session.startHostNs) {
            loading = false
            changed = true
            prefetchNext()
        }
        if (a != null && now >= a.endHostNs) {
            val p = pending
            if (p != null) {
                active = p
                pending = null
                index = queue.indexOfFirst { it.id == p.item.id }
                loading = p.session.startHostNs == Long.MAX_VALUE
                if (!loading) prefetchNext()
            } else {
                active = null
                playing = false
                loading = false
                finished = true
                pausedPosUs = 0
            }
            changed = true
        }
        if (playing && !loading) {
            if (autoplay) maybeAutoplay()
            prefetchNext()
        }
        if (changed || now - lastPublished > 2_000_000_000L) publish()
    }

    private fun positionUs(t: Long): Long {
        val a = active ?: return pausedPosUs
        val start = a.session.startHostNs
        if (start == Long.MAX_VALUE || t < start) return a.session.startPosUs
        return a.session.startPosUs + (t - start) / 1000
    }

    private fun publish() {
        val now = System.nanoTime()
        val cur = queue.getOrNull(index)
        val start = active?.session?.startHostNs ?: Long.MAX_VALUE
        val (posMs, at) = if (start != Long.MAX_VALUE && start > now) {
            (active!!.session.startPosUs / 1000) to start
        } else {
            (positionUs(now) / 1000) to now
        }
        val duration = cur?.durationMs?.takeIf { it > 0 } ?: ((active?.session?.durationUs ?: 0L) / 1000)
        val state = PartyState(
            partyName = partyName,
            queue = queue.toList(),
            index = index,
            playing = playing,
            loading = loading,
            posMs = posMs,
            atHostNs = at,
            durationMs = duration,
            listeners = conns.map { it.name },
            error = error,
            autoplay = autoplay,
        )
        lastPublished = now
        onState(state)
        val msg = Proto.encodeText(Proto.T_STATE, state.toJson())
        lastStateMsg = msg
        conns.forEach { it.send(msg) }
    }

    // ------------------------------------------------------------------ networking

    private fun acceptLoop() {
        while (!server.isClosed) {
            val s = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            try {
                s.tcpNoDelay = true
                s.sendBufferSize = 512 * 1024
            } catch (_: Exception) {
            }
            val c = Conn(s)
            synchronized(sendLock) {
                c.send(lastStateMsg)
                recent.forEach { c.send(it.second) } // a late joiner starts mid-song, in sync
                conns.add(c)
            }
            c.begin()
            post { publish() }
        }
    }

    private inner class Conn(private val socket: Socket) {
        val id: String = UUID.randomUUID().toString()
        val ip: String = socket.inetAddress?.hostAddress ?: ""
        @Volatile var name: String = ip.ifEmpty { "Guest" }
        private val q = LinkedBlockingQueue<ByteArray>(6000)
        @Volatile private var closed = false

        fun begin() {
            thread(name = "ConnWriter", isDaemon = true) {
                try {
                    val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
                    while (!closed) {
                        val b = q.take()
                        out.write(b)
                        if (q.isEmpty()) out.flush()
                    }
                } catch (_: Exception) {
                } finally {
                    close()
                }
            }
            thread(name = "ConnReader", isDaemon = true) {
                try {
                    val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                    while (!closed) {
                        val f = Proto.readFrame(input)
                        if (f.type == Proto.T_HELLO) {
                            name = JSONObject(String(f.payload, Charsets.UTF_8)).optString("name", name).take(30)
                            post { publish() }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    close()
                }
            }
        }

        fun send(b: ByteArray) {
            if (!closed && !q.offer(b)) close() // hopelessly slow guest: drop it, it will reconnect
        }

        fun close() {
            if (closed) return
            closed = true
            try {
                socket.close()
            } catch (_: Exception) {
            }
            conns.remove(this)
            q.clear()
            q.offer(ByteArray(0)) // wake the writer so it exits
            post { publish() }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun post(block: () -> Unit) {
        try {
            control.execute { if (!handedOver) safe(block) }
        } catch (_: Exception) {
        }
    }

    private fun safe(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.e(TAG, "control error", t)
            error = t.message
            try {
                publish()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val TAG = "HostEngine"
        /** Time for a pause/skip to reach every phone before audio already in their speaker buffer (80 ms) plays. */
        const val CUT_LEAD_NS = 200_000_000L
    }
}
