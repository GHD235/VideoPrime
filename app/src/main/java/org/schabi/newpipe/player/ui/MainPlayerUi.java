package org.schabi.newpipe.player.ui;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static org.schabi.newpipe.MainActivity.DEBUG;
import static org.schabi.newpipe.QueueItemMenuUtil.openPopupMenu;
import static org.schabi.newpipe.extractor.ServiceList.YouTube;
import static org.schabi.newpipe.ktx.ViewUtils.animate;
import static org.schabi.newpipe.player.Player.STATE_COMPLETED;
import static org.schabi.newpipe.player.Player.STATE_PAUSED;
import static org.schabi.newpipe.player.helper.PlayerHelper.MinimizeMode.MINIMIZE_ON_EXIT_MODE_BACKGROUND;
import static org.schabi.newpipe.player.helper.PlayerHelper.MinimizeMode.MINIMIZE_ON_EXIT_MODE_NONE;
import static org.schabi.newpipe.player.helper.PlayerHelper.MinimizeMode.MINIMIZE_ON_EXIT_MODE_POPUP;
import static org.schabi.newpipe.player.helper.PlayerHelper.getMinimizeOnExitAction;
import static org.schabi.newpipe.player.helper.PlayerHelper.getTimeString;
import static org.schabi.newpipe.player.helper.PlayerHelper.globalScreenOrientationLocked;
import static org.schabi.newpipe.player.notification.NotificationConstants.ACTION_PLAY_PAUSE;

import io.reactivex.rxjava3.disposables.Disposable;
import kotlin.Unit;

import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.ui.SubtitleView;
import com.google.android.exoplayer2.video.VideoSize;

import org.schabi.newpipe.videoprime.FrameRateMatcher;
import org.schabi.newpipe.videoprime.PipLog;
import org.schabi.newpipe.videoprime.PlayerEndCountdown;
import org.schabi.newpipe.videoprime.PlayerUpNext;
import org.schabi.newpipe.videoprime.WatchedUrls;
import org.schabi.newpipe.R;
import org.schabi.newpipe.databinding.PlayerBinding;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamSegment;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.fragments.OnScrollBelowItemsListener;
import org.schabi.newpipe.fragments.detail.VideoDetailFragment;
import org.schabi.newpipe.info_list.StreamSegmentAdapter;
import org.schabi.newpipe.info_list.StreamSegmentItem;
import org.schabi.newpipe.ktx.AnimationType;
import org.schabi.newpipe.local.dialog.PlaylistDialog;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.event.PlayerServiceEventListener;
import org.schabi.newpipe.player.gesture.BasePlayerGestureListener;
import org.schabi.newpipe.player.gesture.MainPlayerGestureListener;
import org.schabi.newpipe.player.helper.PlayerHelper;
import org.schabi.newpipe.player.mediaitem.MediaItemTag;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueueAdapter;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;
import org.schabi.newpipe.player.playqueue.PlayQueueItemBuilder;
import org.schabi.newpipe.player.playqueue.PlayQueueItemHolder;
import org.schabi.newpipe.player.playqueue.PlayQueueItemTouchCallback;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.external_communication.KoreUtils;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.videoprime.QualityPanel;
import org.schabi.newpipe.videoprime.SpeedSheet;
import org.schabi.newpipe.videoprime.VideoPip;
import org.schabi.newpipe.views.FocusOverlayView;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

public final class MainPlayerUi extends VideoPlayerUi implements View.OnLayoutChangeListener {
    private static final String TAG = MainPlayerUi.class.getSimpleName();
    /** PulsePlay: looks of the video player: none (view lent to another UI), small, full. */
    private static final int STYLE_PLAIN = 0;
    private static final int STYLE_COMPACT = 1;
    private static final int STYLE_FULL = 2;

    // see the Javadoc of calculateMaxEndScreenThumbnailHeight for information
    private static final int DETAIL_ROOT_MINIMUM_HEIGHT = 85; // dp
    private static final int DETAIL_TITLE_TEXT_SIZE_TV = 16; // sp
    private static final int DETAIL_TITLE_TEXT_SIZE_TABLET = 15; // sp

    /** PulsePlay: the "Up next" row of the full-screen player (made when first shown). */
    @Nullable
    private PlayerUpNext upNext;
    @Nullable
    private Disposable watchedLoad;
    /** PulsePlay: "Siguiente en 5 s" when the video ends (TV mock-up "al acabar"). */
    @Nullable
    private PlayerEndCountdown endCountdown;
    /** PulsePlay: the quality panel that slides in over the player (created when used). */
    @Nullable
    private QualityPanel qualityPanel;
    @Nullable
    private String qualityPanelUrl;
    /** PulsePlay: a new video should fill the screen as soon as the player exists. */
    private boolean pendingAutoFullscreen = false;
    private boolean isFullscreen = false;
    private boolean isVerticalVideo = false;
    private boolean fragmentIsVisible = false;

    private ContentObserver settingsContentObserver;

    private PlayQueueAdapter playQueueAdapter;
    private StreamSegmentAdapter segmentAdapter;
    private boolean isQueueVisible = false;
    private boolean areSegmentsVisible = false;

    // fullscreen player
    private ItemTouchHelper itemTouchHelper;


    /*//////////////////////////////////////////////////////////////////////////
    // Constructor, setup, destroy
    //////////////////////////////////////////////////////////////////////////*/
    //region Constructor, setup, destroy

    public MainPlayerUi(@NonNull final Player player,
                        @NonNull final PlayerBinding playerBinding) {
        super(player, playerBinding);
    }

    /**
     * Open fullscreen on tablets where the option to have the main player start automatically in
     * fullscreen mode is on. Rotating the device to landscape is already done in {@link
     * VideoDetailFragment#openVideoPlayer(boolean)} when the thumbnail is clicked, and that's
     * enough for phones, but not for tablets since the mini player can be also shown in landscape.
     */
    private void directlyOpenFullscreenIfNeeded() {
        // PulsePlay: on TVs and tablets every new video fills the screen. The player may not
        // exist yet here (resuming from history loads the queue later), so it is retried when
        // playback starts.
        if (DeviceUtils.isBigScreen(player.getService())
                && PlayerHelper.isStartMainPlayerFullscreenEnabled(player.getService())) {
            pendingAutoFullscreen = true;
            openPendingFullscreen();
        }
    }

    private void openPendingFullscreen() {
        if (!pendingAutoFullscreen || player.exoPlayerIsNull()
                || player.getFragmentListener().isEmpty()) {
            return;
        }
        pendingAutoFullscreen = false;
        // the user sent the page down to the mini player before the video started
        final boolean minimized = getParentActivity()
                .map(activity -> activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_player_holder))
                .filter(VideoDetailFragment.class::isInstance)
                .map(detail -> ((VideoDetailFragment) detail).isMinimized())
                .orElse(false);
        if (!isFullscreen && !minimized) {
            // directly, without turning the screen (a tablet held upright keeps its orientation)
            toggleFullscreen();
        }
    }

    @Override
    public void setupAfterIntent() {
        // needed for tablets, check the function for a better explanation
        directlyOpenFullscreenIfNeeded();

        super.setupAfterIntent();

        initVideoPlayer();
        updateFullscreenExtras();
        // Android TV: without it focus will frame the whole player
        binding.playPauseButton.requestFocus();

        // Note: This is for automatically playing (when "Resume playback" is off), see #6179
        if (player.getPlayWhenReady()) {
            player.play();
        } else {
            player.pause();
        }
    }

    @Override
    BasePlayerGestureListener buildGestureListener() {
        return new MainPlayerGestureListener(this);
    }

    @Override
    protected void initListeners() {
        super.initListeners();

        binding.screenRotationButton.setOnClickListener(makeOnClickListener(() -> {
            // Only if it's not a vertical video or vertical video but in landscape with locked
            // orientation a screen orientation can be changed automatically
            if (!isVerticalVideo || (isLandscape() && globalScreenOrientationLocked(context))) {
                player.getFragmentListener()
                        .ifPresent(PlayerServiceEventListener::onScreenRotationButtonClicked);
            } else {
                toggleFullscreen();
            }
        }));
        binding.queueButton.setOnClickListener(v -> onQueueClicked());
        binding.segmentsButton.setOnClickListener(v -> onSegmentsClicked());
        // PulsePlay: on the TV the seek bar keeps left/right for seeking, so the button that
        // enters/leaves full screen is first in that row (left of the bar): "down" from the big
        // buttons lands on it, "right" goes on to the bar, and "down" from it to "Up next"
        binding.screenRotationButton.setNextFocusUpId(R.id.playPauseButton);
        binding.screenRotationButton.setNextFocusDownId(R.id.upNextList);
        // from the bar: down, or left at its very start, goes to that button; right at the live
        // edge does nothing (there is nothing further: seeking only emptied the buffer)
        binding.playbackSeekBar.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && player.isLiveEdge()) {
                return true;
            }
            final boolean atStart = keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                    && binding.playbackSeekBar.getProgress()
                    <= binding.playbackSeekBar.getKeyProgressIncrement();
            if ((keyCode == KeyEvent.KEYCODE_DPAD_DOWN || atStart)
                    && binding.screenRotationButton.getVisibility() == View.VISIBLE) {
                return binding.screenRotationButton.requestFocus();
            }
            return false;
        });
        // PulsePlay: round buttons with their own focus ring, without the TV's square box
        FocusOverlayView.drawsOwnFocus(binding.playPauseButton, binding.playPreviousButton,
                binding.playNextButton, binding.seekBackwardButton, binding.seekForwardButton,
                binding.playbackLiveSync);
        binding.seekBackwardButton.setOnClickListener(makeOnClickListener(player::fastRewind));
        binding.seekForwardButton.setOnClickListener(makeOnClickListener(player::fastForward));

        binding.addToPlaylistButton.setOnClickListener(v ->
                getParentActivity().map(FragmentActivity::getSupportFragmentManager)
                        .ifPresent(fragmentManager ->
                                PlaylistDialog.showForPlayQueue(player, fragmentManager)));

        settingsContentObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(final boolean selfChange) {
                setupScreenRotationButton();
            }
        };
        context.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false,
                settingsContentObserver);

        binding.getRoot().addOnLayoutChangeListener(this);

        // fitsSystemWindows only pads the controls by the system bars, but with gesture navigation
        // the system reserves a taller area at the bottom for its gestures. In fullscreen, keep
        // the controls out of that area, otherwise dragging the seekbar triggers system gestures.
        ViewCompat.setOnApplyWindowInsetsListener(binding.playbackControlRoot,
                (view, windowInsets) -> {
                    final WindowInsetsCompat result =
                            ViewCompat.onApplyWindowInsets(view, windowInsets);
                    if (isFullscreen) {
                        // PulsePlay: the camera hole is on one side only (landscape), so the
                        // controls were pushed off the middle of the video, which is centred on
                        // the screen: the same space on both sides keeps them square with it.
                        // No extra room for the system's gesture area at the bottom (it pushed
                        // the panel ~136 px up): the seek bar is at the top of the panel, which
                        // already keeps its own margin from the edge.
                        // Nor at the top and bottom: the bars are hidden in full screen, but with
                        // the "stable" layout Android still reported the status bar's height
                        // (~136 px), so the controls sat lower than on the TV (no status bar).
                        final int side = Math.max(view.getPaddingLeft(), view.getPaddingRight());
                        view.setPadding(side, 0, side, 0);
                    }
                    return result;
                });

        binding.moreOptionsButton.setOnLongClickListener(v -> {
            player.getFragmentListener()
                    .ifPresent(PlayerServiceEventListener::onMoreOptionsLongClicked);
            hideControls(0, 0);
            hideSystemUIIfNeeded();
            return true;
        });
    }

    @Override
    protected void deinitListeners() {
        super.deinitListeners();

        binding.queueButton.setOnClickListener(null);
        binding.segmentsButton.setOnClickListener(null);
        binding.seekBackwardButton.setOnClickListener(null);
        binding.seekForwardButton.setOnClickListener(null);
        binding.addToPlaylistButton.setOnClickListener(null);

        context.getContentResolver().unregisterContentObserver(settingsContentObserver);

        binding.getRoot().removeOnLayoutChangeListener(this);

        ViewCompat.setOnApplyWindowInsetsListener(binding.playbackControlRoot, null);
    }

    @Override
    public void initPlayback() {
        super.initPlayback();

        if (playQueueAdapter != null) {
            playQueueAdapter.dispose();
        }
        playQueueAdapter = new PlayQueueAdapter(context,
                Objects.requireNonNull(player.getPlayQueue()));
        segmentAdapter = new StreamSegmentAdapter(getStreamSegmentListener());

        // Make sure video and text tracks are enabled if the user is in the app, in the case user
        // switched from background player to main player
        player.useVideoAndSubtitles(fragmentIsVisible);
    }

    @Override
    public void removeViewFromParent() {
        // view was added to fragment
        final ViewParent parent = binding.getRoot().getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(binding.getRoot());
        }
    }

    @Override
    public void destroy() {
        super.destroy();
        getParentActivity().ifPresent(FrameRateMatcher::reset);

        // Exit from fullscreen when user closes the player via notification
        if (isFullscreen) {
            toggleFullscreen();
        }
        binding.surfaceView.setPinnedToWindow(false);
        // PulsePlay: the views are kept for the next UI (e.g. the popup): no full-screen look
        // left behind even if toggleFullscreen could not run (no listener or player any more)
        binding.upNextPanel.setVisibility(View.GONE);
        if (panelListener != null) {
            binding.bottomPanel.removeOnLayoutChangeListener(panelListener);
            binding.topControls.removeOnLayoutChangeListener(panelListener);
            panelListener = null;
        }
        upNext = null;
        if (watchedLoad != null) {
            watchedLoad.dispose();
            watchedLoad = null;
        }
        hideEndCountdown();
        endCountdown = null;
        if (qualityPanel != null) {
            qualityPanel.remove();
            qualityPanel = null;
        }
        applyStyle(STYLE_PLAIN);

        removeViewFromParent();
    }

    @Override
    public void destroyPlayer() {
        super.destroyPlayer();

        if (playQueueAdapter != null) {
            playQueueAdapter.unsetSelectedListener();
            playQueueAdapter.dispose();
        }
    }

    @Override
    public void smoothStopForImmediateReusing() {
        super.smoothStopForImmediateReusing();
        // Android TV will handle back button in case controls will be visible
        // (one more additional unneeded click while the player is hidden)
        hideControls(0, 0);
        closeItemsList();
    }

    private void initVideoPlayer() {
        // restore last resize mode
        setResizeMode(PlayerHelper.retrieveResizeModeFromPrefs(player));
        binding.getRoot().setLayoutParams(new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
    }

    @Override
    protected void setupElementsVisibility() {
        super.setupElementsVisibility();
        // VideoPrime: the binding is shared with the popup, which shows this button
        binding.audioOnlyButton.setVisibility(View.GONE);

        closeItemsList();
        showHideKodiButton();
        binding.fullScreenButton.setVisibility(View.GONE);
        setupScreenRotationButton();
        binding.resizeTextView.setVisibility(View.VISIBLE);
        binding.getRoot().findViewById(R.id.metadataView).setVisibility(View.VISIBLE);
        binding.moreOptionsButton.setVisibility(View.VISIBLE);
        binding.topControls.setOrientation(LinearLayout.VERTICAL);
        binding.primaryControls.getLayoutParams().width = MATCH_PARENT;
        binding.secondaryControls.setVisibility(View.INVISIBLE);
        binding.moreOptionsButton.setImageDrawable(AppCompatResources.getDrawable(context,
                R.drawable.ic_expand_more));
        binding.share.setVisibility(View.VISIBLE);
        binding.openInBrowser.setVisibility(View.VISIBLE);
        binding.switchMute.setVisibility(View.VISIBLE);
        binding.playerCloseButton.setVisibility(isFullscreen ? View.GONE : View.VISIBLE);
        // Top controls have a large minHeight which is allows to drag the player
        // down in fullscreen mode (just larger area to make easy to locate by finger)
        binding.topControls.setClickable(true);
        binding.topControls.setFocusable(true);

        binding.metadataView.setVisibility(isFullscreen ? View.VISIBLE : View.GONE);

        // Reset workaround changes from popup player
        binding.audioTrackTextView.setMaxWidth(Integer.MAX_VALUE);
    }

    @Override
    protected void setupElementsSize(final Resources resources) {
        setupElementsSize(
                resources.getDimensionPixelSize(R.dimen.player_main_buttons_min_width),
                resources.getDimensionPixelSize(R.dimen.player_main_top_padding),
                resources.getDimensionPixelSize(R.dimen.player_main_controls_padding),
                resources.getDimensionPixelSize(R.dimen.player_main_buttons_padding)
        );
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Broadcast receiver
    //////////////////////////////////////////////////////////////////////////*/
    //region Broadcast receiver

    @Override
    public void onBroadcastReceived(final Intent intent) {
        super.onBroadcastReceived(intent);
        if (Intent.ACTION_CONFIGURATION_CHANGED.equals(intent.getAction())) {
            // Close it because when changing orientation from portrait
            // (in fullscreen mode) the size of queue layout can be larger than the screen size
            closeItemsList();
        } else if (ACTION_PLAY_PAUSE.equals(intent.getAction())) {
            // Ensure that we have audio-only stream playing when a user
            // started to play from notification's play button from outside of the app
            if (!fragmentIsVisible) {
                onFragmentStopped();
            }
        } else if (VideoDetailFragment.ACTION_VIDEO_FRAGMENT_STOPPED.equals(intent.getAction())) {
            fragmentIsVisible = false;
            onFragmentStopped();
        } else if (VideoDetailFragment.ACTION_VIDEO_FRAGMENT_RESUMED.equals(intent.getAction())) {
            // Restore video source when user returns to the fragment
            fragmentIsVisible = true;
            player.useVideoAndSubtitles(true);

            // When a user returns from background, the system UI will always be shown even if
            // controls are invisible: hide it in that case
            if (!isControlsVisible()) {
                hideSystemUIIfNeeded();
            }
        }
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Fragment binding
    //////////////////////////////////////////////////////////////////////////*/
    //region Fragment binding

    @Override
    public void onFragmentListenerSet() {
        super.onFragmentListenerSet();
        fragmentIsVisible = true;
        // Apply window insets because Android will not do it when orientation changes
        // from landscape to portrait
        if (!isFullscreen) {
            binding.playbackControlRoot.setPadding(0, 0, 0, 0);
        }
        binding.itemsListPanel.setPadding(0, 0, 0, 0);
        player.getFragmentListener().ifPresent(PlayerServiceEventListener::onViewCreated);
    }

    /**
     * VideoPrime: set while the app opens one of its screens or another app on purpose
     * (settings, share, the folder picker...): that is not leaving the app, so the video keeps
     * playing as sound instead of jumping to the popup.
     */
    private static volatile boolean openingAnotherScreen = false;

    public static void setOpeningAnotherScreen(final boolean opening) {
        openingAnotherScreen = opening;
    }

    public static boolean isOpeningAnotherScreen() {
        return openingAnotherScreen;
    }

    /**
     * VideoPrime: the user is leaving the app (home, recent apps): minimize now, while the app
     * is still closing, instead of waiting for it to be stopped, so the popup shows sooner.
     */
    public void onUserLeavingApp() {
        if (fragmentIsVisible) {
            fragmentIsVisible = false;
            onFragmentStopped();
        }
    }

    /**
     * This will be called when a user goes to another app/activity, turns off a screen.
     * We don't want to interrupt playback and don't want to see notification so
     * next lines of code will enable audio-only playback only if needed
     */
    private void onFragmentStopped() {
        PipLog.log("MainPlayerUi.onFragmentStopped pipActive=" + VideoPip.getActive());
        // PulsePlay: a finger held for 2x gets no "lifted" once the page is not seen
        player.releaseFastSpeed();
        final View fastLabel = binding.getRoot().findViewWithTag(FAST_SPEED_LABEL_TAG);
        if (fastLabel != null) {
            fastLabel.setVisibility(View.GONE);
        }
        if (VideoPip.getActive()) {
            // VideoPrime: the picture-in-picture window was closed or the screen turned off: go
            // on as sound (closing the window pauses it, see VideoDetailFragment)
            player.useVideoAndSubtitles(false);
            return;
        }
        if ((player.isPlaying() || player.isLoading()) && DeviceUtils.isTv(context)) {
            // PulsePlay: on the TV there is no listening in the background (nothing to see it
            // with): leaving the app pauses the video
            player.pause();
            getParentActivity().ifPresent(FrameRateMatcher::reset);
            return;
        }
        if (player.isPlaying() || player.isLoading()) {
            switch (getMinimizeOnExitAction(context)) {
                case MINIMIZE_ON_EXIT_MODE_BACKGROUND:
                    player.useVideoAndSubtitles(false);
                    break;
                case MINIMIZE_ON_EXIT_MODE_POPUP:
                    // VideoPrime: the popup is Android's picture-in-picture window, opened by
                    // MainActivity.onUserLeaveHint; when it could not open (turned off for the
                    // app, or another screen of the app), the sound goes on
                    player.useVideoAndSubtitles(false);
                    break;
                case MINIMIZE_ON_EXIT_MODE_NONE: default:
                    player.pause();
                    break;
            }
        }
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Playback states
    //////////////////////////////////////////////////////////////////////////*/
    //region Playback states

    @Override
    public void onUpdateProgress(final int currentProgress,
                                 final int duration,
                                 final int bufferPercent) {
        super.onUpdateProgress(currentProgress, duration, bufferPercent);

        if (areSegmentsVisible) {
            segmentAdapter.selectSegmentAt(getNearestStreamSegmentPosition(currentProgress));
        }
        if (isQueueVisible) {
            updateQueueTime(currentProgress);
        }
    }

    @Override
    public void onPlaying() {
        super.onPlaying();
        hideEndCountdown();
        openPendingFullscreen();
        checkLandscape();
        updatePictureInPicture();
        // VideoPrime: "popup" was chosen for this video: into the picture-in-picture window
        getParentActivity().ifPresent(activity -> {
            final Fragment detail = activity.getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            if (detail instanceof VideoDetailFragment) {
                ((VideoDetailFragment) detail).enterPictureInPictureIfRequested();
            }
        });
    }

    @Override
    public void onPaused() {
        super.onPaused();
        updatePictureInPicture();
    }

    /**
     * VideoPrime: the play/pause button of Android's picture-in-picture window, and whether
     * leaving the app opens it by itself (Android 12+).
     */
    private void updatePictureInPicture() {
        if (VideoPip.getActive()) {
            getParentActivity().ifPresent(activity -> VideoPip.update(activity, player));
            return;
        }
        getParentActivity().ifPresent(activity -> {
            final Fragment detail = activity.getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            if (detail instanceof VideoDetailFragment) {
                ((VideoDetailFragment) detail).armPictureInPicture();
            }
        });
    }

    @Override
    public void onCompleted() {
        super.onCompleted();
        closeQualityPanelNow(); // before the count: both block the controls' focus
        // PulsePlay: with "play next automatically" on, the next suggestion starts after a short
        // count; the full screen stays (on the TV the video goes on as on YouTube)
        if (PlayerHelper.isAutoQueueEnabled(context) && player.getRepeatMode()
                == com.google.android.exoplayer2.Player.REPEAT_MODE_OFF) {
            if (endCountdown == null) {
                endCountdown = new PlayerEndCountdown(player, binding.getRoot());
            }
            if (endCountdown.show()) {
                return;
            }
        }
        if (isFullscreen) {
            toggleFullscreen();
        }
    }

    private void hideEndCountdown() {
        if (endCountdown != null) {
            endCountdown.hide();
        }
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Controls showing / hiding
    //////////////////////////////////////////////////////////////////////////*/
    //region Controls showing / hiding

    @Override
    protected void showOrHideButtons() {
        super.showOrHideButtons();
        @Nullable final PlayQueue playQueue = player.getPlayQueue();
        if (playQueue == null) {
            return;
        }

        final boolean showQueue = !playQueue.getStreams().isEmpty();
        final boolean showSegment = !player.getCurrentStreamInfo()
                .map(StreamInfo::getStreamSegments)
                .map(List::isEmpty)
                .orElse(/*no stream info=*/true);

        binding.queueButton.setVisibility(showQueue ? View.VISIBLE : View.GONE);
        binding.queueButton.setAlpha(showQueue ? 1.0f : 0.0f);
        binding.segmentsButton.setVisibility(showSegment ? View.VISIBLE : View.GONE);
        binding.segmentsButton.setAlpha(showSegment ? 1.0f : 0.0f);
    }

    @Override
    public void showSystemUIPartially() {
        if (isFullscreen) {
            getParentActivity().ifPresent(activity -> {
                // PulsePlay: in full screen the system bars stay hidden while the controls show
                // (as the big video apps do; a swipe from the edge still brings them). When they
                // came in (the status bar, and also the navigation buttons) the page holding the
                // player was moved by them and the video jumped ~24 px down and back up when the
                // controls went (measured frame by frame on the user's recordings). In split
                // screen the bars are shown as before.
                if (!DeviceUtils.isInMultiWindow(activity)) {
                    return;
                }
                final Window window = activity.getWindow();
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
                final int visibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                window.getDecorView().setSystemUiVisibility(visibility);
                window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            });
        }
    }

    @Override
    public void hideSystemUIIfNeeded() {
        player.getFragmentListener().ifPresent(PlayerServiceEventListener::hideSystemUiIfNeeded);
    }

    /**
     * Calculate the maximum allowed height for the {@link R.id.endScreen}
     * to prevent it from enlarging the player.
     * <p>
     * The calculating follows these rules:
     * <ul>
     * <li>
     *     Show at least stream title and content creator on TVs and tablets when in landscape
     *     (always the case for TVs) and not in fullscreen mode. This requires to have at least
     *     {@link #DETAIL_ROOT_MINIMUM_HEIGHT} free space for {@link R.id.detail_root} and
     *     additional space for the stream title text size ({@link R.id.detail_title_root_layout}).
     *     The text size is {@link #DETAIL_TITLE_TEXT_SIZE_TABLET} on tablets and
     *     {@link #DETAIL_TITLE_TEXT_SIZE_TV} on TVs, see {@link R.id.titleTextView}.
     * </li>
     * <li>
     *     Otherwise, the max thumbnail height is the screen height.
     * </li>
     * </ul>
     *
     * @param bitmap the bitmap that needs to be resized to fit the end screen
     * @return the maximum height for the end screen thumbnail
     */
    @Override
    protected float calculateMaxEndScreenThumbnailHeight(@NonNull final Bitmap bitmap) {
        final int screenHeight = context.getResources().getDisplayMetrics().heightPixels;

        if (DeviceUtils.isTv(context) && !isFullscreen()) {
            final int videoInfoHeight = DeviceUtils.dpToPx(DETAIL_ROOT_MINIMUM_HEIGHT, context)
                    + DeviceUtils.spToPx(DETAIL_TITLE_TEXT_SIZE_TV, context);
            return Math.min(bitmap.getHeight(), screenHeight - videoInfoHeight);
        } else if (DeviceUtils.isTablet(context) && isLandscape() && !isFullscreen()) {
            final int videoInfoHeight = DeviceUtils.dpToPx(DETAIL_ROOT_MINIMUM_HEIGHT, context)
                    + DeviceUtils.spToPx(DETAIL_TITLE_TEXT_SIZE_TABLET, context);
            return Math.min(bitmap.getHeight(), screenHeight - videoInfoHeight);
        } else { // fullscreen player: max height is the device height
            return Math.min(bitmap.getHeight(), screenHeight);
        }
    }

    private void showHideKodiButton() {
        // show kodi button if it supports the current service and it is enabled in settings
        @Nullable final PlayQueue playQueue = player.getPlayQueue();
        binding.playWithKodi.setVisibility(playQueue != null && playQueue.getItem() != null
                && KoreUtils.shouldShowPlayWithKodi(context, playQueue.getItem().getServiceId())
                ? View.VISIBLE : View.GONE);
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Captions (text tracks)
    //////////////////////////////////////////////////////////////////////////*/
    //region Captions (text tracks)

    @Override
    protected void setupSubtitleView(final float captionScale) {
        binding.subtitleView.setFractionalTextSize(
                SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * captionScale);
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Gestures
    //////////////////////////////////////////////////////////////////////////*/
    //region Gestures

    @SuppressWarnings("checkstyle:ParameterNumber")
    @Override
    public void onLayoutChange(final View view, final int l, final int t, final int r, final int b,
                               final int ol, final int ot, final int or, final int ob) {
        if (l != ol || t != ot || r != or || b != ob) {
            if (isFullscreen) {
                // PulsePlay: where the player is when it moves in full screen (the video still
                // jumped a little when the controls showed on a new phone): shared with the
                // window log
                final WindowInsetsCompat insets =
                        ViewCompat.getRootWindowInsets(view);
                PipLog.log("fullscreen player moved " + ol + "," + ot + "," + or + "," + ob
                        + " -> " + l + "," + t + "," + r + "," + b
                        + " controls=" + isControlsVisible()
                        + (insets == null ? "" : " bars=" + insets.getInsets(
                                WindowInsetsCompat.Type.systemBars())
                                + " cutout=" + insets.getInsets(
                                WindowInsetsCompat.Type.displayCutout())));
            }
            // Use a smaller value to be consistent across screen orientations, and to make usage
            // easier. Multiply by 3/4 to ensure the user does not need to move the finger up to the
            // screen border, in order to reach the maximum volume/brightness.
            final int width = r - l;
            final int height = b - t;
            final int min = Math.min(width, height);
            final int maxGestureLength = (int) (min * 0.75);

            if (DEBUG) {
                Log.d(TAG, "maxGestureLength = " + maxGestureLength);
            }

            binding.volumeProgressBar.setMax(maxGestureLength);
            binding.brightnessProgressBar.setMax(maxGestureLength);

            setInitialGestureValues();
            binding.itemsListPanel.getLayoutParams().height =
                    height - binding.itemsListPanel.getTop();
        }
    }

    private void setInitialGestureValues() {
        if (player.getAudioReactor() != null) {
            final float currentVolumeNormalized = (float) player.getAudioReactor().getVolume()
                    / player.getAudioReactor().getMaxVolume();
            binding.volumeProgressBar.setProgress(
                    (int) (binding.volumeProgressBar.getMax() * currentVolumeNormalized));
        }
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Play queue, segments and streams
    //////////////////////////////////////////////////////////////////////////*/
    //region Play queue, segments and streams

    @Override
    public void onMetadataChanged(@NonNull final StreamInfo info) {
        super.onMetadataChanged(info);
        hideEndCountdown();
        if (qualityPanel != null && qualityPanel.isShowing()
                && !info.getUrl().equals(qualityPanelUrl)) {
            closeQualityPanelNow(); // another video: its list of qualities is another
        }
        showHideKodiButton();
        // PulsePlay: which suggestions were already watched, read now (off the main thread) so
        // that "Up next" and the count at the end leave them out
        WatchedUrls.markWatched(info.getUrl());
        if (watchedLoad != null) {
            watchedLoad.dispose();
            watchedLoad = null;
        }
        if (WatchedUrls.cached(info) == null) {
            watchedLoad = WatchedUrls.load(context, info, watched -> {
                if (upNext != null && isFullscreen) {
                    binding.upNextPanel.setVisibility(upNext.refresh() ? View.VISIBLE : View.GONE);
                }
                return Unit.INSTANCE;
            });
        }
        updateFullscreenExtras();
        if (areSegmentsVisible) {
            if (segmentAdapter.setItems(info)) {
                final int adapterPosition = getNearestStreamSegmentPosition(
                        player.getExoPlayer().getCurrentPosition());
                segmentAdapter.selectSegmentAt(adapterPosition);
                binding.itemsList.scrollToPosition(adapterPosition);
            } else {
                closeItemsList();
            }
        }
    }

    @Override
    public void onPlayQueueEdited() {
        super.onPlayQueueEdited();
        showOrHideButtons();
        updateFullscreenExtras();
    }

    private void onQueueClicked() {
        isQueueVisible = true;

        hideSystemUIIfNeeded();
        buildQueue();

        binding.itemsListHeaderTitle.setVisibility(View.GONE);
        binding.itemsListHeaderDuration.setVisibility(View.VISIBLE);
        binding.shuffleButton.setVisibility(View.VISIBLE);
        binding.repeatButton.setVisibility(View.VISIBLE);
        binding.addToPlaylistButton.setVisibility(View.VISIBLE);

        hideControls(0, 0);
        binding.itemsListPanel.requestFocus();
        animate(binding.itemsListPanel, true, DEFAULT_CONTROLS_DURATION,
                AnimationType.SLIDE_AND_ALPHA);

        @Nullable final PlayQueue playQueue = player.getPlayQueue();
        if (playQueue != null) {
            binding.itemsList.scrollToPosition(playQueue.getIndex());
        }

        updateQueueTime((int) player.getExoPlayer().getCurrentPosition());
    }

    private void buildQueue() {
        binding.itemsList.setAdapter(playQueueAdapter);
        binding.itemsList.setClickable(true);
        binding.itemsList.setLongClickable(true);

        binding.itemsList.clearOnScrollListeners();
        binding.itemsList.addOnScrollListener(getQueueScrollListener());

        itemTouchHelper = new ItemTouchHelper(getItemTouchCallback());
        itemTouchHelper.attachToRecyclerView(binding.itemsList);

        playQueueAdapter.setSelectedListener(getOnSelectedListener());

        binding.itemsListClose.setOnClickListener(view -> closeItemsList());
    }

    private void onSegmentsClicked() {
        areSegmentsVisible = true;

        hideSystemUIIfNeeded();
        buildSegments();

        binding.itemsListHeaderTitle.setVisibility(View.VISIBLE);
        binding.itemsListHeaderDuration.setVisibility(View.GONE);
        binding.shuffleButton.setVisibility(View.GONE);
        binding.repeatButton.setVisibility(View.GONE);
        binding.addToPlaylistButton.setVisibility(View.GONE);

        hideControls(0, 0);
        binding.itemsListPanel.requestFocus();
        animate(binding.itemsListPanel, true, DEFAULT_CONTROLS_DURATION,
                AnimationType.SLIDE_AND_ALPHA);

        final int adapterPosition = getNearestStreamSegmentPosition(
                player.getExoPlayer().getCurrentPosition());
        segmentAdapter.selectSegmentAt(adapterPosition);
        binding.itemsList.scrollToPosition(adapterPosition);
    }

    private void buildSegments() {
        binding.itemsList.setAdapter(segmentAdapter);
        binding.itemsList.setClickable(true);
        binding.itemsList.setLongClickable(true);

        binding.itemsList.clearOnScrollListeners();
        if (itemTouchHelper != null) {
            itemTouchHelper.attachToRecyclerView(null);
        }

        player.getCurrentStreamInfo().ifPresent(segmentAdapter::setItems);

        binding.shuffleButton.setVisibility(View.GONE);
        binding.repeatButton.setVisibility(View.GONE);
        binding.addToPlaylistButton.setVisibility(View.GONE);
        binding.itemsListClose.setOnClickListener(view -> closeItemsList());
    }

    public void closeItemsList() {
        if (isQueueVisible || areSegmentsVisible) {
            isQueueVisible = false;
            areSegmentsVisible = false;

            if (itemTouchHelper != null) {
                itemTouchHelper.attachToRecyclerView(null);
            }

            animate(binding.itemsListPanel, false, DEFAULT_CONTROLS_DURATION,
                    AnimationType.SLIDE_AND_ALPHA, 0, () ->
                        // Even when queueLayout is GONE it receives touch events
                        // and ruins normal behavior of the app. This line fixes it
                        binding.itemsListPanel.setTranslationY(
                                -binding.itemsListPanel.getHeight() * 5.0f));

            // clear focus, otherwise a white rectangle remains on top of the player
            binding.itemsListClose.clearFocus();
            binding.playPauseButton.requestFocus();
        }
    }

    private OnScrollBelowItemsListener getQueueScrollListener() {
        return new OnScrollBelowItemsListener() {
            @Override
            public void onScrolledDown(final RecyclerView recyclerView) {
                @Nullable final PlayQueue playQueue = player.getPlayQueue();
                if (playQueue != null && !playQueue.isComplete()) {
                    playQueue.fetch();
                } else if (binding != null) {
                    binding.itemsList.clearOnScrollListeners();
                }
            }
        };
    }

    private StreamSegmentAdapter.StreamSegmentListener getStreamSegmentListener() {
        return new StreamSegmentAdapter.StreamSegmentListener() {
            @Override
            public void onItemClick(@NonNull final StreamSegmentItem item, final int seconds) {
                segmentAdapter.selectSegment(item);
                player.seekTo(seconds * 1000L);
                player.triggerProgressUpdate();
            }

            @Override
            public void onItemLongClick(@NonNull final StreamSegmentItem item, final int seconds) {
                @Nullable final MediaItemTag currentMetadata = player.getCurrentMetadata();
                if (currentMetadata == null
                        || currentMetadata.getServiceId() != YouTube.getServiceId()) {
                    return;
                }

                final PlayQueueItem currentItem = player.getCurrentItem();
                if (currentItem != null) {
                    String videoUrl = player.getVideoUrl();
                    videoUrl += ("&t=" + seconds);
                    ShareUtils.shareText(context, currentItem.getTitle(),
                            videoUrl, currentItem.getThumbnails());
                }
            }
        };
    }

    private int getNearestStreamSegmentPosition(final long playbackPosition) {
        final List<StreamSegment> segments = player.getCurrentStreamInfo()
                .map(StreamInfo::getStreamSegments)
                .orElse(Collections.emptyList());

        int nearestPosition = 0;
        for (final var segment : segments) {
            if (segment.getStartTimeSeconds() * 1000L > playbackPosition) {
                break;
            }
            nearestPosition++;
        }
        return Math.max(0, nearestPosition - 1);
    }

    private ItemTouchHelper.SimpleCallback getItemTouchCallback() {
        return new PlayQueueItemTouchCallback() {
            @Override
            public void onMove(final int sourceIndex, final int targetIndex) {
                @Nullable final PlayQueue playQueue = player.getPlayQueue();
                if (playQueue != null) {
                    playQueue.move(sourceIndex, targetIndex);
                }
            }

            @Override
            public void onSwiped(final int index) {
                @Nullable final PlayQueue playQueue = player.getPlayQueue();
                if (playQueue != null && index != -1) {
                    playQueue.remove(index);
                }
            }
        };
    }

    private PlayQueueItemBuilder.OnSelectedListener getOnSelectedListener() {
        return new PlayQueueItemBuilder.OnSelectedListener() {
            @Override
            public void selected(final PlayQueueItem item, final View view) {
                player.selectQueueItem(item);
            }

            @Override
            public void held(final PlayQueueItem item, final View view) {
                @Nullable final PlayQueue playQueue = player.getPlayQueue();
                @Nullable final AppCompatActivity parentActivity = getParentActivity().orElse(null);
                if (playQueue != null && parentActivity != null && playQueue.indexOf(item) != -1) {
                    openPopupMenu(player.getPlayQueue(), item, view, true,
                            parentActivity.getSupportFragmentManager(), context);
                }
            }

            @Override
            public void onStartDrag(final PlayQueueItemHolder viewHolder) {
                if (itemTouchHelper != null) {
                    itemTouchHelper.startDrag(viewHolder);
                }
            }
        };
    }

    private void updateQueueTime(final int currentTime) {
        @Nullable final PlayQueue playQueue = player.getPlayQueue();
        if (playQueue == null) {
            return;
        }

        final int currentStream = playQueue.getIndex();
        final List<PlayQueueItem> streams = playQueue.getStreams();

        final long before = streams.subList(0, currentStream).stream()
                .collect(Collectors.summingLong(PlayQueueItem::getDuration)) * 1000;

        final long after = streams.subList(currentStream, streams.size()).stream()
                .collect(Collectors.summingLong(PlayQueueItem::getDuration)) * 1000;

        binding.itemsListHeaderDuration.setText(
                String.format("%s/%s",
                        getTimeString(currentTime + before),
                        getTimeString(before + after)
                ));
    }

    @Override
    protected boolean isAnyListViewOpen() {
        return isQueueVisible || areSegmentsVisible;
    }

    @Override
    public boolean isFullscreen() {
        return isFullscreen;
    }

    public boolean isVerticalVideo() {
        return isVerticalVideo;
    }

    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Click listeners
    //////////////////////////////////////////////////////////////////////////*/
    //region Click listeners

    @Override
    protected void onPlaybackSpeedClicked() {
        // VideoPrime: the speeds as chips in a sheet (the old dialog is behind "More options")
        getParentActivity().ifPresent(activity ->
                SpeedSheet.show(activity, player.getPlaybackSpeed(),
                        player.getPlaybackPitch(), player.getPlaybackSkipSilence(),
                        player::setPlaybackParameters));
    }

    @Override
    protected void onQualityClicked() {
        // PulsePlay: "Automatic" first and one line per resolution, in a panel over the player
        final List<VideoStream> streams = Optional.ofNullable(player.getCurrentMetadata())
                .flatMap(MediaItemTag::getMaybeQuality)
                .map(MediaItemTag.Quality::getSortedVideoStreams)
                .orElse(null);
        if (streams == null || streams.isEmpty()) {
            super.onQualityClicked();
            return;
        }
        if (qualityPanel == null) {
            qualityPanel = new QualityPanel(binding.getRoot());
        }
        qualityPanelUrl = player.getCurrentStreamInfo().map(StreamInfo::getUrl).orElse(null);
        qualityPanel.show(streams, player.getPlaybackQuality(),
                player.getPlaybackQuality() == null ? player.getPlayingResolution() : null,
                quality -> {
                    player.setPlaybackQuality(quality);
                    updateQualityText();
                });
    }

    /**
     * PulsePlay: Back first closes the quality panel.
     *
     * @return whether the panel was open
     */
    public boolean closeQualityPanel() {
        return qualityPanel != null && qualityPanel.dismiss();
    }

    /** PulsePlay: takes the quality panel away at once (floating window, end, another video). */
    public void closeQualityPanelNow() {
        if (qualityPanel != null) {
            qualityPanel.remove();
        }
    }

    @Override
    public boolean onKeyDown(final int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_SPACE && isFullscreen) {
            player.playPause();
            if (player.isPlaying()) {
                hideControls(0, 0);
            }
            return true;
        }
        return super.onKeyDown(keyCode);
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Video size, orientation, fullscreen
    //////////////////////////////////////////////////////////////////////////*/
    //region Video size, orientation, fullscreen

    private void setupScreenRotationButton() {
        // PulsePlay: always there (NewPipe showed it only with auto-rotate off: with it on, the
        // only way in and out of full screen was turning the phone)
        binding.screenRotationButton.setVisibility(View.VISIBLE);
        // PulsePlay: "down" from the big buttons lands on it, only while it is there
        final int down = binding.screenRotationButton.getVisibility() == View.VISIBLE
                ? R.id.screenRotationButton : View.NO_ID;
        for (final View big : new View[]{binding.playPauseButton, binding.playPreviousButton,
                binding.playNextButton, binding.seekBackwardButton, binding.seekForwardButton}) {
            big.setNextFocusDownId(down);
        }
        binding.screenRotationButton.setImageDrawable(AppCompatResources.getDrawable(context,
                isFullscreen ? R.drawable.ic_fullscreen_exit
                        : R.drawable.ic_fullscreen));
    }

    @Override
    public void onVideoSizeChanged(@NonNull final VideoSize videoSize) {
        super.onVideoSizeChanged(videoSize);
        isVerticalVideo = videoSize.width < videoSize.height;
        // PulsePlay: on the TV, the screen's refresh rate follows the video's (no judder)
        final Format format = player.getExoPlayer() == null ? null
                : player.getExoPlayer().getVideoFormat();
        if (format != null && format.frameRate != Format.NO_VALUE) {
            getParentActivity().ifPresent(a -> FrameRateMatcher.match(a, format.frameRate));
        }

        if (globalScreenOrientationLocked(context)
                && isFullscreen
                && isLandscape() == isVerticalVideo
                && !DeviceUtils.isTv(context)
                && !DeviceUtils.isTablet(context)) {
            // set correct orientation
            player.getFragmentListener().ifPresent(
                    PlayerServiceEventListener::onScreenRotationButtonClicked);
        }

        setupScreenRotationButton();
    }

    public void toggleFullscreen() {
        if (DEBUG) {
            Log.d(TAG, "toggleFullscreen() called");
        }
        final PlayerServiceEventListener fragmentListener = player.getFragmentListener()
                .orElse(null);
        if (fragmentListener == null || player.exoPlayerIsNull()) {
            return;
        }

        isFullscreen = !isFullscreen;
        if (isFullscreen) {
            // Android needs tens milliseconds to send new insets but a user is able to see
            // how controls changes it's position from `0` to `nav bar height` padding.
            // So just hide the controls to hide this visual inconsistency
            hideControls(0, 0);
            // PulsePlay: the same space on both sides even if the insets did not change
            ViewCompat.requestApplyInsets(binding.playbackControlRoot);
        } else {
            // Apply window insets because Android will not do it when orientation changes
            // from landscape to portrait (open vertical video to reproduce)
            binding.playbackControlRoot.setPadding(0, 0, 0, 0);
        }
        binding.surfaceView.setPinnedToWindow(isFullscreen);
        fragmentListener.onFullscreenStateChanged(isFullscreen);

        binding.metadataView.setVisibility(isFullscreen ? View.VISIBLE : View.GONE);
        binding.playerCloseButton.setVisibility(isFullscreen ? View.GONE : View.VISIBLE);
        setupScreenRotationButton();
        updateFullscreenExtras();
    }

    /**
     * PulsePlay: design B ("glass neon") everywhere the video plays: the seek bar in a glass
     * panel, a glowing violet play button with -10 s / +10 s beside it; in full screen also the
     * title in a glass pill, bigger buttons and the "Up next" row. {@link #STYLE_PLAIN} puts
     * back NewPipe's look for a UI that reuses these views (the popup).
     *
     * @param style {@link #STYLE_PLAIN}, {@link #STYLE_COMPACT} or {@link #STYLE_FULL}
     */
    private int appliedStyle = -1;
    private int appliedStyleHeightDp = -1;

    private void applyStyle(final int style) {
        final boolean full = style == STYLE_FULL;
        final boolean glass = style != STYLE_PLAIN;
        // PulsePlay: sizes follow the height of the screen: a turned phone (low), a TV or tablet
        // (medium) and big screens; the buttons never cover the seek bar or "Up next"
        final int heightDp = context.getResources().getConfiguration().screenHeightDp;
        // asked on every change of video, queue or full screen: the same look is not applied
        // again (some twenty views measured and laid out anew each time while a video starts)
        if (style == appliedStyle && heightDp == appliedStyleHeightDp) {
            return;
        }
        appliedStyle = style;
        appliedStyleHeightDp = heightDp;
        final boolean low = heightDp < 480;
        final boolean big = heightDp >= 800;

        final int sideMargin =
                DeviceUtils.dpToPx(full ? (low ? 16 : 28) : (glass ? 8 : 0), context);
        final int bottomMargin =
                DeviceUtils.dpToPx(full ? (low ? 10 : 20) : (glass ? 6 : 0), context);
        final ViewGroup.MarginLayoutParams panel =
                (ViewGroup.MarginLayoutParams) binding.bottomPanel.getLayoutParams();
        panel.setMargins(sideMargin, 0, sideMargin, bottomMargin);
        binding.bottomPanel.setLayoutParams(panel);
        binding.bottomPanel.setBackgroundResource(glass ? R.drawable.pulseplay_glass_panel : 0);
        final int panelPad = DeviceUtils.dpToPx(full ? 8 : (glass ? 2 : 0), context);
        binding.bottomPanel.setPadding(panelPad, panelPad, panelPad, 0);

        binding.metadataView.setBackgroundResource(full ? R.drawable.pulseplay_glass_pill : 0);
        // the whole title in full screen (up to three lines, no scrolling marquee that starts
        // halfway)
        // and a row tall enough for the channel line under it
        final View titleRow = (View) binding.metadataView.getParent();
        final ViewGroup.LayoutParams titleRowParams = titleRow.getLayoutParams();
        titleRowParams.height = full
                ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
        titleRow.setLayoutParams(titleRowParams);
        binding.titleTextView.setSingleLine(!full);
        if (full) {
            // (3 lines: with the audio language moved to the "more options" row the card is
            // wider too, so even long titles are seen whole)
            binding.titleTextView.setMaxLines(3);
            binding.titleTextView.setEllipsize(TextUtils.TruncateAt.END);
        } else {
            binding.titleTextView.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        }
        // PulsePlay: in full screen the title card takes the whole row (it was half of it, the
        // other half kept for the audio track button, which now only takes what it needs)
        if (titleRow instanceof ViewGroup && ((ViewGroup) titleRow).getChildCount() > 1) {
            final View audioSlot = ((ViewGroup) titleRow).getChildAt(1);
            final LinearLayout.LayoutParams meta =
                    (LinearLayout.LayoutParams) binding.metadataView.getLayoutParams();
            meta.width = full ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
            meta.weight = 1;
            binding.metadataView.setLayoutParams(meta);
            if (audioSlot.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                final LinearLayout.LayoutParams slot =
                        (LinearLayout.LayoutParams) audioSlot.getLayoutParams();
                slot.weight = full ? 0 : 1;
                audioSlot.setLayoutParams(slot);
            }
        }
        final int pillH = full ? DeviceUtils.dpToPx(18, context) : 0;
        final int pillV = full ? DeviceUtils.dpToPx(6, context) : 0;
        binding.metadataView.setPadding(pillH, pillV, pillH, pillV);

        final int playDp = full ? (low ? 64 : (big ? 96 : 84)) : (glass ? 64 : 60);
        final int playSize = DeviceUtils.dpToPx(playDp, context);
        final ViewGroup.LayoutParams play = binding.playPauseButton.getLayoutParams();
        play.width = playSize;
        play.height = playSize;
        binding.playPauseButton.setLayoutParams(play);
        binding.playPauseButton.setBackgroundResource(glass
                ? R.drawable.pulseplay_play_glow : R.drawable.videoprime_player_circle);
        final int playPad = DeviceUtils.dpToPx(
                full ? (low ? 17 : (big ? 26 : 22)) : (glass ? 17 : 12),
                context);
        binding.playPauseButton.setPadding(playPad, playPad, playPad, playPad);

        // the row of round buttons: wider gaps in full screen, tighter on a narrow phone
        final int gap = DeviceUtils.dpToPx(
                full ? (low ? 16 : (big ? 24 : 20)) : (glass ? 12 : 20), context);
        final int seekSize = DeviceUtils.dpToPx(full ? (low ? 48 : (big ? 64 : 56)) : 44, context);
        final int seekPad = DeviceUtils.dpToPx(full ? (low ? 12 : (big ? 16 : 14)) : 10, context);
        for (final View seek : new View[]{binding.seekBackwardButton,
                binding.seekForwardButton}) {
            final ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) seek.getLayoutParams();
            lp.width = seekSize;
            lp.height = seekSize;
            lp.setMarginStart(seek == binding.seekForwardButton ? gap : 0);
            lp.setMarginEnd(seek == binding.seekBackwardButton ? gap : 0);
            seek.setLayoutParams(lp);
            seek.setPadding(seekPad, seekPad, seekPad, seekPad);
            seek.setVisibility(glass ? View.VISIBLE : View.GONE);
        }
        seekButtonsInUse = glass;
        final ViewGroup.MarginLayoutParams prev =
                (ViewGroup.MarginLayoutParams) binding.playPreviousButton.getLayoutParams();
        prev.setMarginEnd(gap);
        binding.playPreviousButton.setLayoutParams(prev);
        final ViewGroup.MarginLayoutParams next =
                (ViewGroup.MarginLayoutParams) binding.playNextButton.getLayoutParams();
        next.setMarginStart(gap);
        binding.playNextButton.setLayoutParams(next);

        if (upNext != null) {
            upNext.setCompact(low);
        }
        // the round buttons are centred in the room the bottom panel leaves, not over it
        centerAbovePanel = full;
        updateCenterOffset();
    }

    /** PulsePlay: whether the round buttons keep clear of the bottom panel (full screen). */
    private boolean centerAbovePanel = false;
    /** PulsePlay: follows the bottom panel's size; removed in destroy (the views outlive us). */
    @Nullable
    private View.OnLayoutChangeListener panelListener;

    private void updateCenterOffset() {
        // between the title row at the top and the glass panel at the bottom (both live in
        // playbackWindowRoot, which fills the same box as centerControls)
        final int top = centerAbovePanel ? binding.topControls.getBottom() : 0;
        final ViewGroup.LayoutParams panelParams = binding.bottomPanel.getLayoutParams();
        final int panelMargin = panelParams instanceof ViewGroup.MarginLayoutParams
                ? ((ViewGroup.MarginLayoutParams) panelParams).bottomMargin : 0;
        final int bottom = centerAbovePanel
                ? binding.bottomPanel.getHeight() + panelMargin
                : 0;
        // PulsePlay: moved, not padded. The padding plus the buttons asked for more height than
        // a phone in landscape has, and the player's box (in a wrap_content parent) grew with
        // it: 1280 → 1552 px whenever the controls showed, so the video went ~136 px down and
        // the bottom of the controls off the screen (the user's log). A translation takes no room.
        if (binding.centerControls.getPaddingTop() != 0
                || binding.centerControls.getPaddingBottom() != 0) {
            binding.centerControls.setPadding(0, 0, 0, 0);
        }
        final float shift = (top - bottom) / 2f;
        if (binding.centerControls.getTranslationY() != shift) {
            binding.centerControls.setTranslationY(shift);
        }
    }

    /**
     * PulsePlay: design B on every video player (compact on the page, full in full screen);
     * in full screen (TV, tablet or turned phone) also the "Up next" row under the seek bar.
     */
    private void updateFullscreenExtras() {
        applyStyle(isFullscreen ? STYLE_FULL : STYLE_COMPACT);
        if (!isFullscreen) {
            binding.upNextPanel.setVisibility(View.GONE);
            return;
        }
        if (upNext == null) {
            upNext = new PlayerUpNext(player, binding.upNextList);
            upNext.setCompact(context.getResources().getConfiguration().screenHeightDp < 480);
            // the panel grows or shrinks (e.g. "Up next" appears): keep the buttons above it
            if (panelListener == null) {
                panelListener = (v, l, t, r, b, ol, ot, or, ob) ->
                        v.post(this::updateCenterOffset);
                binding.bottomPanel.addOnLayoutChangeListener(panelListener);
                binding.topControls.addOnLayoutChangeListener(panelListener);
            }
        }
        // PulsePlay: on a phone turned sideways (short screen) there is no room for the title,
        // the round buttons and the "Up next" row together (they touched), so it goes as in
        // YouTube: title, buttons and the seek bar only. Tablets and TVs keep the row.
        final boolean room = context.getResources().getConfiguration().screenHeightDp >= 480;
        binding.upNextPanel.setVisibility(room && upNext.refresh() ? View.VISIBLE : View.GONE);
    }

    public void checkLandscape() {
        // check if landscape is correct
        final boolean videoInLandscapeButNotInFullscreen = isLandscape()
                && !isFullscreen
                && !player.isAudioOnly();
        final boolean notPaused = player.getCurrentState() != STATE_COMPLETED
                && player.getCurrentState() != STATE_PAUSED;

        if (videoInLandscapeButNotInFullscreen
                && notPaused
                && !DeviceUtils.isTablet(context)) {
            toggleFullscreen();
        }
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Getters
    //////////////////////////////////////////////////////////////////////////*/
    //region Getters

    private Optional<Context> getParentContext() {
        return Optional.ofNullable(binding.getRoot().getParent())
                .filter(ViewGroup.class::isInstance)
                .map(parent -> ((ViewGroup) parent).getContext());
    }

    public Optional<AppCompatActivity> getParentActivity() {
        return getParentContext()
                .filter(AppCompatActivity.class::isInstance)
                .map(AppCompatActivity.class::cast);
    }

    public boolean isLandscape() {
        // DisplayMetrics from activity context knows about MultiWindow feature
        // while DisplayMetrics from app context doesn't
        return DeviceUtils.isLandscape(getParentContext().orElse(player.getService()));
    }
    //endregion
}
