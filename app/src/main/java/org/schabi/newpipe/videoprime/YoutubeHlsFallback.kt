package org.schabi.newpipe.videoprime

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.android.exoplayer2.source.hls.playlist.DefaultHlsPlaylistParserFactory
import com.google.android.exoplayer2.source.hls.playlist.HlsMediaPlaylist
import com.google.android.exoplayer2.source.hls.playlist.HlsMultivariantPlaylist
import com.google.android.exoplayer2.source.hls.playlist.HlsPlaylist
import com.google.android.exoplayer2.source.hls.playlist.HlsPlaylistParserFactory
import com.google.android.exoplayer2.upstream.ParsingLoadable
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.schabi.newpipe.App
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.util.ListHelper
import org.schabi.newpipe.util.StreamTypeUtil

/**
 * PulsePlay: YouTube's way round the "403 after 30-60 s" (NewPipe #13824).
 *
 * Measured (2026-12-21): when YouTube enforces its token on a client, a `videoplayback` address
 * only serves the first ~1.1 MB of each format; any request that reaches further gives 403, so
 * fresh addresses fail again at the same point (it is the position in the file, not the time).
 * The same video's HLS playlist (from the VISIONOS answer, already in [StreamInfo.getHlsUrl])
 * serves it in pieces of a few seconds, each with its own address and no byte position: the
 * same AAC audio (itag 234 is made from 140) and video up to 2160p.
 *
 * After such a refusal the stream is played again through HLS from the same second, and for a
 * few days every YouTube video is played that way from its start, also after opening the app
 * again (each change in the middle of a video is a stop the user sees: once is enough).
 */
object YoutubeHlsFallback {
    private const val TAG = "PulsePlayHls"

    /** How long YouTube videos keep going through HLS after a refusal. */
    private const val STICKY_MILLIS = 3 * 24 * 60 * 60 * 1000L

    /** This many different videos refused through HLS too: it is no help now, back to normal. */
    private const val MAX_FAILED = 3
    private const val PREF_CAPPED_AT = "pulseplay_youtube_hls_since"

    /** How long a stream whose HLS was refused too is not tried through HLS again. */
    private const val FAILED_MILLIS = 30 * 60 * 1000L

    private val prefs by lazy { PreferenceManager.getDefaultSharedPreferences(App.instance) }

    /** When YouTube last refused its usual addresses (clock time, kept between runs; 0 = not). */
    private var cappedAt: Long
        get() = prefs.getLong(PREF_CAPPED_AT, 0L)
        set(value) = prefs.edit { putLong(PREF_CAPPED_AT, value) }

    private val failedSinceCapped = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    private val videoIdPattern = Regex("""(?:[?&]v=|youtu\.be/|/shorts/|/live/)([\w-]{11})""")

    private val failed = ConcurrentHashMap<String, Long>()
    private val audioPlaylists = ConcurrentHashMap<String, String>()

    /** @return whether the refused address was one of the HLS ones */
    @JvmStatic
    fun isHlsAddress(uri: Uri?): Boolean {
        uri ?: return false
        val path = uri.path.orEmpty()
        return uri.host == "manifest.googlevideo.com" ||
            path.contains("/hls_playlist/") || path.contains("/file/seg.ts")
    }

    /** @return whether this stream is (or would be) played through HLS now */
    @JvmStatic
    fun isActiveFor(url: String): Boolean = recentlyCapped() && !failedRecently(url)

    /**
     * A YouTube address was refused (403): HLS from now on, unless this stream's HLS was
     * refused too.
     *
     * @param url        the stream in the queue
     * @param playingUrl the stream actually played (another version of an album track may have
     *                   another address)
     * @param refusedUri the refused address
     * @return whether the stream should be loaded again (through HLS)
     */
    @JvmStatic
    fun onRefused(url: String, playingUrl: String, refusedUri: Uri?): Boolean {
        if (isHlsAddress(refusedUri)) {
            val now = SystemClock.elapsedRealtime()
            if (failed.size > 500) {
                failed.clear()
            }
            failed[keyOf(url)] = now
            failed[keyOf(playingUrl)] = now
            failedSinceCapped.add(keyOf(url))
            if (failedSinceCapped.size >= MAX_FAILED) {
                failedSinceCapped.clear()
                cappedAt = 0L
            }
            PipLog.log("youtube HLS refused too")
            Log.w(TAG, "HLS refused too: back to the usual addresses for this stream")
            return false
        }
        if (failedRecently(url) || failedRecently(playingUrl)) {
            return false
        }
        cappedAt = System.currentTimeMillis()
        failedSinceCapped.clear()
        Log.w(TAG, "YouTube refused a stream address: playing YouTube through HLS for a while")
        PipLog.log("youtube 403 -> HLS")
        return true
    }

    /** @return whether to play this info through its HLS playlist */
    @JvmStatic
    fun shouldUse(info: StreamInfo): Boolean = info.serviceId == ServiceList.YouTube.serviceId &&
        !StreamTypeUtil.isLiveStream(info.streamType) &&
        info.hlsUrl.isNotEmpty() &&
        isActiveFor(info.url)

    /**
     * The audio-only playlist of a master HLS playlist (AAC 128 kbps, in [language] if it is there), so
     * the background player does not fetch video. Reads the network: not on the main thread.
     *
     * @return the playlist address, or null if it cannot be read
     */
    @JvmStatic
    fun audioPlaylistOf(masterUrl: String, language: String?): String? {
        val cacheKey = "$language|$masterUrl"
        audioPlaylists[cacheKey]?.let { return it }
        val master = runCatching {
            DownloaderImpl.getInstance().get(masterUrl).responseBody()
        }.getOrNull() ?: return null
        val renditions = master.lineSequence()
            .filter { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") }
            .mapNotNull { line ->
                val uri = attribute(line, "URI") ?: return@mapNotNull null
                Rendition(
                    uri,
                    attribute(line, "GROUP-ID"),
                    line.contains("DEFAULT=YES"),
                    attribute(line, "LANGUAGE")
                )
            }
            .toList()
        val chosen = renditions.firstOrNull { it.group == "234" && sameLanguage(it.language, language) }
            ?: renditions.firstOrNull { it.group == "234" && it.default }
            ?: renditions.firstOrNull { it.group == "234" }
            ?: renditions.firstOrNull { it.default }
            ?: renditions.firstOrNull()
            ?: return null
        if (audioPlaylists.size > 50) {
            audioPlaylists.clear()
        }
        audioPlaylists[cacheKey] = chosen.uri
        return chosen.uri
    }

    /**
     * The language of the audio the usual path would play (the original track unless the user
     * prefers another one), so HLS does not pick a dubbed one: YouTube's playlist lists every
     * dubbed language and marks as default the one of the request, not the original.
     *
     * @return the language code, or null if the video has only one language
     */
    @JvmStatic
    fun wantedLanguage(context: Context, info: StreamInfo): String? {
        val streams = ListHelper.getFilteredAudioStreams(context, info.audioStreams)
        if (streams.mapNotNull { it.audioLocale?.language }.distinct().size < 2) return null
        val index = ListHelper.getAudioFormatIndex(context, streams, null)
        return streams.getOrNull(index)?.audioLocale?.language?.takeIf { it.isNotEmpty() }
    }

    /** A playlist parser that keeps only the audio in [language] (each group keeps its own if none match). */
    @JvmStatic
    fun parserFactory(language: String): HlsPlaylistParserFactory = LanguageFactory(language)

    /** The master playlist without the audio renditions in other languages. */
    @JvmStatic
    fun keepLanguage(playlist: String, language: String): String {
        if (!playlist.contains(MEDIA)) return playlist
        val lines = playlist.lines()
        val audio = lines.filter { it.startsWith(MEDIA) && it.contains("TYPE=AUDIO") }
        val groupsWithIt = audio.filter { sameLanguage(attribute(it, "LANGUAGE"), language) }
            .mapNotNull { attribute(it, "GROUP-ID") }
            .toSet()
        if (groupsWithIt.isEmpty()) return playlist
        return lines.filterNot { line ->
            line.startsWith(MEDIA) && line.contains("TYPE=AUDIO") &&
                attribute(line, "GROUP-ID") in groupsWithIt &&
                !sameLanguage(attribute(line, "LANGUAGE"), language)
        }.joinToString("\n")
    }

    private const val MEDIA = "#EXT-X-MEDIA:"
    private const val MAX_PLAYLIST_BYTES = 1024 * 1024

    private fun sameLanguage(code: String?, language: String?): Boolean = code != null &&
        language != null &&
        // Locale gives the old codes (iw, in, ji) on older Android, the playlist the new ones
        Locale(code.substringBefore('-').substringBefore('_')).language.equals(Locale(language).language, ignoreCase = true)

    private class LanguageFactory(private val language: String) : HlsPlaylistParserFactory {
        private val default = DefaultHlsPlaylistParserFactory()

        override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> = Filtering(default.createPlaylistParser(), language)

        override fun createPlaylistParser(
            multivariantPlaylist: HlsMultivariantPlaylist,
            previousMediaPlaylist: HlsMediaPlaylist?
        ): ParsingLoadable.Parser<HlsPlaylist> = default.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist)
    }

    private class Filtering(
        private val parser: ParsingLoadable.Parser<HlsPlaylist>,
        private val language: String
    ) : ParsingLoadable.Parser<HlsPlaylist> {
        override fun parse(uri: Uri, inputStream: InputStream): HlsPlaylist {
            val bytes = inputStream.readBytes()
            val kept = if (bytes.size > MAX_PLAYLIST_BYTES) {
                bytes
            } else {
                runCatching { keepLanguage(bytes.toString(Charsets.UTF_8), language).toByteArray(Charsets.UTF_8) }
                    .getOrDefault(bytes)
            }
            return parser.parse(uri, ByteArrayInputStream(kept))
        }
    }

    private data class Rendition(val uri: String, val group: String?, val default: Boolean, val language: String?)

    private fun attribute(line: String, name: String): String? = Regex("""[:,]$name="([^"]*)"""").find(line)?.groupValues?.get(1)

    // (a clock set back gives a negative age: not recent)
    private fun recentlyCapped(): Boolean = cappedAt.let {
        it != 0L && System.currentTimeMillis() - it in 0 until STICKY_MILLIS
    }

    /** The video id (the queue and the info may write the address differently). */
    private fun keyOf(url: String): String = videoIdPattern.find(url)?.groupValues?.get(1) ?: url

    private fun failedRecently(url: String): Boolean {
        val at = failed[keyOf(url)] ?: return false
        return SystemClock.elapsedRealtime() - at < FAILED_MILLIS
    }
}
