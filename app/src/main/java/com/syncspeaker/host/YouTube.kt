package com.syncspeaker.host

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import com.syncspeaker.QueueItem
import com.syncspeaker.Source
import java.util.UUID
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.Image
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class SearchResult(
    val url: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val thumb: String?,
)

fun SearchResult.toQueueItem(auto: Boolean = false) =
    QueueItem(UUID.randomUUID().toString(), title, artist, durationSec * 1000, thumb, Source.YouTubeVideo(url), auto)

data class ResolvedAudio(val url: String, val mime: String, val bitrate: Int, val durationSec: Long)

/**
 * YouTube access through NewPipeExtractor: search and direct audio stream URLs.
 * The audio is fetched straight from YouTube's media servers, so there are no ads.
 */
object YouTube {
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile private var initialized = false
    private val resolved = ConcurrentHashMap<String, Pair<ResolvedAudio, Long>>()

    @Synchronized
    fun init() {
        if (initialized) return
        val locale = Locale.getDefault()
        val country = locale.country.ifEmpty { "US" }
        NewPipe.init(OkDownloader, Localization(locale.language.ifEmpty { "en" }, country), ContentCountry(country))
        initialized = true
    }

    fun search(query: String): List<SearchResult> {
        init()
        val q = query.trim()
        findUrl(q)?.let { return resolveLink(it) }
        val handler = ServiceList.YouTube.searchQHFactory
            .fromQuery(q, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        return SearchInfo.getInfo(ServiceList.YouTube, handler).relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter { it.duration > 0 } // skip live streams
            .map { it.toResult() }
    }

    /** First YouTube / YouTube Music link inside some text (e.g. what the YouTube app shares). */
    fun findUrl(text: String): String? =
        Regex("""(https?://)?(www\.|m\.|music\.)?(youtube\.com|youtu\.be)/\S+""").find(text)?.value
            ?.let { if (it.startsWith("http")) it else "https://$it" }

    /** A video link gives one song, a playlist link gives all of its songs (up to [max]). */
    fun resolveLink(url: String, max: Int = 200): List<SearchResult> {
        init()
        return when (ServiceList.YouTube.getLinkTypeByUrl(url)) {
            StreamingService.LinkType.STREAM -> {
                val info = StreamInfo.getInfo(ServiceList.YouTube, url)
                listOf(SearchResult(info.url, info.name, info.uploaderName ?: "", info.duration, bestThumb(info.thumbnails)))
            }
            StreamingService.LinkType.PLAYLIST -> {
                val info = PlaylistInfo.getInfo(ServiceList.YouTube, url)
                val items = info.relatedItems.toMutableList()
                var page = info.nextPage
                while (page != null && items.size < max) {
                    val more = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, page)
                    items += more.items
                    page = if (more.hasNextPage()) more.nextPage else null
                }
                items.filter { it.duration > 0 }.take(max).map { it.toResult() }
            }
            else -> error("That link isn't a YouTube video or playlist")
        }
    }

    fun suggestions(query: String): List<String> {
        init()
        return ServiceList.YouTube.suggestionExtractor.suggestionList(query.trim()).take(8)
    }

    /**
     * A song YouTube recommends after [videoUrl] (its "Up next"), skipping anything in
     * [excludeIds] and long mixes, so autoplay keeps the party going with similar music.
     */
    fun related(videoUrl: String, excludeIds: Set<String>, queueTitles: List<String> = emptyList()): SearchResult? {
        init()
        val queued = queueTitles.map(::titleWords)
        val items = StreamInfo.getInfo(ServiceList.YouTube, videoUrl).relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter { it.duration in 90..600 && videoId(it.url) !in excludeIds }
            .filter { item -> queued.none { sameSong(titleWords(item.name), it) } }
        return items.take(4).randomOrNull()?.toResult()
    }

    private val filler = setOf(
        "song", "songs", "full", "video", "official", "lyrics", "lyric", "lyrical", "audio", "hd", "4k", "8k",
        "with", "the", "and", "of", "from", "feat", "ft", "music", "new", "movie", "film", "version", "a", "in",
    )

    internal fun titleWords(t: String): Set<String> =
        java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "") // "brahmāstra" == "brahmastra"
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in filler }.toSet()

    /** "Aashiqui 2: Tum Hi Ho 8K" vs "Tum Hi Ho Aashiqui 2 Full Song" -> same song, skip it. */
    internal fun sameSong(candidate: Set<String>, queued: Set<String>): Boolean {
        if (candidate.isEmpty()) return false
        return candidate.count { it in queued }.toDouble() / candidate.size >= 0.6
    }

    fun videoId(url: String): String? =
        Regex("""(?:v=|youtu\.be/|shorts/|embed/)([A-Za-z0-9_-]{11})""").find(url)?.groupValues?.get(1)

    private fun StreamInfoItem.toResult() = SearchResult(url, name, uploaderName ?: "", duration, bestThumb(thumbnails))

    /** Best progressive (single file) audio-only stream. Cached for an hour; URLs expire after ~6h. */
    fun resolveAudio(videoUrl: String, forceFresh: Boolean = false): ResolvedAudio {
        init()
        val now = System.currentTimeMillis()
        if (!forceFresh) resolved[videoUrl]?.let { (r, at) -> if (now - at < 3_600_000) return r }

        val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
        val candidates = info.audioStreams.filter {
            it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                (it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL)
        }.ifEmpty { info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP } }

        // Prefer M4A/AAC: its index sits at the start of the file, so playback can begin
        // after the first few KB arrive. WebM/Opus may keep its index at the end.
        val best = candidates.sortedWith(
            compareByDescending<org.schabi.newpipe.extractor.stream.AudioStream> { it.format == MediaFormat.M4A }
                .thenByDescending { it.averageBitrate }
        ).firstOrNull() ?: error("No playable audio stream found for this video")

        val r = ResolvedAudio(best.content, best.format?.mimeType ?: "audio/mp4", best.averageBitrate, info.duration)
        resolved[videoUrl] = r to now
        return r
    }

    fun forget(videoUrl: String) {
        resolved.remove(videoUrl)
    }

    private fun bestThumb(images: List<Image>): String? =
        images.filter { it.width in 1..480 }.maxByOrNull { it.width }?.url ?: images.firstOrNull()?.url

    /** Bridges NewPipeExtractor's HTTP needs to OkHttp. */
    private object OkDownloader : Downloader() {
        override fun execute(request: Request): Response {
            val data = request.dataToSend()
            val body = when {
                data != null -> data.toRequestBody()
                request.httpMethod() == "POST" -> ByteArray(0).toRequestBody()
                else -> null
            }
            val builder = okhttp3.Request.Builder()
                .method(request.httpMethod(), body)
                .url(request.url())
                .addHeader("User-Agent", USER_AGENT)
            request.headers().forEach { (name, values) ->
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
            http.newCall(builder.build()).execute().use { r ->
                if (r.code == 429) throw ReCaptchaException("reCaptcha challenge requested", request.url())
                return Response(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
            }
        }
    }
}
