package org.schabi.newpipe.videoprime

import android.os.Handler
import android.os.Looper
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.Timeline
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.TrackGroup
import com.google.android.exoplayer2.source.chunk.MediaChunkIterator
import com.google.android.exoplayer2.trackselection.AdaptiveTrackSelection
import com.google.android.exoplayer2.trackselection.ExoTrackSelection
import com.google.android.exoplayer2.upstream.BandwidthMeter
import com.google.android.exoplayer2.upstream.TransferListener
import com.google.android.exoplayer2.util.Clock
import com.google.android.exoplayer2.util.HandlerWrapper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.player.helper.PlayerHelper

/**
 * The automatic quality with the app's real settings (PlayerHelper) on ExoPlayer's real adaptive
 * selection: it must start at the top, keep it while the buffer is healthy even if the network
 * dips, go down only when the buffer runs low, and go back up as soon as the network allows.
 */
class AdaptiveQualityTest {

    private class Meter(var bitsPerSecond: Long) : BandwidthMeter {
        override fun getBitrateEstimate() = bitsPerSecond
        override fun getTransferListener(): TransferListener? = null
        override fun addEventListener(handler: Handler, listener: BandwidthMeter.EventListener) {}
        override fun removeEventListener(listener: BandwidthMeter.EventListener) {}
    }

    private class FakeClock : Clock {
        var now = 1_000_000L
        override fun currentTimeMillis() = now
        override fun elapsedRealtime() = now
        override fun uptimeMillis() = now
        override fun nanoTime() = now * 1_000_000
        override fun createHandler(looper: Looper, callback: Handler.Callback?): HandlerWrapper {
            throw UnsupportedOperationException()
        }
        override fun onThreadBlocked() {}
    }

    private fun video(height: Int, kbps: Int, fps: Float) = Format.Builder()
        .setId("$height")
        .setSampleMimeType("video/x-vnd.on2.vp9")
        .setContainerMimeType("video/webm")
        .setWidth(height * 16 / 9)
        .setHeight(height)
        .setFrameRate(fps)
        .setAverageBitrate(kbps * 1000)
        .setPeakBitrate(kbps * 1000)
        .build()

    private val group = TrackGroup(
        video(2160, 20_000, 60f),
        video(1440, 10_000, 60f),
        video(1080, 5_000, 60f),
        video(720, 3_000, 60f),
        video(480, 1_200, 30f)
    )

    private val clock = FakeClock()

    private fun selection(meter: Meter): ExoTrackSelection {
        // the same values as PlayerHelper.getQualitySelector, with a test clock
        val factory = AdaptiveTrackSelection.Factory(
            PlayerHelper.QUALITY_INCREASE_AFTER_MS,
            PlayerHelper.QUALITY_DECREASE_BELOW_MS,
            AdaptiveTrackSelection.DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
            PlayerHelper.QUALITY_BANDWIDTH_FRACTION,
            AdaptiveTrackSelection.DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE,
            clock
        )
        return factory.createTrackSelections(
            arrayOf(ExoTrackSelection.Definition(group, 0, 1, 2, 3, 4)),
            meter,
            MediaSource.MediaPeriodId(Any()),
            Timeline.EMPTY
        )[0]!!
    }

    private fun ExoTrackSelection.update(bufferedSeconds: Int) {
        clock.now += 2_000
        updateSelectedTrack(
            0,
            bufferedSeconds * 1_000_000L,
            com.google.android.exoplayer2.C.TIME_UNSET,
            emptyList(),
            Array(group.length) { MediaChunkIterator.EMPTY }
        )
    }

    private val ExoTrackSelection.height get() = selectedFormat.height

    @Test
    fun startsAtTheTopWithTheInitialEstimate() {
        val chosen = selection(Meter(PlayerHelper.INITIAL_BITRATE_ESTIMATE))
        chosen.update(0)
        assertEquals(2160, chosen.height)
    }

    @Test
    fun keepsTheTopWhileTheBufferIsHealthy() {
        val meter = Meter(PlayerHelper.INITIAL_BITRATE_ESTIMATE)
        val chosen = selection(meter)
        chosen.update(0)
        meter.bitsPerSecond = 3_000_000 // the network dips
        chosen.update(40) // but 40 s are buffered: no reason to lower the picture
        assertEquals(2160, chosen.height)
    }

    @Test
    fun goesDownOnlyWhenTheBufferRunsLow() {
        val meter = Meter(PlayerHelper.INITIAL_BITRATE_ESTIMATE)
        val chosen = selection(meter)
        chosen.update(0)
        meter.bitsPerSecond = 8_000_000
        chosen.update(5) // 5 s left and 8 Mbit/s: the highest that fits (85 %) is 1080p
        assertEquals(1080, chosen.height)
    }

    @Test
    fun goesBackUpAsSoonAsTheNetworkAllows() {
        val meter = Meter(PlayerHelper.INITIAL_BITRATE_ESTIMATE)
        val chosen = selection(meter)
        chosen.update(0)
        meter.bitsPerSecond = 2_000_000
        chosen.update(4)
        assertEquals(480, chosen.height)
        meter.bitsPerSecond = 40_000_000
        chosen.update(3) // with just a few seconds buffered it climbs back
        assertEquals(2160, chosen.height)
    }
}
