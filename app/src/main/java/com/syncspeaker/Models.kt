package com.syncspeaker

import org.json.JSONArray
import org.json.JSONObject

sealed interface Source {
    data class Local(val uri: String) : Source
    data class YouTubeVideo(val url: String) : Source
}

data class QueueItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val thumb: String?,
    val source: Source,
    /** Added by autoplay rather than by a person. */
    val auto: Boolean = false,
)

/** Everything the screens need. The host builds it; guests receive it as JSON. */
data class PartyState(
    val partyName: String = "",
    val queue: List<QueueItem> = emptyList(),
    val index: Int = -1,
    val playing: Boolean = false,
    val loading: Boolean = false,
    /** Song position [posMs] measured at host time [atHostNs]; advances in real time while playing. */
    val posMs: Long = 0,
    val atHostNs: Long = 0,
    val durationMs: Long = 0,
    val listeners: List<String> = emptyList(),
    val error: String? = null,
    val autoplay: Boolean = true,
) {
    val current: QueueItem? get() = queue.getOrNull(index)

    fun positionMsAt(hostNow: Long): Long {
        if (!playing || loading || hostNow < atHostNs) return posMs
        val p = posMs + (hostNow - atHostNs) / 1_000_000
        return if (durationMs > 0) minOf(p, durationMs) else p
    }

    fun toJson(): String = JSONObject().apply {
        put("partyName", partyName)
        put("queue", JSONArray().apply {
            queue.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("title", it.title); put("artist", it.artist)
                    put("durationMs", it.durationMs); put("thumb", it.thumb ?: ""); put("auto", it.auto)
                })
            }
        })
        put("index", index); put("playing", playing); put("loading", loading)
        put("posMs", posMs); put("atHostNs", atHostNs); put("durationMs", durationMs)
        put("listeners", JSONArray(listeners))
        put("error", error ?: "")
        put("autoplay", autoplay)
    }.toString()

    companion object {
        fun fromJson(s: String): PartyState {
            val o = JSONObject(s)
            val q = o.getJSONArray("queue")
            val l = o.getJSONArray("listeners")
            return PartyState(
                partyName = o.optString("partyName"),
                queue = (0 until q.length()).map {
                    val j = q.getJSONObject(it)
                    QueueItem(
                        j.getString("id"), j.getString("title"), j.optString("artist"), j.optLong("durationMs"),
                        j.optString("thumb").ifEmpty { null }, Source.Local(""), j.optBoolean("auto")
                    )
                },
                index = o.optInt("index", -1),
                playing = o.optBoolean("playing"),
                loading = o.optBoolean("loading"),
                posMs = o.optLong("posMs"),
                atHostNs = o.optLong("atHostNs"),
                durationMs = o.optLong("durationMs"),
                listeners = (0 until l.length()).map { l.getString(it) },
                error = o.optString("error").ifEmpty { null },
                autoplay = o.optBoolean("autoplay", true),
            )
        }
    }
}

/**
 * What the old host gives the new host when it hands the party over. Only YouTube songs move:
 * songs stored on the old host's phone can't be played by another phone.
 */
data class Handover(
    val partyName: String,
    val queue: List<QueueItem>,
    val index: Int,
    val posMs: Long,
    val playing: Boolean,
    val autoplay: Boolean,
) {
    fun toJson(): String = JSONObject().apply {
        put("partyName", partyName)
        put("queue", JSONArray().apply {
            queue.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("title", it.title); put("artist", it.artist)
                    put("durationMs", it.durationMs); put("thumb", it.thumb ?: ""); put("auto", it.auto)
                    put("url", (it.source as Source.YouTubeVideo).url)
                })
            }
        })
        put("index", index); put("posMs", posMs); put("playing", playing); put("autoplay", autoplay)
    }.toString()

    companion object {
        fun fromJson(s: String): Handover {
            val o = JSONObject(s)
            val q = o.getJSONArray("queue")
            return Handover(
                partyName = o.optString("partyName"),
                queue = (0 until q.length()).map {
                    val j = q.getJSONObject(it)
                    QueueItem(
                        j.getString("id"), j.getString("title"), j.optString("artist"), j.optLong("durationMs"),
                        j.optString("thumb").ifEmpty { null }, Source.YouTubeVideo(j.getString("url")), j.optBoolean("auto"),
                    )
                },
                index = o.optInt("index", -1),
                posMs = o.optLong("posMs"),
                playing = o.optBoolean("playing"),
                autoplay = o.optBoolean("autoplay", true),
            )
        }

        /**
         * Drops local-file songs. If the current song is a local file, the new host carries on
         * from the next YouTube song instead.
         */
        fun build(partyName: String, queue: List<QueueItem>, index: Int, posMs: Long, playing: Boolean, autoplay: Boolean): Handover {
            val kept = queue.withIndex().filter { it.value.source is Source.YouTubeVideo }
            val cur = queue.getOrNull(index)
            var newIndex = -1
            var pos = posMs
            var play = playing
            when {
                cur == null -> play = false
                cur.source is Source.YouTubeVideo -> newIndex = kept.indexOfFirst { it.index == index }
                else -> {
                    newIndex = kept.indexOfFirst { it.index > index }
                    pos = 0
                    if (newIndex < 0) play = false
                }
            }
            return Handover(partyName, kept.map { it.value }, newIndex, pos, play, autoplay)
        }
    }
}
