package org.schabi.newpipe.videoprime

import android.os.SystemClock
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.Timeline
import com.google.android.exoplayer2.Tracks
import com.google.android.exoplayer2.analytics.AnalyticsListener
import com.google.android.exoplayer2.decoder.DecoderReuseEvaluation
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector
import java.util.function.Supplier
import kotlin.math.roundToInt
import org.schabi.newpipe.player.mediaitem.MediaItemTag

/**
 * PulsePlay: the network side of "highest resolution but smooth" is the adaptive selection
 * (it goes down only when the buffer runs out). This is the other side: when the device itself
 * cannot decode the current resolution in time (many dropped frames, a jerky picture with no
 * loading circle), the quality goes one step down for the rest of this video. Only with an
 * adaptive set (several resolutions in the same track group); a single fixed stream is left
 * alone. The next video starts again at the top.
 *
 * It also holds the quality chosen by hand when the video comes as ONE adaptive playlist (HLS:
 * YouTube's alternative path after a 403, Twitch, lives): there is no list of streams to pick
 * from, so the choice is a limit on the resolutions the track selector may use.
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
    private var cap: Format? = null

    /** The resolution held because the user chose it, in a video without a list of streams. */
    private var fixed: Format? = null

    /** What the user chose by hand ("1080p60"), or null when automatic. */
    var wanted: Supplier<String?> = Supplier { null }

    /** Whether what plays is one adaptive playlist without a list of streams to choose from. */
    private var singlePlaylist = false
    private var lastStrikeAt = 0L
    private var formatAt = 0L

    /** The video whose decoder failed at a resolution: its lower cap survives the reload. */
    private var failedUrl: String? = null
    private var failedCap: Format? = null

    /** Called (main thread) when the resolution that plays, or the ones on offer, change. */
    var onChange: Runnable? = null

    /** What plays now ("1080p60"), or null before the first frame. */
    val playingLabel: String?
        get() = current?.takeIf { it.height > 0 }?.let { label(it) }

    /** The resolutions of an adaptive playlist, best first; empty when there is a real list. */
    val choices: List<QualityPanel.Choice>
        get() = if (!singlePlaylist) {
            emptyList()
        } else {
            heights.map { QualityPanel.Choice(label(it), lines(it.width, it.height)) }
                .distinctBy { it.label }
        }

    /** The resolution really held by the user's choice, or null when automatic. */
    val fixedLabel: String?
        get() = fixed?.let { label(it) }

    /** Applies what the user chose ([wanted]) to the playlist that plays, without reloading. */
    fun applyChoice() {
        val name = wanted.get()
        val limit = failedCap?.height ?: Int.MAX_VALUE
        val before = fixed
        fixed = if (!singlePlaylist || name == null) {
            null
        } else {
            val allowed = heights.filter { it.height <= limit }
            closest(allowed.map { label(it) }, name)?.let { allowed[it] }
        }
        applyLimits()
        if (before?.let { label(it) } != fixedLabel) {
            note("quality by hand: ${fixedLabel ?: "automatic"}")
        }
    }

    /** Back to the top (a new video, or a new player). */
    fun reset() {
        failedUrl = null
        failedCap = null
        lastStrikeAt = 0L
        current = null
        heights = emptyList()
        singlePlaylist = false
        if (cap != null) {
            cap = null
            applyLimits()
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
        fixed = null // chosen again, at most this one, when the video is loaded again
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
        cap = lower
        applyLimits()
    }

    /** The one place that writes the limits: the chosen resolution, else the cap, else none. */
    private fun applyLimits() {
        val exact = fixed
        val builder = trackSelector.buildUponParameters()
        if (exact != null) {
            val width = exact.width.takeIf { it > 0 }
            val fast = exact.frameRate > FAST_FPS
            builder.setMinVideoSize(width ?: 0, exact.height)
                .setMaxVideoSize(width ?: Int.MAX_VALUE, exact.height)
                .setMinVideoFrameRate(if (fast) FAST_FPS.toInt() + 1 else 0)
                .setMaxVideoFrameRate(if (fast) Int.MAX_VALUE else FAST_FPS.toInt() + 1)
        } else {
            val top = cap
            builder.setMinVideoSize(0, 0)
                .setMaxVideoSize(
                    minOf(baseMaxSide, top?.width?.takeIf { it > 0 } ?: Int.MAX_VALUE),
                    minOf(baseMaxSide, top?.height ?: Int.MAX_VALUE)
                )
                .setMinVideoFrameRate(0)
                .setMaxVideoFrameRate(Int.MAX_VALUE)
        }
        trackSelector.setParameters(builder)
    }

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
        heights = group
            ?.let { videos ->
                (0 until videos.length)
                    .filter { videos.isTrackSupported(it, true) }
                    .map { videos.getTrackFormat(it) }
            }
            ?.filter { it.height > 0 }
            ?.sortedWith(compareByDescending<Format> { it.height }.thenByDescending { it.frameRate })
            .orEmpty()
        if (group == null) {
            return // no picture now (background): what was chosen stays for when it is back
        }
        val timeline = eventTime.currentTimeline
        val tag = if (eventTime.currentWindowIndex < timeline.windowCount) {
            MediaItemTag.from(
                timeline.getWindow(eventTime.currentWindowIndex, Timeline.Window()).mediaItem
            ).orElse(null)
        } else {
            null
        }
        singlePlaylist = tag != null && !tag.maybeQuality.isPresent
        applyChoice()
        onChange?.run()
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
        if (fixed != null) {
            return // chosen by hand: left alone, like a single fixed stream
        }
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
        return "${lines(format.width, format.height)}p" +
            if (fps > FAST_FPS) fps.roundToInt().toString() else ""
    }

    companion object {
        private const val DROPPED_PER_REPORT = 50
        private const val STRIKE_WINDOW_MS = 10_000L
        private const val STRIKES_WITHIN_MS = 60_000L
        private const val SETTLE_MS = 3_000L
        private const val FAST_FPS = 30.5f
        private val STANDARD = intArrayOf(144, 240, 360, 480, 720, 1080, 1440, 2160, 4320)

        /**
         * The name of a resolution as YouTube gives it: a 1920x804 film and a 1080x1920 portrait
         * video are both "1080p".
         */
        fun lines(width: Int, height: Int): Int {
            if (width <= 0) return height
            val short = minOf(width, height)
            val named = maxOf(short, (maxOf(width, height) * 9f / 16f).roundToInt())
            return STANDARD.firstOrNull { kotlin.math.abs(it - named) <= it / 50 } ?: named
        }

        /**
         * The index in [labels] (best first) of the one nearest to [wanted]: the same, else the
         * same lines at another frame rate, else the next one below, else the lowest.
         */
        fun closest(labels: List<String>, wanted: String): Int? {
            if (labels.isEmpty()) return null
            val same = labels.indexOf(wanted)
            if (same >= 0) return same
            val lines = wanted.substringBefore('p').toIntOrNull() ?: return null
            val below = labels.indexOfFirst {
                (it.substringBefore('p').toIntOrNull() ?: Int.MAX_VALUE) <= lines
            }
            return if (below >= 0) below else labels.lastIndex
        }
    }
}
