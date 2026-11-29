package org.schabi.newpipe.videoprime

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.edit
import androidx.core.content.getSystemService
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.source.TrackGroup
import com.google.android.exoplayer2.source.chunk.MediaChunk
import com.google.android.exoplayer2.source.chunk.MediaChunkIterator
import com.google.android.exoplayer2.trackselection.AdaptiveTrackSelection
import com.google.android.exoplayer2.trackselection.ExoTrackSelection
import com.google.android.exoplayer2.upstream.BandwidthMeter
import com.google.android.exoplayer2.upstream.DefaultBandwidthMeter
import com.google.android.exoplayer2.util.Clock
import com.google.common.collect.ImmutableList

/**
 * PulsePlay: the automatic quality, "the highest that plays smoothly", without the see-saw the
 * user saw (a lag, a big drop, straight back up, again):
 * - it adapts AHEAD of time: while 25 s are still buffered, if the network cannot carry the
 *   current quality it starts going down (before the buffer runs out and the video stops);
 * - it goes down ONE step at a time (1440p → 1080p → 720p…), never straight to the bottom;
 * - it only goes back up with 10 s buffered and a network that carries the higher quality with
 *   a 25 % margin, so a short good moment does not send it up to fall again;
 * - it starts every video from the speed this network really had last time (remembered for
 *   Wi-Fi and for mobile data), not from an optimistic guess that forced a first lag.
 */
object SteadyQuality {
    /** Buffered time needed to go up a quality. */
    const val INCREASE_AFTER_MS = 10_000

    /** Below this much buffered the quality may go down (adapting ahead of time). */
    const val DECREASE_BELOW_MS = 25_000

    /** Part of the measured bandwidth a quality may use (the rest is the margin). */
    const val BANDWIDTH_FRACTION = 0.75f

    /** First estimate when this network type was never measured (above a 1440p60 stream). */
    const val UNKNOWN_NETWORK_ESTIMATE = 30_000_000L

    private const val MIN_REMEMBERED = 4_000_000L
    private const val MAX_REMEMBERED = 80_000_000L
    private const val PREFS = "pulseplay_network_speed"

    @JvmStatic
    @JvmOverloads
    fun factory(clock: Clock = Clock.DEFAULT): ExoTrackSelection.Factory = Factory(clock)

    private class Factory(private val clock: Clock) : AdaptiveTrackSelection.Factory(
        INCREASE_AFTER_MS,
        DECREASE_BELOW_MS,
        AdaptiveTrackSelection.DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
        BANDWIDTH_FRACTION,
        AdaptiveTrackSelection.DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE,
        clock
    ) {
        override fun createAdaptiveTrackSelection(
            group: TrackGroup,
            tracks: IntArray,
            type: Int,
            bandwidthMeter: BandwidthMeter,
            adaptationCheckpoints: ImmutableList<AdaptiveTrackSelection.AdaptationCheckpoint>
        ): AdaptiveTrackSelection = Selection(group, tracks, type, bandwidthMeter, adaptationCheckpoints, clock)
    }

    /** ExoPlayer's adaptive selection, going down at most one step per decision. */
    private class Selection(
        group: TrackGroup,
        tracks: IntArray,
        type: Int,
        bandwidthMeter: BandwidthMeter,
        checkpoints: List<AdaptiveTrackSelection.AdaptationCheckpoint>,
        clock: Clock
    ) : AdaptiveTrackSelection(
        group,
        tracks,
        type,
        bandwidthMeter,
        INCREASE_AFTER_MS.toLong(),
        DECREASE_BELOW_MS.toLong(),
        DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS.toLong(),
        DEFAULT_MAX_WIDTH_TO_DISCARD,
        DEFAULT_MAX_HEIGHT_TO_DISCARD,
        BANDWIDTH_FRACTION,
        DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE,
        checkpoints,
        clock
    ) {
        /** False until the first choice is made (that one may be anywhere). */
        private var playing = false

        override fun canSelectFormat(format: Format, trackBitrate: Int, effectiveBitrate: Long): Boolean {
            if (super.canSelectFormat(format, trackBitrate, effectiveBitrate)) return true
            // the formats are tried from the best down: accepting the one just below the
            // current quality stops a drop there (one step per decision)
            return playing && indexOf(format) == selectedIndex + 1
        }

        override fun updateSelectedTrack(
            playbackPositionUs: Long,
            bufferedDurationUs: Long,
            availableDurationUs: Long,
            queue: List<MediaChunk>,
            mediaChunkIterators: Array<MediaChunkIterator>
        ) {
            super.updateSelectedTrack(
                playbackPositionUs,
                bufferedDurationUs,
                availableDurationUs,
                queue,
                mediaChunkIterators
            )
            playing = true
        }
    }

    /** The bandwidth meter, starting from what this kind of network did last time. */
    @JvmStatic
    fun bandwidthMeter(context: Context): DefaultBandwidthMeter {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val builder = DefaultBandwidthMeter.Builder(context)
            .setInitialBitrateEstimate(UNKNOWN_NETWORK_ESTIMATE)
        prefs.getLong(KEY_WIFI, 0L).takeIf { it > 0 }?.let { wifi ->
            builder.setInitialBitrateEstimate(C.NETWORK_TYPE_WIFI, wifi)
            builder.setInitialBitrateEstimate(C.NETWORK_TYPE_ETHERNET, wifi)
        }
        prefs.getLong(KEY_MOBILE, 0L).takeIf { it > 0 }?.let { mobile ->
            for (type in MOBILE_TYPES) builder.setInitialBitrateEstimate(type, mobile)
        }
        return builder.build()
    }

    /** Remembers what the meter learned, for the kind of network in use now. */
    @JvmStatic
    fun remember(context: Context, meter: DefaultBandwidthMeter) {
        val estimate = meter.bitrateEstimate
        if (estimate <= 0) return
        val key = runCatching {
            val connectivity = context.getSystemService<ConnectivityManager>()
            val caps = connectivity?.getNetworkCapabilities(connectivity.activeNetwork)
            when {
                caps == null -> null

                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> KEY_WIFI

                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> KEY_MOBILE

                else -> null
            }
        }.getOrNull() ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putLong(key, estimate.coerceIn(MIN_REMEMBERED, MAX_REMEMBERED))
        }
    }

    private const val KEY_WIFI = "wifi"
    private const val KEY_MOBILE = "mobile"
    private val MOBILE_TYPES = intArrayOf(
        C.NETWORK_TYPE_2G,
        C.NETWORK_TYPE_3G,
        C.NETWORK_TYPE_4G,
        C.NETWORK_TYPE_5G_NSA,
        C.NETWORK_TYPE_5G_SA,
        C.NETWORK_TYPE_CELLULAR_UNKNOWN
    )
}
