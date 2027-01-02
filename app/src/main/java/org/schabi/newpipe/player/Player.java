package org.schabi.newpipe.player;

import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_NO_PERMISSION;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_IO_UNSPECIFIED;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_TIMEOUT;
import static com.google.android.exoplayer2.PlaybackException.ERROR_CODE_UNSPECIFIED;
import static com.google.android.exoplayer2.Player.DISCONTINUITY_REASON_AUTO_TRANSITION;
import static com.google.android.exoplayer2.Player.DISCONTINUITY_REASON_INTERNAL;
import static com.google.android.exoplayer2.Player.DISCONTINUITY_REASON_REMOVE;
import static com.google.android.exoplayer2.Player.DISCONTINUITY_REASON_SEEK;
import static com.google.android.exoplayer2.Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT;
import static com.google.android.exoplayer2.Player.DISCONTINUITY_REASON_SKIP;
import static com.google.android.exoplayer2.Player.DiscontinuityReason;
import static com.google.android.exoplayer2.Player.Listener;
import static com.google.android.exoplayer2.Player.REPEAT_MODE_ALL;
import static com.google.android.exoplayer2.Player.REPEAT_MODE_OFF;
import static com.google.android.exoplayer2.Player.REPEAT_MODE_ONE;
import static com.google.android.exoplayer2.Player.RepeatMode;
import static org.schabi.newpipe.extractor.ServiceList.YouTube;
import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;
import static org.schabi.newpipe.player.helper.PlayerHelper.retrievePlaybackParametersFromPrefs;
import static org.schabi.newpipe.player.helper.PlayerHelper.retrieveSeekDurationFromPreferences;
import static org.schabi.newpipe.player.helper.PlayerHelper.savePlaybackParametersToPrefs;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_CLOSE;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_FAST_FORWARD;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_FAST_REWIND;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_PLAY_NEXT;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_PLAY_PAUSE;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_PLAY_PREVIOUS;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_RECREATE_NOTIFICATION;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_REPEAT;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_SHUFFLE;
import static org.schabi.newpipe.util.ListHelper.getPopupResolutionIndex;
import static org.schabi.newpipe.util.ListHelper.getResolutionIndex;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import static coil3.Image_androidKt.toBitmap;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.support.v4.media.session.MediaSessionCompat;
import android.util.Log;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;
import androidx.core.math.MathUtils;
import androidx.preference.PreferenceManager;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlaybackException;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Player.PositionInfo;
import com.google.android.exoplayer2.Timeline;
import com.google.android.exoplayer2.Tracks;
import com.google.android.exoplayer2.analytics.AnalyticsListener;
import com.google.android.exoplayer2.ext.mediasession.MediaSessionConnector;
import com.google.android.exoplayer2.source.LoadEventInfo;
import com.google.android.exoplayer2.source.MediaLoadData;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.text.CueGroup;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.trackselection.MappingTrackSelector;
import com.google.android.exoplayer2.upstream.DefaultBandwidthMeter;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.VideoSize;

import org.schabi.newpipe.videoprime.PipLog;
import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;
import org.schabi.newpipe.database.stream.model.StreamStateEntity;
import org.schabi.newpipe.databinding.PlayerBinding;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.fragments.detail.VideoDetailFragment;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.player.event.PlayerEventListener;
import org.schabi.newpipe.player.event.PlayerServiceEventListener;
import org.schabi.newpipe.player.helper.AudioReactor;
import org.schabi.newpipe.player.helper.BufferedRenderersFactory;
import org.schabi.newpipe.player.helper.CustomRenderersFactory;
import org.schabi.newpipe.player.helper.LoadController;
import org.schabi.newpipe.player.helper.PlayerDataSource;
import org.schabi.newpipe.player.helper.PlayerHelper;
import org.schabi.newpipe.player.mediaitem.MediaItemTag;
import org.schabi.newpipe.player.mediasession.MediaSessionPlayerUi;
import org.schabi.newpipe.player.notification.NotificationPlayerUi;
import org.schabi.newpipe.player.playback.MediaSourceManager;
import org.schabi.newpipe.player.playback.PlaybackListener;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;
import org.schabi.newpipe.player.playqueue.SinglePlayQueue;
import org.schabi.newpipe.player.resolver.AudioPlaybackResolver;
import org.schabi.newpipe.player.resolver.VideoPlaybackResolver;
import org.schabi.newpipe.player.resolver.VideoPlaybackResolver.SourceType;
import org.schabi.newpipe.player.ui.BackgroundPlayerUi;
import org.schabi.newpipe.player.ui.MainPlayerUi;
import org.schabi.newpipe.player.ui.PlayerUi;
import org.schabi.newpipe.player.ui.PlayerUiList;
import org.schabi.newpipe.player.ui.PopupPlayerUi;
import org.schabi.newpipe.player.ui.VideoPlayerUi;
import org.schabi.newpipe.util.DependentPreferenceHelper;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.InfoCache;
import org.schabi.newpipe.util.ListHelper;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.SerializedCache;
import org.schabi.newpipe.util.StreamTypeUtil;
import org.schabi.newpipe.util.image.CoilHelper;
import org.schabi.newpipe.videoprime.AlternateVersion;
import org.schabi.newpipe.videoprime.RefusedFormats;
import org.schabi.newpipe.videoprime.AutoRadio;
import org.schabi.newpipe.videoprime.sync.SyncManager;
import org.schabi.newpipe.videoprime.CarText;
import org.schabi.newpipe.videoprime.CoverArt;
import org.schabi.newpipe.videoprime.OfflineMusic;
import org.schabi.newpipe.videoprime.YoutubeHlsFallback;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;

import coil3.target.Target;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.disposables.SerialDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public final class Player implements PlaybackListener, Listener {
    public static final boolean DEBUG = MainActivity.DEBUG;
    public static final String TAG = Player.class.getSimpleName();

    /*//////////////////////////////////////////////////////////////////////////
    // States
    //////////////////////////////////////////////////////////////////////////*/

    public static final int STATE_PREFLIGHT = -1;
    public static final int STATE_BLOCKED = 123;
    public static final int STATE_PLAYING = 124;
    public static final int STATE_BUFFERING = 125;
    public static final int STATE_PAUSED = 126;
    public static final int STATE_PAUSED_SEEK = 127;
    public static final int STATE_COMPLETED = 128;

    /*//////////////////////////////////////////////////////////////////////////
    // Intent
    //////////////////////////////////////////////////////////////////////////*/

    public static final String PLAYBACK_QUALITY = "playback_quality";
    public static final String PLAY_QUEUE_KEY = "play_queue_key";
    public static final String RESUME_PLAYBACK = "resume_playback";
    public static final String PLAY_WHEN_READY = "play_when_ready";
    public static final String PLAYER_TYPE = "player_type";
    public static final String PLAYER_INTENT_TYPE = "player_intent_type";
    public static final String PLAYER_INTENT_DATA = "player_intent_data";

    /*//////////////////////////////////////////////////////////////////////////
    // Time constants
    //////////////////////////////////////////////////////////////////////////*/

    public static final int PLAY_PREV_ACTIVATION_LIMIT_MILLIS = 5000; // 5 seconds
    public static final int PROGRESS_LOOP_INTERVAL_MILLIS = 1000; // 1 second

    /*//////////////////////////////////////////////////////////////////////////
    // Other constants
    //////////////////////////////////////////////////////////////////////////*/

    public static final int RENDERER_UNAVAILABLE = -1;

    /*//////////////////////////////////////////////////////////////////////////
    // Playback
    //////////////////////////////////////////////////////////////////////////*/

    // play queue might be null e.g. while player is starting
    @Nullable
    private PlayQueue playQueue;

    @Nullable
    private MediaSourceManager playQueueManager;

    @Nullable
    private PlayQueueItem currentItem;
    @Nullable
    private MediaItemTag currentMetadata;
    @Nullable
    private Bitmap currentThumbnail;
    @Nullable
    private Bitmap squareThumbnail;
    @Nullable
    private Bitmap squareThumbnailSource;
    /** VideoPrime: volume that evens out loud songs, see applyLoudnessNormalization. */
    private float normalizationGain = 1f;
    @Nullable
    private coil3.request.Disposable thumbnailDisposable;

    /*//////////////////////////////////////////////////////////////////////////
    // Player
    //////////////////////////////////////////////////////////////////////////*/

    private ExoPlayer simpleExoPlayer;
    private AudioReactor audioReactor;

    /** PulsePlay: the biggest video side the panel shows (see the track selector). */
    private int maxVideoSide = Integer.MAX_VALUE;
    /**
     * PulsePlay: the bandwidth estimate the quality choice uses. It starts from what this kind
     * of network (Wi-Fi / mobile) did last time, learns from what is downloaded and is kept
     * from one video to the next (SteadyQuality).
     */
    private final DefaultBandwidthMeter qualityBandwidthMeter;
    /** PulsePlay: one step down when the decoder cannot keep up (dropped frames). */
    private final org.schabi.newpipe.videoprime.SmoothQuality smoothQuality;
    /** PulsePlay: playing at most this much later than the live target still counts as live. */
    private static final long LIVE_EDGE_MARGIN_MILLIS = 6000;
    /** PulsePlay: a "jump" to less than this from where the video is does not seek. */
    private static final long SAME_PLACE_MILLIS = 2000;
    @NonNull
    private final DefaultTrackSelector trackSelector;
    @NonNull
    private final LoadController loadController;
    @NonNull
    private final DefaultRenderersFactory renderFactory;

    @NonNull
    private final VideoPlaybackResolver videoResolver;
    @NonNull
    private final AudioPlaybackResolver audioResolver;

    private final PlayerService service; //TODO try to remove and replace everything with context

    /*//////////////////////////////////////////////////////////////////////////
    // Player states
    //////////////////////////////////////////////////////////////////////////*/

    private PlayerType playerType = PlayerType.MAIN;
    private int currentState = STATE_PREFLIGHT;

    // audio only mode does not mean that player type is background, but that the player was
    // minimized to background but will resume automatically to the original player type
    private boolean isAudioOnly = false;
    private boolean isPrepared = false;

    /*//////////////////////////////////////////////////////////////////////////
    // UIs, listeners and disposables
    //////////////////////////////////////////////////////////////////////////*/

    @SuppressWarnings({"MemberName", "java:S116"}) // keep the unusual member name
    private final PlayerUiList UIs;

    private BroadcastReceiver broadcastReceiver;
    private IntentFilter intentFilter;
    @Nullable
    private PlayerServiceEventListener fragmentListener = null;
    @Nullable
    private PlayerEventListener activityListener = null;

    @NonNull
    private final SerialDisposable progressUpdateDisposable = new SerialDisposable();
    @NonNull
    private final CompositeDisposable databaseUpdateDisposable = new CompositeDisposable();
    @NonNull
    private final CompositeDisposable streamItemDisposable = new CompositeDisposable();

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    @NonNull
    private final Context context;
    @NonNull
    private final SharedPreferences prefs;
    @NonNull
    private final HistoryRecordManager recordManager;

    private boolean screenOn = true;

    /*//////////////////////////////////////////////////////////////////////////
    // Constructor
    //////////////////////////////////////////////////////////////////////////*/
    //region Constructor

    /**
     * @param service the service this player resides in
     * @param mediaSession used to build the {@link MediaSessionPlayerUi}, lives in the service and
     *                     could possibly be reused with multiple player instances
     * @param sessionConnector used to build the {@link MediaSessionPlayerUi}, lives in the service
     *                         and could possibly be reused with multiple player instances
     */
    public Player(@NonNull final PlayerService service,
                  @NonNull final MediaSessionCompat mediaSession,
                  @NonNull final MediaSessionConnector sessionConnector) {
        this.service = service;
        context = service;
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        recordManager = new HistoryRecordManager(context);

        setupBroadcastReceiver();

        trackSelector = new DefaultTrackSelector(context, PlayerHelper.getQualitySelector());
        // PulsePlay: adaptive streams (Twitch and YouTube lives, YouTube videos with the default
        // quality) start at their best quality and only go down when the network cannot keep
        // the buffer (see PlayerHelper.getQualitySelector), so the video does not stop
        // (on a TV at most the panel's own pixels: more only makes its decoder struggle; phones
        // and tablets without a cap)
        final int[] panel = DeviceUtils.isTv(context) ? ListHelper.panelSize(context) : null;
        // square cap: portrait videos (1080x1920 Shorts) must not be excluded by height; when
        // Android does not say the panel's size, nothing is capped
        maxVideoSide = panel == null ? Integer.MAX_VALUE
                : Math.max(panel[0], panel[1]) + 40;
        trackSelector.setParameters(trackSelector.buildUponParameters()
                .setForceHighestSupportedBitrate(false)
                .clearViewportSizeConstraints()
                .setMaxVideoSize(maxVideoSide, maxVideoSide));
        qualityBandwidthMeter = org.schabi.newpipe.videoprime.SteadyQuality.bandwidthMeter(context);
        smoothQuality = new org.schabi.newpipe.videoprime.SmoothQuality(trackSelector,
                maxVideoSide);
        // (the data source feeds the meter with what is downloaded: that is how it learns)
        final PlayerDataSource dataSource = new PlayerDataSource(context,
                qualityBandwidthMeter);
        // what was just watched stays in memory (going back a little does not load again); not
        // on a TV or a phone with little memory, where it would take room from what comes next
        loadController = new LoadController(DeviceUtils.isTv(context)
                || androidx.core.app.ActivityManagerCompat.isLowRamDevice(
                        androidx.core.content.ContextCompat.getSystemService(context,
                                android.app.ActivityManager.class))
                ? 0 : LoadController.BACK_BUFFER_MS);

        renderFactory = prefs.getBoolean(
                context.getString(
                        R.string.always_use_exoplayer_set_output_surface_workaround_key), false)
                ? new CustomRenderersFactory(context) : new BufferedRenderersFactory(context);

        renderFactory.setEnableDecoderFallback(
                prefs.getBoolean(
                        context.getString(
                                R.string.use_exoplayer_decoder_fallback_key), false));
        // PulsePlay: on Android 17 the AAC decoder (c2.android.aac.decoder) throws a
        // CodecException in queueInputBuffer when fed through ExoPlayer's asynchronous queue
        // (reports on x9PEGvdzxHQ and hoQmSA6MRAk). Feed the decoders synchronously there.
        if (Build.VERSION.SDK_INT >= 37) {
            renderFactory.forceDisableMediaCodecAsynchronousQueueing();
        }

        videoResolver = new VideoPlaybackResolver(context, dataSource, getQualityResolver());
        audioResolver = new AudioPlaybackResolver(context, dataSource);

        // The UIs added here should always be present. They will be initialized when the player
        // reaches the initialization step. Make sure the media session ui is before the
        // notification ui in the UIs list, since the notification depends on the media session in
        // PlayerUi#initPlayer(), and UIs.call() guarantees UI order is preserved.
        UIs = new PlayerUiList(
                new MediaSessionPlayerUi(this, mediaSession, sessionConnector),
                new NotificationPlayerUi(this)
        );
        // PulsePlay: the quality button follows what plays in automatic mode
        smoothQuality.setOnChange(() -> UIs.get(VideoPlayerUi.class)
                .ifPresent(VideoPlayerUi::updateQualityButton));
        smoothQuality.setWanted(videoResolver::getPlaybackQuality);
    }

    private VideoPlaybackResolver.QualityResolver getQualityResolver() {
        return new VideoPlaybackResolver.QualityResolver() {
            @Override
            public int getDefaultResolutionIndex(final List<VideoStream> sortedVideos) {
                return videoPlayerSelected()
                        ? ListHelper.getPlaybackDefaultResolutionIndex(context, sortedVideos)
                        : ListHelper.getPopupDefaultResolutionIndex(context, sortedVideos);
            }

            @Override
            public int getOverrideResolutionIndex(final List<VideoStream> sortedVideos,
                                                  final String playbackQuality) {
                return videoPlayerSelected()
                        ? getResolutionIndex(context, sortedVideos, playbackQuality)
                        : getPopupResolutionIndex(context, sortedVideos, playbackQuality);
            }
        };
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Playback initialization via intent
    //////////////////////////////////////////////////////////////////////////*/
    //region Playback initialization via intent

    @SuppressWarnings("MethodLength")
    public void handleIntent(@NonNull final Intent intent) {
        final var playerIntentType = IntentCompat.getSerializableExtra(intent, PLAYER_INTENT_TYPE,
                PlayerIntentType.class);
        if (playerIntentType == null) {
            return;
        }
        // TODO: this should be in the second switch below, but I’m not sure whether I
        // can move the initUIs stuff without breaking the setup for edge cases somehow.
        // when playing from a timestamp, keep the current player as-is.
        final PlayerType oldPlayerType = playerType;
        if (playerIntentType != PlayerIntentType.TimestampChange) {
            playerType = IntentCompat.getSerializableExtra(intent, PLAYER_TYPE, PlayerType.class);
        }
        if (playerType != PlayerType.MAIN) {
            releaseFastSpeed(); // PulsePlay: the held 2x never goes on in another player
        }
        // PulsePlay: from a video to the background player, the video track is turned off
        // BEFORE the video's screen goes: taking the surface away from a video that still
        // plays makes ExoPlayer wait for the decoder, and the sound stopped for a moment
        if (oldPlayerType != PlayerType.AUDIO && playerType == PlayerType.AUDIO
                && playQueue != null && !exoPlayerIsNull()) {
            useVideoAndSubtitles(false);
        }
        initUIsForCurrentPlayerType();
        isAudioOnly = audioPlayerSelected();

        if (intent.hasExtra(PLAYBACK_QUALITY)) {
            videoResolver.setPlaybackQuality(intent.getStringExtra(PLAYBACK_QUALITY));
        }

        final boolean playWhenReady = intent.getBooleanExtra(PLAY_WHEN_READY, true);

        switch (playerIntentType) {
            case Enqueue -> {
                if (playQueue != null) {
                    final PlayQueue newQueue = getPlayQueueFromCache(intent);
                    if (newQueue == null) {
                        return;
                    }
                    playQueue.append(newQueue.getStreams());
                    return;
                }

                // TODO: This falls through to the old logic, there was no playQueue
                // yet so we should start the player and add the new video
                break;
            }
            case EnqueueNext -> {
                if (playQueue != null) {
                    final PlayQueue newQueue = getPlayQueueFromCache(intent);
                    if (newQueue == null) {
                        return;
                    }
                    final PlayQueueItem newItem = newQueue.getStreams().get(0);
                    playQueue.enqueueNext(newItem, false);
                    return;
                }

                // TODO: This falls through to the old logic, there was no playQueue
                // yet so we should start the player and add the new video
                break;
            }
            case TimestampChange -> {
                final var data = Objects.requireNonNull(IntentCompat.getParcelableExtra(intent,
                        PLAYER_INTENT_DATA, TimestampChangeData.class));
                final Single<StreamInfo> single =
                        ExtractorHelper.getStreamInfo(data.getServiceId(), data.getUrl(), false);
                streamItemDisposable.add(single.subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(info -> {
                            final @Nullable PlayQueue oldPlayQueue = playQueue;
                            info.setStartPosition(data.getSeconds());
                            final PlayQueueItem playQueueItem = new PlayQueueItem(info);

                            // If the stream is already playing,
                            // we can just seek to the appropriate timestamp
                            if (oldPlayQueue != null
                                    && playQueueItem.isSameItem(oldPlayQueue.getItem())) {
                                // Player can have state = IDLE when playback is stopped or failed
                                // and we should retry in this case
                                if (simpleExoPlayer.getPlaybackState()
                                        == com.google.android.exoplayer2.Player.STATE_IDLE) {
                                    simpleExoPlayer.prepare();
                                }
                                simpleExoPlayer.seekTo(oldPlayQueue.getIndex(),
                                        data.getSeconds() * 1000L);
                                simpleExoPlayer.setPlayWhenReady(playWhenReady);

                            } else {
                                final PlayQueue newPlayQueue;

                                // If there is no queue yet, just add our item
                                if (oldPlayQueue == null) {
                                    newPlayQueue = new SinglePlayQueue(playQueueItem);

                                // else we add the timestamped stream behind the current video
                                // and start playing it.
                                } else {
                                    oldPlayQueue.enqueueNext(playQueueItem, true);
                                    oldPlayQueue.offsetIndex(1);
                                    newPlayQueue = oldPlayQueue;
                                }
                                initPlayback(newPlayQueue, playWhenReady);
                            }

                        }, throwable -> {
                            // This will only show a snackbar if the passed context has a root view:
                            // otherwise it will resort to showing a notification, so we are safe
                            // here.
                            final var info = new ErrorInfo(throwable, UserAction.PLAY_ON_POPUP,
                                    data.getUrl(), null, data.getUrl());
                            ErrorUtil.createNotification(context, info);
                        }));
                return;
            }
            case AllOthers -> {
                // fallthrough; TODO: put other intent data in separate cases
            }
        }

        final PlayQueue newQueue = getPlayQueueFromCache(intent);
        if (newQueue == null) {
            return;
        }

        // branching parameters for below
        final boolean samePlayQueue = playQueue != null && playQueue.equalStreamsAndIndex(newQueue);

        /*
         * TODO As seen in #7427 this does not work:
         * There are 3 situations when playback shouldn't be started from scratch (zero timestamp):
         * 1. User pressed on a timestamp link and the same video should be rewound to the timestamp
         * 2. User changed a player from, for example. main to popup, or from audio to main, etc
         * 3. User chose to resume a video based on a saved timestamp from history of played videos
         * In those cases time will be saved because re-init of the play queue is a not an instant
         *  task and requires network calls
         * */
        // seek to timestamp if stream is already playing
        if (!exoPlayerIsNull()
                && newQueue.size() == 1 && newQueue.getItem() != null
                && playQueue != null && playQueue.size() == 1 && playQueue.getItem() != null
                && newQueue.getItem().isSameItem(playQueue.getItem())
                && newQueue.getItem().getRecoveryPosition() != PlayQueueItem.RECOVERY_UNSET) {
            // Player can have state = IDLE when playback is stopped or failed
            // and we should retry in this case
            final boolean idle = simpleExoPlayer.getPlaybackState()
                    == com.google.android.exoplayer2.Player.STATE_IDLE;
            if (idle) {
                simpleExoPlayer.prepare();
            }
            // PulsePlay: switching the same video between video and background stores where it
            // is and asks for that place: seeking there (to where it already is) emptied the
            // buffer and cut the sound for a moment. Only a real jump (a timestamp) seeks.
            final long target = newQueue.getItem().getRecoveryPosition();
            if (idle || simpleExoPlayer.getCurrentMediaItemIndex() != playQueue.getIndex()
                    || Math.abs(simpleExoPlayer.getCurrentPosition() - target)
                    > SAME_PLACE_MILLIS) {
                simpleExoPlayer.seekTo(playQueue.getIndex(), target);
            } else {
                // not used: a later reload must not go back to this (by then old) place
                playQueue.unsetRecovery(playQueue.getIndex());
            }
            simpleExoPlayer.setPlayWhenReady(playWhenReady);

        } else if (!exoPlayerIsNull()
                && samePlayQueue
                && playQueue != null
                && !playQueue.isDisposed()) {
            // Do not re-init the same PlayQueue. Save time
            // Player can have state = IDLE when playback is stopped or failed
            // and we should retry in this case
            if (simpleExoPlayer.getPlaybackState()
                    == com.google.android.exoplayer2.Player.STATE_IDLE) {
                simpleExoPlayer.prepare();
            }
            simpleExoPlayer.setPlayWhenReady(playWhenReady);

        } else if (intent.getBooleanExtra(RESUME_PLAYBACK, false)
                && DependentPreferenceHelper.getResumePlaybackEnabled(context)
                // !samePlayQueue
                && (playQueue == null || !playQueue.equalStreamsAndIndex(newQueue))
                && !newQueue.isEmpty()
                && newQueue.getItem() != null
                && newQueue.getItem().getRecoveryPosition() == PlayQueueItem.RECOVERY_UNSET) {
            databaseUpdateDisposable.add(recordManager.loadStreamState(newQueue.getItem())
                    .observeOn(AndroidSchedulers.mainThread())
                    // Do not place initPlayback() in doFinally() because
                    // it restarts playback after destroy()
                    //.doFinally()
                    .subscribe(
                            state -> {
                                if (!state.isFinished(newQueue.getItem().getDuration())) {
                                    // resume playback only if the stream was not played to the end
                                    newQueue.setRecovery(newQueue.getIndex(),
                                            state.getProgressMillis());
                                }
                                initPlayback(newQueue, playWhenReady);
                            },
                            error -> {
                                if (DEBUG) {
                                    Log.w(TAG, "Failed to start playback", error);
                                }
                                // In case any error we can start playback without history
                                initPlayback(newQueue, playWhenReady);
                            },
                            () -> {
                                // Completed but not found in history
                                initPlayback(newQueue, playWhenReady);
                            }
                    ));
        } else {
            // Good to go...
            // In a case of equal PlayQueues we can re-init old one but only when it is disposed
            initPlayback(samePlayQueue ? playQueue : newQueue, playWhenReady);
        }

    }


    public void handleIntentPost(final PlayerType oldPlayerType) {
        // VideoPrime: between the main player and the popup (both video) the stream that is
        // playing is kept, so that the sound does not stop while switching
        final boolean bothVideo = oldPlayerType != PlayerType.AUDIO
                && playerType != PlayerType.AUDIO;
        if (oldPlayerType != playerType && playQueue != null && !bothVideo) {
            if (playerType == PlayerType.AUDIO) {
                // VideoPrime: to the background player only the video track is turned off
                // (YouTube's audio comes apart from the video: nothing to load again, the sound
                // goes on); the stream is reloaded only when that is not enough. handleIntent
                // already did it: a second time stored the place again and could reload.
                if (!trackSelector.getParameters().disabledTrackTypes
                        .contains(C.TRACK_TYPE_VIDEO)) {
                    useVideoAndSubtitles(false);
                }
            } else {
                // If playerType changes from one to another we should reload the player
                // (to disable/enable video stream or to set quality)
                reloadPlayQueueManager();
            }
        }

        UIs.call(PlayerUi::setupAfterIntent);
        NavigationHelper.sendPlayerStartedEvent(context);
    }

    @Nullable
    private static PlayQueue getPlayQueueFromCache(@NonNull final Intent intent) {
        final String queueCache = intent.getStringExtra(PLAY_QUEUE_KEY);
        if (queueCache == null) {
            return null;
        }
        return SerializedCache.getInstance().take(queueCache, PlayQueue.class);
    }

    private void initUIsForCurrentPlayerType() {
        if ((UIs.get(MainPlayerUi.class).isPresent() && playerType == PlayerType.MAIN)
                || (UIs.get(BackgroundPlayerUi.class).isPresent() && playerType == PlayerType.AUDIO)
                || (UIs.get(PopupPlayerUi.class).isPresent() && playerType == PlayerType.POPUP)) {
            // correct UI already in place
            return;
        }

        // try to reuse binding if possible
        final PlayerBinding binding = UIs.get(VideoPlayerUi.class).map(VideoPlayerUi::getBinding)
                .orElseGet(() -> {
                    if (playerType == PlayerType.AUDIO) {
                        return null;
                    } else {
                        return PlayerBinding.inflate(LayoutInflater.from(context));
                    }
                });

        switch (playerType) {
            case MAIN:
                UIs.destroyAll(PopupPlayerUi.class);
                UIs.destroyAll(BackgroundPlayerUi.class);
                UIs.addAndPrepare(new MainPlayerUi(this, binding));
                break;
            case POPUP:
                UIs.destroyAll(MainPlayerUi.class);
                UIs.destroyAll(BackgroundPlayerUi.class);
                UIs.addAndPrepare(new PopupPlayerUi(this, binding));
                break;
            case AUDIO:
                UIs.destroyAll(VideoPlayerUi.class); // destroys both MainPlayerUi and PopupPlayerUi
                UIs.addAndPrepare(new BackgroundPlayerUi(this));
                break;
        }
    }

    private void initPlayback(@NonNull final PlayQueue queue,
                              final boolean playOnReady) {
        cancelNetworkWait(); // a wait for the old queue must not reload the new one
        cancelStallWatch();
        releaseFastSpeed();
        samePlaceUrl = null;
        destroyPlayer();
        initPlayer(playOnReady);
        final boolean playbackSkipSilence = getPrefs().getBoolean(getContext().getString(
                R.string.playback_skip_silence_key), getPlaybackSkipSilence());
        final PlaybackParameters savedParameters = retrievePlaybackParametersFromPrefs(this);
        setPlaybackParameters(savedParameters.speed, savedParameters.pitch, playbackSkipSilence);

        playQueue = queue;
        playQueue.init();
        reloadPlayQueueManager();

        UIs.call(PlayerUi::initPlayback);

        simpleExoPlayer.setVolume(isMuted() ? 0 : normalizationGain);
        notifyQueueUpdateToListeners();
    }

    private void initPlayer(final boolean playOnReady) {
        if (DEBUG) {
            Log.d(TAG, "initPlayer() called with: playOnReady = [" + playOnReady + "]");
        }

        simpleExoPlayer = new ExoPlayer.Builder(context, renderFactory)
                .setTrackSelector(trackSelector)
                .setBandwidthMeter(qualityBandwidthMeter)
                .setLoadControl(loadController)
                .setUsePlatformDiagnostics(false)
                .build();
        simpleExoPlayer.addListener(this);
        simpleExoPlayer.addAnalyticsListener(smoothQuality);
        simpleExoPlayer.addAnalyticsListener(refusalWatch);
        smoothQuality.reset();
        simpleExoPlayer.setPlayWhenReady(playOnReady);
        simpleExoPlayer.setSeekParameters(PlayerHelper.getSeekParameters(context));
        simpleExoPlayer.setWakeMode(C.WAKE_MODE_NETWORK);
        simpleExoPlayer.setHandleAudioBecomingNoisy(true);

        // Enable ExoPlayer automatic audio focus management
        simpleExoPlayer.setAudioAttributes(
            new com.google.android.exoplayer2.audio.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true);

        audioReactor = new AudioReactor(context, simpleExoPlayer);

        registerBroadcastReceiver();

        // Setup UIs
        UIs.call(PlayerUi::initPlayer);

        // Disable media tunneling if requested by the user from ExoPlayer settings
        if (!PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.disable_media_tunneling_key), false)) {
            trackSelector.setParameters(trackSelector.buildUponParameters()
                    .setTunnelingEnabled(true));
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Destroy and recovery
    //////////////////////////////////////////////////////////////////////////*/
    //region Destroy and recovery

    private void destroyPlayer() {
        if (DEBUG) {
            Log.d(TAG, "destroyPlayer() called");
        }
        parametersBeforeHold = null; // the next player takes its speed from the settings
        UIs.call(PlayerUi::destroyPlayer);
        // PulsePlay: the next video (even after closing the app) starts from this network's speed
        // (only after video: an audio session downloads small pieces and measures too low)
        if (videoPlayerSelected()) {
            org.schabi.newpipe.videoprime.SteadyQuality.remember(context, qualityBandwidthMeter);
        }

        if (!exoPlayerIsNull()) {
            simpleExoPlayer.removeListener(this);
            simpleExoPlayer.stop();
            simpleExoPlayer.release();
        }
        if (isProgressLoopRunning()) {
            stopProgressLoop();
        }
        if (playQueue != null) {
            playQueue.dispose();
        }
        if (audioReactor != null) {
            audioReactor.dispose();
        }
        if (playQueueManager != null) {
            playQueueManager.dispose();
        }
    }

    public void destroy() {
        if (DEBUG) {
            Log.d(TAG, "destroy() called");
        }

        saveFinalStreamProgressState();
        setRecovery();
        stopActivityBinding();
        cancelNetworkWait();
        cancelStallWatch();

        destroyPlayer();
        unregisterBroadcastReceiver();

        databaseUpdateDisposable.clear();
        progressUpdateDisposable.set(null);
        streamItemDisposable.clear();

        UIs.destroyAll(Object.class); // destroy every UI: obviously every UI extends Object
    }

    public void setRecovery() {
        if (playQueue == null || exoPlayerIsNull()) {
            return;
        }

        final int queuePos = playQueue.getIndex();
        final long windowPos = simpleExoPlayer.getCurrentPosition();
        final long duration = simpleExoPlayer.getDuration();

        // No checks due to https://github.com/TeamNewPipe/NewPipe/pull/7195#issuecomment-962624380
        setRecovery(queuePos, MathUtils.clamp(windowPos, 0, duration));
    }

    private void setRecovery(final int queuePos, final long windowPos) {
        if (playQueue == null || playQueue.size() <= queuePos) {
            return;
        }

        if (DEBUG) {
            Log.d(TAG, "Setting recovery, queue: " + queuePos + ", pos: " + windowPos);
        }
        playQueue.setRecovery(queuePos, windowPos);
    }

    public void reloadPlayQueueManager() {
        // PulsePlay: every reload stops the sound a moment; say who asked for it (shared from
        // Settings → Video and audio → "Registro de la ventana flotante")
        final StackTraceElement[] stack = new Throwable().getStackTrace();
        PipLog.log("reload from " + (stack.length > 1 ? stack[1].getMethodName() : "?")
                + (stack.length > 2 ? " < " + stack[2].getMethodName() : ""));
        if (playQueueManager != null) {
            playQueueManager.dispose();
        }

        if (playQueue != null) {
            playQueueManager = new MediaSourceManager(this, playQueue);
        }
    }

    @Override // own playback listener
    public void onPlaybackShutdown() {
        if (DEBUG) {
            Log.d(TAG, "onPlaybackShutdown() called");
        }
        // destroys the service, which in turn will destroy the player
        service.destroyPlayerAndStopService();
    }

    public void smoothStopForImmediateReusing() {
        // Pausing would make transition from one stream to a new stream not smooth, so only stop
        simpleExoPlayer.stop();
        setRecovery();
        UIs.call(PlayerUi::smoothStopForImmediateReusing);
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Broadcast receiver
    //////////////////////////////////////////////////////////////////////////*/
    //region Broadcast receiver

    /**
     * This function prepares the broadcast receiver and is called only in the constructor.
     * Therefore if you want any PlayerUi to receive a broadcast action, you should add it here,
     * even if that player ui might never be added to the player. In that case the received
     * broadcast would not do anything.
     */
    private void setupBroadcastReceiver() {
        if (DEBUG) {
            Log.d(TAG, "setupBroadcastReceiver() called");
        }

        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context ctx, final Intent intent) {
                onBroadcastReceived(intent);
            }
        };
        intentFilter = new IntentFilter();

        intentFilter.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);

        intentFilter.addAction(ACTION_CLOSE);
        intentFilter.addAction(ACTION_PLAY_PAUSE);
        intentFilter.addAction(ACTION_PLAY_PREVIOUS);
        intentFilter.addAction(ACTION_PLAY_NEXT);
        intentFilter.addAction(ACTION_FAST_REWIND);
        intentFilter.addAction(ACTION_FAST_FORWARD);
        intentFilter.addAction(ACTION_REPEAT);
        intentFilter.addAction(ACTION_SHUFFLE);
        intentFilter.addAction(ACTION_RECREATE_NOTIFICATION);

        intentFilter.addAction(VideoDetailFragment.ACTION_VIDEO_FRAGMENT_RESUMED);
        intentFilter.addAction(VideoDetailFragment.ACTION_VIDEO_FRAGMENT_STOPPED);

        intentFilter.addAction(Intent.ACTION_CONFIGURATION_CHANGED);
        intentFilter.addAction(Intent.ACTION_SCREEN_ON);
        intentFilter.addAction(Intent.ACTION_SCREEN_OFF);
        intentFilter.addAction(Intent.ACTION_HEADSET_PLUG);
    }

    /**
     * VideoPrime: runs a player action (shuffle, repeat, close...) directly, as if its broadcast
     * had been received; used by the media session (car, Android 13+ media controls), so that
     * the action does not depend on a broadcast being delivered.
     *
     * @param action one of the player actions of NotificationConstants
     */
    public void runAction(@NonNull final String action) {
        onBroadcastReceived(new Intent(action));
    }

    private void onBroadcastReceived(final Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }

        if (DEBUG) {
            Log.d(TAG, "onBroadcastReceived() called with: intent = [" + intent + "]");
        }

        switch (intent.getAction()) {
            case AudioManager.ACTION_AUDIO_BECOMING_NOISY:
                pause();
                break;
            case ACTION_CLOSE:
                service.destroyPlayerAndStopService();
                break;
            case ACTION_PLAY_PAUSE:
                playPause();
                break;
            case ACTION_PLAY_PREVIOUS:
                playPrevious();
                break;
            case ACTION_PLAY_NEXT:
                playNext();
                break;
            case ACTION_FAST_REWIND:
                fastRewind();
                break;
            case ACTION_FAST_FORWARD:
                fastForward();
                break;
            case ACTION_REPEAT:
                cycleNextRepeatMode();
                break;
            case ACTION_SHUFFLE:
                toggleShuffleModeEnabled();
                break;
            case Intent.ACTION_SCREEN_OFF:
                screenOn = false;
                break;
            case Intent.ACTION_SCREEN_ON:
                screenOn = true;
                break;
            case Intent.ACTION_CONFIGURATION_CHANGED:
                if (DEBUG) {
                    Log.d(TAG, "ACTION_CONFIGURATION_CHANGED received");
                }
                break;
        }

        UIs.call(playerUi -> playerUi.onBroadcastReceived(intent));
    }

    private void registerBroadcastReceiver() {
        // Try to unregister current first
        unregisterBroadcastReceiver();
        ContextCompat.registerReceiver(context, broadcastReceiver, intentFilter,
                ContextCompat.RECEIVER_EXPORTED);
    }

    private void unregisterBroadcastReceiver() {
        try {
            context.unregisterReceiver(broadcastReceiver);
        } catch (final IllegalArgumentException unregisteredException) {
            Log.w(TAG, "Broadcast receiver already unregistered: "
                    + unregisteredException.getMessage());
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Thumbnail loading
    //////////////////////////////////////////////////////////////////////////*/
    //region Thumbnail loading

    private void loadCurrentThumbnail(final List<Image> thumbnails) {
        if (DEBUG) {
            Log.d(TAG, "Thumbnail - loadCurrentThumbnail() called with thumbnails = ["
                    + thumbnails.size() + "]");
        }

        // Cancel any ongoing image loading
        if (thumbnailDisposable != null) {
            thumbnailDisposable.dispose();
        }

        // Unset currentThumbnail, since it is now outdated. This ensures it is not used in media
        // session metadata while the new thumbnail is being loaded by Coil.
        onThumbnailLoaded(null);
        if (thumbnails.isEmpty()) {
            return;
        }

        // scale down the notification thumbnail for performance
        final var thumbnailTarget = new Target() {
            @Override
            public void onError(@Nullable final coil3.Image error) {
                Log.e(TAG, "Thumbnail - onError() called");
                // there is a new thumbnail, so e.g. the end screen thumbnail needs to change, too.
                onThumbnailLoaded(null);
            }

            @Override
            public void onStart(@Nullable final coil3.Image placeholder) {
                if (DEBUG) {
                    Log.d(TAG, "Thumbnail - onStart() called");
                }
            }

            @Override
            public void onSuccess(@NonNull final coil3.Image result) {
                if (DEBUG) {
                    Log.d(TAG, "Thumbnail - onSuccess() called with: drawable = [" + result + "]");
                }
                // there is a new thumbnail, so e.g. the end screen thumbnail needs to change, too.
                // VideoPrime: YouTube Music covers without the coloured side bands
                onThumbnailLoaded(CoverArt.squareIfLetterboxed(toBitmap(result)));
            }
        };
        thumbnailDisposable = CoilHelper.INSTANCE
                .loadScaledDownThumbnail(context, thumbnails, thumbnailTarget);
    }


    private void onThumbnailLoaded(@Nullable final Bitmap bitmap) {
        // Avoid useless thumbnail updates, if the thumbnail has not actually changed. Based on the
        // thumbnail loading code, this if would be skipped only when both bitmaps are `null`, since
        // onThumbnailLoaded won't be called twice with the same nonnull bitmap by Coil's target.
        if (currentThumbnail != bitmap) {
            currentThumbnail = bitmap;
            UIs.call(playerUi -> playerUi.onThumbnailLoaded(bitmap));
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Playback parameters
    //////////////////////////////////////////////////////////////////////////*/
    //region Playback parameters

    public float getPlaybackSpeed() {
        return getPlaybackParameters().speed;
    }

    public void setPlaybackSpeed(final float speed) {
        setPlaybackParameters(speed, getPlaybackPitch(), getPlaybackSkipSilence());
    }

    public float getPlaybackPitch() {
        return getPlaybackParameters().pitch;
    }

    public boolean getPlaybackSkipSilence() {
        return !exoPlayerIsNull() && simpleExoPlayer.getSkipSilenceEnabled();
    }

    public PlaybackParameters getPlaybackParameters() {
        if (exoPlayerIsNull()) {
            return PlaybackParameters.DEFAULT;
        }
        // PulsePlay: while a finger holds 2x, the speed the user chose is the one before it
        // (so the speed menu, the saved settings and the sync never take the held 2x)
        final PlaybackParameters held = parametersBeforeHold;
        return held != null ? held : simpleExoPlayer.getPlaybackParameters();
    }

    /**
     * Sets the playback parameters of the player, and also saves them to shared preferences.
     * Speed and pitch are rounded up to 2 decimal places before being used or saved.
     *
     * @param speed       the playback speed, will be rounded to up to 2 decimal places
     * @param pitch       the playback pitch, will be rounded to up to 2 decimal places
     * @param skipSilence skip silence during playback
     */
    public void setPlaybackParameters(final float speed, final float pitch,
                                      final boolean skipSilence) {
        // PulsePlay: a speed chosen now replaces the held 2x (lifting the finger must not undo it)
        parametersBeforeHold = null;
        final float roundedSpeed = Math.round(speed * 100.0f) / 100.0f;
        final float roundedPitch = Math.round(pitch * 100.0f) / 100.0f;

        savePlaybackParametersToPrefs(this, roundedSpeed, roundedPitch, skipSilence);
        simpleExoPlayer.setPlaybackParameters(
                new PlaybackParameters(roundedSpeed, roundedPitch));
        simpleExoPlayer.setSkipSilenceEnabled(skipSilence);
    }

    /*
     * PulsePlay: holding a finger on the video plays it at double speed until it is lifted (as
     * the big video apps do). The speed is not saved: lifting the finger gives back the one
     * chosen in the speed menu.
     */
    private static final float HELD_SPEED = 2.0f;
    @Nullable
    private PlaybackParameters parametersBeforeHold;

    /** @return whether the video now plays faster (not for a live stream, nor while paused) */
    public boolean holdFastSpeed() {
        if (exoPlayerIsNull() || parametersBeforeHold != null || !isPlaying() || isLive()
                || playerType != PlayerType.MAIN || isAudioOnly
                || getPlaybackSpeed() >= HELD_SPEED) {
            return false;
        }
        parametersBeforeHold = simpleExoPlayer.getPlaybackParameters();
        simpleExoPlayer.setPlaybackParameters(
                new PlaybackParameters(HELD_SPEED, parametersBeforeHold.pitch));
        return true;
    }

    public void releaseFastSpeed() {
        final PlaybackParameters before = parametersBeforeHold;
        parametersBeforeHold = null;
        if (before != null && !exoPlayerIsNull()) {
            simpleExoPlayer.setPlaybackParameters(before);
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Progress loop and updates
    //////////////////////////////////////////////////////////////////////////*/
    //region Progress loop and updates

    private void onUpdateProgress(final int currentProgress,
                                  final int duration,
                                  final int bufferPercent) {
        if (isPrepared) {
            UIs.call(ui -> ui.onUpdateProgress(currentProgress, duration, bufferPercent));
            notifyProgressUpdateToListeners(currentProgress, duration, bufferPercent);
        }
    }

    public void startProgressLoop() {
        progressUpdateDisposable.set(getProgressUpdateDisposable());
    }

    private void stopProgressLoop() {
        progressUpdateDisposable.set(null);
    }

    public boolean isProgressLoopRunning() {
        return progressUpdateDisposable.get() != null;
    }

    public void triggerProgressUpdate() {
        if (exoPlayerIsNull()) {
            return;
        }

        onUpdateProgress(Math.max((int) simpleExoPlayer.getCurrentPosition(), 0),
                (int) simpleExoPlayer.getDuration(), simpleExoPlayer.getBufferedPercentage());
        saveStreamProgressStateEverySoOften();
    }

    private Disposable getProgressUpdateDisposable() {
        return Observable.interval(PROGRESS_LOOP_INTERVAL_MILLIS, MILLISECONDS,
                        AndroidSchedulers.mainThread())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(ignored -> triggerProgressUpdate(),
                        error -> Log.e(TAG, "Progress update failure: ", error));
    }

    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Playback states
    //////////////////////////////////////////////////////////////////////////*/
    //region Playback states
    @Override
    public void onPlayWhenReadyChanged(final boolean playWhenReady, final int reason) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - onPlayWhenReadyChanged() called with: "
                    + "playWhenReady = [" + playWhenReady + "], "
                    + "reason = [" + reason + "]");
        }
        final int playbackState = exoPlayerIsNull()
                ? com.google.android.exoplayer2.Player.STATE_IDLE
                : simpleExoPlayer.getPlaybackState();
        updatePlaybackState(playWhenReady, playbackState);
    }

    @Override
    public void onPlaybackStateChanged(final int playbackState) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - onPlaybackStateChanged() called with: "
                    + "playbackState = [" + playbackState + "]");
        }
        updatePlaybackState(getPlayWhenReady(), playbackState);
    }

    private void updatePlaybackState(final boolean playWhenReady, final int playbackState) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - updatePlaybackState() called with: "
                    + "playWhenReady = [" + playWhenReady + "], "
                    + "playbackState = [" + playbackState + "]");
        }

        if (currentState == STATE_PAUSED_SEEK) {
            if (DEBUG) {
                Log.d(TAG, "updatePlaybackState() is currently blocked");
            }
            return;
        }

        switch (playbackState) {
            case com.google.android.exoplayer2.Player.STATE_IDLE: // 1
                isPrepared = false;
                break;
            case com.google.android.exoplayer2.Player.STATE_BUFFERING: // 2
                if (isPrepared) {
                    changeState(STATE_BUFFERING);
                }
                break;
            case com.google.android.exoplayer2.Player.STATE_READY: //3
                if (!isPrepared) {
                    isPrepared = true;
                    onPrepared(playWhenReady);
                }
                changeState(playWhenReady ? STATE_PLAYING : STATE_PAUSED);
                break;
            case com.google.android.exoplayer2.Player.STATE_ENDED: // 4
                changeState(STATE_COMPLETED);
                saveStreamProgressStateCompleted();
                isPrepared = false;
                break;
        }
    }

    @Override // exoplayer listener
    public void onIsLoadingChanged(final boolean isLoading) {
        if (!isLoading && currentState == STATE_PAUSED && isProgressLoopRunning()) {
            stopProgressLoop();
        } else if (isLoading && !isProgressLoopRunning()) {
            startProgressLoop();
        }
    }

    @Override // own playback listener
    public void onPlaybackBlock() {
        if (exoPlayerIsNull()) {
            return;
        }
        if (DEBUG) {
            Log.d(TAG, "Playback - onPlaybackBlock() called");
        }

        currentItem = null;
        currentMetadata = null;
        simpleExoPlayer.stop();
        isPrepared = false;

        changeState(STATE_BLOCKED);
    }

    @Override // own playback listener
    public void onPlaybackUnblock(final MediaSource mediaSource) {
        if (DEBUG) {
            Log.d(TAG, "Playback - onPlaybackUnblock() called");
        }

        if (exoPlayerIsNull()) {
            return;
        }
        if (currentState == STATE_BLOCKED) {
            changeState(STATE_BUFFERING);
        }
        simpleExoPlayer.setMediaSource(mediaSource, false);
        simpleExoPlayer.prepare();
    }

    public void changeState(final int state) {
        if (DEBUG) {
            Log.d(TAG, "changeState() called with: state = [" + state + "]");
        }
        currentState = state;
        switch (state) {
            case STATE_BLOCKED:
                onBlocked();
                break;
            case STATE_PLAYING:
                onPlaying();
                break;
            case STATE_BUFFERING:
                onBuffering();
                break;
            case STATE_PAUSED:
                onPaused();
                break;
            case STATE_PAUSED_SEEK:
                onPausedSeek();
                break;
            case STATE_COMPLETED:
                onCompleted();
                break;
        }
        notifyPlaybackUpdateToListeners();
    }

    private void onPrepared(final boolean playWhenReady) {
        if (DEBUG) {
            Log.d(TAG, "onPrepared() called with: playWhenReady = [" + playWhenReady + "]");
        }

        UIs.call(PlayerUi::onPrepared);
    }

    private void onBlocked() {
        if (DEBUG) {
            Log.d(TAG, "onBlocked() called");
        }
        if (!isProgressLoopRunning()) {
            startProgressLoop();
        }

        UIs.call(PlayerUi::onBlocked);
    }

    private void onPlaying() {
        if (DEBUG) {
            Log.d(TAG, "onPlaying() called");
        }
        if (!isProgressLoopRunning()) {
            startProgressLoop();
        }
        cancelNetworkWait(); // playing again: a later drop starts its own wait
        samePlaceUrl = null;
        cancelStallWatch();

        UIs.call(PlayerUi::onPlaying);
    }

    private void onBuffering() {
        if (DEBUG) {
            Log.d(TAG, "onBuffering() called");
        }
        startStallWatch();

        UIs.call(PlayerUi::onBuffering);
    }

    private void onPaused() {
        if (DEBUG) {
            Log.d(TAG, "onPaused() called");
        }

        if (isProgressLoopRunning()) {
            stopProgressLoop();
        }

        UIs.call(PlayerUi::onPaused);
    }

    private void onPausedSeek() {
        if (DEBUG) {
            Log.d(TAG, "onPausedSeek() called");
        }
        UIs.call(PlayerUi::onPausedSeek);
    }

    private void onCompleted() {
        if (DEBUG) {
            Log.d(TAG, "onCompleted() called" + (playQueue == null ? ". playQueue is null" : ""));
        }
        if (playQueue == null) {
            return;
        }

        UIs.call(PlayerUi::onCompleted);

        if (playQueue.getIndex() < playQueue.size() - 1) {
            playQueue.offsetIndex(+1);
        }
        if (isProgressLoopRunning()) {
            stopProgressLoop();
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Repeat and shuffle
    //////////////////////////////////////////////////////////////////////////*/
    //region Repeat and shuffle

    @RepeatMode
    public int getRepeatMode() {
        return exoPlayerIsNull() ? REPEAT_MODE_OFF : simpleExoPlayer.getRepeatMode();
    }

    public void cycleNextRepeatMode() {
        if (!exoPlayerIsNull()) {
            @RepeatMode final int repeatMode;
            switch (simpleExoPlayer.getRepeatMode()) {
                case REPEAT_MODE_OFF:
                    repeatMode = REPEAT_MODE_ONE;
                    break;
                case REPEAT_MODE_ONE:
                    repeatMode = REPEAT_MODE_ALL;
                    break;
                case REPEAT_MODE_ALL:
                default:
                    repeatMode = REPEAT_MODE_OFF;
                    break;
            }
            simpleExoPlayer.setRepeatMode(repeatMode);
        }
    }

    @Override
    public void onRepeatModeChanged(@RepeatMode final int repeatMode) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - onRepeatModeChanged() called with: "
                    + "repeatMode = [" + repeatMode + "]");
        }
        UIs.call(playerUi -> playerUi.onRepeatModeChanged(repeatMode));
        notifyPlaybackUpdateToListeners();
    }

    @Override
    public void onShuffleModeEnabledChanged(final boolean shuffleModeEnabled) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - onShuffleModeEnabledChanged() called with: "
                    + "mode = [" + shuffleModeEnabled + "]");
        }

        if (playQueue != null) {
            if (shuffleModeEnabled) {
                AutoRadio.beforeShuffle(playQueue);
                playQueue.shuffle();
            } else {
                playQueue.unshuffle();
            }
        }

        UIs.call(playerUi -> playerUi.onShuffleModeEnabledChanged(shuffleModeEnabled));
        notifyPlaybackUpdateToListeners();
    }

    public void toggleShuffleModeEnabled() {
        if (!exoPlayerIsNull()) {
            simpleExoPlayer.setShuffleModeEnabled(!simpleExoPlayer.getShuffleModeEnabled());
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Mute / Unmute
    //////////////////////////////////////////////////////////////////////////*/
    //region Mute / Unmute

    public void toggleMute() {
        final boolean wasMuted = isMuted();
        simpleExoPlayer.setVolume(wasMuted ? normalizationGain : 0);

        // Update audio focus
        // When wasMuted is true, we want to play sound, so ExoPlayer has to handle audio focus in
        // this case; when wasMuted is false, we don't want to play sound, so no audio focus should
        // be done
        simpleExoPlayer.setAudioAttributes(
                new com.google.android.exoplayer2.audio.AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                wasMuted);

        UIs.call(playerUi -> playerUi.onMuteUnmuteChanged(!wasMuted));
        notifyPlaybackUpdateToListeners();
    }

    public boolean isMuted() {
        return !exoPlayerIsNull() && simpleExoPlayer.getVolume() == 0;
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // ExoPlayer listeners (that didn't fit in other categories)
    //////////////////////////////////////////////////////////////////////////*/
    //region ExoPlayer listeners (that didn't fit in other categories)

    /**
     * <p>Listens for event or state changes on ExoPlayer. When any event happens, we check for
     * changes in the currently-playing metadata and update the encapsulating
     * {@link Player}. Downstream listeners are also informed.</p>
     *
     * <p>When the renewed metadata contains any error, it is reported as a notification.
     * This is done because not all source resolution errors are {@link PlaybackException}, which
     * are also captured by {@link ExoPlayer} and stops the playback.</p>
     *
     * @param player The {@link com.google.android.exoplayer2.Player} whose state changed.
     * @param events The {@link com.google.android.exoplayer2.Player.Events} that has triggered
     *               the player state changes.
     **/
    @Override
    public void onEvents(@NonNull final com.google.android.exoplayer2.Player player,
                         @NonNull final com.google.android.exoplayer2.Player.Events events) {
        Listener.super.onEvents(player, events);
        MediaItemTag.from(player.getCurrentMediaItem()).ifPresent(tag -> {
            if (tag == currentMetadata) {
                return; // we still have the same metadata, no need to do anything
            }
            final StreamInfo previousInfo = Optional.ofNullable(currentMetadata)
                    .flatMap(MediaItemTag::getMaybeStreamInfo).orElse(null);
            final MediaItemTag.AudioTrack previousAudioTrack =
                    Optional.ofNullable(currentMetadata)
                            .flatMap(MediaItemTag::getMaybeAudioTrack).orElse(null);
            currentMetadata = tag;

            if (!currentMetadata.getErrors().isEmpty()
                    && !onlyNetworkFailures(currentMetadata.getErrors())) {
                // PulsePlay: no report when the phone just had no network (DNS, no coverage):
                // the player waits for it and goes on by itself (waitForNetwork)
                // new errors might have been added even if previousInfo == tag.getMaybeStreamInfo()
                final ErrorInfo errorInfo = new ErrorInfo(
                        currentMetadata.getErrors(),
                        UserAction.PLAY_STREAM,
                        "Loading failed for [" + currentMetadata.getTitle()
                                + "]: " + currentMetadata.getStreamUrl(),
                        currentMetadata.getServiceId(),
                        currentMetadata.getStreamUrl());
                ErrorUtil.createNotification(context, errorInfo);
            }

            currentMetadata.getMaybeStreamInfo().ifPresent(info -> {
                if (DEBUG) {
                    Log.d(TAG, "ExoPlayer - onEvents() update stream info: " + info.getName());
                }
                if (previousInfo == null || !previousInfo.getUrl().equals(info.getUrl())) {
                    // only update with the new stream info if it has actually changed
                    updateMetadataWith(info);
                } else if (previousAudioTrack == null
                        || tag.getMaybeAudioTrack()
                        .map(t -> t.getSelectedAudioStreamIndex()
                                != previousAudioTrack.getSelectedAudioStreamIndex())
                        .orElse(false)) {
                    notifyAudioTrackUpdateToListeners();
                }
            });
        });
    }

    @Override
    public void onTracksChanged(@NonNull final Tracks tracks) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - onTracksChanged(), "
                    + "track group size = " + tracks.getGroups().size());
        }
        UIs.call(playerUi -> playerUi.onTextTracksChanged(tracks));
    }

    @Override
    public void onPlaybackParametersChanged(@NonNull final PlaybackParameters playbackParameters) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - playbackParameters(), speed = [" + playbackParameters.speed
                    + "], pitch = [" + playbackParameters.pitch + "]");
        }
        UIs.call(playerUi -> playerUi.onPlaybackParametersChanged(playbackParameters));
    }

    @Override
    public void onPositionDiscontinuity(@NonNull final PositionInfo oldPosition,
                                        @NonNull final PositionInfo newPosition,
                                        @DiscontinuityReason final int discontinuityReason) {
        if (DEBUG) {
            Log.d(TAG, "ExoPlayer - onPositionDiscontinuity() called with "
                    + "oldPositionIndex = [" + oldPosition.mediaItemIndex + "], "
                    + "oldPositionMs = [" + oldPosition.positionMs + "], "
                    + "newPositionIndex = [" + newPosition.mediaItemIndex + "], "
                    + "newPositionMs = [" + newPosition.positionMs + "], "
                    + "discontinuityReason = [" + discontinuityReason + "]");
        }
        if (playQueue == null) {
            return;
        }

        // Refresh the playback if there is a transition to the next video
        final int newIndex = newPosition.mediaItemIndex;
        switch (discontinuityReason) {
            case DISCONTINUITY_REASON_AUTO_TRANSITION:
            case DISCONTINUITY_REASON_REMOVE:
                // When player is in single repeat mode and a period transition occurs,
                // we need to register a view count here since no metadata has changed
                if (getRepeatMode() == REPEAT_MODE_ONE && newIndex == playQueue.getIndex()) {
                    registerStreamViewed();
                    break;
                }
            case DISCONTINUITY_REASON_SEEK:
                if (DEBUG) {
                    Log.d(TAG, "ExoPlayer - onSeekProcessed() called");
                }
                if (isPrepared) {
                    saveStreamProgressState();
                }
            case DISCONTINUITY_REASON_SEEK_ADJUSTMENT:
            case DISCONTINUITY_REASON_INTERNAL:
                // Player index may be invalid when playback is blocked
                if (getCurrentState() != STATE_BLOCKED && newIndex != playQueue.getIndex()) {
                    saveStreamProgressStateCompleted(); // current stream has ended
                    playQueue.setIndex(newIndex);
                }
                break;
            case DISCONTINUITY_REASON_SKIP:
                break; // only makes Android Studio linter happy, as there are no ads
        }
    }

    @Override
    public void onRenderedFirstFrame() {
        PipLog.log("onRenderedFirstFrame");
        samePlaceUrl = null;
        UIs.call(PlayerUi::onRenderedFirstFrame);
    }

    @Override
    public void onCues(@NonNull final CueGroup cueGroup) {
        UIs.call(playerUi -> playerUi.onCues(cueGroup.cues));
    }

    /**
     * To be called when the {@code PlaybackPreparer} set in the {@link MediaSessionConnector}
     * receives an {@code onPrepare()} call. This function allows restoring the default behavior
     * that would happen if there was no playback preparer set, i.e. to just call
     * {@code player.prepare()}. You can find the default behavior in `onPlay()` inside the
     * {@link MediaSessionConnector} file.
     */
    public void onPrepare() {
        if (!exoPlayerIsNull()) {
            simpleExoPlayer.prepare();
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Errors
    //////////////////////////////////////////////////////////////////////////*/
    //region Errors

    /**
     * Process exceptions produced by {@link com.google.android.exoplayer2.ExoPlayer ExoPlayer}.
     * <p>There are multiple types of errors:</p>
     * <ul>
     * <li>{@link PlaybackException#ERROR_CODE_BEHIND_LIVE_WINDOW BEHIND_LIVE_WINDOW}:
     * If the playback on livestreams are lagged too far behind the current playable
     * window. Then we seek to the latest timestamp and restart the playback.
     * This error is <b>catchable</b>.
     * </li>
     * <li>From {@link PlaybackException#ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE BAD_IO} to
     * {@link PlaybackException#ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED UNSUPPORTED_FORMATS}:
     * If the stream source is validated by the extractor but not recognized by the player,
     * then we can try to recover playback by signalling an error on the {@link PlayQueue}.</li>
     * <li>For {@link PlaybackException#ERROR_CODE_TIMEOUT PLAYER_TIMEOUT},
     * {@link PlaybackException#ERROR_CODE_IO_UNSPECIFIED MEDIA_SOURCE_RESOLVER_TIMEOUT} and
     * {@link PlaybackException#ERROR_CODE_IO_NETWORK_CONNECTION_FAILED NO_NETWORK}:
     * We can keep set the recovery record and keep to player at the current state until
     * it is ready to play by restarting the {@link MediaSourceManager}.</li>
     * <li>On any ExoPlayer specific issue internal to its device interaction, such as
     * {@link PlaybackException#ERROR_CODE_DECODER_INIT_FAILED DECODER_ERROR}:
     * We terminate the playback.</li>
     * <li>For any other unspecified issue internal: We set a recovery and try to restart
     * the playback.</li>
     * For any error above that is <b>not</b> explicitly <b>catchable</b>, the player will
     * create a notification so users are aware.
     * </ul>
     *
     * @see com.google.android.exoplayer2.Player.Listener#onPlayerError(PlaybackException)
     */
    // Any error code not explicitly covered here are either unrelated to NewPipe use case
    // (e.g. DRM) or not recoverable (e.g. Decoder error). In both cases, the player should
    // shutdown.
    @SuppressWarnings("SwitchIntDef")
    @Override
    public void onPlayerError(@NonNull final PlaybackException error) {
        Log.e(TAG, "ExoPlayer - onPlayerError() called with:", error);

        saveStreamProgressState();
        boolean isCatchableException = false;

        switch (error.errorCode) {
            case ERROR_CODE_BEHIND_LIVE_WINDOW:
                isCatchableException = true;
                simpleExoPlayer.seekToDefaultPosition();
                simpleExoPlayer.prepare();
                // Inform the user that we are reloading the stream by
                // switching to the buffering state
                onBuffering();
                break;
            case ERROR_CODE_IO_BAD_HTTP_STATUS:
                if (retryWithFreshAddresses(error)) {
                    isCatchableException = true;
                    break;
                }
                // Source errors, signal on playQueue and move on:
                if (!exoPlayerIsNull() && playQueue != null) {
                    playQueue.error();
                }
                break;
            case ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE:
            case ERROR_CODE_IO_FILE_NOT_FOUND:
            case ERROR_CODE_IO_NO_PERMISSION:
            case ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED:
            case ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE:
            case ERROR_CODE_PARSING_CONTAINER_MALFORMED:
            case ERROR_CODE_PARSING_MANIFEST_MALFORMED:
            case ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED:
                // Source errors, signal on playQueue and move on:
                if (!exoPlayerIsNull() && playQueue != null) {
                    playQueue.error();
                }
                break;
            case ERROR_CODE_TIMEOUT:
            case ERROR_CODE_IO_UNSPECIFIED:
            case ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
            case ERROR_CODE_UNSPECIFIED:
                if (waitForNetwork(error)) {
                    // PulsePlay: the connection dropped (no coverage, Wi-Fi to mobile data, DNS
                    // not answering): no error report, it goes on by itself when it is back
                    isCatchableException = true;
                    break;
                }
                // Reload playback on unexpected errors:
                setRecovery();
                reloadPlayQueueManager();
                break;
            default:
                if (retryAfterDecoderFailure(error) || stepDownAfterDecoderFailure(error)) {
                    isCatchableException = true;
                    break;
                }
                // API, remote and renderer errors belong here:
                onPlaybackShutdown();
                break;
        }

        if (!isCatchableException) {
            createErrorNotification(error);
        }

        if (fragmentListener != null) {
            fragmentListener.onPlayerError(error, isCatchableException);
        }
    }

    /**
     * PulsePlay: a 403/410 usually means the addresses YouTube gave for the stream are no longer
     * accepted (they expired, or YouTube changed its mind). Instead of skipping the song, its
     * information is asked again once (not taken from the cache) and playback goes on from the
     * same second. It is tried again (up to {@link #MAX_FRESH_ADDRESSES_PER_STREAM} times in a
     * few minutes) when the fresh addresses played on for a while or the phone changed network
     * since (the addresses are tied to the network's IP: driving away from home Wi-Fi, or a
     * weak Wi-Fi going back and forth, refused them again in the middle of the song); a refusal
     * at the same point and on the same network skips it as before.
     *
     * @param error the playback error
     * @return whether a fresh attempt was started
     */
    private boolean retryWithFreshAddresses(@NonNull final PlaybackException error) {
        if (!(error.getCause() instanceof HttpDataSource.InvalidResponseCodeException)
                || exoPlayerIsNull() || playQueue == null || playQueue.getItem() == null) {
            return false;
        }
        final int code = ((HttpDataSource.InvalidResponseCodeException) error.getCause())
                .responseCode;
        if (code != 403 && code != 410) {
            return false;
        }
        final PlayQueueItem item = playQueue.getItem();
        // which format was refused (with the adaptive quality, maybe one of the lower ones):
        // the adaptive set is built again without it
        final int itag = RefusedFormats.itagOf(
                ((HttpDataSource.InvalidResponseCodeException) error.getCause()).dataSpec.uri);
        final int refusals = itag < 0 ? 0 : RefusedFormats.refuse(item.getUrl(), itag);
        final boolean youtube = item.getServiceId() == YouTube.getServiceId();
        if (youtube) {
            // YouTube now refuses (403) a stream after about 30-60 s when its session asks for
            // a token the app cannot give (NewPipe #13824, all NewPipe-based apps); restarting
            // the app "fixes" it for a while because the session starts again. The same here:
            // the fresh addresses are asked with a new visitor session, not the kept one
            YoutubeParsingHelper.clearVisitorDataCache();
            // the usual addresses only serve the first ~1 MB in this session: the same video
            // through its HLS playlist from the same second (see YoutubeHlsFallback)
            // (not for live streams, which never go through it, nor without an HLS playlist)
            final StreamInfo current = getCurrentStreamInfo().orElse(null);
            if (code == 403 && current != null
                    && !StreamTypeUtil.isLiveStream(current.getStreamType())
                    && !current.getHlsUrl().isEmpty()
                    && YoutubeHlsFallback.onRefused(item.getUrl(), current.getUrl(),
                    ((HttpDataSource.InvalidResponseCodeException) error.getCause()).dataSpec.uri)
                    && firstRetryFor("hls:" + item.getUrl())) {
                Log.w(TAG, "HTTP 403 from YouTube: playing on through HLS");
                reloadWithFreshInfo();
                return true;
            }
        }
        if (!retryAllowed(item.getUrl(), true)) {
            // refused again at the same point: once more with a brand new session (above),
            // before giving up on the song
            if (youtube && firstRetryFor("session:" + item.getUrl())) {
                Log.w(TAG, "HTTP " + code + " again: fresh addresses with a new session");
                reloadWithFreshInfo();
                return true;
            }
            // a format refused for the first time: playing on without it may work
            if (refusals == 1) {
                Log.w(TAG, "HTTP " + code + " for another format: playing on without it");
                reloadWithFreshInfo();
                return true;
            }
            // an album track refused again with fresh addresses, at the same point and on the
            // same network: YouTube blocks it for other apps -> another version of the song
            if (youtube && AlternateVersion.isAlbumTrack(item.getUploader())
                    && AlternateVersion.markRefused(item.getUrl(), item.getDuration())) {
                Log.w(TAG, "HTTP " + code + " again for an album track: another version");
                reloadWithFreshInfo();
                return true;
            }
            return false;
        }
        // only the service and HTTP code: the address itself carries tokens
        Log.w(TAG, "HTTP " + code + " from the stream of service " + item.getServiceId()
                + ": asking for fresh addresses");
        reloadWithFreshInfo();
        return true;
    }

    /**
     * PulsePlay: once per stream within a few minutes.
     *
     * @param key the stream and the kind of retry
     * @return whether no such retry was made in the last few minutes
     */
    private boolean firstRetryFor(@NonNull final String key) {
        return retryAllowed(key, false);
    }

    /**
     * PulsePlay: whether a fresh attempt may be made for this stream now.
     *
     * @param key   the stream and the kind of retry
     * @param again whether a further attempt within a few minutes is allowed when the last one
     *              played on for a while or the network changed since
     * @return whether the attempt may be made (it is counted)
     */
    private boolean retryAllowed(@NonNull final String key, final boolean again) {
        final long now = SystemClock.elapsedRealtime();
        final long position = exoPlayerIsNull() ? 0 : simpleExoPlayer.getCurrentPosition();
        final long network = activeNetworkHandle();
        FreshRetry retry = freshAddressRetries.get(key);
        if (retry != null && now - (again ? retry.firstTime : retry.time)
                < FRESH_ADDRESS_RETRY_MILLIS) {
            final boolean playedOn = position - retry.position >= PLAYED_ON_MILLIS;
            if (!again || retry.count >= MAX_FRESH_ADDRESSES_PER_STREAM
                    || (!playedOn && network == retry.network)) {
                return false;
            }
            retry.count++;
        } else {
            if (freshAddressRetries.size() > MAX_FRESH_ADDRESS_RETRIES) {
                freshAddressRetries.clear(); // only recent refusals matter (5 minutes)
            }
            retry = new FreshRetry();
            retry.firstTime = now;
            freshAddressRetries.put(key, retry);
        }
        retry.time = now;
        retry.position = position;
        retry.network = network;
        return true;
    }

    /**
     * PulsePlay: the network the phone uses now.
     *
     * @return its handle, or 0 if unknown or none
     */
    private long activeNetworkHandle() {
        try {
            final ConnectivityManager manager =
                    context.getSystemService(ConnectivityManager.class);
            final Network network = manager == null ? null : manager.getActiveNetwork();
            return network == null ? 0 : network.getNetworkHandle();
        } catch (final RuntimeException e) {
            return 0;
        }
    }

    /**
     * PulsePlay: a decoder of the phone that fails in the middle of a stream
     * ({@code MediaCodec.CodecException} while feeding it, seen with the AAC decoder on
     * Android 17) is usually a one-off: new decoders and the stream asked again from the same
     * second play on, instead of stopping everything with an error report. A second failure of
     * the same stream within a few minutes stops as before.
     *
     * @param error the playback error
     * @return whether a fresh attempt was started
     */
    private boolean retryAfterDecoderFailure(@NonNull final PlaybackException error) {
        if (error.errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED
                || exoPlayerIsNull() || playQueue == null || playQueue.getItem() == null
                || !firstRetryFor("decoder:" + playQueue.getItem().getUrl())) {
            return false;
        }
        Log.w(TAG, "Decoder failed in the middle of the stream: starting it again", error);
        reloadWithFreshInfo();
        return true;
    }

    /**
     * PulsePlay: the video decoder could not open or keep a resolution (seen on TVs with 4K
     * videos: the decoder lists 4K but fails with the memory the TV has; the phone played the
     * same video). With the adaptive quality there is a lower resolution of the same codec:
     * capped there for this video and loaded again from the same second, instead of stopping
     * with an error. Each resolution down is tried once; when nothing lower is left, the error
     * as before.
     *
     * @param error the playback error
     * @return whether playback was started again at a lower resolution
     */
    private boolean stepDownAfterDecoderFailure(@NonNull final PlaybackException error) {
        switch (error.errorCode) {
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
                break;
            default:
                return false;
        }
        if (!(error instanceof ExoPlaybackException) || exoPlayerIsNull() || playQueue == null
                || playQueue.getItem() == null) {
            return false;
        }
        final String url = smoothQuality.urlOf(simpleExoPlayer.getCurrentMediaItem());
        final Format format = ((ExoPlaybackException) error).rendererFormat;
        if (url == null || format == null || !MimeTypes.isVideo(format.sampleMimeType)
                || format.height <= 0
                || !smoothQuality.capAfterDecoderFailure(url, format.height)) {
            return false;
        }
        Log.w(TAG, "Video decoder failed at " + format.height + "p: going one step down",
                error);
        setRecovery();
        reloadPlayQueueManager();
        onBuffering();
        return true;
    }

    /*
     * PulsePlay: YouTube refuses (403) a part that is still ahead: what is already in the buffer
     * plays on, and only when it runs out does the player stop with the error. The new addresses
     * are asked for at the first refusal, in those seconds, instead of after the stop, so the
     * change takes a moment and not the several seconds of reading the video again.
     */
    private static final long FRESH_AHEAD_MILLIS = 5 * 60 * 1000;
    @Nullable
    private String askedAheadUrl;
    private long askedAheadAt;
    @Nullable
    private String freshAheadUrl;
    /** Counts the reloads: an answer that arrives after one was already used by it. */
    private int reloadsDone;
    private final AnalyticsListener refusalWatch = new AnalyticsListener() {
        @Override
        public void onLoadError(@NonNull final EventTime eventTime,
                                @NonNull final LoadEventInfo loadEventInfo,
                                @NonNull final MediaLoadData mediaLoadData,
                                @NonNull final IOException error,
                                final boolean wasCanceled) {
            if (error instanceof HttpDataSource.InvalidResponseCodeException
                    && ((HttpDataSource.InvalidResponseCodeException) error).responseCode == 403
                    && eventTime.windowIndex == eventTime.currentWindowIndex) {
                askFreshAddressesAhead();
            }
        }
    };

    private void askFreshAddressesAhead() {
        final PlayQueueItem item = playQueue == null ? null : playQueue.getItem();
        final long now = SystemClock.elapsedRealtime();
        if (item == null || item.getServiceId() != YouTube.getServiceId() || isLive()
                || (item.getUrl().equals(askedAheadUrl)
                && now - askedAheadAt < FRESH_AHEAD_MILLIS)) {
            return;
        }
        final String url = item.getUrl();
        askedAheadUrl = url;
        askedAheadAt = now;
        freshAheadUrl = null;
        final int reloadsBefore = reloadsDone;
        PipLog.log("youtube 403 ahead: asking for new addresses");
        YoutubeParsingHelper.clearVisitorDataCache();
        databaseUpdateDisposable.add(
                ExtractorHelper.getStreamInfo(item.getServiceId(), url, true)
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(info -> {
                                    if (reloadsDone == reloadsBefore) {
                                        freshAheadUrl = url;
                                    }
                                },
                                error -> Log.w(TAG, "No new addresses in advance", error)));
    }

    /**
     * PulsePlay: the stream being loaded again by itself at the same second: its last picture
     * stays on screen meanwhile instead of going black.
     */
    @Nullable
    private String samePlaceUrl;

    private void reloadAtSamePlace() {
        final PlayQueueItem item = playQueue == null ? null : playQueue.getItem();
        samePlaceUrl = item == null ? null : item.getUrl();
        // what was asked for in advance is used by this reload: refused again, it is asked anew
        reloadsDone++;
        freshAheadUrl = null;
        reloadPlayQueueManager();
    }

    /**
     * PulsePlay: whether the player is only loading again what was already on screen.
     *
     * @return whether the last picture should stay
     */
    public boolean isReloadingSamePlace() {
        final PlayQueueItem item = playQueue == null ? null : playQueue.getItem();
        return samePlaceUrl != null && item != null && samePlaceUrl.equals(item.getUrl());
    }

    /** PulsePlay: the stream (and the next two) asked again, playing on from the same second. */
    private void reloadWithFreshInfo() {
        // already asked for while the buffer played on (see askFreshAddressesAhead): used once
        final String ahead = SystemClock.elapsedRealtime() - askedAheadAt < FRESH_AHEAD_MILLIS
                ? freshAheadUrl : null;
        // the next songs too: the one that failed may be the next one, prepared in advance
        for (int i = playQueue.getIndex(); i <= playQueue.getIndex() + 2; i++) {
            final PlayQueueItem queued = playQueue.getItem(i);
            if (queued != null && !queued.getUrl().equals(ahead)) {
                InfoCache.getInstance().removeInfo(queued.getServiceId(), queued.getUrl(),
                        InfoCache.Type.STREAM);
            }
        }
        setRecovery();
        reloadAtSamePlace();
        onBuffering();
    }

    /*
     * PulsePlay: when the connection drops, playback waits for it and goes on from the same
     * second, as the big apps do, instead of reloading at once (still offline: songs were
     * skipped) and showing an error report. Without a network it checks every 2 s for as long
     * as it takes (cheap; stopped when the player closes or another queue starts). With a
     * network it tries again a few times with growing pauses (a DNS hiccup or a change of
     * network lasts seconds); if it still fails, the usual error handling takes over (a stream
     * that always fails must not hold the queue).
     */
    private static final long[] NETWORK_RETRY_DELAYS = {1500, 3000, 6000, 10000};
    private static final long NETWORK_POLL_MILLIS = 2000;
    private int networkRetries = 0;
    @Nullable
    private PlayQueue networkRetryQueue;
    private final Handler networkRetryHandler = new Handler(Looper.getMainLooper());
    private final Runnable networkRetry = this::retryWhenOnline;

    private static boolean isNetworkFailure(@NonNull final PlaybackException error) {
        if (error.errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || error.errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                || error.errorCode == ERROR_CODE_TIMEOUT) {
            return true;
        }
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof java.net.UnknownHostException
                    || cause instanceof java.net.SocketException
                    || cause instanceof java.net.SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static boolean onlyNetworkFailures(@NonNull final List<Exception> errors) {
        for (final Exception error : errors) {
            boolean network = false;
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.net.UnknownHostException
                        || cause instanceof java.net.SocketException
                        || cause instanceof java.net.SocketTimeoutException) {
                    network = true;
                    break;
                }
            }
            if (!network) {
                return false;
            }
        }
        return true;
    }

    private boolean waitForNetwork(@NonNull final PlaybackException error) {
        if (!isNetworkFailure(error) || exoPlayerIsNull() || playQueue == null) {
            return false;
        }
        final boolean online = OfflineMusic.isOnline(context);
        if (!online && playSavedCopyInstead()) {
            return true;
        }
        if (online && networkRetries >= NETWORK_RETRY_DELAYS.length) {
            cancelNetworkWait();
            return false; // it fails with a network too: the usual handling, as before
        }
        final long delay = online
                ? NETWORK_RETRY_DELAYS[networkRetries++] : NETWORK_POLL_MILLIS;
        Log.w(TAG, "Connection lost (" + error.getErrorCodeName() + "), online=" + online
                + ", trying again in " + delay + " ms");
        setRecovery();
        onBuffering();
        networkRetryQueue = playQueue;
        networkRetryHandler.removeCallbacks(networkRetry);
        networkRetryHandler.postDelayed(networkRetry, delay);
        return true;
    }

    private void retryWhenOnline() {
        if (exoPlayerIsNull() || playQueue == null || playQueue != networkRetryQueue) {
            return; // closed, or another queue is playing now
        }
        if (!OfflineMusic.isOnline(context)) {
            networkRetryHandler.postDelayed(networkRetry, NETWORK_POLL_MILLIS);
            return;
        }
        reloadAtSamePlace();
    }

    /*
     * PulsePlay: a stream sometimes hangs for good (the circle turns and nothing more arrives:
     * a connection YouTube stopped answering on, a decoder left waiting) with no error for the
     * player to react to. While it is loading, every few seconds: if nothing new has been
     * received nor played for STALL_MILLIS with the network up, the stream is loaded again at the
     * same second. A slow connection is not a hang (data keeps arriving) and is left alone.
     */
    private static final long STALL_CHECK_MILLIS = 5_000;
    private static final long STALL_MILLIS = 30_000;
    private static final long STALL_RELOAD_GAP_MILLIS = 2 * 60 * 1000;
    private final Runnable stallCheck = this::checkStall;
    private long stallBuffered = -1;
    private long stallPosition = -1;
    private long stallSince;
    private long lastStallReload;

    private void startStallWatch() {
        networkRetryHandler.removeCallbacks(stallCheck);
        stallBuffered = -1;
        stallPosition = -1;
        stallSince = android.os.SystemClock.elapsedRealtime();
        networkRetryHandler.postDelayed(stallCheck, STALL_CHECK_MILLIS);
    }

    private void cancelStallWatch() {
        networkRetryHandler.removeCallbacks(stallCheck);
    }

    private void checkStall() {
        if (exoPlayerIsNull() || playQueue == null
                || simpleExoPlayer.getPlaybackState()
                != com.google.android.exoplayer2.Player.STATE_BUFFERING) {
            return;
        }
        final long now = android.os.SystemClock.elapsedRealtime();
        final long buffered = simpleExoPlayer.getBufferedPosition();
        final long position = simpleExoPlayer.getCurrentPosition();
        final boolean moving = buffered != stallBuffered || position != stallPosition;
        // paused, live (it has its own way back to the edge), waiting for the network (handled
        // above) or offline: not a hang
        if (moving || !simpleExoPlayer.getPlayWhenReady() || isLive()
                || networkRetryQueue != null
                || !OfflineMusic.isOnline(context)) {
            stallBuffered = buffered;
            stallPosition = position;
            stallSince = now;
        } else if (now - stallSince >= STALL_MILLIS
                && now - lastStallReload >= STALL_RELOAD_GAP_MILLIS) {
            lastStallReload = now;
            Log.w(TAG, "Stream stuck while loading: loading it again");
            setRecovery();
            reloadAtSamePlace();
            onBuffering(); // shows it is loading and starts a new watch
            return;
        }
        networkRetryHandler.postDelayed(stallCheck, STALL_CHECK_MILLIS);
    }

    /** PulsePlay: the last song switched to its saved copy, and when (not twice in a row). */
    @Nullable
    private String savedCopyUrl;
    private long savedCopyAt;
    private static final long SAVED_COPY_AGAIN_MILLIS = 30_000;

    /**
     * PulsePlay: without connection, a song saved for offline use plays its saved copy at once.
     * The sources the player had already prepared (with the connection there was) only waited for
     * it to come back, so a marked list did not play offline if the player had it loaded.
     * Reloading the queue builds every source again, and without connection those of the saved
     * songs come from the files.
     *
     * @return whether the queue was reloaded to play the saved copy
     */
    private boolean playSavedCopyInstead() {
        final PlayQueueItem item = playQueue == null ? null : playQueue.getItem();
        if (item == null
                || OfflineMusic.find(context, item.getServiceId(), item.getUrl()) == null) {
            return false;
        }
        final long now = android.os.SystemClock.elapsedRealtime();
        if (item.getUrl().equals(savedCopyUrl) && now - savedCopyAt < SAVED_COPY_AGAIN_MILLIS) {
            return false; // its copy was tried just now: wait for the network as usual
        }
        savedCopyUrl = item.getUrl();
        savedCopyAt = now;
        cancelNetworkWait();
        setRecovery();
        reloadPlayQueueManager();
        return true;
    }

    private void cancelNetworkWait() {
        networkRetryHandler.removeCallbacks(networkRetry);
        networkRetries = 0;
        networkRetryQueue = null;
    }

    /** PulsePlay: when each song last got fresh addresses after a refusal (see above). */
    private final Map<String, FreshRetry> freshAddressRetries = new HashMap<>();
    private static final long FRESH_ADDRESS_RETRY_MILLIS = 5 * 60 * 1000;
    /** Played this much since the last fresh addresses: a new refusal is worth another try. */
    private static final long PLAYED_ON_MILLIS = 15_000;
    private static final int MAX_FRESH_ADDRESSES_PER_STREAM = 10;

    private static final class FreshRetry {
        long firstTime; // the window of the cap counts from the first attempt
        long time;
        long position;
        long network;
        int count = 1;
    }
    private static final int MAX_FRESH_ADDRESS_RETRIES = 200;

    private void createErrorNotification(@NonNull final PlaybackException error) {
        final ErrorInfo errorInfo;
        if (currentMetadata == null) {
            errorInfo = new ErrorInfo(error, UserAction.PLAY_STREAM,
                    "Player error[type=" + error.getErrorCodeName()
                            + "] occurred, currentMetadata is null");
        } else {
            errorInfo = new ErrorInfo(error, UserAction.PLAY_STREAM,
                    "Player error[type=" + error.getErrorCodeName()
                            + "] occurred while playing " + currentMetadata.getStreamUrl(),
                    currentMetadata.getServiceId(), currentMetadata.getStreamUrl());
        }
        ErrorUtil.createNotification(context, errorInfo);
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Playback position and seek
    //////////////////////////////////////////////////////////////////////////*/
    //region Playback position and seek

    @Override // own playback listener (this is a getter)
    public boolean isApproachingPlaybackEdge(final long timeToEndMillis) {
        // If live, then not near playback edge
        // If not playing, then not approaching playback edge
        if (exoPlayerIsNull() || isLive() || !isPlaying()) {
            return false;
        }

        final long currentPositionMillis = simpleExoPlayer.getCurrentPosition();
        final long currentDurationMillis = simpleExoPlayer.getDuration();
        return currentDurationMillis - currentPositionMillis < timeToEndMillis;
    }

    /**
     * Checks if the current playback is a livestream AND is playing at or beyond the live edge.
     *
     * @return whether the livestream is playing at or beyond the edge
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean isLiveEdge() {
        final long behind = liveBehindMillis();
        return behind != C.TIME_UNSET && behind <= LIVE_EDGE_MARGIN_MILLIS;
    }

    /**
     * PulsePlay: how far (ms) the playback is behind the live moment the player aims at (the
     * window's default position), or {@link C#TIME_UNSET} if unknown. It only uses positions inside
     * the stream, never the phone clock: comparing the clock with the playlist times said "live"
     * while behind (or the other way round) when the clocks did not agree, and the button did not
     * change nor jump. The default position moves in steps of one segment, hence the margin.
     *
     * @return the distance behind the live moment, in milliseconds
     */
    public long liveBehindMillis() {
        if (exoPlayerIsNull() || !isLive()) {
            return C.TIME_UNSET;
        }
        final Timeline currentTimeline = simpleExoPlayer.getCurrentTimeline();
        final int currentWindowIndex = simpleExoPlayer.getCurrentMediaItemIndex();
        if (currentTimeline.isEmpty() || currentWindowIndex < 0
                || currentWindowIndex >= currentTimeline.getWindowCount()) {
            return C.TIME_UNSET;
        }
        final Timeline.Window timelineWindow = new Timeline.Window();
        currentTimeline.getWindow(currentWindowIndex, timelineWindow);
        if (timelineWindow.defaultPositionUs == C.TIME_UNSET) {
            return C.TIME_UNSET;
        }
        return Math.max(0, timelineWindow.getDefaultPositionMs()
                - simpleExoPlayer.getCurrentPosition());
    }

    @Override // own playback listener
    public void onPlaybackSynchronize(@NonNull final PlayQueueItem item, final boolean wasBlocked) {
        if (DEBUG) {
            Log.d(TAG, "Playback - onPlaybackSynchronize(was blocked: " + wasBlocked
                    + ") called with item=[" + item.getTitle() + "], url=[" + item.getUrl() + "]");
        }
        if (exoPlayerIsNull() || playQueue == null || currentItem == item) {
            return; // nothing to synchronize
        }

        final int playQueueIndex = playQueue.indexOf(item);
        final int playlistIndex = simpleExoPlayer.getCurrentMediaItemIndex();
        final int playlistSize = simpleExoPlayer.getCurrentTimeline().getWindowCount();
        final boolean removeThumbnailBeforeSync = currentItem == null
                || currentItem.getServiceId() != item.getServiceId()
                || !currentItem.getUrl().equals(item.getUrl());

        currentItem = item;

        if (playQueueIndex != playQueue.getIndex()) {
            // wrong window (this should be impossible, as this method is called with
            // `item=playQueue.getItem()`, so the index of that item must be equal to `getIndex()`)
            Log.e(TAG, "Playback - Play Queue may be not in sync: item index=["
                    + playQueueIndex + "], " + "queue index=[" + playQueue.getIndex() + "]");

        } else if ((playlistSize > 0 && playQueueIndex >= playlistSize) || playQueueIndex < 0) {
            // the queue and the player's timeline are not in sync, since the play queue index
            // points outside of the timeline
            Log.e(TAG, "Playback - Trying to seek to invalid index=[" + playQueueIndex
                    + "] with playlist length=[" + playlistSize + "]");

        } else if (wasBlocked || playlistIndex != playQueueIndex || !isPlaying()) {
            // either the player needs to be unblocked, or the play queue index has just been
            // changed and needs to be synchronized, or the player is not playing
            if (DEBUG) {
                Log.d(TAG, "Playback - Rewinding to correct index=[" + playQueueIndex + "], "
                        + "from=[" + playlistIndex + "], size=[" + playlistSize + "].");
            }

            if (removeThumbnailBeforeSync) {
                // unset the current (now outdated) thumbnail to ensure it is not used during sync
                onThumbnailLoaded(null);
            }

            // sync the player index with the queue index, and seek to the correct position
            if (item.getRecoveryPosition() != PlayQueueItem.RECOVERY_UNSET) {
                simpleExoPlayer.seekTo(playQueueIndex, item.getRecoveryPosition());
                playQueue.unsetRecovery(playQueueIndex);
            } else {
                simpleExoPlayer.seekToDefaultPosition(playQueueIndex);
            }
        }
    }

    public void seekTo(final long positionMillis) {
        if (DEBUG) {
            Log.d(TAG, "seekBy() called with: position = [" + positionMillis + "]");
        }
        if (!exoPlayerIsNull()) {
            // prevent invalid positions when fast-forwarding/-rewinding
            simpleExoPlayer.seekTo(MathUtils.clamp(positionMillis, 0,
                    simpleExoPlayer.getDuration()));
        }
    }

    private void seekBy(final long offsetMillis) {
        if (DEBUG) {
            Log.d(TAG, "seekBy() called with: offsetMillis = [" + offsetMillis + "]");
        }
        seekTo(simpleExoPlayer.getCurrentPosition() + offsetMillis);
    }

    public void seekToDefault() {
        if (!exoPlayerIsNull()) {
            simpleExoPlayer.seekToDefaultPosition();
        }
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Player actions (play, pause, previous, fast-forward, ...)
    //////////////////////////////////////////////////////////////////////////*/
    //region Player actions (play, pause, previous, fast-forward, ...)

    public void play() {
        if (DEBUG) {
            Log.d(TAG, "play() called");
        }
        if (audioReactor == null || playQueue == null || exoPlayerIsNull()) {
            return;
        }

        if (currentState == STATE_COMPLETED) {
            if (playQueue.getIndex() == 0) {
                seekToDefault();
            } else {
                playQueue.setIndex(0);
            }
        }

        if (isStopped()) {
            // Some phones suspend a paused player after 10 minutes. This causes the player to
            // enter STATE_IDLE, causing playback to fail. So we try to recover from that here.
            reloadPlayQueueManager();
        }

        simpleExoPlayer.play();
        saveStreamProgressState();
    }

    public void pause() {
        if (DEBUG) {
            Log.d(TAG, "pause() called");
        }
        if (audioReactor == null || exoPlayerIsNull()) {
            return;
        }

        simpleExoPlayer.pause();
        SyncManager.loudChange();
        saveStreamProgressState();
    }

    public void playPause() {
        if (DEBUG) {
            Log.d(TAG, "onPlayPause() called");
        }

        if (getPlayWhenReady()
                // When state is completed (replay button is shown) then (re)play and do not pause
                && currentState != STATE_COMPLETED) {
            pause();
        } else {
            play();
        }
    }

    public void playPrevious() {
        if (DEBUG) {
            Log.d(TAG, "onPlayPrevious() called");
        }
        if (exoPlayerIsNull() || playQueue == null) {
            return;
        }

        /* If current playback has run for PLAY_PREV_ACTIVATION_LIMIT_MILLIS milliseconds,
         * restart current track. Also restart the track if the current track
         * is the first in a queue.*/
        if (simpleExoPlayer.getCurrentPosition() > PLAY_PREV_ACTIVATION_LIMIT_MILLIS
                || playQueue.getIndex() == 0) {
            seekToDefault();
            playQueue.offsetIndex(0);
        } else {
            saveStreamProgressState();
            playQueue.offsetIndex(-1);
        }
        triggerProgressUpdate();
    }

    public void playNext() {
        if (DEBUG) {
            Log.d(TAG, "onPlayNext() called");
        }
        if (playQueue == null) {
            return;
        }

        saveStreamProgressState();
        playQueue.offsetIndex(+1);
        triggerProgressUpdate();
    }

    public void fastForward() {
        if (DEBUG) {
            Log.d(TAG, "fastRewind() called");
        }
        seekBy(retrieveSeekDurationFromPreferences(this));
        triggerProgressUpdate();
    }

    public void fastRewind() {
        if (DEBUG) {
            Log.d(TAG, "fastRewind() called");
        }
        seekBy(-retrieveSeekDurationFromPreferences(this));
        triggerProgressUpdate();
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // StreamInfo history: views and progress
    //////////////////////////////////////////////////////////////////////////*/
    //region StreamInfo history: views and progress

    private void registerStreamViewed() {
        getCurrentStreamInfo().ifPresent(info -> databaseUpdateDisposable
                .add(recordManager.onViewed(info).onErrorComplete().subscribe()));
    }

    private void saveStreamProgressState(final long progressMillis) {
        getCurrentStreamInfo().ifPresent(info -> {
            if (!prefs.getBoolean(context.getString(R.string.enable_watch_history_key), true)) {
                return;
            }
            if (DEBUG) {
                Log.d(TAG, "saveStreamProgressState() called with: progressMillis=" + progressMillis
                        + ", currentMetadata=[" + info.getName() + "]");
            }

            databaseUpdateDisposable.add(recordManager.saveStreamState(info, progressMillis)
                    .observeOn(AndroidSchedulers.mainThread())
                    .doOnError(e -> {
                        if (DEBUG) {
                            Log.e(TAG, "Failed to save stream progress state", e);
                        }
                    })
                    .onErrorComplete()
                    .subscribe());
        });
    }

    public void saveStreamProgressState() {
        if (exoPlayerIsNull() || currentMetadata == null || playQueue == null
                || playQueue.getIndex() != simpleExoPlayer.getCurrentMediaItemIndex()) {
            // Make sure play queue and current window index are equal, to prevent saving state for
            // the wrong stream on discontinuity (e.g. when the stream just changed but the
            // playQueue index and currentMetadata still haven't updated)
            return;
        }
        // Save current position. It will help to restore this position once a user
        // wants to play prev or next stream from the queue
        playQueue.setRecovery(playQueue.getIndex(), simpleExoPlayer.getContentPosition());
        saveStreamProgressState(simpleExoPlayer.getCurrentPosition());
    }

    // PulsePlay: the last save, when the player closes. Not tied to databaseUpdateDisposable
    // (destroy() clears it right after and the save was thrown away), and once written the
    // other devices get it even if the app is closing (a job of its own uploads it).
    private void saveFinalStreamProgressState() {
        if (exoPlayerIsNull() || currentMetadata == null || playQueue == null
                || playQueue.getIndex() != simpleExoPlayer.getCurrentMediaItemIndex()
                || !prefs.getBoolean(context.getString(R.string.enable_watch_history_key), true)) {
            return;
        }
        final long position = simpleExoPlayer.getCurrentPosition();
        final Context app = context.getApplicationContext();
        getCurrentStreamInfo().ifPresent(info -> {
            final Disposable ignored = recordManager.saveStreamState(info, position)
                    .onErrorComplete()
                    .subscribe(() -> SyncManager.flush(app));
        });
    }

    // PulsePlay: while something plays, the place is written down every so often (NewPipe only
    // did it on pause, seek and close: an hour without pausing was an hour not saved, and the
    // other devices knew nothing of it)
    private static final long PROGRESS_SAVE_INTERVAL_MILLIS = 30_000;
    private long lastPeriodicProgressSave = 0;

    private void saveStreamProgressStateEverySoOften() {
        final long now = android.os.SystemClock.elapsedRealtime();
        if (lastPeriodicProgressSave == 0) {
            // not right at the start: the place left on another device may still be arriving,
            // and this device's (older) one would be uploaded over it
            lastPeriodicProgressSave = now;
            return;
        }
        if (now - lastPeriodicProgressSave < PROGRESS_SAVE_INTERVAL_MILLIS) {
            return;
        }
        lastPeriodicProgressSave = now;
        if (!exoPlayerIsNull() && simpleExoPlayer.isPlaying() && !isLive()) {
            SyncManager.quietChange();
            saveStreamProgressState();
        }
    }

    // PulsePlay: the place where this video was left on another of the user's devices arrived
    // after it started here (from this device's older place): go there, if it only just started
    private static final long ADOPT_SYNCED_WINDOW_MILLIS = 60_000;
    private static final long ADOPT_SYNCED_MIN_DIFFERENCE_MILLIS = 10_000;
    private long currentStreamSince = 0;
    @Nullable
    private String currentStreamSinceUrl = null;

    public void adoptSyncedProgress(final long progressMillis) {
        if (exoPlayerIsNull() || currentMetadata == null || isLive()
                || android.os.SystemClock.elapsedRealtime() - currentStreamSince
                > ADOPT_SYNCED_WINDOW_MILLIS) {
            return;
        }
        final long duration = simpleExoPlayer.getDuration();
        if (duration <= 0
                // seen to the end there: nothing to go on from
                || progressMillis >= duration
                - StreamStateEntity.PLAYBACK_FINISHED_END_MILLISECONDS
                || Math.abs(simpleExoPlayer.getCurrentPosition() - progressMillis)
                < ADOPT_SYNCED_MIN_DIFFERENCE_MILLIS) {
            return;
        }
        seekTo(progressMillis);
    }

    public void saveStreamProgressStateCompleted() {
        // current stream has ended, so the progress is its duration (+1 to overcome rounding)
        getCurrentStreamInfo().ifPresent(info ->
                saveStreamProgressState((info.getDuration() + 1) * 1000));
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Metadata
    //////////////////////////////////////////////////////////////////////////*/
    //region Metadata

    /**
     * VideoPrime: songs that are louder than YouTube's target are turned down by that much, so
     * that all of them sound equally loud (quieter ones are left alone, as YouTube does).
     *
     * @param info the stream that starts playing
     */
    private void applyLoudnessNormalization(@NonNull final StreamInfo info) {
        final double loudnessDb = info.getLoudnessDb();
        final boolean enabled = prefs.getBoolean(
                context.getString(R.string.videoprime_normalize_volume_key), true);
        normalizationGain = !enabled || Double.isNaN(loudnessDb) || loudnessDb <= 0
                ? 1f : (float) Math.pow(10, -loudnessDb / 20);
        if (!isMuted()) {
            simpleExoPlayer.setVolume(normalizationGain);
        }
    }

    private void updateMetadataWith(@NonNull final StreamInfo info) {
        if (DEBUG) {
            Log.d(TAG, "Playback - onMetadataChanged() called, playing: " + info.getName());
        }
        if (exoPlayerIsNull()) {
            return;
        }

        // PulsePlay: the radio (similar songs) goes first; the one-related-video auto queue only
        // when the radio does not take care of what comes next
        if (!AutoRadio.onStreamStarted(this, info)) {
            maybeAutoQueueNextStream(info);
        }
        applyLoudnessNormalization(info);

        loadCurrentThumbnail(info.getThumbnails());
        registerStreamViewed();
        // (a reload of the same video, after an error or a stall, is not a new start)
        if (!info.getUrl().equals(currentStreamSinceUrl)) {
            currentStreamSinceUrl = info.getUrl();
            currentStreamSince = android.os.SystemClock.elapsedRealtime();
        }
        OfflineMusic.onPlayed(context, info);

        notifyMetadataUpdateToListeners();
        notifyAudioTrackUpdateToListeners();
        UIs.call(playerUi -> playerUi.onMetadataChanged(info));
    }

    @NonNull
    public String getVideoUrl() {
        return currentMetadata == null
                ? context.getString(R.string.unknown_content)
                : currentMetadata.getStreamUrl();
    }

    @NonNull
    public String getVideoUrlAtCurrentTime() {
        final long timeSeconds = simpleExoPlayer.getCurrentPosition() / 1000;
        String videoUrl = getVideoUrl();
        if (!isLive() && timeSeconds >= 0 && currentMetadata != null
                && currentMetadata.getServiceId() == YouTube.getServiceId()) {
            // Timestamp doesn't make sense in a live stream so drop it
            videoUrl += ("&t=" + timeSeconds);
        }
        return videoUrl;
    }

    @NonNull
    public String getVideoTitle() {
        return currentMetadata == null
                ? context.getString(R.string.unknown_content)
                : currentMetadata.getTitle();
    }

    @NonNull
    public String getUploaderName() {
        return currentMetadata == null
                ? context.getString(R.string.unknown_content)
                // VideoPrime: "Estopa - Topic" is shown as "Estopa" (notification, car, players)
                : CarText.artist(currentMetadata.getUploaderName());
    }

    @Nullable
    public Bitmap getThumbnail() {
        return currentThumbnail;
    }

    /**
     * PulsePlay: the middle square of the current thumbnail (for the notification, the media
     * session and so the lock screen and the car), cut once per thumbnail.
     *
     * @return the square thumbnail, or null while there is no thumbnail
     */
    @Nullable
    public Bitmap getSquareThumbnail() {
        final Bitmap thumbnail = currentThumbnail;
        if (thumbnail == null) {
            return null;
        }
        if (squareThumbnailSource != thumbnail) {
            squareThumbnail = CoverArt.squareCrop(thumbnail);
            squareThumbnailSource = thumbnail;
        }
        return squareThumbnail;
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Play queue, segments and streams
    //////////////////////////////////////////////////////////////////////////*/
    //region Play queue, segments and streams

    private void maybeAutoQueueNextStream(@NonNull final StreamInfo info) {
        if (playQueue == null || playQueue.getIndex() != playQueue.size() - 1
                || getRepeatMode() != REPEAT_MODE_OFF
                || !PlayerHelper.isAutoQueueEnabled(context)
                // PulsePlay: the video player shows "Siguiente en 5 s" at the end instead
                || (videoPlayerSelected() && UIs.get(MainPlayerUi.class).isPresent())) {
            return;
        }
        // auto queue when starting playback on the last item when not repeating
        final PlayQueue autoQueue = PlayerHelper.autoQueueOf(info,
                playQueue.getStreams());
        if (autoQueue != null) {
            playQueue.append(autoQueue.getStreams());
        }
    }

    public void selectQueueItem(final PlayQueueItem item) {
        if (playQueue == null || exoPlayerIsNull()) {
            return;
        }

        final int index = playQueue.indexOf(item);
        if (index == -1) {
            return;
        }

        if (playQueue.getIndex() == index && simpleExoPlayer.getCurrentMediaItemIndex() == index) {
            seekToDefault();
        } else {
            saveStreamProgressState();
        }
        playQueue.setIndex(index);
    }

    @Override
    public void onPlayQueueEdited() {
        notifyPlaybackUpdateToListeners();
        UIs.call(PlayerUi::onPlayQueueEdited);
    }

    @Override // own playback listener
    @Nullable
    public MediaSource sourceOf(final PlayQueueItem item, final StreamInfo info) {
        if (audioPlayerSelected()) {
            return audioResolver.resolve(info);
        }

        if (isAudioOnly && videoResolver.getStreamSourceType().orElse(
                SourceType.VIDEO_WITH_AUDIO_OR_AUDIO_ONLY)
                == SourceType.VIDEO_WITH_AUDIO_OR_AUDIO_ONLY) {
            // If the current info has only video streams with audio and if the stream is played as
            // audio, we need to use the audio resolver, otherwise the video stream will be played
            // in background.
            return audioResolver.resolve(info);
        }

        // Even if the stream is played in background, we need to use the video resolver if the
        // info played is separated video-only and audio-only streams; otherwise, if the audio
        // resolver was called when the app was in background, the app will only stream audio when
        // the user come back to the app and will never fetch the video stream.
        // Note that the video is not fetched when the app is in background because the video
        // renderer is fully disabled (see useVideoAndSubtitles method), except for HLS streams
        // (see https://github.com/google/ExoPlayer/issues/9282).
        return videoResolver.resolve(info);
    }

    public void disablePreloadingOfCurrentTrack() {
        loadController.disablePreloadingOfCurrentTrack();
    }

    public Optional<VideoStream> getSelectedVideoStream() {
        return Optional.ofNullable(currentMetadata)
                .flatMap(MediaItemTag::getMaybeQuality)
                .filter(quality -> {
                    final int selectedStreamIndex = quality.getSelectedVideoStreamIndex();
                    return selectedStreamIndex >= 0
                            && selectedStreamIndex < quality.getSortedVideoStreams().size();
                })
                .map(quality -> quality.getSortedVideoStreams()
                        .get(quality.getSelectedVideoStreamIndex()));
    }

    public Optional<AudioStream> getSelectedAudioStream() {
        return Optional.ofNullable(currentMetadata)
                .flatMap(MediaItemTag::getMaybeAudioTrack)
                .map(MediaItemTag.AudioTrack::getSelectedAudioStream);
    }
    //endregion



    /*//////////////////////////////////////////////////////////////////////////
    // Captions (text tracks)
    //////////////////////////////////////////////////////////////////////////*/
    //region Captions (text tracks)

    public int getCaptionRendererIndex() {
        if (exoPlayerIsNull()) {
            return RENDERER_UNAVAILABLE;
        }

        for (int t = 0; t < simpleExoPlayer.getRendererCount(); t++) {
            if (simpleExoPlayer.getRendererType(t) == C.TRACK_TYPE_TEXT) {
                return t;
            }
        }

        return RENDERER_UNAVAILABLE;
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Video size
    //////////////////////////////////////////////////////////////////////////*/
    //region Video size
    @Override // exoplayer listener
    public void onVideoSizeChanged(@NonNull final VideoSize videoSize) {
        if (DEBUG) {
            Log.d(TAG, "onVideoSizeChanged() called with: "
                    + "width / height = [" + videoSize.width + " / " + videoSize.height
                    + " = " + (((float) videoSize.width) / videoSize.height) + "], "
                    + "unappliedRotationDegrees = [" + videoSize.unappliedRotationDegrees + "], "
                    + "pixelWidthHeightRatio = [" + videoSize.pixelWidthHeightRatio + "]");
        }

        UIs.call(playerUi -> playerUi.onVideoSizeChanged(videoSize));
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Activity / fragment binding
    //////////////////////////////////////////////////////////////////////////*/
    //region Activity / fragment binding

    public void setFragmentListener(final PlayerServiceEventListener listener) {
        fragmentListener = listener;
        UIs.call(PlayerUi::onFragmentListenerSet);
        notifyQueueUpdateToListeners();
        notifyMetadataUpdateToListeners();
        notifyPlaybackUpdateToListeners();
        triggerProgressUpdate();
    }

    public void removeFragmentListener(final PlayerServiceEventListener listener) {
        if (fragmentListener == listener) {
            fragmentListener = null;
        }
    }

    public void setActivityListener(final PlayerEventListener listener) {
        activityListener = listener;
        // TODO why not queue update?
        notifyMetadataUpdateToListeners();
        notifyPlaybackUpdateToListeners();
        triggerProgressUpdate();
    }

    public void removeActivityListener(final PlayerEventListener listener) {
        if (activityListener == listener) {
            activityListener = null;
        }
    }

    void stopActivityBinding() {
        if (fragmentListener != null) {
            fragmentListener.onServiceStopped();
            fragmentListener = null;
        }
        if (activityListener != null) {
            activityListener.onServiceStopped();
            activityListener = null;
        }
    }

    private void notifyQueueUpdateToListeners() {
        if (fragmentListener != null && playQueue != null) {
            fragmentListener.onQueueUpdate(playQueue);
        }
        if (activityListener != null && playQueue != null) {
            activityListener.onQueueUpdate(playQueue);
        }
    }

    private void notifyMetadataUpdateToListeners() {
        getCurrentStreamInfo().ifPresent(info -> {
            if (fragmentListener != null) {
                fragmentListener.onMetadataUpdate(info, playQueue);
            }
            if (activityListener != null) {
                activityListener.onMetadataUpdate(info, playQueue);
            }
        });
    }

    private void notifyPlaybackUpdateToListeners() {
        if (fragmentListener != null && !exoPlayerIsNull() && playQueue != null) {
            fragmentListener.onPlaybackUpdate(currentState, getRepeatMode(),
                    playQueue.isShuffled(), simpleExoPlayer.getPlaybackParameters());
        }
        if (activityListener != null && !exoPlayerIsNull() && playQueue != null) {
            activityListener.onPlaybackUpdate(currentState, getRepeatMode(),
                    playQueue.isShuffled(), getPlaybackParameters());
        }
    }

    private void notifyProgressUpdateToListeners(final int currentProgress,
                                                 final int duration,
                                                 final int bufferPercent) {
        if (fragmentListener != null) {
            fragmentListener.onProgressUpdate(currentProgress, duration, bufferPercent);
        }
        if (activityListener != null) {
            activityListener.onProgressUpdate(currentProgress, duration, bufferPercent);
        }
    }

    private void notifyAudioTrackUpdateToListeners() {
        if (fragmentListener != null) {
            fragmentListener.onAudioTrackUpdate();
        }
        if (activityListener != null) {
            activityListener.onAudioTrackUpdate();
        }
    }

    public void useVideoAndSubtitles(final boolean videoAndSubtitlesEnabled) {
        PipLog.log("useVideoAndSubtitles(" + videoAndSubtitlesEnabled + ") from "
                + new Throwable().getStackTrace()[1].getMethodName());
        if (playQueue == null) {
            return;
        }

        isAudioOnly = !videoAndSubtitlesEnabled;
        if (isAudioOnly) {
            // PulsePlay: the double speed of a held finger only lives while the video is seen;
            // a "lifted" lost on the way to the background (the page closing or minimizing under
            // the finger) left everything playing at 2x there
            releaseFastSpeed();
        }

        final var item = playQueue.getItem();
        final boolean hasPendingRecovery =
                item != null && item.getRecoveryPosition() != PlayQueueItem.RECOVERY_UNSET;
        final boolean hasTimeline =
                !exoPlayerIsNull() && !simpleExoPlayer.getCurrentTimeline().isEmpty();


        getCurrentStreamInfo().ifPresentOrElse(info -> {
            // In case we don't know the source type, fall back to either video-with-audio, or
            // audio-only source type
            final SourceType sourceType = videoResolver.getStreamSourceType()
                    .orElse(SourceType.VIDEO_WITH_AUDIO_OR_AUDIO_ONLY);

            if (hasTimeline || !hasPendingRecovery) {
                // making sure to save playback position before reloadPlayQueueManager()
                setRecovery();
            }

            if (playQueueManagerReloadingNeeded(sourceType, info, getVideoRendererIndex())) {
                reloadPlayQueueManager();
            }
        }, () -> {
            /*
            The current metadata may be null sometimes (for e.g. when using an unstable connection
            in livestreams) so we will be not able to execute the block above

            Reload the play queue manager in this case, which is the behavior when we don't know the
            index of the video renderer or playQueueManagerReloadingNeeded returns true
            */
            if (hasTimeline || !hasPendingRecovery) {
                // making sure to save playback position before reloadPlayQueueManager()
                setRecovery();
            }
            reloadPlayQueueManager();
        });

        // Disable or enable video and subtitles renderers depending of the
        // videoAndSubtitlesEnabled value
        trackSelector.setParameters(trackSelector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !videoAndSubtitlesEnabled)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !videoAndSubtitlesEnabled));
    }

    /**
     * Return whether the play queue manager needs to be reloaded when switching player type.
     *
     * <p>
     * The play queue manager needs to be reloaded if the video renderer index is not known and if
     * the content is not an audio content, but also if none of the following cases is met:
     *
     * <ul>
     *     <li>the content is an {@link StreamType#AUDIO_STREAM audio stream}, an
     *     {@link StreamType#AUDIO_LIVE_STREAM audio live stream}, or a
     *     {@link StreamType#POST_LIVE_AUDIO_STREAM ended audio live stream};</li>
     *     <li>the content is a {@link StreamType#LIVE_STREAM live stream} and the source type is a
     *     {@link SourceType#LIVE_STREAM live source};</li>
     *     <li>the content's source is {@link SourceType#VIDEO_WITH_SEPARATED_AUDIO a video stream
     *     with a separated audio source} or has no audio-only streams available <b>and</b> is a
     *     {@link StreamType#VIDEO_STREAM video stream}, an
     *     {@link StreamType#POST_LIVE_STREAM ended live stream}, or a
     *     {@link StreamType#LIVE_STREAM live stream}.
     *     </li>
     * </ul>
     * </p>
     *
     * @param sourceType         the {@link SourceType} of the stream
     * @param streamInfo         the {@link StreamInfo} of the stream
     * @param videoRendererIndex the video renderer index of the video source, if that's a video
     *                           source (or {@link #RENDERER_UNAVAILABLE})
     * @return whether the play queue manager needs to be reloaded
     */
    private boolean playQueueManagerReloadingNeeded(final SourceType sourceType,
                                                    @NonNull final StreamInfo streamInfo,
                                                    final int videoRendererIndex) {
        final StreamType streamType = streamInfo.getStreamType();
        final boolean isStreamTypeAudio = StreamTypeUtil.isAudio(streamType);

        if (videoRendererIndex == RENDERER_UNAVAILABLE && !isStreamTypeAudio) {
            return true;
        }

        // The content is an audio stream, an audio live stream, or a live stream with a live
        // source: it's not needed to reload the play queue manager because the stream source will
        // be the same
        if (isStreamTypeAudio || (streamType == StreamType.LIVE_STREAM
                && sourceType == SourceType.LIVE_STREAM)) {
            return false;
        }

        // The content's source is a video with separated audio or a video with audio -> the video
        // and its fetch may be disabled
        // The content's source is a video with embedded audio and the content has no separated
        // audio stream available: it's probably not needed to reload the play queue manager
        // because the stream source will be probably the same as the current played
        if (sourceType == SourceType.VIDEO_WITH_SEPARATED_AUDIO
                || (sourceType == SourceType.VIDEO_WITH_AUDIO_OR_AUDIO_ONLY
                && isNullOrEmpty(streamInfo.getAudioStreams()))) {
            // It's not needed to reload the play queue manager only if the content's stream type
            // is a video stream, a live stream or an ended live stream
            return !StreamTypeUtil.isVideo(streamType);
        }

        // Other cases: the play queue manager reload is needed
        return true;
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Getters
    //////////////////////////////////////////////////////////////////////////*/
    //region Getters

    public Optional<StreamInfo> getCurrentStreamInfo() {
        return Optional.ofNullable(currentMetadata).flatMap(MediaItemTag::getMaybeStreamInfo);
    }

    public int getCurrentState() {
        return currentState;
    }

    public boolean exoPlayerIsNull() {
        return simpleExoPlayer == null;
    }

    public ExoPlayer getExoPlayer() {
        return simpleExoPlayer;
    }

    public boolean isStopped() {
        return exoPlayerIsNull() || simpleExoPlayer.getPlaybackState() == ExoPlayer.STATE_IDLE;
    }

    public boolean isPlaying() {
        return !exoPlayerIsNull() && simpleExoPlayer.isPlaying();
    }

    public boolean getPlayWhenReady() {
        return !exoPlayerIsNull() && simpleExoPlayer.getPlayWhenReady();
    }

    public boolean isLoading() {
        return !exoPlayerIsNull() && simpleExoPlayer.isLoading();
    }

    private boolean isLive() {
        try {
            return !exoPlayerIsNull() && simpleExoPlayer.isCurrentMediaItemDynamic();
        } catch (final IndexOutOfBoundsException e) {
            // Why would this even happen =(... but lets log it anyway, better safe than sorry
            if (DEBUG) {
                Log.d(TAG, "player.isCurrentWindowDynamic() failed: ", e);
            }
            return false;
        }
    }

    /**
     * PulsePlay: the resolution chosen by hand in the quality sheet.
     *
     * @return the chosen resolution, or null when the quality is automatic (adaptive)
     */
    @Nullable
    public String getPlaybackQuality() {
        return choosesQualityFromTracks() ? smoothQuality.getFixedLabel()
                : videoResolver.getPlaybackQuality();
    }

    /**
     * PulsePlay: whether what plays is one adaptive playlist (YouTube's HLS, Twitch, lives): no
     * list of streams, its resolutions come from the tracks and are chosen without reloading.
     *
     * @return whether the quality is chosen among the playlist's own resolutions
     */
    public boolean choosesQualityFromTracks() {
        return currentMetadata != null && currentMetadata.getMaybeQuality().isEmpty();
    }

    /**
     * PulsePlay: the resolutions the user can choose from for what plays.
     *
     * @return the resolutions, best first; empty when there is nothing to choose
     */
    @NonNull
    public List<org.schabi.newpipe.videoprime.QualityPanel.Choice> getQualityChoices() {
        if (choosesQualityFromTracks()) {
            return smoothQuality.getChoices();
        }
        return Optional.ofNullable(currentMetadata)
                .flatMap(MediaItemTag::getMaybeQuality)
                .map(MediaItemTag.Quality::getSortedVideoStreams)
                .orElse(List.of())
                .stream()
                .map(stream -> new org.schabi.newpipe.videoprime.QualityPanel.Choice(
                        stream.getResolution(), stream.getHeight()))
                .collect(java.util.stream.Collectors.toList());
    }

    /**
     * PulsePlay: the resolution that plays right now (it changes in automatic mode).
     *
     * @return e.g. "1080p60", or null before the first frame
     */
    @Nullable
    public String getPlayingResolution() {
        return smoothQuality.getPlayingLabel();
    }

    public void setPlaybackQuality(@Nullable final String quality) {
        if (choosesQualityFromTracks()) {
            videoResolver.setPlaybackQuality(quality); // also for the videos that follow
            smoothQuality.applyChoice();
            return;
        }
        saveStreamProgressState();
        setRecovery();
        videoResolver.setPlaybackQuality(quality);
        reloadPlayQueueManager();
    }

    public void setAudioTrack(@Nullable final String audioTrackId) {
        saveStreamProgressState();
        setRecovery();
        videoResolver.setAudioTrack(audioTrackId);
        audioResolver.setAudioTrack(audioTrackId);
        reloadPlayQueueManager();
    }


    @NonNull
    public Context getContext() {
        return context;
    }

    @NonNull
    public SharedPreferences getPrefs() {
        return prefs;
    }


    public PlayerType getPlayerType() {
        return playerType;
    }

    public boolean audioPlayerSelected() {
        return playerType == PlayerType.AUDIO;
    }

    public boolean videoPlayerSelected() {
        return playerType == PlayerType.MAIN;
    }

    public boolean popupPlayerSelected() {
        return playerType == PlayerType.POPUP;
    }


    @Nullable
    public PlayQueue getPlayQueue() {
        return playQueue;
    }

    public AudioReactor getAudioReactor() {
        return audioReactor;
    }

    public PlayerService getService() {
        return service;
    }

    public boolean isAudioOnly() {
        return isAudioOnly;
    }

    @NonNull
    public DefaultTrackSelector getTrackSelector() {
        return trackSelector;
    }

    @Nullable
    public MediaItemTag getCurrentMetadata() {
        return currentMetadata;
    }

    @Nullable
    public PlayQueueItem getCurrentItem() {
        return currentItem;
    }

    public Optional<PlayerServiceEventListener> getFragmentListener() {
        return Optional.ofNullable(fragmentListener);
    }

    /**
     * @return the user interfaces connected with the player
     */
    @SuppressWarnings("MethodName") // keep the unusual method name
    public PlayerUiList UIs() {
        return UIs;
    }

    /**
     * Get the video renderer index of the current playing stream.
     * <p>
     * This method returns the video renderer index of the current
     * {@link MappingTrackSelector.MappedTrackInfo} or {@link #RENDERER_UNAVAILABLE} if the current
     * {@link MappingTrackSelector.MappedTrackInfo} is null or if there is no video renderer index.
     *
     * @return the video renderer index or {@link #RENDERER_UNAVAILABLE} if it cannot be get
     */
    private int getVideoRendererIndex() {
        final MappingTrackSelector.MappedTrackInfo mappedTrackInfo = trackSelector
                .getCurrentMappedTrackInfo();

        if (mappedTrackInfo == null) {
            return RENDERER_UNAVAILABLE;
        }

        // Check every renderer
        return IntStream.range(0, mappedTrackInfo.getRendererCount())
                // Check the renderer is a video renderer and has at least one track
                .filter(i -> !mappedTrackInfo.getTrackGroups(i).isEmpty()
                        && simpleExoPlayer.getRendererType(i) == C.TRACK_TYPE_VIDEO)
                // Return the first index found (there is at most one renderer per renderer type)
                .findFirst()
                // No video renderer index with at least one track found: return unavailable index
                .orElse(RENDERER_UNAVAILABLE);
    }
    //endregion

    /**
     * @return whether the device screen is turned on.
     */
    public boolean isScreenOn() {
        return screenOn;
    }
}
