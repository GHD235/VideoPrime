package org.schabi.newpipe.videoprime

import android.util.Log
import com.grack.nanojson.JsonParser
import java.net.URLEncoder
import java.text.Normalizer
import org.schabi.newpipe.App
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Some album tracks of YouTube Music ("<artist> - Topic" channels) are blocked by the label for
 * every client but YouTube's own apps ("This video is not available"), while the official video
 * or another upload of the same song plays fine. When that happens, play that other version.
 *
 * It must be the same recording, not just the same song: a video clip with an intro, a live
 * take or another mix sounds different. So the length must match the original's within
 * [MAX_LENGTH_DIFFERENCE] seconds (an official video with an intro is longer), and when the
 * original's length is not known nothing is played instead. Audio uploads come first.
 */
object AlternateVersion {
    private const val TAG = "PulsePlayAlternate"
    private const val TOPIC = " - Topic"
    private const val MAX_TRIES = 3
    private const val MIN_SECONDS = 60L
    private const val MAX_SECONDS = 12 * 60L
    private const val MAX_LENGTH_DIFFERENCE = 2L

    /** Versions that are not the same recording, unless the original title says so. */
    private val OTHER_RECORDINGS = listOf(
        "karaoke", "cover", "instrumental", "remix", "live", "en directo", "en vivo",
        "acustic", "acoustic", "8d", "slowed", "speed up", "sped up", "reaction", "tutorial",
        "guitar", "guitarra", "piano"
    )

    private const val MAX_EXTRA_WORDS = 2
    private val DECORATION = setOf(
        "video", "videoclip", "clip", "oficial", "official", "audio", "letra", "lyrics", "lyric",
        "hd", "hq", "4k", "remaster", "remastered", "remasterizado", "music", "musica", "con"
    )

    private const val NO_ALTERNATE_MILLIS = 10 * 60 * 1000L
    private val MARKS = Regex("\\p{M}+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

    /** Songs with no alternate found lately: the queue and prefetch ask for them again. */
    private val noAlternate = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Songs whose addresses YouTube refused (403) even when asked again: see [markRefused]. */
    private val refused = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Lengths in seconds known from the queue (not every queued song is in the database). */
    private val lengths = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * An album track that YouTube does give addresses for but then refuses to serve (403 again
     * with fresh ones, same place, same network): the next reading of it looks for another
     * version, as when it is reported not available. Once per song within a few minutes.
     *
     * @return whether it was not marked lately (so a new attempt is worth it)
     */
    @JvmStatic
    fun markRefused(url: String, lengthSeconds: Long): Boolean {
        val now = System.currentTimeMillis()
        val at = refused[url]
        if (at != null && now - at < NO_ALTERNATE_MILLIS) return false
        if (refused.size > 200) refused.clear()
        if (lengths.size > 200) lengths.clear()
        refused[url] = now
        if (lengthSeconds > 0) lengths[url] = lengthSeconds
        return true
    }

    /** The original's length in seconds, or 0 when it is not known. */
    private fun lengthOf(serviceId: Int, url: String): Long = lengths[url]
        ?: runCatching {
            NewPipeDatabase.getInstance(App.instance).streamDAO().getDuration(serviceId, url)
        }.getOrNull() ?: 0L

    private fun sameLength(seconds: Long, wanted: Long) = seconds > 0 && kotlin.math.abs(seconds - wanted) <= MAX_LENGTH_DIFFERENCE

    @JvmStatic
    fun isRefused(url: String): Boolean {
        val at = refused[url] ?: return false
        return System.currentTimeMillis() - at < NO_ALTERNATE_MILLIS
    }

    @JvmStatic
    fun isAlbumTrack(uploader: String?): Boolean = uploader?.endsWith(TOPIC) == true

    @JvmStatic
    fun canHelp(serviceId: Int, error: Throwable): Boolean = serviceId == ServiceList.YouTube.serviceId &&
        (
            error.javaClass == ContentNotAvailableException::class.java ||
                error is GeographicRestrictionException
            )

    /** Blocking: returns another playable version of the song at [url], or null. */
    @JvmStatic
    fun find(serviceId: Int, url: String): StreamInfo? {
        val failedAt = noAlternate[url]
        if (failedAt != null && System.currentTimeMillis() - failedAt < NO_ALTERNATE_MILLIS) {
            return null
        }
        return search(serviceId, url).also {
            if (it == null) noAlternate[url] = System.currentTimeMillis() else noAlternate.remove(url)
        }
    }

    private fun search(serviceId: Int, url: String): StreamInfo? = runCatching {
        val (title, author) = titleAndAuthor(url) ?: return null
        // only album tracks: for other videos a "similar" one could be something else entirely
        if (!author.endsWith(TOPIC)) return null
        val artist = author.removeSuffix(TOPIC).trim()
        val wantedLength = lengthOf(serviceId, url)
        if (wantedLength <= 0) {
            Log.i(TAG, "\"$title\" not available and its length is unknown: no other version")
            return null
        }
        val service = NewPipe.getService(serviceId)
        val query = service.searchQHFactory.fromQuery(
            "$artist $title",
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            ""
        )
        val originalId = service.streamLHFactory.getId(url)
        val candidates = SearchInfo.getInfo(service, query).relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter {
                it.url != url && runCatching { service.streamLHFactory.getId(it.url) }
                    .getOrNull() != originalId
            }
            .mapNotNull { item -> score(item, title, artist, wantedLength)?.let { item to it } }
            .sortedByDescending { it.second }
            .take(MAX_TRIES)
        for ((item, _) in candidates) {
            val info = runCatching { StreamInfo.getInfo(service, item.url) }.getOrNull()
            if (info != null && sameLength(info.duration, wantedLength)) {
                Log.i(TAG, "\"$title\" not available, playing ${info.name}")
                return info
            }
        }
        null
    }.getOrNull()

    private fun score(item: StreamInfoItem, title: String, artist: String, wantedLength: Long): Int? {
        // the same recording: a clip with an intro or a different ending is longer or shorter
        if (!sameLength(item.duration, wantedLength)) return null
        val name = normalize(item.name)
        val uploader = normalize(item.uploaderName.orEmpty())
        val wantedTitle = normalize(title)
        val wantedArtist = normalize(artist)
        if (wantedTitle.isEmpty() || !name.contains(wantedTitle)) return null
        val byArtist = uploader.contains(wantedArtist) ||
            (uploader.isNotEmpty() && wantedArtist.contains(uploader))
        if (!byArtist && !name.contains(wantedArtist)) return null
        if (OTHER_RECORDINGS.any { hasWord(name, it) && !hasWord(wantedTitle, it) }) return null
        val seconds = item.duration
        if (seconds > 0 && (seconds < MIN_SECONDS || seconds > MAX_SECONDS)) return null
        // words that are neither the song, the artist nor a usual label ("video clip", "letra"...)
        // mean another version: other artists ("feat. X"), a medley, a different song...
        val known = (wantedTitle.split(' ') + wantedArtist.split(' ')).toSet() + DECORATION
        val extra = name.split(' ').count { it.isNotEmpty() && it !in known }
        if (extra > MAX_EXTRA_WORDS) return null
        // the album track on another release, or the official audio: the very same recording
        val audio = item.uploaderName.orEmpty().endsWith(TOPIC) || hasWord(name, "audio")
        return (if (audio) 4 else 0) + (if (byArtist) 1 else 0) - extra * 2
    }

    private fun hasWord(text: String, word: String) = " $text ".contains(" $word ")

    /** Title and channel from oEmbed, which still answers for blocked videos. */
    private fun titleAndAuthor(url: String): Pair<String, String>? {
        val body = DownloaderImpl.getInstance().get(
            "https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode(url, "UTF-8")
        ).responseBody()
        val json = JsonParser.`object`().from(body)
        val title = json.getString("title") ?: return null
        val author = json.getString("author_name") ?: return null
        return title to author
    }

    private fun normalize(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(MARKS, "")
        .replace(NOT_WORD, " ")
        .trim()
}
