package org.schabi.newpipe.videoprime

import android.os.Handler
import android.os.Looper
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.Timeline
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.TrackGroup
import com.google.android.exoplayer2.source.chunk.MediaChunkIterator
import com.google.android.exoplayer2.trackselection.ExoTrackSelection
import com.google.android.exoplayer2.upstream.BandwidthMeter
import com.google.android.exoplayer2.upstream.TransferListener
import com.google.android.exoplayer2.util.Clock
import com.google.android.exoplayer2.util.HandlerWrapper
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The automatic quality of the app (SteadyQuality: ExoPlayer's real adaptive selection with the
 * app's settings): it starts at the top, keeps it while plenty is buffered, adapts ahead of time
 * ONE step at a time when the network cannot carry it, and only goes back up with a healthy
 * buffer (no see-saw).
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

    private fun selection(meter: Meter): ExoTrackSelection = SteadyQuality.factory(clock)
        .createTrackSelections(
            arrayOf(ExoTrackSelection.Definition(group, 0, 1, 2, 3, 4)),
            meter,
            MediaSource.MediaPeriodId(Any()),
            Timeline.EMPTY
        )[0]!!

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

    private fun started(): Pair<Meter, ExoTrackSelection> {
        val meter = Meter(SteadyQuality.UNKNOWN_NETWORK_ESTIMATE)
        val chosen = selection(meter)
        chosen.update(0)
        return meter to chosen
    }

    @Test
    fun startsAtTheTop() {
        assertEquals(2160, started().second.height)
    }

    @Test
    fun keepsTheTopWhilePlentyIsBuffered() {
        val (meter, chosen) = started()
        meter.bitsPerSecond = 3_000_000 // the network dips
        chosen.update(40) // 40 s buffered: no reason to lower the picture
        assertEquals(2160, chosen.height)
    }

    @Test
    fun adaptsAheadOfTimeOneStepAtATime() {
        val (meter, chosen) = started()
        meter.bitsPerSecond = 8_000_000 // carries 1080p (75 % = 6 Mbit/s), not 4K
        chosen.update(20) // still 20 s buffered, but below 25 s: start adapting now
        assertEquals(1440, chosen.height) // one step, not straight down
        chosen.update(18)
        assertEquals(1080, chosen.height)
        chosen.update(16)
        assertEquals(1080, chosen.height) // the network carries it: it stays
    }

    @Test
    fun aCollapseGoesDownStepByStep() {
        val (meter, chosen) = started()
        meter.bitsPerSecond = 1_000_000
        val heights = (1..4).map {
            chosen.update(10)
            chosen.height
        }
        assertEquals(listOf(1440, 1080, 720, 480), heights)
    }

    @Test
    fun goesBackUpOnlyWithAHealthyBuffer() {
        val (meter, chosen) = started()
        meter.bitsPerSecond = 1_000_000
        repeat(4) { chosen.update(10) }
        assertEquals(480, chosen.height)
        meter.bitsPerSecond = 40_000_000
        chosen.update(3) // a good moment with little buffered: no jump yet
        assertEquals(480, chosen.height)
        chosen.update(12) // 10 s+ buffered and the network carries it: back to the top
        assertEquals(2160, chosen.height)
    }
}
