package org.schabi.newpipe.videoprime

import android.os.SystemClock
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.Tracks
import com.google.android.exoplayer2.analytics.AnalyticsListener
import com.google.android.exoplayer2.decoder.DecoderReuseEvaluation
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector
import org.schabi.newpipe.player.mediaitem.MediaItemTag

/**
 * PulsePlay: the network side of "highest resolution but smooth" is the adaptive selection
 * (it goes down only when the buffer runs out). This is the other side: when the device itself
 * cannot decode the current resolution in time (many dropped frames, a jerky picture with no
 * loading circle), the quality goes one step down for the rest of this video. Only with an
 * adaptive set (several resolutions in the same track group); a single fixed stream is left
 * alone. The next video starts again at the top.
 *
 * Every change is written to the "Registro de la ventana flotante" (PipLog).
 */
class SmoothQuality(
    private val trackSelector: DefaultTrackSelector,
    /** The square size cap that is always there (the TV's panel; MAX_VALUE elsewhere). */
    private val baseMaxSide: Int
) : AnalyticsListener {

    private var current: Format? = null
    private var heights: List<Format> = emptyList()
    private var capped = false
    private var lastStrikeAt = 0L
    private var formatAt = 0L

    /** The video whose decoder failed at a resolution: its lower cap survives the reload. */
    private var failedUrl: String? = null
    private var failedCap: Format? = null

    /** Called (main thread) when the resolution that plays changes. */
    var onChange: Runnable? = null

    /** What plays now ("1080p60"), or null before the first frame. */
    val playingLabel: String?
        get() = current?.takeIf { it.height > 0 }?.let { label(it) }

    /** Back to the top (a new video, or a new player). */
    fun reset() {
        failedUrl = null
        failedCap = null
        lastStrikeAt = 0L
        current = null
        heights = emptyList()
        if (capped) {
            capped = false
            trackSelector.setParameters(
                trackSelector.buildUponParameters().setMaxVideoSize(baseMaxSide, baseMaxSide)
            )
            note("quality cap removed")
        }
    }

    override fun onMediaItemTransition(
        eventTime: AnalyticsListener.EventTime,
        mediaItem: com.google.android.exoplayer2.MediaItem?,
        reason: Int
    ) {
        // only a loaded video counts: a reload first shows a placeholder while it reads the
        // information again, and that must not drop the cap of the video that failed
        val url = urlOf(mediaItem)
        val cap = failedCap
        if (cap != null && url == null) {
            return
        }
        if (cap != null && url == failedUrl) {
            // the same video loaded again after its decoder failed: it keeps the lower cap
            lastStrikeAt = 0L
            current = null
            applyCap(cap)
            return
        }
        reset()
    }

    /**
     * The device could not start (or keep) decoding [failedHeight] (some TVs list 4K for their
     * decoder but cannot open it with the memory they have): for this video the quality is
     * capped at the next resolution down of the adaptive set, so it can be loaded again from
     * the same second instead of stopping with an error. Only once per resolution; false when
     * there is nothing lower (a single fixed stream) or it was already tried.
     */
    fun capAfterDecoderFailure(url: String, failedHeight: Int): Boolean {
        val lower = heights.firstOrNull { it.height < failedHeight } ?: return false
        if (url == failedUrl && (failedCap?.height ?: Int.MAX_VALUE) <= lower.height) {
            return false
        }
        failedUrl = url
        failedCap = lower
        applyCap(lower)
        note("quality ${failedHeight}p could not be decoded: capped at ${label(lower)}")
        return true
    }

    /** The page address of a loaded video in the player, or null (placeholder, error). */
    fun urlOf(mediaItem: com.google.android.exoplayer2.MediaItem?): String? {
        val info = MediaItemTag.from(mediaItem).flatMap { it.maybeStreamInfo }
        return info.map { it.url }.orElse(null)
    }

    private fun applyCap(lower: Format) {
        capped = true
        trackSelector.setParameters(
            trackSelector.buildUponParameters().setMaxVideoSize(
                minOf(baseMaxSide, lower.width.takeIf { it > 0 } ?: Int.MAX_VALUE),
                minOf(baseMaxSide, lower.height)
            )
        )
    }

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        heights = tracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            ?.let { group -> (0 until group.length).map { group.getTrackFormat(it) } }
            ?.filter { it.height > 0 }
            ?.sortedByDescending { it.height }
            .orEmpty()
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?
    ) {
        val before = current
        current = format
        formatAt = SystemClock.uptimeMillis()
        if (before != null && before.height != format.height) {
            note("quality ${label(before)} -> ${label(format)} (${format.bitrate / 1000} kbps)")
        } else if (before == null) {
            note("quality start ${label(format)} of ${heights.size} resolutions")
        }
        if (before?.height != format.height || before.frameRate != format.frameRate) {
            onChange?.run()
        }
    }

    override fun onDroppedVideoFrames(
        eventTime: AnalyticsListener.EventTime,
        droppedFrames: Int,
        elapsedMs: Long
    ) {
        val format = current ?: return
        val now = SystemClock.uptimeMillis()
        // ExoPlayer reports every 50 dropped frames: 50 in under 10 s is a jerky picture; not
        // in the first seconds of a resolution (starting and seeking drop a few on their own)
        if (droppedFrames < DROPPED_PER_REPORT || elapsedMs > STRIKE_WINDOW_MS ||
            now - formatAt < SETTLE_MS
        ) {
            return
        }
        if (now - lastStrikeAt > STRIKES_WITHIN_MS) {
            lastStrikeAt = now // first strike: one burst can be a hiccup
            note("quality ${label(format)}: $droppedFrames frames dropped in $elapsedMs ms")
            return
        }
        lastStrikeAt = 0L
        val lower = heights.firstOrNull { it.height < format.height } ?: return
        applyCap(lower)
        if (failedCap != null) {
            failedCap = lower // a reload of this video keeps the stricter cap
        }
        note("quality ${label(format)} too heavy for this device: capped at ${label(lower)}")
    }

    /** In the "Registro de la ventana flotante" and in logcat (tag PulsePlayQuality). */
    private fun note(text: String) {
        PipLog.log(text)
        android.util.Log.i("PulsePlayQuality", text)
    }

    private fun label(format: Format): String {
        val fps = format.frameRate
        return "${format.height}p" + if (fps > 30.5f) fps.toInt().toString() else ""
    }

    private companion object {
        const val DROPPED_PER_REPORT = 50
        const val STRIKE_WINDOW_MS = 10_000L
        const val STRIKES_WITHIN_MS = 60_000L
        const val SETTLE_MS = 3_000L
    }
}
