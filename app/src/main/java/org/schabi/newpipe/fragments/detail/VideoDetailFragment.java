package org.schabi.newpipe.fragments.detail;

import static android.text.TextUtils.isEmpty;
import static org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.COMMENTS;
import static org.schabi.newpipe.extractor.stream.StreamExtractor.NO_AGE_LIMIT;
import static org.schabi.newpipe.ktx.ViewUtils.animate;
import static org.schabi.newpipe.ktx.ViewUtils.animateRotation;
import static org.schabi.newpipe.player.helper.PlayerHelper.globalScreenOrientationLocked;
import static org.schabi.newpipe.player.helper.PlayerHelper.isClearingQueueConfirmationRequired;
import static org.schabi.newpipe.util.DependentPreferenceHelper.getResumePlaybackEnabled;
import static org.schabi.newpipe.util.ExtractorHelper.showMetaInfoInTextView;
import static org.schabi.newpipe.util.ListHelper.getUrlAndNonTorrentStreams;
import static org.schabi.newpipe.util.NavigationHelper.openPlayQueue;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import android.widget.Toast;

import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.Toolbar;
import androidx.compose.ui.platform.AbstractComposeView;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;

import com.evernote.android.state.State;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.tabs.TabLayout;

import org.schabi.newpipe.videoprime.PipLog;
import org.schabi.newpipe.App;
import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;
import org.schabi.newpipe.database.stream.model.StreamEntity;
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding;
import org.schabi.newpipe.download.DownloadDialog;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.error.ReCaptchaActivity;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.LiveStreamNotStartedException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.Stream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.fragments.BackPressable;
import org.schabi.newpipe.fragments.BaseStateFragment;
import org.schabi.newpipe.fragments.EmptyFragment;
import org.schabi.newpipe.fragments.MainFragment;
import org.schabi.newpipe.fragments.list.comments.CommentsFragment;
import org.schabi.newpipe.fragments.list.videos.RelatedItemsFragment;
import org.schabi.newpipe.ktx.AnimationType;
import org.schabi.newpipe.local.dialog.PlaylistDialog;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.local.playlist.LocalPlaylistFragment;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.PlayerIntentType;
import org.schabi.newpipe.player.PlayerService;
import org.schabi.newpipe.player.PlayerType;
import org.schabi.newpipe.player.event.OnKeyDownListener;
import org.schabi.newpipe.player.event.PlayerServiceExtendedEventListener;
import org.schabi.newpipe.player.gesture.CustomBottomSheetBehavior;
import org.schabi.newpipe.player.helper.PlayerHelper;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;
import org.schabi.newpipe.player.playqueue.SinglePlayQueue;
import org.schabi.newpipe.player.ui.MainPlayerUi;
import org.schabi.newpipe.player.ui.VideoPlayerUi;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.InfoCache;
import org.schabi.newpipe.util.ListHelper;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.videoprime.FollowButtons;
import org.schabi.newpipe.videoprime.MiniPlayerStyle;
import org.schabi.newpipe.videoprime.PlayPauseDrawable;
import org.schabi.newpipe.videoprime.PlayerSheetEvents;
import org.schabi.newpipe.videoprime.RelatedRowFragment;
import org.schabi.newpipe.videoprime.VideoPip;
import org.schabi.newpipe.util.PermissionHelper;
import org.schabi.newpipe.util.PlayButtonHelper;
import org.schabi.newpipe.util.StreamTypeUtil;
import org.schabi.newpipe.util.ThemeHelper;
import org.schabi.newpipe.util.external_communication.KoreUtils;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.util.image.CoilHelper;
import org.schabi.newpipe.videoprime.BottomBar;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import coil3.util.CoilUtils;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public final class VideoDetailFragment
        extends BaseStateFragment<StreamInfo>
        implements BackPressable,
        PlayerServiceExtendedEventListener,
        OnKeyDownListener {
    public static final String KEY_SWITCHING_PLAYERS = "switching_players";

    // VideoPrime: opaque, the big thumbnail behind showed through the mini player
    private static final float MAX_OVERLAY_ALPHA = 1f;
    private static final float MAX_PLAYER_HEIGHT = 0.7f;

    public static final String ACTION_SHOW_MAIN_PLAYER =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_SHOW_MAIN_PLAYER";
    public static final String ACTION_HIDE_MAIN_PLAYER =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_HIDE_MAIN_PLAYER";
    public static final String ACTION_PLAYER_STARTED =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_PLAYER_STARTED";
    public static final String ACTION_VIDEO_FRAGMENT_RESUMED =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_VIDEO_FRAGMENT_RESUMED";
    public static final String ACTION_VIDEO_FRAGMENT_STOPPED =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_VIDEO_FRAGMENT_STOPPED";

    private static final String COMMENTS_TAB_TAG = "COMMENTS";
    private static final String RELATED_TAB_TAG = "NEXT VIDEO";
    private static final String DESCRIPTION_TAB_TAG = "DESCRIPTION TAB";
    private static final String EMPTY_TAB_TAG = "EMPTY TAB";

    // tabs
    private boolean showComments;
    private boolean showRelatedItems;
    private boolean showDescription;
    private String selectedTabTag;
    @AttrRes
    @NonNull
    final List<Integer> tabIcons = new ArrayList<>();
    @StringRes
    @NonNull
    final List<Integer> tabContentDescriptions = new ArrayList<>();
    private boolean tabSettingsChanged = false;
    private int lastAppBarVerticalOffset = Integer.MAX_VALUE; // prevents useless updates

    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChangeListener =
            (sharedPreferences, key) -> {
                if (getString(R.string.show_comments_key).equals(key)) {
                    showComments = sharedPreferences.getBoolean(key, true);
                    tabSettingsChanged = true;
                } else if (getString(R.string.show_next_video_key).equals(key)) {
                    showRelatedItems = sharedPreferences.getBoolean(key, true);
                    tabSettingsChanged = true;
                } else if (getString(R.string.show_description_key).equals(key)) {
                    showDescription = sharedPreferences.getBoolean(key, true);
                    tabSettingsChanged = true;
                }
            };

    @State
    protected int serviceId = Constants.NO_SERVICE_ID;
    @State
    @NonNull
    protected String title = "";
    @State
    @Nullable
    protected String url = null;
    @Nullable
    protected PlayQueue playQueue = null;
    @State
    int bottomSheetState = BottomSheetBehavior.STATE_EXPANDED;
    @State
    int lastStableBottomSheetState = BottomSheetBehavior.STATE_EXPANDED;
    @State
    protected boolean autoPlayEnabled = true;
    private boolean forceFullscreen = false;

    @Nullable
    private StreamInfo currentInfo = null;
    private Disposable currentWorker;
    @NonNull
    private final CompositeDisposable disposables = new CompositeDisposable();
    @Nullable
    private Disposable positionSubscriber = null;

    private BottomSheetBehavior<FrameLayout> bottomSheetBehavior;
    private BottomSheetBehavior.BottomSheetCallback bottomSheetCallback;
    private boolean sheetWasExpanded = false;
    private BroadcastReceiver broadcastReceiver;

    /*//////////////////////////////////////////////////////////////////////////
    // Views
    //////////////////////////////////////////////////////////////////////////*/

    private FragmentVideoDetailBinding binding;

    private TabAdapter pageAdapter;

    private ContentObserver settingsContentObserver;
    @Nullable
    private PlayerService playerService;
    private Player player;
    private final PlayerHolder playerHolder = PlayerHolder.getInstance();

    /*//////////////////////////////////////////////////////////////////////////
    // Service management
    //////////////////////////////////////////////////////////////////////////*/
    @Override
    public void onServiceConnected(@NonNull final PlayerService connectedPlayerService) {
        playerService = connectedPlayerService;
    }

    @Override
    public void onPlayerConnected(@NonNull final Player connectedPlayer,
                                  final boolean playAfterConnect) {
        player = connectedPlayer;

        // It will do nothing if the player is not in fullscreen mode
        hideSystemUiIfNeeded();

        final Optional<MainPlayerUi> playerUi = player.UIs().get(MainPlayerUi.class);
        if (!player.videoPlayerSelected() && !playAfterConnect) {
            return;
        }

        if (DeviceUtils.isLandscape(requireContext())) {
            // If the video is playing but orientation changed
            // let's make the video in fullscreen again
            checkLandscape();
        } else if (playerUi.map(ui -> ui.isFullscreen() && !ui.isVerticalVideo()).orElse(false)
                // Tablet UI has orientation-independent fullscreen
                && !DeviceUtils.isTablet(activity)) {
            // Device is in portrait orientation after rotation but UI is in fullscreen.
            // Return back to non-fullscreen state
            playerUi.ifPresent(MainPlayerUi::toggleFullscreen);
        }

        if (playAfterConnect
                || (currentInfo != null
                && isAutoplayEnabled()
                && playerUi.isEmpty())) {
            autoPlayEnabled = true; // forcefully start playing
            openVideoPlayerAutoFullscreen();
        }
        updateOverlayPlayQueueButtonVisibility();
    }

    @Override
    public void onPlayerDisconnected() {
        player = null;
        // the binding could be null at this point, if the app is finishing
        if (binding != null) {
            restoreDefaultBrightness();
        }
    }

    @Override
    public void onServiceDisconnected() {
        playerService = null;
    }


    /*////////////////////////////////////////////////////////////////////////*/

    public static VideoDetailFragment getInstance(final int serviceId,
                                                  @Nullable final String url,
                                                  @NonNull final String name,
                                                  @Nullable final PlayQueue queue) {
        final VideoDetailFragment instance = new VideoDetailFragment();
        instance.setInitialData(serviceId, url, name, queue);
        return instance;
    }

    public static VideoDetailFragment getInstanceInCollapsedState() {
        final VideoDetailFragment instance = new VideoDetailFragment();
        instance.updateBottomSheetState(BottomSheetBehavior.STATE_COLLAPSED);
        return instance;
    }


    /*//////////////////////////////////////////////////////////////////////////
    // Fragment's Lifecycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        showComments = prefs.getBoolean(getString(R.string.show_comments_key), true);
        showRelatedItems = prefs.getBoolean(getString(R.string.show_next_video_key), true);
        showDescription = prefs.getBoolean(getString(R.string.show_description_key), true);
        selectedTabTag = prefs.getString(
                getString(R.string.stream_info_selected_tab_key), COMMENTS_TAB_TAG);
        prefs.registerOnSharedPreferenceChangeListener(preferenceChangeListener);

        setupBroadcastReceiver();

        settingsContentObserver = new ContentObserver(new Handler()) {
            @Override
            public void onChange(final boolean selfChange) {
                if (activity != null && !globalScreenOrientationLocked(activity)) {
                    activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                }
            }
        };
        activity.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false,
                settingsContentObserver);
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater, final ViewGroup container,
                             final Bundle savedInstanceState) {
        binding = FragmentVideoDetailBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onPause() {
        super.onPause();
        PipLog.log("detail onPause");
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        if (binding != null) {
            binding.getRoot().removeCallbacks(liveRetry); // picked up again in onResume
        }
        restoreDefaultBrightness();
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .edit()
                .putString(getString(R.string.stream_info_selected_tab_key),
                        pageAdapter.getItemTitle(binding.viewPager.getCurrentItem()))
                .apply();
    }

    @Override
    public void onResume() {
        super.onResume();
        PipLog.log("detail onResume");
        if (DEBUG) {
            Log.d(TAG, "onResume() called");
        }

        activity.sendBroadcast(new Intent(ACTION_VIDEO_FRAGMENT_RESUMED));
        // PulsePlay: still waiting for a live stream to start: ask again soon
        if (waitingForLive && binding != null) {
            binding.getRoot().removeCallbacks(liveRetry);
            binding.getRoot().postDelayed(liveRetry, 1000);
        }
        // VideoPrime: back in the app without the window: the page shows again
        if (!VideoPip.getActive()) {
            showPageAfterPictureInPicture();
        }
        // VideoPrime: "popup" was chosen and the window could not open yet
        enterPictureInPictureIfRequested();

        updateOverlayPlayQueueButtonVisibility();

        setupBrightness();

        if (tabSettingsChanged) {
            tabSettingsChanged = false;
            initTabs();
            if (currentInfo != null) {
                cancelPendingTabs(); // filled right here: not a second time a moment later
                updateTabs(currentInfo);
            }
        }

        // Check if it was loading when the fragment was stopped/paused
        if (wasLoading.getAndSet(false) && !wasCleared()) {
            startLoading(false);
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        PipLog.log("detail onStop changingConfig=" + activity.isChangingConfigurations());

        if (!activity.isChangingConfigurations()) {
            activity.sendBroadcast(new Intent(ACTION_VIDEO_FRAGMENT_STOPPED));
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopRotationRelease();
        if (pipReceiver != null) {
            try {
                activity.unregisterReceiver(pipReceiver);
            } catch (final IllegalArgumentException ignored) {
                // already unregistered
            }
            pipReceiver = null;
        }

        // Stop the service when user leaves the app with double back press
        // if video player is selected. Otherwise unbind
        if (activity.isFinishing() && isPlayerAvailable() && player.videoPlayerSelected()) {
            if (player.popupPlayerSelected()) {
                // VideoPrime: the popup lives on its own, closing the app does not close it
                playerHolder.setListener(null);
            } else if ((player.isPlaying() || player.isLoading())
                    && player.getPlayQueue() != null && !DeviceUtils.isTv(activity)) {
                // VideoPrime: closing the app (back or swiping it away) while a video plays
                // goes on as sound instead of stopping (not on the TV: it stops there)
                player.setRecovery();
                NavigationHelper.playOnBackgroundPlayer(activity, player.getPlayQueue(), true);
                playerHolder.setListener(null);
            } else {
                playerHolder.stopService();
            }
        } else {
            playerHolder.setListener(null);
        }

        PreferenceManager.getDefaultSharedPreferences(activity)
                .unregisterOnSharedPreferenceChangeListener(preferenceChangeListener);
        activity.unregisterReceiver(broadcastReceiver);
        activity.getContentResolver().unregisterContentObserver(settingsContentObserver);

        if (positionSubscriber != null) {
            positionSubscriber.dispose();
        }
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        disposables.clear();
        positionSubscriber = null;
        currentWorker = null;
        bottomSheetBehavior.removeBottomSheetCallback(bottomSheetCallback);

        if (activity.isFinishing()) {
            playQueue = null;
            currentInfo = null;
            stack = new LinkedList<>();
        }
    }

    @Override
    public void onDestroyView() {
        setPageEdgeToEdge(false);
        if (binding != null) {
            binding.getRoot().removeCallbacks(closePlayerLater);
        }
        waitingForLive = false;
        if (binding != null) {
            binding.getRoot().removeCallbacks(liveRetry);
        }
        // VideoPrime: the player's view outlives this page: no listener of it may stay
        forgetPictureInPictureArming();
        cancelPendingTabs();
        if (followButtons != null) {
            followButtons.dispose();
            followButtons = null;
        }
        pipHiddenViews = null;
        pipOldBackground = null;
        pipGoneRelated = false;
        super.onDestroyView();
        binding = null;
    }

    @Override
    public void onActivityResult(final int requestCode, final int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        switch (requestCode) {
            case ReCaptchaActivity.RECAPTCHA_REQUEST:
                if (resultCode == Activity.RESULT_OK) {
                    NavigationHelper.openVideoDetailFragment(requireContext(), getFM(),
                            serviceId, url, title, null, false);
                } else {
                    Log.e(TAG, "ReCaptcha failed");
                }
                break;
            default:
                Log.e(TAG, "Request code from activity not supported [" + requestCode + "]");
                break;
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // OnClick
    //////////////////////////////////////////////////////////////////////////*/

    private void setOnClickListeners() {
        binding.detailTitleRootLayout.setOnClickListener(v -> toggleTitleAndSecondaryControls());
        binding.detailUploaderRootLayout.setOnClickListener(makeOnClickListener(info -> {
            if (isEmpty(info.getSubChannelUrl())) {
                if (!isEmpty(info.getUploaderUrl())) {
                    openChannel(info.getUploaderUrl(), info.getUploaderName());
                }

                if (DEBUG) {
                    Log.i(TAG, "Can't open sub-channel because we got no channel URL");
                }
            } else {
                openChannel(info.getSubChannelUrl(), info.getSubChannelName());
            }
        }));
        binding.detailThumbnailRootLayout.setOnClickListener(v -> {
            autoPlayEnabled = true; // forcefully start playing
            // FIXME Workaround #7427
            if (isPlayerAvailable()) {
                player.setRecovery();
            }
            openVideoPlayerAutoFullscreen();
        });

        binding.detailControlsBackground.setOnClickListener(v -> openBackgroundPlayer(false));
        binding.detailControlsPopup.setOnClickListener(v -> openPopupPlayer(false));
        binding.detailControlsPlaylistAppend.setOnClickListener(makeOnClickListener(info -> {
            if (getFM() != null && currentInfo != null) {
                final Fragment fragment = getParentFragmentManager().
                        findFragmentById(R.id.fragment_holder);

                // commit previous pending changes to database
                if (fragment instanceof LocalPlaylistFragment) {
                    ((LocalPlaylistFragment) fragment).saveImmediate();
                } else if (fragment instanceof MainFragment) {
                    ((MainFragment) fragment).commitPlaylistTabs();
                }

                disposables.add(PlaylistDialog.createCorrespondingDialog(requireContext(),
                        List.of(new StreamEntity(info)),
                        dialog -> dialog.show(getParentFragmentManager(), TAG)));
            }
        }));
        binding.detailControlsDownload.setOnClickListener(v -> {
            if (PermissionHelper.checkStoragePermissions(activity,
                    PermissionHelper.DOWNLOAD_DIALOG_REQUEST_CODE)) {
                openDownloadDialog();
            }
        });
        binding.detailControlsShare.setOnClickListener(makeOnClickListener(info ->
                ShareUtils.shareText(requireContext(), info.getName(), info.getUrl(),
                        info.getThumbnails())));
        binding.detailControlsOpenInBrowser.setOnClickListener(makeOnClickListener(info ->
                ShareUtils.openUrlInBrowser(requireContext(), info.getUrl())));
        binding.detailControlsPlayWithKodi.setOnClickListener(makeOnClickListener(info ->
                KoreUtils.playWithKore(requireContext(), Uri.parse(info.getUrl()))));
        if (DEBUG) {
            binding.detailControlsCrashThePlayer.setOnClickListener(v ->
                    VideoDetailPlayerCrasher.onCrashThePlayer(requireContext(), player));
        }

        // VideoPrime: what plays in the background (audio only) opens the music player, not the
        // video page
        final View.OnClickListener overlayListener = v -> {
            if (isPlayerAvailable() && player.getPlayerType() == PlayerType.AUDIO) {
                if (DeviceUtils.isTv(requireContext())) {
                    // PulsePlay: on the TV it goes back to the video, never to the music player
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                    autoPlayEnabled = true;
                    openVideoPlayer(false);
                } else {
                    startActivity(NavigationHelper.getMusicPlayerIntent(requireContext()));
                }
            } else {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        };
        collapsedClick = overlayListener;
        binding.overlayThumbnail.setOnClickListener(overlayListener);
        binding.overlayMetadataLayout.setOnClickListener(overlayListener);
        binding.overlayButtonsLayout.setOnClickListener(overlayListener);
        binding.overlayCloseButton.setOnClickListener(v -> bottomSheetBehavior
                .setState(BottomSheetBehavior.STATE_HIDDEN));
        binding.overlayPlayQueueButton.setOnClickListener(v -> openPlayQueue(requireContext()));
        binding.overlayPlayPauseButton.setOnClickListener(v -> {
            if (playerIsNotStopped()) {
                player.playPause();
                player.UIs().get(VideoPlayerUi.class).ifPresent(ui -> {
                // hideControls animates later: the frame Android captures must already lack them
                ui.getBinding().playbackControlRoot.setVisibility(View.INVISIBLE);
                ui.hideControls(0, 0);
            });
                showSystemUi();
            } else {
                autoPlayEnabled = true; // forcefully start playing
                openVideoPlayer(false);
            }

            // VideoPrime: whether it wants to play changes at the tap, isPlaying() comes later
            setOverlayPlayPauseImage(isPlayerAvailable() && player.getPlayWhenReady());
        });
    }

    private View.OnClickListener makeOnClickListener(final Consumer<StreamInfo> consumer) {
        return v -> {
            if (!isLoading.get() && currentInfo != null) {
                consumer.accept(currentInfo);
            }
        };
    }

    private void setOnLongClickListeners() {
        binding.detailTitleRootLayout.setOnLongClickListener(makeOnLongClickListener(info ->
                ShareUtils.copyToClipboard(requireContext(),
                        binding.detailVideoTitleView.getText().toString())));
        binding.detailUploaderRootLayout.setOnLongClickListener(makeOnLongClickListener(info -> {
            if (isEmpty(info.getSubChannelUrl())) {
                Log.w(TAG, "Can't open parent channel because we got no parent channel URL");
            } else {
                openChannel(info.getUploaderUrl(), info.getUploaderName());
            }
        }));

        binding.detailControlsBackground.setOnLongClickListener(makeOnLongClickListener(info ->
            openBackgroundPlayer(true)
        ));
        binding.detailControlsPopup.setOnLongClickListener(makeOnLongClickListener(info ->
            openPopupPlayer(true)
        ));
        binding.detailControlsDownload.setOnLongClickListener(makeOnLongClickListener(info ->
                NavigationHelper.openDownloads(activity)));

        final View.OnLongClickListener overlayListener = makeOnLongClickListener(info ->
                openChannel(info.getUploaderUrl(), info.getUploaderName()));
        binding.overlayThumbnail.setOnLongClickListener(overlayListener);
        binding.overlayMetadataLayout.setOnLongClickListener(overlayListener);
    }

    private View.OnLongClickListener makeOnLongClickListener(final Consumer<StreamInfo> consumer) {
        return v -> {
            if (isLoading.get() || currentInfo == null) {
                return false;
            }
            consumer.accept(currentInfo);
            return true;
        };
    }

    private void openChannel(final String subChannelUrl, final String subChannelName) {
        try {
            NavigationHelper.openChannelFragment(getFM(), currentInfo.getServiceId(),
                    subChannelUrl, subChannelName);
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Opening channel fragment", e);
        }
    }

    // PulsePlay (mock-up A): with the list beside, there is room for the whole title
    private int collapsedTitleLines() {
        return binding.relatedItemsLayout != null ? 3 : 1;
    }

    private void toggleTitleAndSecondaryControls() {
        if (binding.detailSecondaryControlPanel.getVisibility() == View.GONE) {
            binding.detailVideoTitleView.setMaxLines(10);
            animateRotation(binding.detailToggleSecondaryControlsView,
                    VideoPlayerUi.DEFAULT_CONTROLS_DURATION, 180);
            binding.detailSecondaryControlPanel.setVisibility(View.VISIBLE);
        } else {
            binding.detailVideoTitleView.setMaxLines(collapsedTitleLines());
            animateRotation(binding.detailToggleSecondaryControlsView,
                    VideoPlayerUi.DEFAULT_CONTROLS_DURATION, 0);
            binding.detailSecondaryControlPanel.setVisibility(View.GONE);
        }
        // view pager height has changed, update the tab layout
        updateTabLayoutVisibility();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Init
    //////////////////////////////////////////////////////////////////////////*/

    @Override // called from onViewCreated in {@link BaseFragment#onViewCreated}
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);

        pageAdapter = new TabAdapter(getChildFragmentManager());
        binding.viewPager.setAdapter(pageAdapter);
        binding.tabLayout.setupWithViewPager(binding.viewPager);
        if (binding.relatedItemsLayout != null) {
            binding.detailMainContent.addOnLayoutChangeListener(thumbnailColumnListener);
        }

        binding.detailThumbnailRootLayout.requestFocus();
        MiniPlayerStyle.apply(binding.overlayLayout, binding.overlayThumbnail,
                binding.overlayTitleTextView, binding.overlayChannelTextView,
                binding.overlayPlayPauseButton, binding.overlayPlayQueueButton,
                binding.overlayCloseButton);

        binding.detailControlsPlayWithKodi.setVisibility(
                KoreUtils.shouldShowPlayWithKodi(requireContext(), serviceId)
                        ? View.VISIBLE
                        : View.GONE
        );
        binding.detailControlsCrashThePlayer.setVisibility(
                DEBUG && PreferenceManager.getDefaultSharedPreferences(getContext())
                        .getBoolean(getString(R.string.show_crash_the_player_key), false)
                        ? View.VISIBLE
                        : View.GONE
        );
        accommodateForTvAndDesktopMode();
    }

    @Override
    @SuppressLint("ClickableViewAccessibility")
    protected void initListeners() {
        super.initListeners();

        // Workaround for #5600
        // Forcefully catch click events uncaught by children because otherwise
        // they will be caught by underlying view and "click through" will happen
        // PulsePlay: with the player collapsed, the TV remote can land on the whole bar (this
        // view): OK there opens the video, as tapping the mini player does
        binding.getRoot().setOnClickListener(v -> {
            if (collapsedClick != null && bottomSheetBehavior != null
                    && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED) {
                collapsedClick.onClick(v);
            }
        });
        binding.getRoot().setOnLongClickListener(v -> true);

        setOnClickListeners();
        setOnLongClickListeners();

        final View.OnTouchListener controlsTouchListener = (view, motionEvent) -> {
            if (motionEvent.getAction() == MotionEvent.ACTION_DOWN
                    && PlayButtonHelper.shouldShowHoldToAppendTip(activity)) {

                animate(binding.touchAppendDetail, true, 250, AnimationType.ALPHA, 0, () ->
                        animate(binding.touchAppendDetail, false, 1500, AnimationType.ALPHA, 1000));
            }
            return false;
        };
        binding.detailControlsBackground.setOnTouchListener(controlsTouchListener);
        binding.detailControlsPopup.setOnTouchListener(controlsTouchListener);

        binding.appBarLayout.addOnOffsetChangedListener((layout, verticalOffset) -> {
            // prevent useless updates to tab layout visibility if nothing changed
            if (verticalOffset != lastAppBarVerticalOffset) {
                lastAppBarVerticalOffset = verticalOffset;
                // the view was scrolled
                updateTabLayoutVisibility();
            }
        });

        setupBottomPlayer();
        if (!playerHolder.isBound()) {
            setHeightThumbnail();
        } else {
            playerHolder.startService(false, this);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // OwnStack
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * Stack that contains the "navigation history".<br>
     * The peek is the current video.
     */
    private static LinkedList<StackItem> stack = new LinkedList<>();

    @Override
    public boolean onKeyDown(final int keyCode) {
        return isPlayerAvailable()
                && player.UIs().get(VideoPlayerUi.class)
                .map(playerUi -> playerUi.onKeyDown(keyCode)).orElse(false);
    }

    /**
     * PulsePlay (TV): at full screen, a remote press down that would leave the player (nothing
     * below in it) is eaten; otherwise the scrolling page underneath takes it and slides the
     * description up over the video.
     *
     * @param event the remote's key event
     * @return whether the event was eaten
     */
    public boolean eatsKeyLeavingPlayer(@NonNull final KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_DOWN || activity == null
                || !DeviceUtils.isTv(activity) || !isFullscreen()) {
            return false;
        }
        final View root = player.UIs().get(VideoPlayerUi.class)
                .map(ui -> (View) ui.getBinding().getRoot()).orElse(null);
        final View focused = activity.getCurrentFocus();
        if (root == null || focused == null || !isInside(focused, root)) {
            return root != null;
        }
        // inside a Compose screen over the video (the end countdown) Compose moves the focus
        // itself, and View.focusSearch cannot see its buttons
        for (ViewParent p = focused.getParent(); p != null; p = p.getParent()) {
            if (p instanceof AbstractComposeView) {
                return false;
            }
        }
        if (focused instanceof AbstractComposeView) {
            return false;
        }
        final View next = focused.focusSearch(View.FOCUS_DOWN);
        return next == null || !isInside(next, root);
    }

    private static boolean isInside(@NonNull final View view, @NonNull final View root) {
        View v = view;
        while (v != null) {
            if (v == root) {
                return true;
            }
            final ViewParent parent = v.getParent();
            v = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    @Override
    public boolean onBackPressed() {
        if (DEBUG) {
            Log.d(TAG, "onBackPressed() called");
        }

        // If we are in fullscreen mode just exit from it via first back press
        // (PulsePlay: without pausing, as YouTube does)
        if (isFullscreen()) {
            fullscreenLeftAt = SystemClock.uptimeMillis();
            restoreDefaultOrientation();
            setAutoPlay(false);
            return true;
        }

        // PulsePlay: on the TV, leaving the video (or live) closes it: nothing goes on playing
        // behind the menus. A second Back right after leaving full screen (double press) waits
        // until the page has settled, so the player is not torn down in the middle of it
        if (DeviceUtils.isTv(activity) && bottomSheetBehavior != null) {
            final long sinceFullscreen = SystemClock.uptimeMillis() - fullscreenLeftAt;
            if (sinceFullscreen < SETTLE_MILLIS && binding != null) {
                binding.getRoot().removeCallbacks(closePlayerLater);
                binding.getRoot().postDelayed(closePlayerLater, SETTLE_MILLIS - sinceFullscreen);
            } else {
                closePlayer();
            }
            return true;
        }

        // PulsePlay: while a video plays, back shrinks it to the mini player and it goes on (as in
        // YouTube); NewPipe went back to the previous song of the queue or reloaded the previous
        // page, which hid and stopped what was playing
        if (isPlayerAvailable() && player.videoPlayerSelected()
                && (player.isPlaying() || player.isLoading())) {
            return false; // MainActivity collapses the sheet to the mini player
        }

        // That means that we are on the start of the stack,
        if (stack.size() <= 1) {
            restoreDefaultOrientation();
            return false; // let MainActivity handle the onBack (e.g. to minimize the mini player)
        }

        // Remove top
        stack.pop();
        // Get stack item from the new top
        setupFromHistoryItem(Objects.requireNonNull(stack.peek()));

        return true;
    }

    private static final long SETTLE_MILLIS = 600;
    private long fullscreenLeftAt = 0;
    private final Runnable closePlayerLater = () -> {
        if (binding != null) {
            closePlayer();
        }
    };

    /**
     * PulsePlay: closes the player altogether (the TV, leaving the video or the app): the sheet
     * goes away and the player stops.
     */
    public void closePlayer() {
        if (bottomSheetBehavior != null
                && bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_HIDDEN) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
        }
        // at once, not only when the sheet's animation ends (leaving the app, frames may not run
        // any more and the player would go on); the hidden sheet's cleanUp() calls it again
        playerHolder.stopService();
    }

    private void setupFromHistoryItem(final StackItem item) {
        setAutoPlay(false);
        hideMainPlayerOnLoadingNewStream();

        setInitialData(item.getServiceId(), item.getUrl(),
                item.getTitle() == null ? "" : item.getTitle(), item.getPlayQueue());
        startLoading(false);

        // Maybe an item was deleted in background activity
        if (item.getPlayQueue().getItem() == null) {
            return;
        }

        final PlayQueueItem playQueueItem = item.getPlayQueue().getItem();
        // Update title, url, uploader from the last item in the stack (it's current now)
        final boolean isPlayerStopped = !isPlayerAvailable() || player.isStopped();
        if (playQueueItem != null && isPlayerStopped) {
            updateOverlayData(playQueueItem.getTitle(),
                    playQueueItem.getUploader(), playQueueItem.getThumbnails());
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Info loading and handling
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected void doInitialLoadLogic() {
        if (wasCleared()) {
            return;
        }

        if (currentInfo == null) {
            prepareAndLoadInfo();
        } else {
            prepareAndHandleInfoIfNeededAfterDelay(currentInfo, false, 50);
        }
    }

    public void selectAndLoadVideo(final int newServiceId,
                                   @Nullable final String newUrl,
                                   @NonNull final String newTitle,
                                   @Nullable final PlayQueue newQueue) {
        if (isPlayerAvailable() && newQueue != null && playQueue != null
                && playQueue.getItem() != null && !playQueue.getItem().getUrl().equals(newUrl)) {
            // Preloading can be disabled since playback is surely being replaced.
            player.disablePreloadingOfCurrentTrack();
        }

        // VideoPrime: another video opens: a "popup" asked for an earlier one is forgotten
        if (!VideoPip.isRequestedFor(newUrl)) {
            VideoPip.clearRequest();
        }
        setInitialData(newServiceId, newUrl, newTitle, newQueue);
        startLoading(false, true);
    }

    private void prepareAndHandleInfoIfNeededAfterDelay(final StreamInfo info,
                                                        final boolean scrollToTop,
                                                        final long delay) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (activity == null || binding == null) {
                return;
            }
            // Data can already be drawn, don't spend time twice
            if (info.getName().equals(binding.detailVideoTitleView.getText().toString())) {
                return;
            }
            prepareAndHandleInfo(info, scrollToTop);
        }, delay);
    }

    private void prepareAndHandleInfo(final StreamInfo info, final boolean scrollToTop) {
        if (DEBUG) {
            Log.d(TAG, "prepareAndHandleInfo() called with: "
                    + "info = [" + info + "], scrollToTop = [" + scrollToTop + "]");
        }

        showLoading();
        initTabs();

        if (scrollToTop) {
            scrollToTop();
        }
        handleResult(info);
        showContent();

    }

    protected void prepareAndLoadInfo() {
        scrollToTop();
        startLoading(false);
    }

    @Override
    public void startLoading(final boolean forceLoad) {
        super.startLoading(forceLoad);
        stopWaitingForLive();

        initTabs();
        currentInfo = null;
        if (currentWorker != null) {
            currentWorker.dispose();
        }

        runWorker(forceLoad, stack.isEmpty());
    }

    private void startLoading(final boolean forceLoad, final boolean addToBackStack) {
        super.startLoading(forceLoad);
        stopWaitingForLive();

        initTabs();
        currentInfo = null;
        if (currentWorker != null) {
            currentWorker.dispose();
        }

        runWorker(forceLoad, addToBackStack);
    }

    private void runWorker(final boolean forceLoad, final boolean addToBackStack) {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        currentWorker = ExtractorHelper.getStreamInfo(serviceId, url, forceLoad)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(result -> {
                    isLoading.set(false);
                    hideMainPlayerOnLoadingNewStream();
                    if (result.getAgeLimit() != NO_AGE_LIMIT && !prefs.getBoolean(
                            getString(R.string.show_age_restricted_content), false)) {
                        hideAgeRestrictedContent();
                    } else {
                        handleResult(result);
                        showContent();
                        if (addToBackStack) {
                            if (playQueue == null) {
                                playQueue = new SinglePlayQueue(result);
                            }
                            if (stack.isEmpty() || !stack.peek().getPlayQueue()
                                    .equalStreams(playQueue)) {
                                stack.push(new StackItem(serviceId, url, title, playQueue));
                            }
                        }

                        if (isAutoplayEnabled() || forceFullscreen || waitingForLive) {
                            openVideoPlayerAutoFullscreen();
                        }
                    }
                    waitingForLive = false;
                }, throwable -> {
                    showError(new ErrorInfo(throwable, UserAction.REQUESTED_STREAM,
                            url == null ? "no url" : url, serviceId, url));
                    waitForLiveIfNotStarted(throwable);
                });
    }

    // PulsePlay: a scheduled live stream that has not started yet ("waiting room"): keep the
    // message on screen and ask again every LIVE_POLL_MILLIS (YouTube's own poll delay); when it
    // starts, it plays by itself. Stops when the page goes or another video is opened.
    private static final long LIVE_POLL_MILLIS = 15_000;
    private boolean waitingForLive = false;
    @Nullable
    private String waitingForLiveUrl;
    private final Runnable liveRetry = () -> {
        if (binding == null || !waitingForLive || url == null
                || !url.equals(waitingForLiveUrl)) {
            waitingForLive = false;
            return;
        }
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        runWorker(true, stack.isEmpty()); // quietly: the waiting message stays meanwhile
    };

    private void stopWaitingForLive() {
        waitingForLive = false;
        waitingForLiveUrl = null;
        if (binding != null) {
            binding.getRoot().removeCallbacks(liveRetry);
        }
    }

    private void waitForLiveIfNotStarted(final Throwable throwable) {
        Throwable cause = throwable;
        while (cause != null
                && !(cause instanceof LiveStreamNotStartedException)) {
            cause = cause.getCause();
        }
        if (cause == null || binding == null || url == null) {
            waitingForLive = false;
            return;
        }
        waitingForLive = true;
        waitingForLiveUrl = url;
        binding.getRoot().removeCallbacks(liveRetry);
        binding.getRoot().postDelayed(liveRetry, LIVE_POLL_MILLIS);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Tabs
    //////////////////////////////////////////////////////////////////////////*/

    private void initTabs() {
        if (pageAdapter.getCount() != 0) {
            selectedTabTag = pageAdapter.getItemTitle(binding.viewPager.getCurrentItem());
        }
        pageAdapter.clearAllItems();
        tabIcons.clear();
        tabContentDescriptions.clear();

        if (shouldShowComments()) {
            // temp empty fragment. will be updated in updateTabs, a moment after the video
            pageAdapter.addFragment(EmptyFragment.newInstance(false), COMMENTS_TAB_TAG);
            tabIcons.add(R.drawable.ic_comment);
            tabContentDescriptions.add(R.string.comments_tab_description);
        }

        if (showRelatedItems && binding.relatedItemsLayout == null) {
            // temp empty fragment. will be updated in handleResult
            pageAdapter.addFragment(EmptyFragment.newInstance(false), RELATED_TAB_TAG);
            tabIcons.add(R.drawable.ic_art_track);
            tabContentDescriptions.add(R.string.related_items_tab_description);
        }

        if (showDescription) {
            // temp empty fragment. will be updated in handleResult
            pageAdapter.addFragment(EmptyFragment.newInstance(false), DESCRIPTION_TAB_TAG);
            tabIcons.add(R.drawable.ic_description);
            tabContentDescriptions.add(R.string.description_tab_description);
        }

        if (pageAdapter.getCount() == 0) {
            pageAdapter.addFragment(EmptyFragment.newInstance(true), EMPTY_TAB_TAG);
        }
        pageAdapter.notifyDataSetUpdate();

        if (pageAdapter.getCount() >= 2) {
            final int position = pageAdapter.getItemPositionByTitle(selectedTabTag);
            if (position != -1) {
                binding.viewPager.setCurrentItem(position);
            }
            updateTabIconsAndContentDescriptions();
        }
        // the page adapter now contains tabs: show the tab layout
        updateTabLayoutVisibility();
    }

    /**
     * To be called whenever {@link #pageAdapter} is modified, since that triggers a refresh in
     * {@link FragmentVideoDetailBinding#tabLayout} resetting all tab's icons and content
     * descriptions. This reads icons from {@link #tabIcons} and content descriptions from
     * {@link #tabContentDescriptions}, which are all set in {@link #initTabs()}.
     */
    private void updateTabIconsAndContentDescriptions() {
        for (int i = 0; i < tabIcons.size(); ++i) {
            final TabLayout.Tab tab = binding.tabLayout.getTabAt(i);
            if (tab != null) {
                tab.setIcon(tabIcons.get(i));
                tab.setContentDescription(tabContentDescriptions.get(i));
            }
        }
    }

    /*
     * PulsePlay: the list of next videos and the description (dozens of rows to build, their
     * thumbnails to decode) were put on screen in the very moment the video arrives, which is
     * when the player is created and the picture starts: the opening stuttered, above all on a
     * TV. The page shows its title and the video first; the tabs are filled a moment later.
     */
    private static final long TABS_DELAY_MILLIS = 450;
    private static final long TABS_DELAY_TV_MILLIS = 1200;
    @Nullable
    private Runnable pendingTabs;

    private void updateTabsLater(@NonNull final StreamInfo info) {
        cancelPendingTabs();
        if (pipHiddenViews == null) {
            binding.viewPager.setVisibility(View.VISIBLE);
        }
        // the panel is there at once (a TV's remote has somewhere to go); its list comes later
        showRelatedRow(isFullscreen());
        final String wantedUrl = info.getUrl();
        final Runnable fill = () -> {
            pendingTabs = null;
            // by address, not by object: the player may have handed over its own copy of the
            // same video meanwhile. Another video opened, or the page gone: nothing to fill
            final StreamInfo now = currentInfo;
            if (binding != null && isAdded() && now != null
                    && Objects.equals(now.getUrl(), wantedUrl)) {
                updateTabs(now);
            }
        };
        pendingTabs = fill;
        binding.getRoot().postDelayed(fill, DeviceUtils.isTv(requireContext())
                ? TABS_DELAY_TV_MILLIS : TABS_DELAY_MILLIS);
    }

    private void cancelPendingTabs() {
        if (pendingTabs != null && binding != null) {
            binding.getRoot().removeCallbacks(pendingTabs);
        }
        pendingTabs = null;
    }

    private void updateTabs(@NonNull final StreamInfo info) {
        if (showRelatedItems) {
            if (binding.relatedItemsLayout == null) { // phone
                pageAdapter.updateItem(RELATED_TAB_TAG, RelatedItemsFragment.getInstance(info));
            } else { // tablet + TV
                getChildFragmentManager().beginTransaction()
                        .replace(R.id.relatedItemsLayout, RelatedRowFragment.newInstance(info))
                        .commitAllowingStateLoss();
                showRelatedRow(isFullscreen());
            }
        }

        if (showDescription) {
            pageAdapter.updateItem(DESCRIPTION_TAB_TAG, new DescriptionFragment(info));
        }

        // PulsePlay: the comments too (they were asked for and laid out while the video started)
        final int commentsTab = pageAdapter.getItemPositionByTitle(COMMENTS_TAB_TAG);
        if (commentsTab >= 0 && !(pageAdapter.getItem(commentsTab) instanceof CommentsFragment)) {
            pageAdapter.updateItem(COMMENTS_TAB_TAG,
                    CommentsFragment.getInstance(serviceId, url, title));
        }

        if (pipHiddenViews == null) { // hidden for the floating window: it comes back on its own
            binding.viewPager.setVisibility(View.VISIBLE);
        }
        // make sure the tab layout is visible
        updateTabLayoutVisibility();
        pageAdapter.notifyDataSetUpdate();
        updateTabIconsAndContentDescriptions();
    }

    private boolean shouldShowComments() {
        // PulsePlay: not on a TV: the comments were fetched and laid out with every video (the
        // first tab), behind the full screen video where nobody reads them, and a TV's weak
        // processor opened the video later because of them
        if (getContext() != null && DeviceUtils.isTv(getContext())) {
            return false;
        }
        try {
            return showComments && NewPipe.getService(serviceId)
                    .getServiceInfo()
                    .getMediaCapabilities()
                    .contains(COMMENTS);
        } catch (final ExtractionException e) {
            return false;
        }
    }

    public void updateTabLayoutVisibility() {

        if (binding == null) {
            //If binding is null we do not need to and should not do anything with its object(s)
            return;
        }

        if (pageAdapter.getCount() < 2 || binding.viewPager.getVisibility() != View.VISIBLE) {
            // hide tab layout if there is only one tab or if the view pager is also hidden
            binding.tabLayout.setVisibility(View.GONE);
        } else {
            // call `post()` to be sure `viewPager.getHitRect()`
            // is up to date and not being currently recomputed
            binding.tabLayout.post(() -> {
                final var activity = getActivity();
                if (activity != null) {
                    final Rect pagerHitRect = new Rect();
                    binding.viewPager.getHitRect(pagerHitRect);

                    final int height = DeviceUtils.getWindowHeight(activity.getWindowManager());
                    final int viewPagerVisibleHeight = height - pagerHitRect.top;
                    // see TabLayout.DEFAULT_HEIGHT, which is equal to 48dp
                    final float tabLayoutHeight = TypedValue.applyDimension(
                            TypedValue.COMPLEX_UNIT_DIP, 48, getResources().getDisplayMetrics());

                    if (viewPagerVisibleHeight > tabLayoutHeight * 2) {
                        // no translation at all when viewPagerVisibleHeight > tabLayout.height * 3
                        binding.tabLayout.setTranslationY(
                                Math.max(0, tabLayoutHeight * 3 - viewPagerVisibleHeight));
                        binding.tabLayout.setVisibility(View.VISIBLE);
                    } else {
                        // view pager is not visible enough
                        binding.tabLayout.setVisibility(View.GONE);
                    }
                }
            });
        }
    }

    public void scrollToTop() {
        binding.appBarLayout.setExpanded(true, true);
        // notify tab layout of scrolling
        updateTabLayoutVisibility();
    }

    public void scrollToComment(final CommentsInfoItem comment) {
        final int commentsTabPos = pageAdapter.getItemPositionByTitle(COMMENTS_TAB_TAG);
        final Fragment fragment = pageAdapter.getItem(commentsTabPos);
        if (!(fragment instanceof CommentsFragment)) {
            return;
        }

        // unexpand the app bar only if scrolling to the comment succeeded
        if (((CommentsFragment) fragment).scrollToComment(comment)) {
            binding.appBarLayout.setExpanded(false, false);
            binding.viewPager.setCurrentItem(commentsTabPos, false);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Play Utils
    //////////////////////////////////////////////////////////////////////////*/

    private void toggleFullscreenIfInFullscreenMode() {
        // If a user watched video inside fullscreen mode and than chose another player
        // return to non-fullscreen mode
        if (isPlayerAvailable()) {
            player.UIs().get(MainPlayerUi.class).ifPresent(playerUi -> {
                if (playerUi.isFullscreen()) {
                    playerUi.toggleFullscreen();
                }
            });
        }
    }

    private void openBackgroundPlayer(final boolean append) {
        final boolean useExternalAudioPlayer = PreferenceManager
                .getDefaultSharedPreferences(activity)
                .getBoolean(activity.getString(R.string.use_external_audio_player_key), false);

        toggleFullscreenIfInFullscreenMode();

        if (isPlayerAvailable()) {
            // FIXME Workaround #7427
            player.setRecovery();
        }

        if (useExternalAudioPlayer) {
            showExternalAudioPlaybackDialog();
        } else {
            openNormalBackgroundPlayer(append);
        }
    }

    private void openPopupPlayer(final boolean append) {
        // VideoPrime: the popup is the picture-in-picture window of this same player
        if (!append && isPlayerAvailable() && player.videoPlayerSelected()
                && !player.popupPlayerSelected() && (player.isPlaying() || player.isLoading())
                && player.getPlayQueue() != null && player.getPlayQueue().getItem() != null
                && TextUtils.equals(player.getPlayQueue().getItem().getUrl(), url)
                && enterPictureInPicture(true)) {
            return;
        }

        // See UI changes while remote playQueue changes
        if (!isPlayerAvailable()) {
            playerHolder.startService(false, this);
        } else {
            // FIXME Workaround #7427
            player.setRecovery();
        }

        toggleFullscreenIfInFullscreenMode();

        final PlayQueue queue = setupPlayQueueForIntent(append);
        if (append) { //resumePlayback: false
            NavigationHelper.enqueueOnPlayer(activity, queue, PlayerType.POPUP);
        } else {
            replaceQueueIfUserConfirms(() -> NavigationHelper
                    .playOnPopupPlayer(activity, queue, true));
        }
    }

    /**
     * Opens the video player, in fullscreen if needed. In order to open fullscreen, the activity
     * is toggled to landscape orientation (which will then cause fullscreen mode).
     *
     * @param directlyFullscreenIfApplicable whether to open fullscreen if we are not already
     *                                       in landscape and screen orientation is locked
     */
    public void openVideoPlayer(final boolean directlyFullscreenIfApplicable) {
        if (directlyFullscreenIfApplicable
                // PulsePlay: TVs and tablets go full screen without turning (MainPlayerUi)
                && !DeviceUtils.isBigScreen(requireContext())
                && !DeviceUtils.isLandscape(requireContext())
                && PlayerHelper.globalScreenOrientationLocked(requireContext())) {
            // Make sure the bottom sheet turns out expanded. When this code kicks in the bottom
            // sheet could not have fully expanded yet, and thus be in the STATE_SETTLING state.
            // When the activity is rotated, and its state is saved and then restored, the bottom
            // sheet would forget what it was doing, since even if STATE_SETTLING is restored, it
            // doesn't tell which state it was settling to, and thus the bottom sheet settles to
            // STATE_COLLAPSED. This can be solved by manually setting the state that will be
            // restored (i.e. bottomSheetState) to STATE_EXPANDED.
            updateBottomSheetState(BottomSheetBehavior.STATE_EXPANDED);
            // toggle landscape in order to open directly in fullscreen
            onScreenRotationButtonClicked();
        }

        if (PreferenceManager.getDefaultSharedPreferences(activity)
                .getBoolean(this.getString(R.string.use_external_video_player_key), false)) {
            showExternalVideoPlaybackDialog();
        } else {
            replaceQueueIfUserConfirms(this::openMainPlayer);
        }
    }

    /**
     * If the option to start directly fullscreen is enabled, or if {@code forceFullscreen} is
     * {@code true} (e.g. when switching from popup player to main player with a different video),
     * calls {@link #openVideoPlayer(boolean)} with {@code directlyFullscreenIfApplicable = true},
     * so that if the user is not already in landscape and he has screen orientation locked the
     * activity rotates and fullscreen starts. Otherwise, if the option to start directly fullscreen
     * is disabled and {@code forceFullscreen} is {@code false}, calls
     * {@link #openVideoPlayer(boolean)} with {@code directlyFullscreenIfApplicable = false},
     * hence preventing it from going directly fullscreen.
     * {@code forceFullscreen} is reset to {@code false} after this call.
     */
    public void openVideoPlayerAutoFullscreen() {
        openVideoPlayer(forceFullscreen
                || PlayerHelper.isStartMainPlayerFullscreenEnabled(requireContext()));
        forceFullscreen = false;
    }

    public void setForceFullscreen(final boolean force) {
        this.forceFullscreen = force;
    }

    @Nullable
    public String getUrl() {
        return url;
    }

    private void openNormalBackgroundPlayer(final boolean append) {
        // See UI changes while remote playQueue changes
        if (!isPlayerAvailable()) {
            playerHolder.startService(false, this);
        }

        final PlayQueue queue = setupPlayQueueForIntent(append);
        if (append) {
            NavigationHelper.enqueueOnPlayer(activity, queue, PlayerType.AUDIO);
        } else {
            replaceQueueIfUserConfirms(() -> NavigationHelper
                    .playOnBackgroundPlayer(activity, queue, true));
        }
    }

    private void openMainPlayer() {
        if (!isPlayerServiceAvailable()) {
            playerHolder.startService(autoPlayEnabled, this);
            return;
        }
        if (currentInfo == null) {
            return;
        }

        final PlayQueue queue = setupPlayQueueForIntent(false);
        tryAddVideoPlayerView();

        final Context context = requireContext();
        final Intent playerIntent =
                NavigationHelper.getPlayerIntent(context, PlayerService.class, queue,
                                PlayerIntentType.AllOthers)
                        .putExtra(Player.PLAY_WHEN_READY, autoPlayEnabled)
                        .putExtra(Player.RESUME_PLAYBACK, true);
        ContextCompat.startForegroundService(activity, playerIntent);
    }

    /**
     * When the video detail fragment is already showing details for a video and the user opens a
     * new one, the video detail fragment changes all of its old data to the new stream, so if there
     * is a video player currently open it should be hidden. This method does exactly that. If
     * autoplay is enabled, the underlying player is not stopped completely, since it is going to
     * be reused in a few milliseconds and the flickering would be annoying.
     */
    private void hideMainPlayerOnLoadingNewStream() {
        final var root = getRoot();
        if (!isPlayerServiceAvailable() || root.isEmpty() || !player.videoPlayerSelected()) {
            return;
        }

        removeVideoPlayerView();
        if (isAutoplayEnabled()) {
            playerService.stopForImmediateReusing();
            root.ifPresent(view -> view.setVisibility(View.GONE));
        } else {
            playerHolder.stopService();
        }
    }

    private PlayQueue setupPlayQueueForIntent(final boolean append) {
        if (append) {
            return new SinglePlayQueue(currentInfo);
        }

        PlayQueue queue = playQueue;
        // Size can be 0 because queue removes bad stream automatically when error occurs
        if (queue == null || queue.isEmpty()) {
            queue = new SinglePlayQueue(currentInfo);
        }

        return queue;
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    public void setAutoPlay(final boolean autoPlay) {
        this.autoPlayEnabled = autoPlay;
    }

    private void startOnExternalPlayer(@NonNull final Context context,
                                       @NonNull final StreamInfo info,
                                       @NonNull final Stream selectedStream) {
        NavigationHelper.playOnExternalPlayer(context, currentInfo.getName(),
                currentInfo.getSubChannelName(), selectedStream);

        final HistoryRecordManager recordManager = new HistoryRecordManager(requireContext());
        disposables.add(recordManager.onViewed(info).onErrorComplete()
                .subscribe(
                        ignored -> { /* successful */ },
                        error -> showSnackBarError(
                                new ErrorInfo(
                                        error,
                                        UserAction.PLAY_STREAM,
                                        "Got an error when modifying history on viewed"
                                )
                        )
                ));
    }

    private boolean isExternalPlayerEnabled() {
        return PreferenceManager.getDefaultSharedPreferences(requireContext())
                .getBoolean(getString(R.string.use_external_video_player_key), false);
    }

    // This method overrides default behaviour when setAutoPlay() is called.
    // Don't auto play if the user selected an external player or disabled it in settings
    private boolean isAutoplayEnabled() {
        // VideoPrime: "popup" (picture-in-picture) was chosen for this video: it plays whatever
        // the autoplay setting says (e.g. on mobile data) and whatever other player was open
        final boolean pipRequested = VideoPip.isRequestedFor(url);
        return autoPlayEnabled
                && !isExternalPlayerEnabled()
                && (!isPlayerAvailable() || player.videoPlayerSelected() || pipRequested)
                && bottomSheetState != BottomSheetBehavior.STATE_HIDDEN
                && (PlayerHelper.isAutoplayAllowedByUser(requireContext()) || pipRequested);
    }

    private void tryAddVideoPlayerView() {
        if (isPlayerAvailable() && getView() != null) {
            // Setup the surface view height, so that it fits the video correctly; this is done also
            // here, and not only in the Handler, to avoid a choppy fullscreen rotation animation.
            setHeightThumbnail();
        }

        // do all the null checks in the posted lambda, too, since the player, the binding and the
        // view could be set or unset before the lambda gets executed on the next main thread cycle
        new Handler(Looper.getMainLooper()).post(() -> {
            if (!isPlayerAvailable() || getView() == null) {
                return;
            }

            // setup the surface view height, so that it fits the video correctly
            setHeightThumbnail();

            player.UIs().get(MainPlayerUi.class).ifPresent(playerUi -> {
                // sometimes binding would be null here, even though getView() != null above u.u
                if (binding != null) {
                    // Only reparent the view if it's not already in the playerPlaceholder.
                    // Removing and re-adding a SurfaceView destroys its native surface,
                    // causing a black screen until the video decoder hits the next
                    // keyframe (2-5 seconds on typical DASH/HLS streams).
                    if (playerUi.getBinding().getRoot().getParent()
                            != binding.playerPlaceholder) {
                        playerUi.removeViewFromParent();
                        binding.playerPlaceholder.addView(playerUi.getBinding().getRoot());
                    }
                    playerUi.setupVideoSurfaceIfNeeded();
                }
            });
        });
    }

    private void removeVideoPlayerView() {
        makeDefaultHeightForVideoPlaceholder();

        if (player != null) {
            player.UIs().get(VideoPlayerUi.class).ifPresent(VideoPlayerUi::removeViewFromParent);
        }
    }

    private void makeDefaultHeightForVideoPlaceholder() {
        if (getView() == null) {
            return;
        }

        binding.playerPlaceholder.getLayoutParams().height = FrameLayout.LayoutParams.MATCH_PARENT;
        binding.playerPlaceholder.requestLayout();
    }

    private final ViewTreeObserver.OnPreDrawListener preDrawListener =
            new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    final DisplayMetrics metrics = getResources().getDisplayMetrics();

                    if (getView() != null) {
                        final int height = (DeviceUtils.isInMultiWindow(activity)
                                ? requireView()
                                : activity.getWindow().getDecorView()).getHeight();
                        setHeightThumbnail(height, metrics);
                        getView().getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
                    }
                    return false;
                }
            };

    /**
     * Method which controls the size of thumbnail and the size of main player inside
     * a layout with thumbnail. It decides what height the player should have in both
     * screen orientations. It knows about multiWindow feature
     * and about videos with aspectRatio ZOOM (the height for them will be a bit higher,
     * {@link #MAX_PLAYER_HEIGHT})
     */
    private void setHeightThumbnail() {
        final DisplayMetrics metrics = getResources().getDisplayMetrics();
        final boolean isPortrait = metrics.heightPixels > metrics.widthPixels;
        requireView().getViewTreeObserver().removeOnPreDrawListener(preDrawListener);

        if (isFullscreen() || VideoPip.getActive()) {
            final int height = (DeviceUtils.isInMultiWindow(activity) || VideoPip.getActive()
                    ? requireView()
                    : activity.getWindow().getDecorView()).getHeight();
            // Height is zero when the view is not yet displayed like after orientation change
            if (height != 0) {
                setHeightThumbnail(height, metrics);
            } else {
                requireView().getViewTreeObserver().addOnPreDrawListener(preDrawListener);
            }
        } else if (!isPortrait && binding.relatedItemsLayout != null) {
            // PulsePlay (TV mock-up "vista pequeña A"): the video is 16:9 of its column, with the
            // details under it (at most 70 % of the height, so that the title shows); before the
            // first layout, its share of the screen (fixed by thumbnailColumnListener)
            // (just out of full screen the column still has the whole width until the next
            // layout: its share is used then, so that the video doesn't start too big)
            final boolean columnKnown = binding.detailMainContent.getWidth() > 0
                    && binding.relatedItemsLayout.getVisibility() == View.VISIBLE
                    && binding.relatedItemsLayout.getWidth() > 0;
            final int width = columnKnown
                    ? binding.detailMainContent.getWidth()
                    : metrics.widthPixels * 62 / 100;
            setHeightThumbnail(Math.min(Math.round(width / (16.0f / 9.0f)),
                    Math.round(metrics.heightPixels * 0.7f)), metrics);
        } else {
            final int height = (int) (isPortrait
                    ? metrics.widthPixels / (16.0f / 9.0f)
                    : metrics.heightPixels / 2.0f);
            setHeightThumbnail(height, metrics);
        }
    }

    /** PulsePlay (mock-up A): the video column changed width (page shown, full screen left). */
    private final View.OnLayoutChangeListener thumbnailColumnListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (right - left != oldRight - oldLeft && !isFullscreen()
                        && !VideoPip.getActive()) {
                    v.post(() -> {
                        if (binding != null && getView() != null) {
                            setHeightThumbnail();
                        }
                    });
                }
            };

    private void setHeightThumbnail(final int newHeight, final DisplayMetrics metrics) {
        binding.detailThumbnailImageView.setLayoutParams(
                new FrameLayout.LayoutParams(
                        RelativeLayout.LayoutParams.MATCH_PARENT, newHeight));
        binding.detailThumbnailImageView.setMinimumHeight(newHeight);
        // PulsePlay: in full screen the player's box is exactly the screen's height. As
        // match_parent of a wrap_content parent it took the height its contents asked for, and
        // the controls asked for more than a phone in landscape has (the video moved down).
        final ViewGroup.LayoutParams holder = binding.playerPlaceholder.getLayoutParams();
        // (not in the picture-in-picture window: that path stays as it was)
        // Also on the page: the surface keeps the landscape size in both orientations (no black
        // when turning the phone), and as match_parent of a wrap_content parent the box grew to
        // it: a square box with black above and below the video.
        // (a vertical video zoomed/filled on the page may grow the box up to maxHeight, as before)
        final boolean tallZoomed = !isFullscreen() && isPlayerAvailable()
                && player.UIs().get(MainPlayerUi.class).map(ui -> ui.isVerticalVideo()
                        && ui.getBinding().surfaceView.getResizeMode()
                        != AspectRatioFrameLayout.RESIZE_MODE_FIT).orElse(false);
        final int holderHeight = !VideoPip.getActive() && !tallZoomed ? newHeight
                : FrameLayout.LayoutParams.MATCH_PARENT;
        if (holder.height != holderHeight) {
            holder.height = holderHeight;
            binding.playerPlaceholder.setLayoutParams(holder);
        }
        if (isPlayerAvailable()) {
            final int maxHeight = (int) (metrics.heightPixels * MAX_PLAYER_HEIGHT);
            player.UIs().get(VideoPlayerUi.class).ifPresent(ui ->
                    ui.getBinding().surfaceView.setHeights(newHeight,
                            ui.isFullscreen() ? newHeight : maxHeight));
        }
    }

    /**
     * VideoPrime: leaving the app while the video page is open and a video plays shrinks the app
     * into Android's picture-in-picture window (the same player goes on, nothing reloads).
     *
     * @return whether the window opened; if not, the old popup is used
     */
    public boolean enterPictureInPicture() {
        return enterPictureInPicture(false);
    }

    /** VideoPrime: goes into the window if "popup" was chosen for the video that plays. */
    public void enterPictureInPictureIfRequested() {
        pipAttempts = 0;
        tryEnterRequestedPictureInPicture();
    }

    /**
     * The window may refuse to open for a moment (the app is not in front yet, a dialog is on
     * top...): a few more tries, one a second.
     */
    private void tryEnterRequestedPictureInPicture() {
        if (!isPlayerAvailable() || player.getPlayQueue() == null
                || player.getPlayQueue().getItem() == null
                || !(player.isPlaying() || player.isLoading())) {
            return;
        }
        if (!VideoPip.isRequestedFor(player.getPlayQueue().getItem().getUrl())) {
            return;
        }
        if (enterPictureInPicture(true)) {
            VideoPip.clearRequest();
        } else if (++pipAttempts < PIP_ATTEMPTS && getView() != null) {
            requireView().postDelayed(this::tryEnterRequestedPictureInPicture, PIP_RETRY_MILLIS);
        } else {
            // the window cannot open (turned off for the app): the video just plays here
            VideoPip.clearRequest();
        }
    }


    /**
     * VideoPrime: shrinks the app into the picture-in-picture window.
     *
     * @param chosen whether the user chose "popup" (then the setting for leaving the app and the
     *               state of the page do not matter)
     * @return whether the window opened
     */
    public boolean enterPictureInPicture(final boolean chosen) {
        if (!isPlayerAvailable() || !player.videoPlayerSelected() || player.popupPlayerSelected()
                || !(player.isPlaying() || player.isLoading())
                || bottomSheetBehavior == null
                || !VideoPip.isSupported(activity)) {
            return false;
        }
        if (!chosen && (bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_EXPANDED
                || PlayerHelper.getMinimizeOnExitAction(activity)
                != PlayerHelper.MinimizeMode.MINIMIZE_ON_EXIT_MODE_POPUP)) {
            return false;
        }
        bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        if (chosen) {
            // PulsePlay: the button opens the window from inside the app (as the versions where
            // the picture was seen the whole way): leaving for the home screen to let Android
            // open it hid the app first, its video surface was destroyed and the window stayed
            // black until the next key frame. Only the video is left to see shrinking.
            hidePlayerControlsNow();
        }
        final View videoView = player.UIs().get(VideoPlayerUi.class)
                .map(ui -> (View) ui.getBinding().surfaceView).orElse(null);
        final boolean entered = VideoPip.enter(activity, player, videoView);
        if (!entered && chosen) {
            // the window did not open: the page and the controls are seen again
            showPageAfterPictureInPicture();
            player.UIs().get(VideoPlayerUi.class).ifPresent(ui ->
                    ui.getBinding().playbackControlRoot.setVisibility(View.VISIBLE));
        }
        return entered;
    }

    /**
     * VideoPrime: on Android 12+ the window opens by itself when the user leaves the app while a
     * video plays in the big player (a smooth animation from the video); called when the
     * playback, the page or the player's place change.
     */
    public void armPictureInPicture() {
        if (activity == null || !isAdded() || getView() == null) {
            return;
        }
        if (!isPictureInPictureWanted()) {
            VideoPip.disarm(activity);
            return;
        }
        final View videoView = player.UIs().get(VideoPlayerUi.class)
                .map(ui -> (View) ui.getBinding().surfaceView).orElse(null);
        if (videoView != null && videoView != pipArmedView) {
            // the video changes place (full screen, rotation): Android needs its new rectangle
            if (pipArmedView != null) {
                pipArmedView.removeOnLayoutChangeListener(pipArmLayoutListener);
            }
            videoView.addOnLayoutChangeListener(pipArmLayoutListener);
            pipArmedView = videoView;
        }
        VideoPip.arm(activity, player, videoView, true);
    }

    /**
     * VideoPrime: whether leaving the app now should open the picture-in-picture window: a video
     * playing in the big player, and "popup" as what to do when leaving.
     *
     * @return whether the window is wanted
     */
    public boolean isPictureInPictureWanted() {
        return activity != null && isPlayerAvailable() && player.videoPlayerSelected()
                && !player.popupPlayerSelected()
                && (player.isPlaying() || player.isLoading())
                && bottomSheetBehavior != null
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED
                && (PlayerHelper.getMinimizeOnExitAction(activity)
                == PlayerHelper.MinimizeMode.MINIMIZE_ON_EXIT_MODE_POPUP);
    }

    /**
     * VideoPrime: going into the window. Some systems (Xiaomi) ignore the video's rectangle and
     * shrink the whole page: everything but the video turns black at once, and the controls go,
     * so that only the picture is seen shrinking.
     */
    public void hidePlayerControlsNow() {
        PipLog.log("hidePlayerControlsNow");
        if (isPlayerAvailable()) {
            player.UIs().get(VideoPlayerUi.class).ifPresent(ui -> {
                // hideControls animates later: the frame Android captures must already lack them
                ui.getBinding().playbackControlRoot.setVisibility(View.INVISIBLE);
                ui.hideControls(0, 0);
            });
        }
        if (binding != null && pipHiddenViews == null) {
            pipHiddenViews = new ArrayList<>();
            for (final View v : new View[]{binding.detailContentRootLayout,
                    binding.viewPager, binding.tabLayout}) {
                if (v != null && v.getVisibility() == View.VISIBLE) {
                    v.setVisibility(View.INVISIBLE);
                    pipHiddenViews.add(v);
                }
            }
            pipOldBackground = binding.getRoot().getBackground();
            // a new drawable, not setBackgroundColor(): that one recolours the page's own
            // ColorDrawable in place, so the "old" background put back afterwards was black
            // too and the page stayed pure black after the floating window
            binding.getRoot().setBackground(new ColorDrawable(Color.BLACK));
            // PulsePlay (mock-up B): the details beside the video and the row under it go
            // altogether, so that the video has the whole window
            if (binding.relatedItemsLayout != null
                    && binding.relatedItemsLayout.getVisibility() == View.VISIBLE) {
                binding.relatedItemsLayout.setVisibility(View.GONE);
                pipGoneRelated = true;
            }
        }
    }

    private boolean pipGoneRelated;

    @Nullable
    private View.OnClickListener collapsedClick;

    // PulsePlay: the related videos beside or under the video, never over the floating window
    // (brought back when it closes)
    private void showRelatedRow(final boolean fullscreen) {
        if (binding.relatedItemsLayout == null) {
            return;
        }
        if (pipHiddenViews != null) {
            binding.relatedItemsLayout.setVisibility(View.GONE);
            pipGoneRelated = true;
        } else {
            binding.relatedItemsLayout.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        }
    }

    /** VideoPrime: the page comes back after the window (or if the window never opened). */
    private void showPageAfterPictureInPicture() {
        if (pipHiddenViews == null || binding == null) {
            return;
        }
        for (final View v : pipHiddenViews) {
            if (v.getVisibility() == View.INVISIBLE) {
                v.setVisibility(View.VISIBLE);
            }
        }
        pipHiddenViews = null;
        binding.getRoot().setBackground(pipOldBackground);
        pipOldBackground = null;
        if (pipGoneRelated && binding.relatedItemsLayout != null && showRelatedItems
                && !isFullscreen()) {
            binding.relatedItemsLayout.setVisibility(View.VISIBLE);
        }
        pipGoneRelated = false;
    }

    @Nullable
    private List<View> pipHiddenViews;
    @Nullable
    private Drawable pipOldBackground;

    private void forgetPictureInPictureArming() {
        if (pipArmedView != null) {
            pipArmedView.removeOnLayoutChangeListener(pipArmLayoutListener);
            pipArmedView.removeCallbacks(armPictureInPictureLater);
            pipArmedView = null;
        }
        VideoPip.disarm(activity);
    }

    @Nullable
    private View pipArmedView;
    private final Runnable armPictureInPictureLater = this::armPictureInPicture;
    private static final long PIP_ARM_SETTLE_MILLIS = 250;
    private final View.OnLayoutChangeListener pipArmLayoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                    // PulsePlay: once the video stops moving (the sheet or full screen animate it
                    // on every frame), not on every frame: each call waits for the system
                    v.removeCallbacks(armPictureInPictureLater);
                    v.postDelayed(armPictureInPictureLater, PIP_ARM_SETTLE_MILLIS);
                }
            };


    /**
     * VideoPrime: the app went into or out of the picture-in-picture window: only the video fills
     * it, without controls (Android draws its own).
     *
     * @param inPictureInPicture whether the app is now in the window
     * @param closed whether the window was closed (not opened back into the app)
     * @param newConfig the configuration the app has now (the window's size)
     */
    public void onPictureInPictureChanged(final boolean inPictureInPicture,
                                          final boolean closed,
                                          @NonNull final Configuration newConfig) {
        PipLog.log("detail onPictureInPictureChanged pip=" + inPictureInPicture
                + " closed=" + closed + " heightDp=" + newConfig.screenHeightDp);
        if (inPictureInPicture && binding != null && newConfig.screenHeightDp > 0) {
            // PulsePlay: the page's video frame takes the window's height at once: until the
            // usual fit (a moment later) it kept the page's or full screen's height, and the
            // video, centred in it, sat lower than the window (a black band, then a jump)
            final DisplayMetrics metrics = getResources().getDisplayMetrics();
            // only the video in the window, whatever way it was opened (the rest of the page and
            // the tabs hidden; undone on leaving)
            hidePlayerControlsNow();
            // with the page at its top (at once, no animation), the frame is exactly the window
            binding.appBarLayout.setExpanded(true, false);
            setHeightThumbnail(Math.round(newConfig.screenHeightDp * metrics.density), metrics);
            // measured again for the window even if its height did not change
            if (isPlayerAvailable()) {
                player.UIs().get(VideoPlayerUi.class)
                        .ifPresent(ui -> ui.getBinding().surfaceView.requestLayout());
            }
        }
        if (getView() != null) {
            if (inPictureInPicture) {
                // the window can be resized (Xiaomi): the video always fills it
                requireView().addOnLayoutChangeListener(pipLayoutListener);
            } else {
                requireView().removeOnLayoutChangeListener(pipLayoutListener);
            }
        }
        if (inPictureInPicture) {
            pipToAudio = false;
        }

        if (inPictureInPicture && pipReceiver == null) {
            pipReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(final Context context, final Intent intent) {
                    onPictureInPictureAudioOnly();
                }
            };
            ContextCompat.registerReceiver(activity, pipReceiver,
                    new IntentFilter(VideoPip.ACTION_AUDIO_ONLY),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
        } else if (!inPictureInPicture && pipReceiver != null) {
            activity.unregisterReceiver(pipReceiver);
            pipReceiver = null;
        }
        if (isPlayerAvailable()) {
            player.UIs().get(VideoPlayerUi.class).ifPresent(ui -> {
                if (inPictureInPicture) {
                    ui.hideControls(0, 0);
                }
            });
            if (pipToAudio) {
                // the window went because the sound goes on alone in the background player
                pipToAudio = false;
            } else if (closed) {
                // closing the window stops the video, as in the Twitch app
                player.pause();
            } else if (!inPictureInPicture) {
                player.useVideoAndSubtitles(true);
            }
        }
        if (!inPictureInPicture) {
            showPageAfterPictureInPicture();
            // the video drops the place it had in the window (ExpandableSurfaceView.onLayout)
            if (isPlayerAvailable()) {
                player.UIs().get(VideoPlayerUi.class)
                        .ifPresent(ui -> ui.getBinding().surfaceView.onLeftPictureInPicture());
            }
        }
        if (!inPictureInPicture && !closed && bottomSheetBehavior != null) {
            // back from the window to the big player, as in the Twitch app
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
        if (getView() != null && inPictureInPicture) {
            // fitted once the window has its final size
            schedulePipResize(requireView());
        } else if (getView() != null) {
            requireView().removeCallbacks(pipResize);
            scrollToTop();
            // the window's size is known after the next layout
            requireView().post(() -> {
                if (getView() != null) {
                    setHeightThumbnail();
                }
            });
        }
    }

    private static final int PIP_ATTEMPTS = 8;
    private static final long PIP_RETRY_MILLIS = 1000;
    private int pipAttempts = 0;
    @Nullable
    private BroadcastReceiver pipReceiver;
    private boolean pipToAudio = false;

    private final View.OnLayoutChangeListener pipLayoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (VideoPip.getActive() && bottom - top != oldBottom - oldTop) {
                    schedulePipResize(v);
                }
            };

    /**
     * VideoPrime: the video is fitted to the window once its size settles, not on every step of
     * a resize (each fit resizes the surface; many in a row made the picture ripple).
     */
    private final Runnable pipResize = () -> {
        if (getView() != null) {
            scrollToTop();
            setHeightThumbnail();
        }
    };
    private static final long PIP_RESIZE_SETTLE_MILLIS = 150;

    private void schedulePipResize(@NonNull final View view) {
        view.removeCallbacks(pipResize);
        view.postDelayed(pipResize, PIP_RESIZE_SETTLE_MILLIS);
    }

    /** VideoPrime: the window's "remove the video" button: the sound goes on, the window goes. */
    private void onPictureInPictureAudioOnly() {
        if (!isPlayerAvailable() || player.getPlayQueue() == null) {
            return;
        }
        pipToAudio = true;
        player.setRecovery();
        NavigationHelper.playOnBackgroundPlayer(activity, player.getPlayQueue(), true);
        // closes the window; the app stays in recent apps
        activity.moveTaskToBack(true);
    }

    private void showContent() {
        binding.detailContentRootHiding.setVisibility(View.VISIBLE);
    }

    protected void setInitialData(final int newServiceId,
                                  @Nullable final String newUrl,
                                  @NonNull final String newTitle,
                                  @Nullable final PlayQueue newPlayQueue) {
        this.serviceId = newServiceId;
        this.url = newUrl;
        this.title = newTitle;
        this.playQueue = newPlayQueue;
    }

    private void setErrorImage(final int imageResource) {
        if (binding == null || activity == null) {
            return;
        }

        binding.detailThumbnailImageView.setImageDrawable(
                AppCompatResources.getDrawable(requireContext(), imageResource));
        animate(binding.detailThumbnailImageView, false, 0, AnimationType.ALPHA,
                0, () -> animate(binding.detailThumbnailImageView, true, 500));
    }

    @Override
    public void handleError() {
        super.handleError();
        setErrorImage(R.drawable.not_available_monkey);

        if (binding.relatedItemsLayout != null) { // hide related streams for tablets
            binding.relatedItemsLayout.setVisibility(View.INVISIBLE);
        }

        // hide comments / related streams / description tabs
        binding.viewPager.setVisibility(View.GONE);
        binding.tabLayout.setVisibility(View.GONE);
    }

    private void hideAgeRestrictedContent() {
        showTextError(getString(R.string.restricted_video,
                getString(R.string.show_age_restricted_content_title)));
    }

    private void setupBroadcastReceiver() {
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context context, final Intent intent) {
                switch (intent.getAction()) {
                    case ACTION_SHOW_MAIN_PLAYER:
                        bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                        break;
                    case ACTION_HIDE_MAIN_PLAYER:
                        bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
                        break;
                    case ACTION_PLAYER_STARTED:
                        // If the state is not hidden we don't need to show the mini player
                        if (bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_HIDDEN) {
                            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                        }
                        // Rebound to the service if it was closed via notification or mini player
                        if (!playerHolder.isBound()) {
                            playerHolder.startService(
                                    false, VideoDetailFragment.this);
                        }
                        break;
                }
            }
        };
        final IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(ACTION_SHOW_MAIN_PLAYER);
        intentFilter.addAction(ACTION_HIDE_MAIN_PLAYER);
        intentFilter.addAction(ACTION_PLAYER_STARTED);
        ContextCompat.registerReceiver(activity, broadcastReceiver, intentFilter,
                ContextCompat.RECEIVER_EXPORTED);
    }


    /*//////////////////////////////////////////////////////////////////////////
    // Orientation listener
    //////////////////////////////////////////////////////////////////////////*/

    private void restoreDefaultOrientation() {
        stopRotationRelease();
        if (isPlayerAvailable() && player.videoPlayerSelected()) {
            toggleFullscreenIfInFullscreenMode();
        }

        // This will show systemUI and pause the player.
        // User can tap on Play button and video will be in fullscreen mode again
        // Note for tablet: trying to avoid orientation changes since it's not easy
        // to physically rotate the tablet every time
        if (activity != null && !DeviceUtils.isTablet(activity)) {
            activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Contract
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void showLoading() {

        super.showLoading();

        //if data is already cached, transition from VISIBLE -> INVISIBLE -> VISIBLE is not required
        if (!ExtractorHelper.isCached(serviceId, url, InfoCache.Type.STREAM)) {
            binding.detailContentRootHiding.setVisibility(View.INVISIBLE);
        }

        animate(binding.detailThumbnailPlayButton, false, 50);
        animate(binding.detailDurationView, false, 100);
        binding.detailPositionView.setVisibility(View.GONE);
        binding.positionView.setVisibility(View.GONE);

        binding.detailVideoTitleView.setText(title);
        binding.detailVideoTitleView.setMaxLines(collapsedTitleLines());
        animate(binding.detailVideoTitleView, true, 0);

        binding.detailToggleSecondaryControlsView.setVisibility(View.GONE);
        binding.detailTitleRootLayout.setClickable(false);
        binding.detailSecondaryControlPanel.setVisibility(View.GONE);

        if (binding.relatedItemsLayout != null) {
            if (showRelatedItems) {
                binding.relatedItemsLayout.setVisibility(
                        isFullscreen() ? View.GONE : View.INVISIBLE);
            } else {
                binding.relatedItemsLayout.setVisibility(View.GONE);
            }
        }

        CoilUtils.dispose(binding.detailThumbnailImageView);
        CoilUtils.dispose(binding.detailSubChannelThumbnailView);
        CoilUtils.dispose(binding.overlayThumbnail);
        CoilUtils.dispose(binding.detailUploaderThumbnailView);
        binding.detailThumbnailImageView.setImageBitmap(null);
        binding.detailSubChannelThumbnailView.setImageBitmap(null);
    }

    @Override
    public void handleResult(@NonNull final StreamInfo info) {
        super.handleResult(info);

        currentInfo = info;
        setInitialData(info.getServiceId(), info.getOriginalUrl(), info.getName(), playQueue);

        updateTabsLater(info);

        animate(binding.detailThumbnailPlayButton, true, 200);
        binding.detailVideoTitleView.setText(title);

        binding.detailSubChannelThumbnailView.setVisibility(View.GONE);

        if (!isEmpty(info.getSubChannelName())) {
            displayBothUploaderAndSubChannel(info);
        } else {
            displayUploaderAsSubChannel(info);
        }
        bindFollowButtons(info);

        if (info.getViewCount() >= 0) {
            if (info.getStreamType().equals(StreamType.AUDIO_LIVE_STREAM)) {
                binding.detailViewCountView.setText(Localization.listeningCount(activity,
                        info.getViewCount()));
            } else if (info.getStreamType().equals(StreamType.LIVE_STREAM)) {
                binding.detailViewCountView.setText(Localization
                        .localizeWatchingCount(activity, info.getViewCount()));
            } else {
                binding.detailViewCountView.setText(Localization
                        .localizeViewCount(activity, info.getViewCount()));
            }
            binding.detailViewCountView.setVisibility(View.VISIBLE);
        } else {
            binding.detailViewCountView.setVisibility(View.GONE);
        }

        if (info.getServiceId() == ServiceList.Twitch.getServiceId()) {
            // VideoPrime: Twitch has no likes, "disabled" would be misleading
            binding.detailThumbsDownImgView.setVisibility(View.GONE);
            binding.detailThumbsUpImgView.setVisibility(View.GONE);
            binding.detailThumbsUpCountView.setVisibility(View.GONE);
            binding.detailThumbsDownCountView.setVisibility(View.GONE);
            binding.detailThumbsDisabledView.setVisibility(View.GONE);
        } else if (info.getDislikeCount() == -1 && info.getLikeCount() == -1) {
            binding.detailThumbsDownImgView.setVisibility(View.VISIBLE);
            binding.detailThumbsUpImgView.setVisibility(View.VISIBLE);
            binding.detailThumbsUpCountView.setVisibility(View.GONE);
            binding.detailThumbsDownCountView.setVisibility(View.GONE);

            binding.detailThumbsDisabledView.setVisibility(View.VISIBLE);
        } else {
            if (info.getDislikeCount() >= 0) {
                binding.detailThumbsDownCountView.setText(Localization
                        .shortCount(activity, info.getDislikeCount()));
                binding.detailThumbsDownCountView.setVisibility(View.VISIBLE);
                binding.detailThumbsDownImgView.setVisibility(View.VISIBLE);
            } else {
                binding.detailThumbsDownCountView.setVisibility(View.GONE);
                binding.detailThumbsDownImgView.setVisibility(View.GONE);
            }

            if (info.getLikeCount() >= 0) {
                binding.detailThumbsUpCountView.setText(Localization.shortCount(activity,
                        info.getLikeCount()));
                binding.detailThumbsUpCountView.setVisibility(View.VISIBLE);
                binding.detailThumbsUpImgView.setVisibility(View.VISIBLE);
            } else {
                binding.detailThumbsUpCountView.setVisibility(View.GONE);
                binding.detailThumbsUpImgView.setVisibility(View.GONE);
            }
            binding.detailThumbsDisabledView.setVisibility(View.GONE);
        }

        if (info.getDuration() > 0) {
            binding.detailDurationView.setText(Localization.getDurationString(info.getDuration()));
            binding.detailDurationView.setBackgroundColor(
                    ContextCompat.getColor(activity, R.color.duration_background_color));
            animate(binding.detailDurationView, true, 100);
        } else if (info.getStreamType() == StreamType.LIVE_STREAM) {
            binding.detailDurationView.setText(R.string.duration_live);
            binding.detailDurationView.setBackgroundColor(
                    ContextCompat.getColor(activity, R.color.live_duration_background_color));
            animate(binding.detailDurationView, true, 100);
        } else {
            binding.detailDurationView.setVisibility(View.GONE);
        }

        binding.detailTitleRootLayout.setClickable(true);
        binding.detailToggleSecondaryControlsView.setRotation(0);
        binding.detailToggleSecondaryControlsView.setVisibility(View.VISIBLE);
        binding.detailSecondaryControlPanel.setVisibility(View.GONE);

        checkUpdateProgressInfo(info);
        CoilHelper.INSTANCE.loadDetailsThumbnail(binding.detailThumbnailImageView,
                info.getThumbnails());
        showMetaInfoInTextView(info.getMetaInfo(), binding.detailMetaInfoTextView,
                binding.detailMetaInfoSeparator, disposables);

        if (!isPlayerAvailable() || player.isStopped()) {
            updateOverlayData(info.getName(), info.getUploaderName(), info.getThumbnails());
        }

        if (!info.getErrors().isEmpty()) {
            if (!info.getErrors().isEmpty()) {
                showSnackBarError(new ErrorInfo(info.getErrors(), UserAction.REQUESTED_STREAM,
                        "Some info not extracted: " + info.getUrl(), info));
            }
        }

        binding.detailControlsDownload.setVisibility(
                StreamTypeUtil.isLiveStream(info.getStreamType()) ? View.GONE : View.VISIBLE);
        binding.detailControlsBackground.setVisibility(
                info.getAudioStreams().isEmpty() && info.getVideoStreams().isEmpty()
                        ? View.GONE : View.VISIBLE);

        final boolean noVideoStreams =
                info.getVideoStreams().isEmpty() && info.getVideoOnlyStreams().isEmpty();
        binding.detailControlsPopup.setVisibility(noVideoStreams ? View.GONE : View.VISIBLE);
        if (DeviceUtils.isTv(activity)) {
            // PulsePlay: no background player, floating window, list picker or download on a TV
            binding.detailControlsDownload.setVisibility(View.GONE);
            binding.detailControlsPlaylistAppend.setVisibility(View.GONE);
            binding.detailControlsBackground.setVisibility(View.GONE);
            binding.detailControlsPopup.setVisibility(View.GONE);
        }
        binding.detailThumbnailPlayButton.setImageResource(
                noVideoStreams ? R.drawable.ic_headset_shadow : R.drawable.ic_play_arrow_shadow);
    }

    // PulsePlay: subscribe and the bell next to the channel (only in the tablet layout)
    private void bindFollowButtons(final StreamInfo info) {
        if (binding.detailFollowButtons == null || binding.detailSubscribeButton == null
                || binding.detailNotifyButton == null) {
            return;
        }
        if (followButtons == null) {
            followButtons = new FollowButtons(binding.detailFollowButtons,
                    binding.detailSubscribeButton, binding.detailNotifyButton);
        }
        followButtons.bind(info.getServiceId(), info.getUploaderUrl(), info.getUploaderName(),
                info.getUploaderAvatars(), info.getUploaderSubscriberCount());
    }

    @Nullable
    private FollowButtons followButtons;

    private void displayUploaderAsSubChannel(final StreamInfo info) {
        binding.detailSubChannelTextView.setText(info.getUploaderName());
        binding.detailSubChannelTextView.setVisibility(View.VISIBLE);
        binding.detailSubChannelTextView.setSelected(true);

        if (info.getUploaderSubscriberCount() > -1) {
            binding.detailUploaderTextView.setText(
                    Localization.shortSubscriberCount(activity,
                            info.getUploaderSubscriberCount(), info.getServiceId()));
            binding.detailUploaderTextView.setVisibility(View.VISIBLE);
        } else {
            binding.detailUploaderTextView.setVisibility(View.GONE);
        }

        CoilHelper.INSTANCE.loadAvatar(binding.detailSubChannelThumbnailView,
                info.getUploaderAvatars());
        binding.detailSubChannelThumbnailView.setVisibility(View.VISIBLE);
        binding.detailUploaderThumbnailView.setVisibility(View.GONE);
    }

    private void displayBothUploaderAndSubChannel(final StreamInfo info) {
        binding.detailSubChannelTextView.setText(info.getSubChannelName());
        binding.detailSubChannelTextView.setVisibility(View.VISIBLE);
        binding.detailSubChannelTextView.setSelected(true);

        final StringBuilder subText = new StringBuilder();
        if (!isEmpty(info.getUploaderName())) {
            subText.append(
                    String.format(getString(R.string.video_detail_by), info.getUploaderName()));
        }
        if (info.getUploaderSubscriberCount() > -1) {
            if (subText.length() > 0) {
                subText.append(Localization.DOT_SEPARATOR);
            }
            subText.append(
                    Localization.shortSubscriberCount(activity,
                            info.getUploaderSubscriberCount(), info.getServiceId()));
        }

        if (subText.length() > 0) {
            binding.detailUploaderTextView.setText(subText);
            binding.detailUploaderTextView.setVisibility(View.VISIBLE);
            binding.detailUploaderTextView.setSelected(true);
        } else {
            binding.detailUploaderTextView.setVisibility(View.GONE);
        }

        CoilHelper.INSTANCE.loadAvatar(binding.detailSubChannelThumbnailView,
                info.getSubChannelAvatars());
        binding.detailSubChannelThumbnailView.setVisibility(View.VISIBLE);
        CoilHelper.INSTANCE.loadAvatar(binding.detailUploaderThumbnailView,
                info.getUploaderAvatars());
        binding.detailUploaderThumbnailView.setVisibility(View.VISIBLE);
    }

    public void openDownloadDialog() {
        if (currentInfo == null) {
            return;
        }

        try {
            final DownloadDialog downloadDialog = new DownloadDialog(activity, currentInfo);
            downloadDialog.show(activity.getSupportFragmentManager(), "downloadDialog");
        } catch (final Exception e) {
            ErrorUtil.showSnackbar(activity, new ErrorInfo(e, UserAction.DOWNLOAD_OPEN_DIALOG,
                    "Showing download dialog", currentInfo));
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Stream Results
    //////////////////////////////////////////////////////////////////////////*/

    private void checkUpdateProgressInfo(@NonNull final StreamInfo info) {
        if (positionSubscriber != null) {
            positionSubscriber.dispose();
        }
        if (!getResumePlaybackEnabled(activity)) {
            binding.positionView.setVisibility(View.GONE);
            binding.detailPositionView.setVisibility(View.GONE);
            return;
        }
        final HistoryRecordManager recordManager = new HistoryRecordManager(requireContext());
        positionSubscriber = recordManager.loadStreamState(info)
                .subscribeOn(Schedulers.io())
                .onErrorComplete()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(state -> {
                    updatePlaybackProgress(
                            state.getProgressMillis(), info.getDuration() * 1000);
                }, e -> {
                    // impossible since the onErrorComplete()
                }, () -> {
                    binding.positionView.setVisibility(View.GONE);
                    binding.detailPositionView.setVisibility(View.GONE);
                });
    }

    private void updatePlaybackProgress(final long progress, final long duration) {
        if (!getResumePlaybackEnabled(activity)) {
            return;
        }
        final int progressSeconds = (int) TimeUnit.MILLISECONDS.toSeconds(progress);
        final int durationSeconds = (int) TimeUnit.MILLISECONDS.toSeconds(duration);
        // If the old and the new progress values have a big difference then use animation.
        // Otherwise don't because it affects CPU
        final int progressDifference = Math.abs(binding.positionView.getProgress()
                - progressSeconds);
        binding.positionView.setMax(durationSeconds);
        if (progressDifference > 2) {
            binding.positionView.setProgressAnimated(progressSeconds);
        } else {
            binding.positionView.setProgress(progressSeconds);
        }
        final String position = Localization.getDurationString(progressSeconds);
        if (position != binding.detailPositionView.getText()) {
            binding.detailPositionView.setText(position);
        }
        if (binding.positionView.getVisibility() != View.VISIBLE) {
            animate(binding.positionView, true, 100);
            animate(binding.detailPositionView, true, 100);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Player event listener
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onViewCreated() {
        tryAddVideoPlayerView();
    }

    @Override
    public void onQueueUpdate(final PlayQueue queue) {
        playQueue = queue;
        if (DEBUG) {
            Log.d(TAG, "onQueueUpdate() called with: serviceId = ["
                    + serviceId + "], url = [" + url + "], name = ["
                    + title + "], playQueue = [" + playQueue + "]");
        }

        // Register broadcast receiver to listen to playQueue changes
        // and hide the overlayPlayQueueButton when the playQueue is empty / destroyed.
        if (playQueue != null && playQueue.getBroadcastReceiver() != null) {
            playQueue.getBroadcastReceiver().subscribe(
                    event -> updateOverlayPlayQueueButtonVisibility()
            );
        }

        // This should be the only place where we push data to stack.
        // It will allow to have live instance of PlayQueue with actual information about
        // deleted/added items inside Channel/Playlist queue and makes possible to have
        // a history of played items
        @Nullable final StackItem stackPeek = stack.peek();
        if (stackPeek != null && !stackPeek.getPlayQueue().equalStreams(queue)) {
            @Nullable final PlayQueueItem playQueueItem = queue.getItem();
            if (playQueueItem != null) {
                stack.push(new StackItem(playQueueItem.getServiceId(), playQueueItem.getUrl(),
                        playQueueItem.getTitle(), queue));
                return;
            } // else continue below
        }

        @Nullable final StackItem stackWithQueue = findQueueInStack(queue);
        if (stackWithQueue != null) {
            // On every MainPlayer service's destroy() playQueue gets disposed and
            // no longer able to track progress. That's why we update our cached disposed
            // queue with the new one that is active and have the same history.
            // Without that the cached playQueue will have an old recovery position
            stackWithQueue.setPlayQueue(queue);
        }
    }

    @Override
    public void onPlaybackUpdate(final int state,
                                 final int repeatMode,
                                 final boolean shuffled,
                                 final PlaybackParameters parameters) {
        setOverlayPlayPauseImage(player != null && player.getPlayWhenReady()
                && state != Player.STATE_COMPLETED);

        switch (state) {
            case Player.STATE_PLAYING:
                if (binding.positionView.getAlpha() != 1.0f
                        && player.getPlayQueue() != null
                        && player.getPlayQueue().getItem() != null
                        && player.getPlayQueue().getItem().getUrl().equals(url)) {
                    animate(binding.positionView, true, 100);
                    animate(binding.detailPositionView, true, 100);
                }
                break;
        }
    }

    @Override
    public void onProgressUpdate(final int currentProgress,
                                 final int duration,
                                 final int bufferPercent) {
        // Progress updates every second even if media is paused. It's useless until playing
        if (!player.isPlaying() || playQueue == null) {
            return;
        }

        if (player.getPlayQueue().getItem().getUrl().equals(url)) {
            updatePlaybackProgress(currentProgress, duration);
        }
    }

    @Override
    public void onMetadataUpdate(final StreamInfo info, final PlayQueue queue) {
        final StackItem item = findQueueInStack(queue);
        if (item != null) {
            // When PlayQueue can have multiple streams (PlaylistPlayQueue or ChannelPlayQueue)
            // every new played stream gives new title and url.
            // StackItem contains information about first played stream. Let's update it here
            item.setTitle(info.getName());
            item.setUrl(info.getUrl());
        }
        // They are not equal when user watches something in popup while browsing in fragment and
        // then changes screen orientation. In that case the fragment will set itself as
        // a service listener and will receive initial call to onMetadataUpdate()
        if (!queue.equalStreams(playQueue)) {
            return;
        }

        updateOverlayData(info.getName(), info.getUploaderName(), info.getThumbnails());
        if (currentInfo != null && info.getUrl().equals(currentInfo.getUrl())) {
            return;
        }

        currentInfo = info;
        setInitialData(info.getServiceId(), info.getUrl(), info.getName(), queue);
        setAutoPlay(false);
        // Delay execution just because it freezes the main thread, and while playing
        // next/previous video you see visual glitches
        // (when non-vertical video goes after vertical video)
        prepareAndHandleInfoIfNeededAfterDelay(info, true, 200);
    }

    @Override
    public void onPlayerError(final PlaybackException error, final boolean isCatchableException) {
        if (!isCatchableException) {
            // Properly exit from fullscreen
            toggleFullscreenIfInFullscreenMode();
            hideMainPlayerOnLoadingNewStream();
        }
    }

    @Override
    public void onServiceStopped() {
        // the binding could be null at this point, if the app is finishing
        if (binding != null) {
            setOverlayPlayPauseImage(false);
            if (currentInfo != null) {
                updateOverlayData(currentInfo.getName(),
                        currentInfo.getUploaderName(),
                        currentInfo.getThumbnails());
            }
            updateOverlayPlayQueueButtonVisibility();
        }
    }

    @Override
    public void onFullscreenStateChanged(final boolean fullscreen) {
        // PulsePlay: the room for the bars goes (or comes back) in this same frame
        applyContentPadding();
        if (!fullscreen && binding != null && getView() != null) {
            // PulsePlay: the player's box goes back to the page's height even if the early
            // return below skips setHeightThumbnail (it was fixed to the screen's in full screen)
            setHeightThumbnail();
        }
        markFullscreen(fullscreen);
        logPlacesFor(1500);
        blockPageFocus(fullscreen);
        setupBrightness();
        if (!isPlayerAndPlayerServiceAvailable()
                || player.UIs().get(MainPlayerUi.class).isEmpty()
                || getRoot().map(View::getParent).isEmpty()) {
            return;
        }

        if (fullscreen) {
            hideSystemUiIfNeeded();
            binding.overlayPlayPauseButton.requestFocus();
        } else {
            showSystemUi();
        }

        if (binding.relatedItemsLayout != null) {
            if (showRelatedItems) {
                showRelatedRow(fullscreen);
            } else {
                binding.relatedItemsLayout.setVisibility(View.GONE);
            }
        }
        scrollToTop();

        tryAddVideoPlayerView();
    }

    // PulsePlay: in full screen the remote must stay on the video: "down" must not move the focus
    // to the page underneath (title, channel, description, list), which scrolled it over the video
    private void blockPageFocus(final boolean block) {
        if (binding == null) {
            return;
        }
        final ViewGroup[] page = {binding.detailContentRootLayout, binding.viewPager,
                binding.tabLayout, binding.relatedItemsLayout};
        for (final ViewGroup group : page) {
            if (group == null) {
                continue;
            }
            // the original mode is kept in a tag, to put it back exactly
            final Object saved = group.getTag(R.id.pulseplay_focus_mode);
            if (block) {
                if (saved == null) {
                    group.setTag(R.id.pulseplay_focus_mode, group.getDescendantFocusability());
                }
                group.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                if (group.hasFocus()) {
                    group.clearFocus();
                }
            } else if (saved instanceof Integer) {
                group.setDescendantFocusability((Integer) saved);
                group.setTag(R.id.pulseplay_focus_mode, null);
            }
        }
    }

    @Override
    public void onScreenRotationButtonClicked() {
        // On Android TV screen rotation is not supported
        // In tablet user experience will be better if screen will not be rotated
        // from landscape to portrait every time.
        // Just turn on fullscreen mode in landscape orientation
        // or portrait & unlocked global orientation
        final boolean isLandscape = DeviceUtils.isLandscape(requireContext());
        if (DeviceUtils.isTv(activity) || DeviceUtils.isTablet(activity)
                && (!globalScreenOrientationLocked(activity) || isLandscape)) {
            player.UIs().get(MainPlayerUi.class).ifPresent(MainPlayerUi::toggleFullscreen);
            return;
        }

        final int newOrientation = isLandscape
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;

        activity.setRequestedOrientation(newOrientation);
        releaseRotationWhenHeld(!isLandscape);
    }

    /** PulsePlay: see {@link #releaseRotationWhenHeld}. */
    @Nullable
    private OrientationEventListener rotationRelease;

    /**
     * PulsePlay: the full-screen button is shown also with auto-rotate on. It fixes the screen
     * to the other orientation; once the user really holds the phone that way, auto-rotate
     * works again (turning the phone back then leaves full screen as usual), as in YouTube.
     *
     * @param landscape the orientation just asked for
     */
    private void releaseRotationWhenHeld(final boolean landscape) {
        stopRotationRelease();
        if (activity == null || globalScreenOrientationLocked(activity)) {
            return; // auto-rotate off: the screen stays as asked, as before
        }
        final OrientationEventListener listener = new OrientationEventListener(activity) {
            @Override
            public void onOrientationChanged(final int degrees) {
                if (degrees == ORIENTATION_UNKNOWN) {
                    return;
                }
                final boolean heldLandscape = degrees > 60 && degrees < 120
                        || degrees > 240 && degrees < 300;
                final boolean heldPortrait = degrees < 30 || degrees > 330;
                if (landscape ? heldLandscape : heldPortrait) {
                    stopRotationRelease();
                    if (activity != null && !globalScreenOrientationLocked(activity)) {
                        activity.setRequestedOrientation(
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                    }
                }
            }
        };
        if (listener.canDetectOrientation()) {
            rotationRelease = listener;
            listener.enable();
        }
    }

    private void stopRotationRelease() {
        if (rotationRelease != null) {
            rotationRelease.disable();
            rotationRelease = null;
        }
    }

    /*
     * Will scroll down to description view after long click on moreOptionsButton
     * */
    @Override
    public void onMoreOptionsLongClicked() {
        final CoordinatorLayout.LayoutParams params =
                (CoordinatorLayout.LayoutParams) binding.appBarLayout.getLayoutParams();
        final AppBarLayout.Behavior behavior = (AppBarLayout.Behavior) params.getBehavior();
        final ValueAnimator valueAnimator = ValueAnimator
                .ofInt(0, -binding.playerPlaceholder.getHeight());
        valueAnimator.setInterpolator(new DecelerateInterpolator());
        valueAnimator.addUpdateListener(animation -> {
            behavior.setTopAndBottomOffset((int) animation.getAnimatedValue());
            binding.appBarLayout.requestLayout();
        });
        valueAnimator.setInterpolator(new DecelerateInterpolator());
        valueAnimator.setDuration(500);
        valueAnimator.start();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Player related utils
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * PulsePlay: tells the page's header (FlingBehavior) that the video fills the screen, so it
     * does not move under it: neither to show a focused control (the controls take the focus
     * when they appear) nor with a small drag of a finger touching the video. That moved the
     * video a little up and back each time the controls showed.
     *
     * @param fullscreen whether the video fills the screen now
     */
    private void markFullscreen(final boolean fullscreen) {
        if (bottomSheetBehavior instanceof CustomBottomSheetBehavior) {
            final CustomBottomSheetBehavior sheet = (CustomBottomSheetBehavior) bottomSheetBehavior;
            final int before = sheet.getExpandedOffset();
            sheet.setFullscreen(fullscreen);
            final View sheetView = activity == null ? null
                    : activity.findViewById(R.id.fragment_player_holder);
            if (before != sheet.getExpandedOffset() && sheetView != null) {
                sheetView.requestLayout();
            }
        }
        if (binding != null) {
            binding.appBarLayout.setTag(R.id.pulseplay_fullscreen,
                    fullscreen ? Boolean.TRUE : null);
            if (fullscreen && lastAppBarVerticalOffset != 0) {
                binding.appBarLayout.setExpanded(true, false);
            }
        }
    }

    /**
     * PulsePlay: while the video page is open, the app keeps the room for the system bars
     * itself (padding on the content) instead of the window doing it. The window took ~330 ms
     * to notice the bars had gone after the phone turned (log of the user's Android 17 phone:
     * the page stayed 152 px down), and the rotation animation is made from that first frame:
     * a black band at the top. Now full screen drops the padding in the same frame.
     */
    private boolean pageEdgeToEdge = false;
    @NonNull
    private Insets lastBars = Insets.NONE;

    private void setPageEdgeToEdge(final boolean wanted) {
        if (activity == null) {
            return;
        }
        final boolean on = wanted && !DeviceUtils.isInMultiWindow(activity);
        final View content = activity.findViewById(android.R.id.content);
        if (content == null || pageEdgeToEdge == on) {
            applyContentPadding();
            return;
        }
        pageEdgeToEdge = on;
        if (on) {
            // the bars as they are now, so that the first frame keeps the same layout
            final WindowInsetsCompat now = ViewCompat.getRootWindowInsets(content);
            if (now != null) {
                lastBars = now.getInsets(WindowInsetsCompat.Type.systemBars());
            }
            ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
                if (!isFullscreen()) {
                    // (in full screen the bars are hidden: the ones from before are kept for
                    // the way back, so that the page does not sit under them for a moment)
                    lastBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                }
                applyContentPadding();
                // in full screen the player still needs the camera hole (cut-out) insets;
                // otherwise the content already keeps the room, as the window did
                return isFullscreen() ? insets : WindowInsetsCompat.CONSUMED;
            });
            WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
            applyContentPadding();
        } else {
            ViewCompat.setOnApplyWindowInsetsListener(content, null);
            content.setPadding(0, 0, 0, 0);
            WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), true);
        }
    }

    /**
     * PulsePlay (diagnosis, "Registro de la ventana flotante"): for a moment after full screen
     * changes, logs where the parts that can push the page down are each time they move: the
     * content's padding, the sheet's top, the app's toolbar and the window's insets. A band of
     * ~152 px stayed above the video for ~330 ms after turning the phone.
     *
     * @param millis how long to keep logging
     */
    private void logPlacesFor(final long millis) {
        if (activity == null) {
            return;
        }
        final View decor = activity.getWindow().getDecorView();
        final long until = android.os.SystemClock.uptimeMillis() + millis;
        final String[] last = {""};
        final ViewTreeObserver.OnPreDrawListener[] holder =
                new ViewTreeObserver.OnPreDrawListener[1];
        holder[0] = () -> {
            if (android.os.SystemClock.uptimeMillis() > until || activity == null) {
                decor.getViewTreeObserver().removeOnPreDrawListener(holder[0]);
                return true;
            }
            final View content = activity.findViewById(android.R.id.content);
            final View sheet = activity.findViewById(R.id.fragment_player_holder);
            final View toolbar = activity.findViewById(R.id.toolbar_layout);
            final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(decor);
            final String now = "decor=" + decor.getWidth() + "x" + decor.getHeight()
                    + " contentPad=" + (content == null ? "-" : content.getPaddingTop())
                    + " contentTop=" + (content == null ? "-" : content.getTop())
                    + " sheetTop=" + (sheet == null ? "-"
                            : sheet.getTop() + "/h" + sheet.getHeight())
                    + " offset=" + (bottomSheetBehavior == null ? "-"
                            : bottomSheetBehavior.getExpandedOffset())
                    + " toolbarTop=" + (toolbar == null ? "-" : toolbar.getTop())
                    + " e2e=" + pageEdgeToEdge + " fs=" + isFullscreen()
                    + " bars=" + (insets == null ? "-"
                            : insets.getInsets(WindowInsetsCompat.Type.systemBars()));
            if (!now.equals(last[0])) {
                last[0] = now;
                PipLog.log("place " + now);
            }
            return true;
        };
        decor.getViewTreeObserver().addOnPreDrawListener(holder[0]);
    }

    private void applyContentPadding() {
        if (!pageEdgeToEdge || activity == null) {
            return;
        }
        final View content = activity.findViewById(android.R.id.content);
        if (content == null) {
            return;
        }
        final Insets bars = isFullscreen() ? Insets.NONE : lastBars;
        if (content.getPaddingLeft() != bars.left || content.getPaddingTop() != bars.top
                || content.getPaddingRight() != bars.right
                || content.getPaddingBottom() != bars.bottom) {
            content.setPadding(bars.left, bars.top, bars.right, bars.bottom);
        }
    }

    /** PulsePlay: whether hideSystemUi hid the bars and nothing brought them back yet. */
    private boolean systemUiHidden = false;

    /**
     * PulsePlay: the bars come back when the page is lowered or closed, if full screen hid them
     * (they are no longer brought back while the sheet is dragged, and closing from full screen
     * may not reach onFullscreenStateChanged).
     */
    private void showSystemUiIfHidden() {
        markFullscreen(false);
        setPageEdgeToEdge(false);
        if (systemUiHidden) {
            showSystemUi();
        }
    }

    private void showSystemUi() {
        if (DEBUG) {
            Log.d(TAG, "showSystemUi() called");
        }

        if (activity == null) {
            return;
        }
        systemUiHidden = false;

        // Prevent jumping of the player on devices with cutout
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activity.getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        }
        activity.getWindow().getDecorView().setSystemUiVisibility(0);
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        // VideoPrime: the status bar goes back to the app's dark header, not to the accent colour
        activity.getWindow().setStatusBarColor(ThemeHelper.resolveColorFromAttr(
                requireContext(), androidx.appcompat.R.attr.colorPrimaryDark));
    }

    private void hideSystemUi() {
        if (DEBUG) {
            Log.d(TAG, "hideSystemUi() called");
        }

        if (activity == null) {
            return;
        }
        systemUiHidden = true;

        // Prevent jumping of the player on devices with cutout
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activity.getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        int visibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

        // In multiWindow mode status bar is not transparent for devices with cutout
        // if I include this flag. So without it is better in this case
        final boolean isInMultiWindow = DeviceUtils.isInMultiWindow(activity);
        if (!isInMultiWindow) {
            visibility |= View.SYSTEM_UI_FLAG_FULLSCREEN;
        }
        activity.getWindow().getDecorView().setSystemUiVisibility(visibility);

        if (isInMultiWindow || isFullscreen()) {
            activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
            activity.getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    }

    // Listener implementation
    @Override
    public void hideSystemUiIfNeeded() {
        if (isFullscreen()
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            hideSystemUi();
        }
    }

    private boolean isFullscreen() {
        return isPlayerAvailable() && player.UIs().get(VideoPlayerUi.class)
                .map(VideoPlayerUi::isFullscreen).orElse(false);
    }

    private boolean playerIsNotStopped() {
        return isPlayerAvailable() && !player.isStopped();
    }

    private void restoreDefaultBrightness() {
        final WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        if (lp.screenBrightness == -1) {
            return;
        }

        // Restore the old  brightness when fragment.onPause() called or
        // when a player is in portrait
        lp.screenBrightness = -1;
        activity.getWindow().setAttributes(lp);
    }

    private void setupBrightness() {
        if (activity == null) {
            return;
        }

        final WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        if (!isFullscreen() || bottomSheetState != BottomSheetBehavior.STATE_EXPANDED) {
            // Apply system brightness when the player is not in fullscreen
            restoreDefaultBrightness();
        } else {
            // Do not restore if user has disabled brightness gesture
            if (!PlayerHelper.getActionForRightGestureSide(activity)
                    .equals(getString(R.string.brightness_control_key))
                    && !PlayerHelper.getActionForLeftGestureSide(activity)
                    .equals(getString(R.string.brightness_control_key))) {
                return;
            }
            // Restore already saved brightness level
            final float brightnessLevel = PlayerHelper.getScreenBrightness(activity);
            if (brightnessLevel == lp.screenBrightness) {
                return;
            }
            lp.screenBrightness = brightnessLevel;
            activity.getWindow().setAttributes(lp);
        }
    }

    /**
     * Make changes to the UI to accommodate for better usability on bigger screens such as TVs
     * or in Android's desktop mode (DeX etc).
     */
    private void accommodateForTvAndDesktopMode() {
        if (DeviceUtils.isTv(getContext())) {
            // remove ripple effects from detail controls
            final int transparent = ContextCompat.getColor(requireContext(),
                    R.color.transparent_background_color);
            binding.detailControlsPlaylistAppend.setBackgroundColor(transparent);
            binding.detailControlsBackground.setBackgroundColor(transparent);
            binding.detailControlsPopup.setBackgroundColor(transparent);
            binding.detailControlsDownload.setBackgroundColor(transparent);
            binding.detailControlsShare.setBackgroundColor(transparent);
            binding.detailControlsOpenInBrowser.setBackgroundColor(transparent);
            binding.detailControlsPlayWithKodi.setBackgroundColor(transparent);
        }
        if (DeviceUtils.isDesktopMode(getContext())) {
            // Remove the "hover" overlay (since it is visible on all mouse events and interferes
            // with the video content being played)
            binding.detailThumbnailRootLayout.setForeground(null);
        }
    }

    /**
     * PulsePlay: the page is down as the mini player (or closed).
     *
     * @return whether the page is collapsed or hidden
     */
    public boolean isMinimized() {
        return bottomSheetBehavior != null
                && (bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED
                || bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_HIDDEN);
    }

    /**
     * PulsePlay: whether a video is on screen: its page open (or full screen) with the video
     * player.
     *
     * @return whether turning the phone should keep the video's surface
     */
    public boolean isShowingVideo() {
        return getView() != null && isPlayerAvailable() && player.videoPlayerSelected()
                && bottomSheetBehavior != null
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED;
    }

    /**
     * PulsePlay: the phone was turned and the activity was not recreated (see
     * MainActivity.onConfigurationChanged): what a recreation did when the player connected
     * again, without losing the video's surface. In landscape the video goes full screen; back
     * in portrait it leaves it.
     */
    public void onOrientationChanged() {
        if (getView() == null) {
            return;
        }
        if (isPlayerAvailable() && player.videoPlayerSelected()) {
            hideSystemUiIfNeeded();
            final Optional<MainPlayerUi> playerUi = player.UIs().get(MainPlayerUi.class);
            if (DeviceUtils.isLandscape(requireContext())) {
                checkLandscape();
            } else if (playerUi.map(ui -> ui.isFullscreen() && !ui.isVerticalVideo())
                    .orElse(false)) {
                playerUi.ifPresent(MainPlayerUi::toggleFullscreen);
            }
            updateOverlayPlayQueueButtonVisibility();
        }
        // the new screen size is known after the next layout
        requireView().post(() -> {
            if (getView() != null) {
                setHeightThumbnail();
            }
        });
    }

    private void checkLandscape() {
        if ((!player.isPlaying() && player.getPlayQueue() != playQueue)
                || player.getPlayQueue() == null) {
            setAutoPlay(true);
        }

        player.UIs().get(MainPlayerUi.class).ifPresent(MainPlayerUi::checkLandscape);
        // Let's give a user time to look at video information page if video is not playing
        if (globalScreenOrientationLocked(activity) && !player.isPlaying()) {
            player.play();
        }
    }

    /*
     * Means that the player fragment was swiped away via BottomSheetLayout
     * and is empty but ready for any new actions. See cleanUp()
     * */
    private boolean wasCleared() {
        return url == null;
    }

    @Nullable
    private StackItem findQueueInStack(final PlayQueue queue) {
        StackItem item = null;
        final Iterator<StackItem> iterator = stack.descendingIterator();
        while (iterator.hasNext()) {
            final StackItem next = iterator.next();
            if (next.getPlayQueue().equalStreams(queue)) {
                item = next;
                break;
            }
        }
        return item;
    }

    private void replaceQueueIfUserConfirms(final Runnable onAllow) {
        @Nullable final PlayQueue activeQueue = isPlayerAvailable() ? player.getPlayQueue() : null;

        // Player will have STATE_IDLE when a user pressed back button
        if (isClearingQueueConfirmationRequired(activity)
                && playerIsNotStopped()
                && activeQueue != null
                && !activeQueue.equalStreams(playQueue)) {
            showClearingQueueConfirmation(onAllow);
        } else {
            onAllow.run();
        }
    }

    private void showClearingQueueConfirmation(final Runnable onAllow) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.clear_queue_confirmation_description)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    onAllow.run();
                    dialog.dismiss();
                })
                .show();
    }

    private void showExternalVideoPlaybackDialog() {
        if (currentInfo == null) {
            return;
        }

        final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle(R.string.select_quality_external_players);
        builder.setNeutralButton(R.string.open_in_browser, (dialog, i) ->
                ShareUtils.openUrlInBrowser(requireActivity(), url));

        final List<VideoStream> videoStreamsForExternalPlayers =
                ListHelper.getSortedStreamVideosList(
                        activity,
                        getUrlAndNonTorrentStreams(currentInfo.getVideoStreams()),
                        getUrlAndNonTorrentStreams(currentInfo.getVideoOnlyStreams()),
                        false,
                        false
                );

        if (videoStreamsForExternalPlayers.isEmpty()) {
            builder.setMessage(R.string.no_video_streams_available_for_external_players);
            builder.setPositiveButton(R.string.ok, null);

        } else {
            final int selectedVideoStreamIndexForExternalPlayers =
                    ListHelper.getDefaultResolutionIndex(activity, videoStreamsForExternalPlayers);
            final CharSequence[] resolutions = videoStreamsForExternalPlayers.stream()
                    .map(VideoStream::getResolution).toArray(CharSequence[]::new);

            builder.setSingleChoiceItems(resolutions, selectedVideoStreamIndexForExternalPlayers,
                    null);
            builder.setNegativeButton(R.string.cancel, null);
            builder.setPositiveButton(R.string.ok, (dialog, i) -> {
                final int index = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                // We don't have to manage the index validity because if there is no stream
                // available for external players, this code will be not executed and if there is
                // no stream which matches the default resolution, 0 is returned by
                // ListHelper.getDefaultResolutionIndex.
                // The index cannot be outside the bounds of the list as its always between 0 and
                // the list size - 1, .
                startOnExternalPlayer(activity, currentInfo,
                        videoStreamsForExternalPlayers.get(index));
            });
        }
        builder.show();
    }

    private void showExternalAudioPlaybackDialog() {
        if (currentInfo == null) {
            return;
        }

        final List<AudioStream> audioStreams = getUrlAndNonTorrentStreams(
                currentInfo.getAudioStreams());
        final List<AudioStream> audioTracks =
                ListHelper.getFilteredAudioStreams(activity, audioStreams);

        if (audioTracks.isEmpty()) {
            Toast.makeText(activity, R.string.no_audio_streams_available_for_external_players,
                    Toast.LENGTH_SHORT).show();
        } else if (audioTracks.size() == 1) {
            startOnExternalPlayer(activity, currentInfo, audioTracks.get(0));
        } else {
            final int selectedAudioStream =
                    ListHelper.getDefaultAudioFormat(activity, audioTracks);
            final CharSequence[] trackNames = audioTracks.stream()
                    .map(audioStream -> Localization.audioTrackName(activity, audioStream))
                    .toArray(CharSequence[]::new);

            new AlertDialog.Builder(activity)
                    .setTitle(R.string.select_audio_track_external_players)
                    .setNeutralButton(R.string.open_in_browser, (dialog, i) ->
                            ShareUtils.openUrlInBrowser(requireActivity(), url))
                    .setSingleChoiceItems(trackNames, selectedAudioStream, null)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.ok, (dialog, i) -> {
                        final int index = ((AlertDialog) dialog).getListView()
                                .getCheckedItemPosition();
                        startOnExternalPlayer(activity, currentInfo, audioTracks.get(index));
                    })
                    .show();
        }
    }

    /*
     * Remove unneeded information while waiting for a next task
     * */
    private void cleanUp() {
        // New beginning
        stack.clear();
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        playerHolder.stopService();
        setInitialData(0, null, "", null);
        currentInfo = null;
        updateOverlayData(null, null, List.of());
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Bottom mini player
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * That's for Android TV support. Move focus from main fragment to the player or back
     * based on what is currently selected
     *
     * @param toMain if true than the main fragment will be focused or the player otherwise
     */
    private void moveFocusToMainFragment(final boolean toMain) {
        setupBrightness();
        final ViewGroup mainFragment = requireActivity().findViewById(R.id.fragment_holder);
        // Hamburger button steels a focus even under bottomSheet
        final Toolbar toolbar = requireActivity().findViewById(R.id.toolbar);
        final int afterDescendants = ViewGroup.FOCUS_AFTER_DESCENDANTS;
        final int blockDescendants = ViewGroup.FOCUS_BLOCK_DESCENDANTS;
        // PulsePlay: the sections (rail on TV/tablet) are under the player too: with the remote
        // the focus went to them behind a full-screen video (a white frame over the video)
        final ViewGroup sections = BottomBar.view(requireActivity());
        if (sections != null) {
            sections.setDescendantFocusability(toMain ? afterDescendants : blockDescendants);
        }
        if (toMain) {
            mainFragment.setDescendantFocusability(afterDescendants);
            toolbar.setDescendantFocusability(afterDescendants);
            ((ViewGroup) requireView()).setDescendantFocusability(blockDescendants);
            // Only focus the mainFragment if the mainFragment (e.g. search-results)
            // or the toolbar (e.g. Textfield for search) don't have focus.
            // This was done to fix problems with the keyboard input, see also #7490
            if (!mainFragment.hasFocus() && !toolbar.hasFocus()) {
                mainFragment.requestFocus();
            }
        } else {
            mainFragment.setDescendantFocusability(blockDescendants);
            toolbar.setDescendantFocusability(blockDescendants);
            ((ViewGroup) requireView()).setDescendantFocusability(afterDescendants);
            // Only focus the player if it not already has focus
            if (!binding.getRoot().hasFocus()) {
                binding.detailThumbnailRootLayout.requestFocus();
            }
        }
    }

    /**
     * When the mini player exists the view underneath it is not touchable.
     * Bottom padding should be equal to the mini player's height in this case
     *
     * @param showMore whether main fragment should be expanded or not
     */
    private void manageSpaceAtTheBottom(final boolean showMore) {
        // VideoPrime: the room for the mini player and the bottom bar is managed together
        BottomBar.setMiniPlayerShown(requireActivity(), !showMore);
    }

    /**
     * @return the collapsed player's height: the mini player plus, on the main screen,
     * VideoPrime's bottom navigation bar that is drawn over the lower part of the sheet
     */
    private int getPeekHeight() {
        return getResources().getDimensionPixelSize(R.dimen.mini_player_height)
                + BottomBar.shownHeight(activity);
    }

    /**
     * VideoPrime: called when the bottom navigation bar appears or disappears, so the mini
     * player stays right above it.
     */
    public void updatePeekHeight() {
        if (bottomSheetBehavior != null
                && bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_HIDDEN) {
            bottomSheetBehavior.setPeekHeight(getPeekHeight());
        }
    }

    private void setupBottomPlayer() {
        final CoordinatorLayout.LayoutParams params =
                (CoordinatorLayout.LayoutParams) binding.appBarLayout.getLayoutParams();
        final AppBarLayout.Behavior behavior = (AppBarLayout.Behavior) params.getBehavior();

        final FrameLayout bottomSheetLayout = activity.findViewById(R.id.fragment_player_holder);
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheetLayout);
        bottomSheetBehavior.setState(lastStableBottomSheetState);
        updateBottomSheetState(lastStableBottomSheetState);

        if (bottomSheetState != BottomSheetBehavior.STATE_HIDDEN) {
            manageSpaceAtTheBottom(false);
            bottomSheetBehavior.setPeekHeight(getPeekHeight());
            if (bottomSheetState == BottomSheetBehavior.STATE_COLLAPSED) {
                binding.overlayLayout.setAlpha(MAX_OVERLAY_ALPHA);
            } else if (bottomSheetState == BottomSheetBehavior.STATE_EXPANDED) {
                binding.overlayLayout.setAlpha(0);
                setOverlayElementsClickable(false);
            }
        }

        bottomSheetCallback = new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull final View bottomSheet, final int newState) {
                updateBottomSheetState(newState);
                armPictureInPicture();
                if ((newState == BottomSheetBehavior.STATE_COLLAPSED
                        || newState == BottomSheetBehavior.STATE_HIDDEN)
                        && activity instanceof MainActivity) {
                    final MainActivity main = (MainActivity) activity;
                    main.getWindow().getDecorView().post(main::recreateIfPending);
                }
                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    sheetWasExpanded = true;
                } else if (sheetWasExpanded && (newState == BottomSheetBehavior.STATE_COLLAPSED
                        || newState == BottomSheetBehavior.STATE_HIDDEN)) {
                    // PulsePlay: the screen under the page is seen again (the Home updates);
                    // only after the page was open, not while a video is starting
                    sheetWasExpanded = false;
                    PlayerSheetEvents.onLowered();
                }

                switch (newState) {
                    case BottomSheetBehavior.STATE_HIDDEN:
                        showSystemUiIfHidden();
                        blockPageFocus(false);
                        moveFocusToMainFragment(true);
                        manageSpaceAtTheBottom(true);

                        bottomSheetBehavior.setPeekHeight(0);
                        BottomBar.onSheetSlide(activity, 0);
                        cleanUp();
                        break;
                    case BottomSheetBehavior.STATE_EXPANDED:
                        moveFocusToMainFragment(false);
                        manageSpaceAtTheBottom(false);

                        bottomSheetBehavior.setPeekHeight(getPeekHeight());
                        BottomBar.onSheetSlide(activity, 1);
                        // Disable click because overlay buttons located on top of buttons
                        // from the player
                        setOverlayElementsClickable(false);
                        setPageEdgeToEdge(true);
                        hideSystemUiIfNeeded();
                        // PulsePlay: back from the mini player still in full screen (the state
                        // did not change, so onFullscreenStateChanged does not come again)
                        markFullscreen(isFullscreen());
                        // Conditions when the player should be expanded to fullscreen
                        if (DeviceUtils.isLandscape(requireContext())
                                && isPlayerAvailable()
                                && player.isPlaying()
                                && !isFullscreen()
                                && !DeviceUtils.isTablet(activity)) {
                            player.UIs().get(MainPlayerUi.class)
                                    .ifPresent(MainPlayerUi::toggleFullscreen);
                        }
                        setOverlayLook(binding.appBarLayout, behavior, 1);
                        break;
                    case BottomSheetBehavior.STATE_COLLAPSED:
                        showSystemUiIfHidden();
                        blockPageFocus(false);
                        moveFocusToMainFragment(true);
                        manageSpaceAtTheBottom(false);

                        bottomSheetBehavior.setPeekHeight(getPeekHeight());
                        BottomBar.onSheetSlide(activity, 0);

                        // Re-enable clicks
                        setOverlayElementsClickable(true);
                        if (isPlayerAvailable()) {
                            player.UIs().get(MainPlayerUi.class)
                                    .ifPresent(MainPlayerUi::closeItemsList);
                        }
                        setOverlayLook(binding.appBarLayout, behavior, 0);
                        break;
                    case BottomSheetBehavior.STATE_DRAGGING:
                    case BottomSheetBehavior.STATE_SETTLING:
                        // PulsePlay: the system bars are NOT brought back here any more. A
                        // touch on the full-screen video that moved the finger a little made
                        // the sheet "drag" for a moment: the bars came in (and the cut-out
                        // mode changed), the page moved under the video and back. They come
                        // back when full screen really ends (onFullscreenStateChanged).
                        PipLog.log("sheet " + (newState == BottomSheetBehavior.STATE_DRAGGING
                                ? "dragging" : "settling") + " fullscreen=" + isFullscreen());
                        if (isPlayerAvailable()) {
                            player.UIs().get(MainPlayerUi.class).ifPresent(ui -> {
                                if (ui.isControlsVisible()) {
                                    ui.hideControls(0, 0);
                                }
                            });
                        }
                        break;
                    case BottomSheetBehavior.STATE_HALF_EXPANDED:
                        break;
                }
            }

            @Override
            public void onSlide(@NonNull final View bottomSheet, final float slideOffset) {
                setOverlayLook(binding.appBarLayout, behavior, slideOffset);
                BottomBar.onSheetSlide(activity, slideOffset);
            }
        };

        bottomSheetBehavior.addBottomSheetCallback(bottomSheetCallback);

        // User opened a new page and the player will hide itself
        activity.getSupportFragmentManager().addOnBackStackChangedListener(() -> {
            if (bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
        });
    }

    private void updateOverlayPlayQueueButtonVisibility() {
        final boolean isPlayQueueEmpty =
                player == null // no player => no play queue :)
                        || player.getPlayQueue() == null
                        || player.getPlayQueue().isEmpty();
        if (binding != null) {
            // binding is null when rotating the device...
            binding.overlayPlayQueueButton.setVisibility(
                    isPlayQueueEmpty ? View.GONE : View.VISIBLE);
        }
    }

    private void updateOverlayData(@Nullable final String overlayTitle,
                                   @Nullable final String uploader,
                                   @NonNull final List<Image> thumbnails) {
        binding.overlayTitleTextView.setText(isEmpty(overlayTitle) ? "" : overlayTitle);
        binding.overlayChannelTextView.setText(isEmpty(uploader) ? "" : uploader);
        binding.overlayThumbnail.setImageDrawable(null);
        CoilHelper.INSTANCE.loadDetailsThumbnail(binding.overlayThumbnail, thumbnails);
    }

    private void setOverlayPlayPauseImage(final boolean playerIsPlaying) {
        // PulsePlay: the icon changes from play into pause (and back) with an animation
        final boolean animate = overlayPlayPause != null
                && binding.overlayPlayPauseButton.getDrawable() == overlayPlayPause;
        if (overlayPlayPause == null) {
            overlayPlayPause = new PlayPauseDrawable(requireContext());
        }
        overlayPlayPause.setPlaying(playerIsPlaying, animate);
        if (!animate) {
            binding.overlayPlayPauseButton.setImageDrawable(overlayPlayPause);
        }
        binding.overlayPlayPauseButton.setContentDescription(
                getString(playerIsPlaying ? R.string.pause : R.string.play));
    }

    @Nullable
    private PlayPauseDrawable overlayPlayPause;

    private void setOverlayLook(final AppBarLayout appBar,
                                final AppBarLayout.Behavior behavior,
                                final float slideOffset) {
        // SlideOffset < 0 when mini player is about to close via swipe.
        // Stop animation in this case
        if (behavior == null || slideOffset < 0) {
            return;
        }
        binding.overlayLayout.setAlpha(Math.min(MAX_OVERLAY_ALPHA, 1 - slideOffset));
        // These numbers are not special. They just do a cool transition
        behavior.setTopAndBottomOffset(
                (int) (-binding.detailThumbnailImageView.getHeight() * 2 * (1 - slideOffset) / 3));
        appBar.requestLayout();
    }

    private void setOverlayElementsClickable(final boolean enable) {
        binding.overlayThumbnail.setClickable(enable);
        binding.overlayThumbnail.setLongClickable(enable);
        binding.overlayMetadataLayout.setClickable(enable);
        binding.overlayMetadataLayout.setLongClickable(enable);
        binding.overlayButtonsLayout.setClickable(enable);
        binding.overlayPlayQueueButton.setClickable(enable);
        binding.overlayPlayPauseButton.setClickable(enable);
        binding.overlayCloseButton.setClickable(enable);
    }

    // helpers to check the state of player and playerService
    boolean isPlayerAvailable() {
        return player != null;
    }

    boolean isPlayerServiceAvailable() {
        return playerService != null;
    }

    boolean isPlayerAndPlayerServiceAvailable() {
        return player != null && playerService != null;
    }

    public Optional<View> getRoot() {
        return Optional.ofNullable(player)
                .flatMap(player1 -> player1.UIs().get(VideoPlayerUi.class))
                .map(playerUi -> playerUi.getBinding().getRoot());
    }

    private void updateBottomSheetState(final int newState) {
        bottomSheetState = newState;
        if (newState != BottomSheetBehavior.STATE_DRAGGING
                && newState != BottomSheetBehavior.STATE_SETTLING) {
            lastStableBottomSheetState = newState;
        }
    }
}
