package org.schabi.newpipe.player.helper;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.upstream.DefaultAllocator;

public class LoadController extends DefaultLoadControl {

    public static final String TAG = "LoadController";

    // VideoPrime: start sooner (1.5 s buffered instead of 2.5 s; a Twitch segment is 2 s) and keep
    // more ahead (up to 90 s instead of 50 s) so that a short dip of the connection does not
    // freeze the picture
    private static final int MIN_BUFFER_MS = 30_000;
    private static final int MAX_BUFFER_MS = 90_000;
    private static final int BUFFER_FOR_PLAYBACK_MS = 1_500;
    private static final int BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 4_000;

    private boolean preloadingEnabled = true;

    /** PulsePlay: what stays in memory behind the playing position. */
    public static final int BACK_BUFFER_MS = 60_000;

    public LoadController(final int backBufferMs) {
        super(new DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                targetBufferBytes(),
                DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS,
                backBufferMs,
                // from a keyframe: what is kept can be shown at once
                backBufferMs > 0);
    }

    /**
     * PulsePlay: ExoPlayer keeps what it has loaded in the Java heap and by default allows about
     * 144 MB for video and audio. A TV with 1.8 GB of RAM gives the app a 192 MB heap: a full
     * buffer left little room for everything else and the garbage collector blocked the app
     * (frames of 0.5-1.5 s). With a small heap the buffer may use a third of it (64 MB there:
     * about a minute of 1080p, 15-25 s of 4K, still far more than the 1.5 s it needs to start);
     * the quality is not touched, only how far ahead is kept. Phones with a big heap keep
     * ExoPlayer's default.
     *
     * @return how many bytes ExoPlayer may keep loaded
     */
    private static int targetBufferBytes() {
        final long defaultBytes = (long) DEFAULT_VIDEO_BUFFER_SIZE + DEFAULT_AUDIO_BUFFER_SIZE;
        final long third = Runtime.getRuntime().maxMemory() / 3;
        if (third >= defaultBytes) {
            return DEFAULT_TARGET_BUFFER_BYTES;
        }
        return (int) Math.max(third, MIN_TARGET_BUFFER_BYTES);
    }

    private static final int MIN_TARGET_BUFFER_BYTES = 32 * 1024 * 1024;

    @Override
    public void onPrepared() {
        preloadingEnabled = true;
        super.onPrepared();
    }

    @Override
    public void onStopped() {
        preloadingEnabled = true;
        super.onStopped();
    }

    @Override
    public void onReleased() {
        preloadingEnabled = true;
        super.onReleased();
    }

    @Override
    public boolean shouldContinueLoading(final long playbackPositionUs,
                                         final long bufferedDurationUs,
                                         final float playbackSpeed) {
        if (!preloadingEnabled) {
            return false;
        }
        return super.shouldContinueLoading(
                playbackPositionUs, bufferedDurationUs, playbackSpeed);
    }

    public void disablePreloadingOfCurrentTrack() {
        preloadingEnabled = false;
    }
}
