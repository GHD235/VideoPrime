package org.schabi.newpipe.videoprime

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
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
 * while every YouTube video is played that way (the enforcement is per session/network).
 */
object YoutubeHlsFallback {
    private const val TAG = "PulsePlayHls"

    /** How long YouTube videos keep going through HLS after a refusal. */
    private const val STICKY_MILLIS = 3 * 60 * 60 * 1000L

    /** How long a stream whose HLS was refused too is not tried through HLS again. */
    private const val FAILED_MILLIS = 30 * 60 * 1000L

    @Volatile
    private var cappedAt = 0L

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
            Log.w(TAG, "HLS refused too: back to the usual addresses for this stream")
            return false
        }
        if (failedRecently(url) || failedRecently(playingUrl)) {
            return false
        }
        cappedAt = SystemClock.elapsedRealtime()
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
     * The audio-only playlist of a master HLS playlist (AAC 128 kbps, the default language), so
     * the background player does not fetch video. Reads the network: not on the main thread.
     *
     * @return the playlist address, or null if it cannot be read
     */
    @JvmStatic
    fun audioPlaylistOf(masterUrl: String): String? {
        audioPlaylists[masterUrl]?.let { return it }
        val master = runCatching {
            DownloaderImpl.getInstance().get(masterUrl).responseBody()
        }.getOrNull() ?: return null
        val renditions = master.lineSequence()
            .filter { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") }
            .mapNotNull { line ->
                val uri = attribute(line, "URI") ?: return@mapNotNull null
                Rendition(uri, attribute(line, "GROUP-ID"), line.contains("DEFAULT=YES"))
            }
            .toList()
        val chosen = renditions.firstOrNull { it.group == "234" && it.default }
            ?: renditions.firstOrNull { it.group == "234" }
            ?: renditions.firstOrNull { it.default }
            ?: renditions.firstOrNull()
            ?: return null
        if (audioPlaylists.size > 50) {
            audioPlaylists.clear()
        }
        audioPlaylists[masterUrl] = chosen.uri
        return chosen.uri
    }

    private data class Rendition(val uri: String, val group: String?, val default: Boolean)

    private fun attribute(line: String, name: String): String? =
        Regex("""[:,]$name="([^"]*)"""").find(line)?.groupValues?.get(1)

    private fun recentlyCapped(): Boolean = cappedAt != 0L &&
        SystemClock.elapsedRealtime() - cappedAt < STICKY_MILLIS

    /** The video id (the queue and the info may write the address differently). */
    private fun keyOf(url: String): String = videoIdPattern.find(url)?.groupValues?.get(1) ?: url

    private fun failedRecently(url: String): Boolean {
        val at = failed[keyOf(url)] ?: return false
        return SystemClock.elapsedRealtime() - at < FAILED_MILLIS
    }
}
