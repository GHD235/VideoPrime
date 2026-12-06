/*
 * Created by Christian Schabesberger on 02.08.16.
 * <p>
 * Copyright (C) Christian Schabesberger 2016 <chris.schabesberger@mailbox.org>
 * DownloadActivity.java is part of NewPipe.
 * <p>
 * NewPipe is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * <p>
 * NewPipe is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with NewPipe.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.schabi.newpipe;

import android.app.PictureInPictureUiState;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentContainerView;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;
import androidx.preference.PreferenceManager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.schedulers.Schedulers;

import org.schabi.newpipe.videoprime.PipLog;
import org.schabi.newpipe.database.subscription.NotificationMode;
import org.schabi.newpipe.databinding.ActivityMainBinding;
import org.schabi.newpipe.databinding.DrawerHeaderBinding;
import org.schabi.newpipe.databinding.DrawerLayoutBinding;
import org.schabi.newpipe.databinding.ToolbarLayoutBinding;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.fragments.BackPressable;
import org.schabi.newpipe.fragments.MainFragment;
import org.schabi.newpipe.fragments.detail.VideoDetailFragment;
import org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment;
import org.schabi.newpipe.fragments.list.search.SearchFragment;
import org.schabi.newpipe.local.feed.FeedDatabaseManager;
import org.schabi.newpipe.local.feed.notifications.NotificationWorker;
import org.schabi.newpipe.local.feed.notifications.ScheduleOptions;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.PlayerService;
import org.schabi.newpipe.player.event.OnKeyDownListener;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.ui.MainPlayerUi;
import org.schabi.newpipe.settings.UpdateSettingsFragment;
import org.schabi.newpipe.settings.migration.MigrationManager;
import org.schabi.newpipe.util.image.PreferredImageQuality;
import org.schabi.newpipe.util.image.ImageStrategy;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.videoprime.StartupSplash;
import org.schabi.newpipe.videoprime.StreamPrefetch;
import org.schabi.newpipe.videoprime.LastExitReport;
import org.schabi.newpipe.videoprime.UpdateNotice;
import org.schabi.newpipe.videoprime.VideoPip;
import org.schabi.newpipe.videoprime.sync.SyncManager;
import org.schabi.newpipe.util.KioskTranslator;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.PermissionHelper;
import org.schabi.newpipe.util.ReleaseVersionUtil;
import org.schabi.newpipe.util.SerializedCache;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.util.StateSaver;
import org.schabi.newpipe.util.ThemeHelper;
import org.schabi.newpipe.videoprime.BackgroundPermission;
import org.schabi.newpipe.videoprime.BottomBar;
import org.schabi.newpipe.videoprime.OfflineMusic;
import org.schabi.newpipe.views.FocusOverlayView;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

public class MainActivity extends AppCompatActivity {
    private static final String VIDEOPRIME_POPUP_ON_EXIT_DONE = "videoprime_popup_on_exit_done";
    private static final String VIDEOPRIME_FEED_15_MIN_DONE = "videoprime_feed_15_min_done";
    private static final String VIDEOPRIME_IMPORTED_BELLS_DONE = "videoprime_imported_bells_done";
    private static final String VIDEOPRIME_BEST_QUALITY_DONE = "videoprime_best_quality_done";
    private static final String PULSEPLAY_HIGH_RESOLUTIONS_DONE = "pulseplay_high_resolutions_done";
    private static final String PULSEPLAY_MAX_QUALITY_DONE = "pulseplay_max_quality_done";
    private static final String PULSEPLAY_SQUARE_COVERS_DONE = "pulseplay_square_covers_done";
    private static final String PULSEPLAY_AUTOPLAY_ALWAYS_DONE = "pulseplay_autoplay_always_done";
    private static final String PULSEPLAY_NO_TUNNELING_DONE = "pulseplay_no_tunneling_done";
    private static final String PULSEPLAY_TV_TUNNELING_DONE = "pulseplay_tv_tunneling_done";
    private static final String PULSEPLAY_AUTOPLAY_NEXT_DONE = "pulseplay_autoplay_next_done";
    private static final String VIDEOPRIME_NOTIFICATIONS_ON_DONE =
            "videoprime_notifications_on_done";
    private static final String VIDEOPRIME_NOTIFICATIONS_ON_DB_DONE =
            "videoprime_notifications_on_db_done";
    private static final String VIDEOPRIME_HIGH_IMAGES_DONE = "videoprime_high_images_done";
    private static final String VIDEOPRIME_SHORTS_DUPLICATES_DONE =
            "videoprime_shorts_duplicates_done";
    private static final String TAG = "MainActivity";
    // PulsePlay: only debug builds log; the "continuous" APK the user installs is a release build
    public static final boolean DEBUG = BuildConfig.DEBUG;

    private ActivityMainBinding mainBinding;
    /** VideoPrime: the orientation the layout was made for (see onConfigurationChanged). */
    private static final int WIDE_LAYOUT_DP = 600;
    private int lastOrientation;
    /** PulsePlay: whether the layout in use is the wide one (rail, 600 dp or more). */
    private boolean inflatedWide;
    /** PulsePlay: the phone was turned under a video: recreate once the video leaves. */
    private boolean pendingRecreate;
    private DrawerHeaderBinding drawerHeaderBinding;
    private DrawerLayoutBinding drawerLayoutBinding;
    private ToolbarLayoutBinding toolbarLayoutBinding;


    private boolean servicesShown = false;

    private BroadcastReceiver broadcastReceiver;

    private static final int ITEM_ID_SUBSCRIPTIONS = -1;
    private static final int ITEM_ID_FEED = -2;
    private static final int ITEM_ID_BOOKMARKS = -3;
    private static final int ITEM_ID_DOWNLOADS = -4;
    private static final int ITEM_ID_HISTORY = -5;
    private static final int ITEM_ID_SETTINGS = 0;
    private static final int ITEM_ID_ABOUT = 2;

    private static final int ORDER = 0;
    public static final String KEY_IS_IN_BACKGROUND = "is_in_background";

    private SharedPreferences sharedPreferences;
    private SharedPreferences.Editor sharedPrefEditor;
    /*//////////////////////////////////////////////////////////////////////////
    // Activity's LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    /** VideoPrime: a one-time change of the database, run in the background. */
    private interface DatabaseMigration {
        void run(Context app) throws Exception;
    }

    /**
     * VideoPrime: runs a one-time change of the database and marks it done only once it worked;
     * a failure is logged and the change is tried again at the next start.
     *
     * @param doneKey   the preference that marks it done
     * @param migration the change
     */
    private void migrateDatabaseOnce(final String doneKey, final DatabaseMigration migration) {
        final Context app = getApplicationContext();
        Completable.fromAction(() -> migration.run(app))
                .subscribeOn(Schedulers.io())
                .subscribe(
                        () -> PreferenceManager.getDefaultSharedPreferences(app).edit()
                                .putBoolean(doneKey, true).apply(),
                        e -> Log.e(TAG, "One-time database change " + doneKey
                                + " failed, it is retried at the next start", e));
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        lastOrientation = getResources().getConfiguration().orientation;
        inflatedWide = getResources().getConfiguration().screenWidthDp >= WIDE_LAYOUT_DP;
        if (DEBUG) {
            Log.d(TAG, "onCreate() called with: "
                    + "savedInstanceState = [" + savedInstanceState + "]");
        }

        Localization.migrateAppLanguageSettingIfNecessary(getApplicationContext());
        ThemeHelper.setDayNightMode(this);
        ThemeHelper.setTheme(this, ServiceHelper.getSelectedServiceId(this));

        // Fixes text color turning black in dark/black mode:
        // https://github.com/TeamNewPipe/NewPipe/issues/12016
        // For further reference see: https://issuetracker.google.com/issues/37124582
        if (DeviceUtils.supportsWebView()) {
            try {
                new WebView(this);
            } catch (final Throwable e) {
                if (DEBUG) {
                    Log.e(TAG, "Failed to create WebView", e);
                }
            }
        }

        super.onCreate(savedInstanceState);
        // VideoPrime: refresh the lists kept offline (they may have new songs)
        OfflineMusic.schedule(this);
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        sharedPrefEditor = sharedPreferences.edit();
        // VideoPrime: leaving the app while watching a video now opens the popup; done once,
        // so that a later choice in the settings is respected
        // VideoPrime: notifications of new videos and live streams for every channel, once
        // (the database part is marked done only once it worked; until then it is retried at
        // each start; installs that already did it before this check are not redone)
        final boolean bellsForAllPending = !sharedPreferences.getBoolean(
                VIDEOPRIME_NOTIFICATIONS_ON_DB_DONE,
                sharedPreferences.getBoolean(VIDEOPRIME_NOTIFICATIONS_ON_DONE, false));
        if (!sharedPreferences.getBoolean(VIDEOPRIME_NOTIFICATIONS_ON_DONE, false)) {
            sharedPreferences.edit()
                    .putBoolean(getString(R.string.enable_streams_notifications), true)
                    .putBoolean(VIDEOPRIME_NOTIFICATIONS_ON_DONE, true)
                    // pending until the database part works (see bellsForAllPending)
                    .putBoolean(VIDEOPRIME_NOTIFICATIONS_ON_DB_DONE, false)
                    .apply();
            // every hour and on any network now: replace the check scheduled before
            NotificationWorker.Companion.schedule(this, ScheduleOptions.Companion.from(this),
                    true);
        }
        if (bellsForAllPending) {
            migrateDatabaseOnce(VIDEOPRIME_NOTIFICATIONS_ON_DB_DONE, app ->
                    NewPipeDatabase.getInstance(app).subscriptionDAO()
                            .setNotificationModeForAll(NotificationMode.ENABLED));
        }
        if (!sharedPreferences.getBoolean(VIDEOPRIME_IMPORTED_BELLS_DONE, false)) {
            // channels imported before this version came with their bell off: turn it on once
            migrateDatabaseOnce(VIDEOPRIME_IMPORTED_BELLS_DONE, app ->
                    NewPipeDatabase.getInstance(app).subscriptionDAO()
                            .setNotificationModeForAll(NotificationMode.ENABLED));
        }
        if (!sharedPreferences.getBoolean(VIDEOPRIME_HIGH_IMAGES_DONE, false)) {
            // covers and thumbnails at the highest quality (NewPipe's default was medium)
            sharedPreferences.edit()
                    .putString(getString(R.string.image_quality_key),
                            getString(R.string.image_quality_high_key))
                    .putBoolean(VIDEOPRIME_HIGH_IMAGES_DONE, true)
                    .apply();
            ImageStrategy.setPreferredImageQuality(PreferredImageQuality.HIGH);
        }
        if (!sharedPreferences.getBoolean(VIDEOPRIME_BEST_QUALITY_DONE, false)) {
            // the video player (also the picture-in-picture window) plays at the best quality
            sharedPreferences.edit()
                    .putString(getString(R.string.default_resolution_key),
                            getString(R.string.best_resolution_key))
                    .putBoolean(VIDEOPRIME_BEST_QUALITY_DONE, true)
                    .apply();
        }
        if (!sharedPreferences.getBoolean(PULSEPLAY_HIGH_RESOLUTIONS_DONE, false)) {
            // 1440p and 2160p show in the quality menu (NewPipe hid them by default)
            sharedPreferences.edit()
                    .putBoolean(getString(R.string.show_higher_resolutions_key), true)
                    .putBoolean(PULSEPLAY_HIGH_RESOLUTIONS_DONE, true)
                    .apply();
        }
        maxQualityOnce(sharedPreferences);
        squareCoversOnce(sharedPreferences);
        autoplayAlwaysOnce(sharedPreferences);
        OfflineMusic.onlyMarkedListsOnce(this);
        noTunnelingOnce(sharedPreferences);
        autoplayNextOnce(sharedPreferences);
        // ask once to let the check for new videos run in the background without restrictions
        BackgroundPermission.askOnce(this);
        if (!sharedPreferences.getBoolean(VIDEOPRIME_FEED_15_MIN_DONE, false)) {
            // the background check now looks every 15 minutes (only at the channels whose turn
            // has come, see FeedCadence), unless the user chose another frequency
            final String intervalKey = getString(R.string.streams_notifications_interval_key);
            final String interval = sharedPreferences.getString(intervalKey, "3600");
            final SharedPreferences.Editor editor = sharedPreferences.edit()
                    .putBoolean(VIDEOPRIME_FEED_15_MIN_DONE, true);
            if ("3600".equals(interval)) {
                editor.putString(intervalKey,
                        getString(R.string.streams_notifications_interval_default));
            }
            editor.apply();
            NotificationWorker.Companion.schedule(this, ScheduleOptions.Companion.from(this),
                    true);
        }
        if (!sharedPreferences.getBoolean(VIDEOPRIME_SHORTS_DUPLICATES_DONE, false)) {
            // the Shorts that the RSS feed stored twice
            migrateDatabaseOnce(VIDEOPRIME_SHORTS_DUPLICATES_DONE,
                    app -> new FeedDatabaseManager(app).removeShortsUrlDuplicates());
        }
        if (!sharedPreferences.getBoolean(VIDEOPRIME_POPUP_ON_EXIT_DONE, false)) {
            sharedPreferences.edit()
                    .putString(getString(R.string.minimize_on_exit_key),
                            getString(R.string.minimize_on_exit_popup_key))
                    .putBoolean(VIDEOPRIME_POPUP_ON_EXIT_DONE, true)
                    .apply();
        }

        mainBinding = ActivityMainBinding.inflate(getLayoutInflater());
        drawerLayoutBinding = mainBinding.drawerLayout;
        drawerHeaderBinding = DrawerHeaderBinding.bind(drawerLayoutBinding.navigation
                .getHeaderView(0));
        toolbarLayoutBinding = mainBinding.toolbarLayout;
        setContentView(mainBinding.getRoot());
        StartupSplash.install(this, savedInstanceState);
        BottomBar.install(this);

        if (getSupportFragmentManager().getBackStackEntryCount() == 0) {
            initFragments();
        }

        setSupportActionBar(toolbarLayoutBinding.toolbar);
        try {
            setupDrawer();
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Setting up drawer", e);
        }
        if (DeviceUtils.isTv(this)) {
            FocusOverlayView.setupFocusObserver(this);
        }
        openMiniPlayerUponPlayerStarted();

        // VideoPrime: the worker also updates the feed in the background, so it is scheduled
        // even before the permission to notify is granted (asked here)
        PermissionHelper.checkPostNotificationsPermission(this,
                PermissionHelper.POST_NOTIFICATIONS_REQUEST_CODE);
        NotificationWorker.initialize(this);
        if (!UpdateSettingsFragment.wasUserAskedForConsent(this)
                && !App.getInstance().isFirstRun()
                && ReleaseVersionUtil.INSTANCE.isReleaseApk()) {
            UpdateSettingsFragment.askForConsentToUpdateChecks(this);
        }

        // PulsePlay: NewPipe's "Keep Android open" and API 23 notices are not shown

        MigrationManager.showUserInfoIfPresent(this);
    }

    @Override
    protected void onPostCreate(final Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);

        final App app = App.getInstance();

        if (sharedPreferences.getBoolean(app.getString(R.string.update_app_key), false)
                && sharedPreferences
                .getBoolean(app.getString(R.string.update_check_consent_key), false)) {
            // Start the worker which is checking all conditions
            // and eventually searching for a new version.
            NewVersionWorker.enqueueNewVersionCheckingWork(app, false);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        sharedPrefEditor.putBoolean(KEY_IS_IN_BACKGROUND, false).apply();
        Log.d(TAG, "App moved to foreground");
        // PulsePlay: the first video tapped should open as fast as the following ones
        StreamPrefetch.warmUp(this);
        // PulsePlay: catch up with the user's other devices (no-op when not linked)
        if (SyncManager.isLinked(this)) {
            if (DeviceUtils.isTv(this)) {
                // on a TV a few seconds later: its weak processor is busy drawing the first screen
                final Context app = getApplicationContext();
                Schedulers.io().scheduleDirect(() -> SyncManager.syncNow(app),
                        TV_SYNC_DELAY_SECONDS, TimeUnit.SECONDS);
            } else {
                SyncManager.syncNow(this);
            }
        }
        // VideoPrime: the screen turned on again with the picture-in-picture window: video back
        final Player openPlayer = PlayerService.getCurrentPlayer();
        if (VideoPip.getActive() && openPlayer != null) {
            openPlayer.useVideoAndSubtitles(true);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // PulsePlay: on the TV, also when the app goes away without the home button (another
        // input, the assistant...): nothing plays in the background there
        if (DeviceUtils.isTv(this) && !isChangingConfigurations()
                && !MainPlayerUi.isOpeningAnotherScreen()) {
            stopPlayerOnTv();
        }
        // PulsePlay: what changed here goes up to the other devices now, by a job that Android
        // runs even if the app is frozen or closed right after leaving it
        if (!isChangingConfigurations()) {
            SyncManager.flush(this);
        }
        sharedPrefEditor.putBoolean(KEY_IS_IN_BACKGROUND, true).apply();
        Log.d(TAG, "App moved to background");
    }
    // PulsePlay: where a video was left on another device is wanted soon after opening the app
    // (less than the other start-up work, which waits App.TV_STARTUP_DELAY_SECONDS)
    private static final long TV_SYNC_DELAY_SECONDS = 3;

    // PulsePlay: closes the player (and the mini player) on the TV
    private void stopPlayerOnTv() {
        final Fragment detail = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (detail instanceof VideoDetailFragment) {
            ((VideoDetailFragment) detail).closePlayer();
        } else if (PlayerService.getCurrentPlayer() != null) {
            PlayerHolder.getInstance().stopService();
        }
    }

    private void setupDrawer() throws ExtractionException {
        addDrawerMenuForCurrentService();

        // VideoPrime: sections are switched with the bottom navigation of MainFragment, so the
        // drawer stays closed and there is no hamburger button
        mainBinding.getRoot().setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        mainBinding.getRoot().addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            private int lastService;

            @Override
            public void onDrawerOpened(final View drawerView) {
                lastService = ServiceHelper.getSelectedServiceId(MainActivity.this);
            }

            @Override
            public void onDrawerClosed(final View drawerView) {
                if (servicesShown) {
                    toggleServices();
                }
                if (lastService != ServiceHelper.getSelectedServiceId(MainActivity.this)) {
                    ActivityCompat.recreate(MainActivity.this);
                }
            }
        });

        drawerLayoutBinding.navigation.setNavigationItemSelectedListener(this::drawerItemSelected);
        setupDrawerHeader();
    }

    /**
     * Builds the drawer menu for the current service.
     *
     * @throws ExtractionException if the service didn't provide available kiosks
     */
    private void addDrawerMenuForCurrentService() throws ExtractionException {
        //Tabs
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_SUBSCRIPTIONS, ORDER,
                        R.string.tab_subscriptions)
                .setIcon(R.drawable.ic_tv);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_FEED, ORDER, R.string.fragment_feed_title)
                .setIcon(R.drawable.ic_subscriptions);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_BOOKMARKS, ORDER, R.string.tab_bookmarks)
                .setIcon(R.drawable.ic_bookmark);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_DOWNLOADS, ORDER, R.string.downloads)
                .setIcon(R.drawable.ic_file_download);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_HISTORY, ORDER, R.string.action_history)
                .setIcon(R.drawable.ic_history);

        //Kiosks
        final int currentServiceId = ServiceHelper.getSelectedServiceId(this);
        final StreamingService service = NewPipe.getService(currentServiceId);

        int kioskMenuItemId = 0;

        for (final String ks : service.getKioskList().getAvailableKiosks()) {
            drawerLayoutBinding.navigation.getMenu()
                    .add(R.id.menu_kiosks_group, kioskMenuItemId, 0, KioskTranslator
                            .getTranslatedKioskName(ks, this))
                    .setIcon(KioskTranslator.getKioskIcon(ks));
            kioskMenuItemId++;
        }

        //Settings and About
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_options_about_group, ITEM_ID_SETTINGS, ORDER, R.string.settings)
                .setIcon(R.drawable.ic_settings);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_options_about_group, ITEM_ID_ABOUT, ORDER, R.string.tab_about)
                .setIcon(R.drawable.ic_info_outline);
    }

    private boolean drawerItemSelected(final MenuItem item) {
        final int groupId = item.getGroupId();
        if (groupId == R.id.menu_services_group) {
            changeService(item);
        } else if (groupId == R.id.menu_tabs_group) {
            tabSelected(item);
        } else if (groupId == R.id.menu_kiosks_group) {
            try {
                kioskSelected(item);
            } catch (final Exception e) {
                ErrorUtil.showUiErrorSnackbar(this, "Selecting drawer kiosk", e);
            }
        } else if (groupId == R.id.menu_options_about_group) {
            optionsAboutSelected(item);
        } else {
            return false;
        }

        mainBinding.getRoot().closeDrawers();
        return true;
    }

    private void changeService(final MenuItem item) {
        drawerLayoutBinding.navigation.getMenu()
                .getItem(ServiceHelper.getSelectedServiceId(this))
                .setChecked(false);
        ServiceHelper.setSelectedServiceId(this, item.getItemId());
        // by id: the service ids (0, 5) are not menu positions
        final MenuItem selected = drawerLayoutBinding.navigation.getMenu()
                .findItem(ServiceHelper.getSelectedServiceId(this));
        if (selected != null) {
            selected.setChecked(true);
        }
    }

    private void tabSelected(final MenuItem item) {
        switch (item.getItemId()) {
            case ITEM_ID_SUBSCRIPTIONS:
                NavigationHelper.openSubscriptionFragment(getSupportFragmentManager());
                break;
            case ITEM_ID_FEED:
                NavigationHelper.openFeedFragment(getSupportFragmentManager());
                break;
            case ITEM_ID_BOOKMARKS:
                NavigationHelper.openBookmarksFragment(getSupportFragmentManager());
                break;
            case ITEM_ID_DOWNLOADS:
                NavigationHelper.openDownloads(this);
                break;
            case ITEM_ID_HISTORY:
                NavigationHelper.openStatisticFragment(getSupportFragmentManager());
                break;
        }
    }

    private void kioskSelected(final MenuItem item) throws ExtractionException {
        final StreamingService currentService = ServiceHelper.getSelectedService(this);
        int kioskMenuItemId = 0;
        for (final String kioskId : currentService.getKioskList().getAvailableKiosks()) {
            if (kioskMenuItemId == item.getItemId()) {
                NavigationHelper.openKioskFragment(getSupportFragmentManager(),
                        currentService.getServiceId(), kioskId);
                break;
            }
            kioskMenuItemId++;
        }
    }

    private void optionsAboutSelected(final MenuItem item) {
        switch (item.getItemId()) {
            case ITEM_ID_SETTINGS:
                NavigationHelper.openSettings(this);
                break;
            case ITEM_ID_ABOUT:
                NavigationHelper.openAbout(this);
                break;
        }
    }

    private void setupDrawerHeader() {
        drawerHeaderBinding.drawerHeaderActionButton.setOnClickListener(view -> toggleServices());

        // If the current app name is bigger than the default "NewPipe" (7 chars),
        // let the text view grow a little more as well.
        if (getString(R.string.app_name).length() > "NewPipe".length()) {
            final ViewGroup.LayoutParams layoutParams =
                    drawerHeaderBinding.drawerHeaderNewpipeTitle.getLayoutParams();
            layoutParams.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setLayoutParams(layoutParams);
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setMaxLines(2);
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setMinWidth(getResources()
                    .getDimensionPixelSize(R.dimen.drawer_header_newpipe_title_default_width));
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setMaxWidth(getResources()
                    .getDimensionPixelSize(R.dimen.drawer_header_newpipe_title_max_width));
        }
    }

    private void toggleServices() {
        servicesShown = !servicesShown;

        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_services_group);
        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_tabs_group);
        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_kiosks_group);
        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_options_about_group);

        // Show up or down arrow
        drawerHeaderBinding.drawerArrow.setImageResource(
                servicesShown ? R.drawable.ic_arrow_drop_up : R.drawable.ic_arrow_drop_down);

        if (servicesShown) {
            showServices();
        } else {
            try {
                addDrawerMenuForCurrentService();
            } catch (final Exception e) {
                ErrorUtil.showUiErrorSnackbar(this, "Showing main page tabs", e);
            }
        }
    }

    private void showServices() {
        for (final StreamingService s : NewPipe.getServices()) {
            if (s.getSearchQHFactory() == null) {
                // VideoPrime: the Local service only recognises files, it is not browsable
                continue;
            }
            final String title = s.getServiceInfo().getName();

            drawerLayoutBinding.navigation.getMenu()
                    .add(R.id.menu_services_group, s.getServiceId(), ORDER, title)
                    .setIcon(ServiceHelper.getIcon(s.getServiceId()));
        }
        drawerLayoutBinding.navigation.getMenu()
                .getItem(ServiceHelper.getSelectedServiceId(this))
                .setChecked(true);
    }

    // VideoPrime: screens opened by the app itself are not "leaving the app" (see
    // MainPlayerUi.setOpeningAnotherScreen); every startActivity goes through these two
    @Override
    public void startActivity(final Intent intent, @Nullable final Bundle options) {
        MainPlayerUi.setOpeningAnotherScreen(true);
        super.startActivity(intent, options);
    }

    @Override
    public void startActivityForResult(final Intent intent, final int requestCode,
                                       @Nullable final Bundle options) {
        MainPlayerUi.setOpeningAnotherScreen(true);
        super.startActivityForResult(intent, requestCode, options);
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        PipLog.log("onUserLeaveHint armed=" + VideoPip.getArmed());
        if (MainPlayerUi.isOpeningAnotherScreen()) {
            return;
        }
        if (DeviceUtils.isTv(this)) {
            // PulsePlay: on the TV nothing plays once the app is left
            stopPlayerOnTv();
            return;
        }
        // VideoPrime: shrink the app into Android's picture-in-picture window, like Twitch (the
        // video goes on without a break); the popup when that is not possible
        final Fragment detail = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (VideoPip.getArmed()) {
            if (detail instanceof VideoDetailFragment
                    && ((VideoDetailFragment) detail).isPictureInPictureWanted()) {
                // the video's current place (its updates wait until it stops moving), then
                // Android 12+ opens the window by itself, growing out of the video: without
                // the controls on top, or they show for a moment in the animation
                ((VideoDetailFragment) detail).armPictureInPicture();
                ((VideoDetailFragment) detail).hidePlayerControlsNow();
                return;
            }
            VideoPip.disarm(this);
        }
        if (detail instanceof VideoDetailFragment
                && ((VideoDetailFragment) detail).enterPictureInPicture()) {
            return;
        }
        // VideoPrime: minimize the video (to the popup) as soon as the user leaves the app
        final Player openPlayer = PlayerService.getCurrentPlayer();
        if (openPlayer != null) {
            openPlayer.UIs().get(MainPlayerUi.class).ifPresent(MainPlayerUi::onUserLeavingApp);
        }
    }

    /**
     * VideoPrime: the activity handles size and orientation changes itself so that going into
     * the picture-in-picture window (a small landscape window) does not recreate it and the
     * video goes on. PulsePlay: turning a phone while a video is on screen (its page or full
     * screen) does not recreate it either (recreating took the video's surface away for a
     * moment: a black, striped frame entering and leaving full screen); the video page adapts in
     * place. Otherwise, and on tablets and TVs, it is recreated as before (landscape sizes).
     */
    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (VideoPip.getActive() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && isInPictureInPictureMode())) {
            return;
        }
        if (newConfig.orientation != lastOrientation) {
            lastOrientation = newConfig.orientation;
            final Fragment detail = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            // only while a video is on screen: elsewhere the lists need their landscape sizes
            if (!DeviceUtils.isTablet(this) && !DeviceUtils.isTv(this)
                    && detail instanceof VideoDetailFragment
                    && ((VideoDetailFragment) detail).isShowingVideo()) {
                ((VideoDetailFragment) detail).onOrientationChanged();
                // the bottom bar / rail of the other width comes back when the video goes down
                pendingRecreate = (newConfig.screenWidthDp >= WIDE_LAYOUT_DP) != inflatedWide;
            } else {
                recreate();
            }
        }
    }

    /**
     * PulsePlay: videos always at their best quality (the user asked for it): once, "best" as the
     * default quality and no lower limit on mobile data.
     *
     * @param prefs the default preferences
     */
    private void maxQualityOnce(final SharedPreferences prefs) {
        if (prefs.getBoolean(PULSEPLAY_MAX_QUALITY_DONE, false)) {
            return;
        }
        prefs.edit()
                .putString(getString(R.string.default_resolution_key),
                        getString(R.string.best_resolution_key))
                .putString(getString(R.string.limit_mobile_data_usage_key),
                        getString(R.string.limit_data_usage_none_key))
                .putBoolean(PULSEPLAY_MAX_QUALITY_DONE, true)
                .apply();
    }

    private void squareCoversOnce(final SharedPreferences prefs) {
        // PulsePlay: the player card of the phone, the lock screen and the car get the middle
        // square of the thumbnail (some phones squashed the 16:9 one); once, a later choice stays
        if (prefs.getBoolean(PULSEPLAY_SQUARE_COVERS_DONE, false)) {
            return;
        }
        prefs.edit()
                .putBoolean(getString(R.string.scale_to_square_image_in_notifications_key), true)
                .putBoolean(PULSEPLAY_SQUARE_COVERS_DONE, true)
                .apply();
    }

    private void autoplayAlwaysOnce(final SharedPreferences prefs) {
        // PulsePlay: opening a video or a live stream plays it at once also on mobile data (the
        // NewPipe default was Wi-Fi only); done once, a later choice in the settings is kept
        if (prefs.getBoolean(PULSEPLAY_AUTOPLAY_ALWAYS_DONE, false)) {
            return;
        }
        prefs.edit()
                .putString(getString(R.string.autoplay_key),
                        getString(R.string.autoplay_always_key))
                .putBoolean(PULSEPLAY_AUTOPLAY_ALWAYS_DONE, true)
                .apply();
    }

    private void autoplayNextOnce(final SharedPreferences prefs) {
        // PulsePlay: when a video ends, the next one starts by itself after a short count
        // (PlayerEndCountdown), as the user asked; it can be turned off again
        if (prefs.getBoolean(PULSEPLAY_AUTOPLAY_NEXT_DONE, false)) {
            return;
        }
        prefs.edit()
                .putBoolean(getString(R.string.auto_queue_key), true)
                .putBoolean(PULSEPLAY_AUTOPLAY_NEXT_DONE, true)
                .apply();
    }

    /**
     * PulsePlay: media tunneling off by default (once; the setting stays in ExoPlayer's options).
     * With it the sound is tied to the video decoder, so turning the picture off to go on in the
     * background reconfigured the audio and cut it for a moment.
     *
     * @param prefs the default preferences
     */
    private void noTunnelingOnce(final SharedPreferences prefs) {
        if (DeviceUtils.isTv(this)) {
            // PulsePlay: on the TV it is the other way round: there is no background there, and
            // tunneling (the TV's hardware keeping sound and picture in step) is what makes video
            // smooth on TV chips. On once, unless the device is known to break it
            if (!prefs.getBoolean(PULSEPLAY_TV_TUNNELING_DONE, false)) {
                final SharedPreferences.Editor editor = prefs.edit()
                        .putBoolean(PULSEPLAY_TV_TUNNELING_DONE, true)
                        .putBoolean(PULSEPLAY_NO_TUNNELING_DONE, true);
                if (DeviceUtils.shouldSupportMediaTunneling()) {
                    editor.putBoolean(getString(R.string.disable_media_tunneling_key), false);
                }
                editor.apply();
            }
            return;
        }
        if (prefs.getBoolean(PULSEPLAY_NO_TUNNELING_DONE, false)) {
            return;
        }
        prefs.edit()
                .putBoolean(getString(R.string.disable_media_tunneling_key), true)
                .putBoolean(PULSEPLAY_NO_TUNNELING_DONE, true)
                .apply();
    }

    /**
     * PulsePlay: after the phone was turned while a video filled the screen, the layout of the
     * old width (bottom bar or rail) is still in use; it is redone as soon as the video page is
     * no longer on screen (minimized or closed).
     */
    public void recreateIfPending() {
        if (!pendingRecreate || isFinishing()) {
            return;
        }
        final Fragment detail = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (detail instanceof VideoDetailFragment
                && ((VideoDetailFragment) detail).isShowingVideo()) {
            return;
        }
        pendingRecreate = false;
        recreate();
    }

    /**
     * VideoPrime: Android 15+ tells when the move into the picture-in-picture window starts
     * (Android's guide: hide everything but the video then, for a flicker-free animation).
     */
    @RequiresApi(Build.VERSION_CODES.S)
    @Override
    public void onPictureInPictureUiStateChanged(@NonNull final PictureInPictureUiState state) {
        super.onPictureInPictureUiStateChanged(state);
        PipLog.log("onPictureInPictureUiStateChanged " + state);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                && state.isTransitioningToPip()) {
            final Fragment detail = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            if (detail instanceof VideoDetailFragment) {
                ((VideoDetailFragment) detail).hidePlayerControlsNow();
            }
        }
    }

    @Override
    public void onPictureInPictureModeChanged(final boolean isInPictureInPictureMode,
                                              @NonNull final Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        PipLog.log("onPictureInPictureModeChanged pip=" + isInPictureInPictureMode + " "
                + newConfig.screenWidthDp + "x" + newConfig.screenHeightDp + "dp state="
                + getLifecycle().getCurrentState());
        // VideoPrime: closing the window leaves the activity stopped, opening it back into the
        // app does not
        final boolean closed = !isInPictureInPictureMode
                && !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
        VideoPip.setActive(isInPictureInPictureMode);
        final Fragment detail = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (detail instanceof VideoDetailFragment) {
            ((VideoDetailFragment) detail).onPictureInPictureChanged(
                    isInPictureInPictureMode, closed, newConfig);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // VideoPrime: the window's settings belong to this activity, gone now
        VideoPip.disarm(null);
        if (!isChangingConfigurations()) {
            StateSaver.clearStateFiles();
        }
        if (broadcastReceiver != null) {
            unregisterReceiver(broadcastReceiver);
        }
    }

    @Override
    protected void onResume() {
        // Change the date format to match the selected language on resume
        Localization.initPrettyTime(Localization.resolvePrettyTime());
        super.onResume();
        recreateIfPending();
        MainPlayerUi.setOpeningAnotherScreen(false);
        // PulsePlay: something started playing while the app was not looking (from the car, the
        // notification, a voice search...): the mini player has to be there when coming back
        showMiniPlayerIfPlaying();
        // PulsePlay: on a TV a new version is offered here (its notification is hardly seen)
        UpdateNotice.offer(this);
        // PulsePlay: on a TV, why the app closed last time (a notification would not be seen)
        LastExitReport.showPending(this);
        // VideoPrime: closing the window does not always report leaving it
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isInPictureInPictureMode()) {
            VideoPip.setActive(false);
        }

        // Close drawer on return, and don't show animation,
        // so it looks like the drawer isn't open when the user returns to MainActivity
        mainBinding.getRoot().closeDrawer(GravityCompat.START, false);
        try {
            final int selectedServiceId = ServiceHelper.getSelectedServiceId(this);
            final String selectedServiceName = NewPipe.getService(selectedServiceId)
                    .getServiceInfo().getName();
            drawerHeaderBinding.drawerHeaderServiceView.setText(selectedServiceName);
            drawerHeaderBinding.drawerHeaderServiceIcon.setImageResource(ServiceHelper
                    .getIcon(selectedServiceId));

            drawerHeaderBinding.drawerHeaderServiceView.post(() -> drawerHeaderBinding
                    .drawerHeaderServiceView.setSelected(true));
            drawerHeaderBinding.drawerHeaderActionButton.setContentDescription(
                    getString(R.string.drawer_header_description) + selectedServiceName);
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Setting up service toggle", e);
        }

        if (sharedPreferences.getBoolean(Constants.KEY_THEME_CHANGE, false)) {
            if (DEBUG) {
                Log.d(TAG, "Theme has changed, recreating activity...");
            }
            sharedPrefEditor.putBoolean(Constants.KEY_THEME_CHANGE, false).apply();
            ActivityCompat.recreate(this);
        }

        if (sharedPreferences.getBoolean(Constants.KEY_MAIN_PAGE_CHANGE, false)) {
            if (DEBUG) {
                Log.d(TAG, "main page has changed, recreating main fragment...");
            }
            sharedPrefEditor.putBoolean(Constants.KEY_MAIN_PAGE_CHANGE, false).apply();
            NavigationHelper.openMainActivity(this);
        }

        final boolean isHistoryEnabled = sharedPreferences.getBoolean(
                getString(R.string.enable_watch_history_key), true);
        drawerLayoutBinding.navigation.getMenu().findItem(ITEM_ID_HISTORY)
                .setVisible(isHistoryEnabled);
    }

    @Override
    protected void onNewIntent(final Intent intent) {
        if (DEBUG) {
            Log.d(TAG, "onNewIntent() called with: intent = [" + intent + "]");
        }
        if (intent != null) {
            // Return if launched from a launcher (e.g. Nova Launcher, Pixel Launcher ...)
            // to not destroy the already created backstack
            final String action = intent.getAction();
            if ((action != null && action.equals(Intent.ACTION_MAIN))
                    && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
                return;
            }
        }

        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    public boolean dispatchKeyEvent(final KeyEvent event) {
        // PulsePlay (TV): at full screen, down with nothing below in the player goes nowhere
        // (else the page underneath scrolls the description up over the video)
        final Fragment player = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (player instanceof VideoDetailFragment
                && ((VideoDetailFragment) player).eatsKeyLeavingPlayer(event)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                // the player still gets it (shows its controls if they are hidden)
                ((VideoDetailFragment) player).onKeyDown(event.getKeyCode());
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(final int keyCode, final KeyEvent event) {
        final Fragment fragment = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (fragment instanceof OnKeyDownListener
                && !bottomSheetHiddenOrCollapsed()) {
            // Provide keyDown event to fragment which then sends this event
            // to the main player service
            return ((OnKeyDownListener) fragment).onKeyDown(keyCode)
                    || super.onKeyDown(keyCode, event);
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (DEBUG) {
            Log.d(TAG, "onBackPressed() called");
        }

        if (DeviceUtils.isTv(this)) {
            if (mainBinding.getRoot().isDrawerOpen(drawerLayoutBinding.navigation)) {
                mainBinding.getRoot().closeDrawers();
                return;
            }
        }

        // In case bottomSheet is not visible on the screen or collapsed we can assume that the user
        // interacts with a fragment inside fragment_holder so all back presses should be
        // handled by it
        if (bottomSheetHiddenOrCollapsed()) {
            final FragmentManager fm = getSupportFragmentManager();
            final Fragment fragment = fm.findFragmentById(R.id.fragment_holder);
            // If current fragment implements BackPressable (i.e. can/wanna handle back press)
            // delegate the back press to it
            if (fragment instanceof BackPressable) {
                if (((BackPressable) fragment).onBackPressed()) {
                    return;
                }
            } else if (fragment instanceof CommentRepliesFragment) {
                // expand DetailsFragment if CommentRepliesFragment was opened
                // to show the top level comments again
                // Expand DetailsFragment if CommentRepliesFragment was opened
                // and no other CommentRepliesFragments are on top of the back stack
                // to show the top level comments again.
                openDetailFragmentFromCommentReplies(fm, false);
            }

        } else {
            final Fragment fragmentPlayer = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            // If current fragment implements BackPressable (i.e. can/wanna handle back press)
            // delegate the back press to it
            if (fragmentPlayer instanceof BackPressable) {
                if (!((BackPressable) fragmentPlayer).onBackPressed()) {
                    BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder)
                            .setState(BottomSheetBehavior.STATE_COLLAPSED);
                }
                return;
            }
        }

        if (getSupportFragmentManager().getBackStackEntryCount() == 1) {
            finish();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode,
                                           @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        for (final int i : grantResults) {
            if (i == PackageManager.PERMISSION_DENIED) {
                return;
            }
        }
        switch (requestCode) {
            case PermissionHelper.DOWNLOADS_REQUEST_CODE:
                NavigationHelper.openDownloads(this);
                break;
            case PermissionHelper.DOWNLOAD_DIALOG_REQUEST_CODE:
                final Fragment fragment = getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_player_holder);
                if (fragment instanceof VideoDetailFragment) {
                    ((VideoDetailFragment) fragment).openDownloadDialog();
                }
                break;
            case PermissionHelper.POST_NOTIFICATIONS_REQUEST_CODE:
                NotificationWorker.initialize(this);
                break;
        }
    }

    /**
     * Implement the following diagram behavior for the up button:
     * <pre>
     *              +---------------+
     *              |  Main Screen  +----+
     *              +-------+-------+    |
     *                      |            |
     *                      ▲ Up         | Search Button
     *                      |            |
     *                 +----+-----+      |
     *    +------------+  Search  |◄-----+
     *    |            +----+-----+
     *    |   Open          |
     *    |  something      ▲ Up
     *    |                 |
     *    |    +------------+-------------+
     *    |    |                          |
     *    |    |  Video    <->  Channel   |
     *    +---►|  Channel  <->  Playlist  |
     *         |  Video    <->  ....      |
     *         |                          |
     *         +--------------------------+
     * </pre>
     */
    private void onHomeButtonPressed() {
        final FragmentManager fm = getSupportFragmentManager();
        final Fragment fragment = fm.findFragmentById(R.id.fragment_holder);

        if (fragment instanceof CommentRepliesFragment) {
            // Expand DetailsFragment if CommentRepliesFragment was opened
            // and no other CommentRepliesFragments are on top of the back stack
            // to show the top level comments again.
            openDetailFragmentFromCommentReplies(fm, true);
        } else if (!NavigationHelper.tryGotoSearchFragment(fm)) {
            // If search fragment wasn't found in the backstack go to the main fragment
            NavigationHelper.gotoMainFragment(fm);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Menu
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public boolean onCreateOptionsMenu(final Menu menu) {
        if (DEBUG) {
            Log.d(TAG, "onCreateOptionsMenu() called with: menu = [" + menu + "]");
        }
        super.onCreateOptionsMenu(menu);

        final Fragment fragment =
                getSupportFragmentManager().findFragmentById(R.id.fragment_holder);
        if (!(fragment instanceof SearchFragment)) {
            toolbarLayoutBinding.toolbarSearchContainer.getRoot().setVisibility(View.GONE);
        }

        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(false);
        }

        updateDrawerNavigation();

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
        if (DEBUG) {
            Log.d(TAG, "onOptionsItemSelected() called with: item = [" + item + "]");
        }

        if (item.getItemId() == android.R.id.home) {
            onHomeButtonPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Init
    //////////////////////////////////////////////////////////////////////////*/

    private void initFragments() {
        if (DEBUG) {
            Log.d(TAG, "initFragments() called");
        }
        StateSaver.clearStateFiles();
        if (getIntent() != null && getIntent().hasExtra(Constants.KEY_LINK_TYPE)) {
            // When user watch a video inside popup and then tries to open the video in main player
            // while the app is closed he will see a blank fragment on place of kiosk.
            // Let's open it first
            if (getSupportFragmentManager().getBackStackEntryCount() == 0) {
                NavigationHelper.openMainFragment(getSupportFragmentManager());
            }

            handleIntent(getIntent());
        } else {
            NavigationHelper.gotoMainFragment(getSupportFragmentManager());
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    private void updateDrawerNavigation() {
        if (getSupportActionBar() == null) {
            return;
        }

        final Fragment fragment = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_holder);
        if (fragment instanceof MainFragment) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(false);
            mainBinding.getRoot().setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        } else {
            mainBinding.getRoot().setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            toolbarLayoutBinding.toolbar.setNavigationOnClickListener(v -> onHomeButtonPressed());
        }
    }

    private void handleIntent(final Intent intent) {
        try {
            if (DEBUG) {
                Log.d(TAG, "handleIntent() called with: intent = [" + intent + "]");
            }

            if (intent.hasExtra(Constants.KEY_LINK_TYPE)) {
                final String url = intent.getStringExtra(Constants.KEY_URL);
                final int serviceId = intent.getIntExtra(Constants.KEY_SERVICE_ID, 0);
                String title = intent.getStringExtra(Constants.KEY_TITLE);
                if (title == null) {
                    title = "";
                }

                final StreamingService.LinkType linkType = ((StreamingService.LinkType) intent
                        .getSerializableExtra(Constants.KEY_LINK_TYPE));
                assert linkType != null;
                switch (linkType) {
                    case STREAM:
                        final String intentCacheKey = intent.getStringExtra(
                                Player.PLAY_QUEUE_KEY);
                        final PlayQueue playQueue = intentCacheKey != null
                                ? SerializedCache.getInstance()
                                .take(intentCacheKey, PlayQueue.class)
                                : null;

                        final boolean switchingPlayers = intent.getBooleanExtra(
                                VideoDetailFragment.KEY_SWITCHING_PLAYERS, false);
                        NavigationHelper.openVideoDetailFragment(
                                getApplicationContext(), getSupportFragmentManager(),
                                serviceId, url, title, playQueue, switchingPlayers);
                        break;
                    case CHANNEL:
                        NavigationHelper.openChannelFragment(getSupportFragmentManager(),
                                serviceId, url, title);
                        break;
                    case PLAYLIST:
                        NavigationHelper.openPlaylistFragment(getSupportFragmentManager(),
                                serviceId, url, title);
                        break;
                }
            } else if (intent.hasExtra(Constants.KEY_OPEN_SEARCH)) {
                String searchString = intent.getStringExtra(Constants.KEY_SEARCH_STRING);
                if (searchString == null) {
                    searchString = "";
                }
                final int serviceId = intent.getIntExtra(Constants.KEY_SERVICE_ID, 0);
                NavigationHelper.openSearchFragment(
                        getSupportFragmentManager(),
                        serviceId,
                        searchString);

            } else {
                NavigationHelper.gotoMainFragment(getSupportFragmentManager());
            }
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Handling intent", e);
        }
    }

    private void openMiniPlayerIfMissing() {
        final Fragment fragmentPlayer = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (fragmentPlayer == null) {
            // We still don't have a fragment attached to the activity. It can happen when a user
            // started popup or background players without opening a stream inside the fragment.
            // Adding it in a collapsed state (only mini player will be visible).
            NavigationHelper.showMiniPlayer(getSupportFragmentManager());
        }
    }

    /**
     * PulsePlay: on every return to the app, show the mini player if something is playing. The
     * NewPipe check below only runs once, when the activity is created, and a player started from
     * the car or the media controls sends no "player started" event the app can hear.
     */
    private void showMiniPlayerIfPlaying() {
        if (PlayerHolder.getInstance().isPlayerOpen()) {
            openMiniPlayerIfMissing();
            // an existing (hidden) page brings its mini player back on this event
            NavigationHelper.sendPlayerStartedEvent(this);
        } else if (broadcastReceiver == null) {
            openMiniPlayerUponPlayerStarted();
        } else {
            PlayerHolder.getInstance().tryBindIfNeeded(this);
        }
    }

    private void openMiniPlayerUponPlayerStarted() {
        if (getIntent().getSerializableExtra(Constants.KEY_LINK_TYPE)
                == StreamingService.LinkType.STREAM) {
            // handleIntent() already takes care of opening video detail fragment
            // due to an intent containing a STREAM link
            return;
        }

        if (PlayerHolder.getInstance().isPlayerOpen()) {
            // if the player is already open, no need for a broadcast receiver
            openMiniPlayerIfMissing();
        } else {
            // listen for player start intent being sent around
            broadcastReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(final Context context, final Intent intent) {
                    if (Objects.equals(intent.getAction(),
                            VideoDetailFragment.ACTION_PLAYER_STARTED)
                            && PlayerHolder.getInstance().isPlayerOpen()) {
                        openMiniPlayerIfMissing();
                        // At this point the player is added 100%, we can unregister. Other actions
                        // are useless since the fragment will not be removed after that.
                        unregisterReceiver(broadcastReceiver);
                        broadcastReceiver = null;
                    }
                }
            };
            final IntentFilter intentFilter = new IntentFilter();
            intentFilter.addAction(VideoDetailFragment.ACTION_PLAYER_STARTED);
            ContextCompat.registerReceiver(this, broadcastReceiver, intentFilter,
                    ContextCompat.RECEIVER_EXPORTED);

            // If the PlayerHolder is not bound yet, but the service is running, try to bind to it.
            // Once the connection is established, the ACTION_PLAYER_STARTED will be sent.
            PlayerHolder.getInstance().tryBindIfNeeded(this);
        }
    }

    private void openDetailFragmentFromCommentReplies(
            @NonNull final FragmentManager fm,
            final boolean popBackStack
    ) {
        // obtain the name of the fragment under the replies fragment that's going to be popped
        @Nullable final String fragmentUnderEntryName;
        if (fm.getBackStackEntryCount() < 2) {
            fragmentUnderEntryName = null;
        } else {
            fragmentUnderEntryName = fm.getBackStackEntryAt(fm.getBackStackEntryCount() - 2)
                    .getName();
        }

        // the root comment is the comment for which the user opened the replies page
        @Nullable final CommentRepliesFragment repliesFragment =
                (CommentRepliesFragment) fm.findFragmentByTag(CommentRepliesFragment.TAG);
        @Nullable final CommentsInfoItem rootComment =
                repliesFragment == null ? null : repliesFragment.getCommentsInfoItem();

        // sometimes this function pops the backstack, other times it's handled by the system
        if (popBackStack) {
            fm.popBackStackImmediate();
        }

        // only expand the bottom sheet back if there are no more nested comment replies fragments
        // stacked under the one that is currently being popped
        if (CommentRepliesFragment.TAG.equals(fragmentUnderEntryName)) {
            return;
        }

        final BottomSheetBehavior<FragmentContainerView> behavior = BottomSheetBehavior
                .from(mainBinding.fragmentPlayerHolder);
        // do not return to the comment if the details fragment was closed
        if (behavior.getState() == BottomSheetBehavior.STATE_HIDDEN) {
            return;
        }

        // scroll to the root comment once the bottom sheet expansion animation is finished
        behavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull final View bottomSheet,
                                       final int newState) {
                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    final Fragment detailFragment = fm.findFragmentById(
                            R.id.fragment_player_holder);
                    if (detailFragment instanceof VideoDetailFragment && rootComment != null) {
                        // should always be the case
                        ((VideoDetailFragment) detailFragment).scrollToComment(rootComment);
                    }
                    behavior.removeBottomSheetCallback(this);
                }
            }

            @Override
            public void onSlide(@NonNull final View bottomSheet, final float slideOffset) {
                // not needed, listener is removed once the sheet is expanded
            }
        });

        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    private boolean bottomSheetHiddenOrCollapsed() {
        final BottomSheetBehavior<FrameLayout> bottomSheetBehavior =
                BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder);

        final int sheetState = bottomSheetBehavior.getState();
        return sheetState == BottomSheetBehavior.STATE_HIDDEN
                || sheetState == BottomSheetBehavior.STATE_COLLAPSED;
    }
}
