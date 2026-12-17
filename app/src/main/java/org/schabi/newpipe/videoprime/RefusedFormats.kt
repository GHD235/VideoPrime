package org.schabi.newpipe.videoprime

import android.net.Uri
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * PulsePlay: formats (YouTube itags) of a video that YouTube refused with a 403 in the middle of
 * playback. With the adaptive quality a video plays from several resolutions; if one of the lower
 * ones is refused, fresh addresses did not help (the player picked it again at the same point and
 * the video stopped with an error). Remembered for a while so the adaptive set is built without
 * it and the video plays on from the others.
 */
object RefusedFormats {
    private const val KEEP_MILLIS = 30 * 60 * 1000L
    private const val MAX_ENTRIES = 200

    private class Refusal(@Volatile var count: Int, @Volatile var time: Long)

    private val refused = ConcurrentHashMap<String, Refusal>()

    private val VIDEO_ID = Regex("[?&]v=([A-Za-z0-9_-]{11})")

    /** By the video id when there is one: the queue and the stream info may write it differently. */
    private fun key(videoUrl: String, itag: Int) = "$itag|" + (VIDEO_ID.find(videoUrl)?.groupValues?.get(1) ?: videoUrl)

    /**
     * Notes a refusal of this format of the video.
     *
     * @return how many times it was refused lately (1 the first time)
     */
    @JvmStatic
    fun refuse(videoUrl: String, itag: Int): Int {
        val now = SystemClock.elapsedRealtime()
        if (refused.size > MAX_ENTRIES) refused.clear()
        val refusal = refused.compute(key(videoUrl, itag)) { _, old ->
            if (old == null || now - old.time > KEEP_MILLIS) {
                Refusal(1, now)
            } else {
                old.apply {
                    count++
                    time = now
                }
            }
        }
        return refusal?.count ?: 1
    }

    @JvmStatic
    fun isRefused(videoUrl: String, itag: Int): Boolean {
        val refusal = refused[key(videoUrl, itag)] ?: return false
        return SystemClock.elapsedRealtime() - refusal.time <= KEEP_MILLIS
    }

    /** The itag of a YouTube stream address, or -1. */
    @JvmStatic
    fun itagOf(address: Uri?): Int = runCatching {
        address?.getQueryParameter("itag")?.toInt()
    }.getOrNull() ?: -1
}
