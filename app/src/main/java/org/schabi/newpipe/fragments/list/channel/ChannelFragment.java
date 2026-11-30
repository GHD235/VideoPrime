package org.schabi.newpipe.fragments.list.channel;

import static org.schabi.newpipe.ktx.ViewUtils.animate;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.view.MenuProvider;
import androidx.core.widget.TextViewCompat;
import androidx.preference.PreferenceManager;

import com.evernote.android.state.State;
import com.google.android.material.tabs.TabLayout;
import com.jakewharton.rxbinding4.view.RxView;

import org.schabi.newpipe.R;
import org.schabi.newpipe.database.subscription.NotificationMode;
import org.schabi.newpipe.database.subscription.SubscriptionEntity;
import org.schabi.newpipe.databinding.FragmentChannelBinding;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.fragments.BaseStateFragment;
import org.schabi.newpipe.fragments.detail.TabAdapter;
import org.schabi.newpipe.ktx.AnimationType;
import org.schabi.newpipe.local.subscription.SubscriptionManager;
import org.schabi.newpipe.util.ChannelTabHelper;
import org.schabi.newpipe.videoprime.ChannelVisits;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.StateSaver;
import org.schabi.newpipe.util.ThemeHelper;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.util.image.CoilHelper;
import org.schabi.newpipe.util.image.ImageStrategy;
import org.schabi.newpipe.views.FocusOverlayView;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.TimeUnit;

import coil3.util.CoilUtils;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.functions.Action;
import io.reactivex.rxjava3.functions.Consumer;
import io.reactivex.rxjava3.functions.Function;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class ChannelFragment extends BaseStateFragment<ChannelInfo>
        implements StateSaver.WriteRead {

    private static final int BUTTON_DEBOUNCE_INTERVAL = 100;

    @State
    protected int serviceId = Constants.NO_SERVICE_ID;
    @State
    protected String name;
    @State
    protected String url;

    private ChannelInfo currentInfo;
    private Disposable currentWorker;
    private final CompositeDisposable disposables = new CompositeDisposable();
    private Disposable subscribeButtonMonitor;
    private SubscriptionManager subscriptionManager;
    private int lastTab;
    private boolean channelContentNotSupported = false;

    /*//////////////////////////////////////////////////////////////////////////
    // Views
    //////////////////////////////////////////////////////////////////////////*/

    private FragmentChannelBinding binding;
    private TabAdapter tabAdapter;

    private MenuItem menuRssButton;
    private MenuItem menuNotifyButton;
    private SubscriptionEntity channelSubscription;
    private MenuProvider menuProvider;

    public static ChannelFragment getInstance(final int serviceId, final String url,
                                              final String name) {
        final ChannelFragment instance = new ChannelFragment();
        instance.setInitialData(serviceId, url, name);
        return instance;
    }

    private void setInitialData(final int sid, final String u, final String title) {
        this.serviceId = sid;
        this.url = u;
        this.name = !TextUtils.isEmpty(title) ? title : "";
    }


    /*//////////////////////////////////////////////////////////////////////////
    // LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onAttach(@NonNull final Context context) {
        super.onAttach(context);
        subscriptionManager = new SubscriptionManager(activity);
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        binding = FragmentChannelBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull final View rootView, final Bundle savedInstanceState) {
        super.onViewCreated(rootView, savedInstanceState);
            menuProvider = new MenuProvider() {
                @Override
                public void onCreateMenu(@NonNull final Menu menu,
                                         @NonNull final MenuInflater inflater) {
                    inflater.inflate(R.menu.menu_channel, menu);

                    if (DEBUG) {
                        Log.d(TAG, "onCreateOptionsMenu() called with: "
                                + "menu = [" + menu + "], inflater = [" + inflater + "]");
                    }

                }

                @Override
                public void onPrepareMenu(@NonNull final Menu menu) {
                    menuRssButton = menu.findItem(R.id.menu_item_rss);
                    menuNotifyButton = menu.findItem(R.id.menu_item_notify);
                    updateRssButton();
                    updateNotifyButton(channelSubscription);
                }

                @Override
                public boolean onMenuItemSelected(@NonNull final MenuItem item) {
                    final int itemId = item.getItemId();
                    if (itemId == R.id.menu_item_notify) {
                        final boolean value = !item.isChecked();
                        item.setEnabled(false);
                        setNotify(value);
                    } else if (itemId == R.id.action_settings) {
                        NavigationHelper.openSettings(requireContext());
                    } else if (itemId == R.id.menu_item_rss) {
                        if (currentInfo != null) {
                            ShareUtils.openUrlInApp(requireContext(), currentInfo.getFeedUrl());
                        }
                    } else if (itemId == R.id.menu_item_openInBrowser) {
                        if (currentInfo != null) {
                            ShareUtils.openUrlInBrowser(requireContext(),
                                    currentInfo.getOriginalUrl());
                        }
                    } else if (itemId == R.id.menu_item_share) {
                        if (currentInfo != null) {
                            ShareUtils.shareText(requireContext(), name,
                                    currentInfo.getOriginalUrl(), currentInfo.getAvatars());
                        }
                    } else {
                        return false;
                    }
                    return true;
                }
            };
            activity.addMenuProvider(menuProvider);
    }

    @Override // called from onViewCreated in BaseFragment.onViewCreated
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);

        tabAdapter = new TabAdapter(getChildFragmentManager());
        binding.viewPager.setAdapter(tabAdapter);
        binding.tabLayout.setupWithViewPager(binding.viewPager);
        styleTabsAsPills();
        styleWideHeader();

        setTitle(name);
        binding.channelTitleView.setText(name);
        if (!ImageStrategy.shouldLoadImages()) {
            // do not waste space for the banner if it is not going to be loaded
            binding.channelBannerImage.setImageDrawable(null);
        }
    }

    @Override
    protected void initListeners() {
        super.initListeners();

        final View.OnClickListener openSubChannel = v -> {
            if (!TextUtils.isEmpty(currentInfo.getParentChannelUrl())) {
                try {
                    NavigationHelper.openChannelFragment(getFM(), currentInfo.getServiceId(),
                            currentInfo.getParentChannelUrl(),
                            currentInfo.getParentChannelName());
                } catch (final Exception e) {
                    ErrorUtil.showUiErrorSnackbar(this, "Opening channel fragment", e);
                }
            } else if (DEBUG) {
                Log.i(TAG, "Can't open parent channel because we got no channel URL");
            }
        };
        binding.subChannelAvatarView.setOnClickListener(openSubChannel);
        binding.subChannelTitleView.setOnClickListener(openSubChannel);
    }

    @Override
    public void onDestroyView() {
        // the observer it was added to
        if (focusListener != null && focusObserver != null) {
            if (focusObserver.isAlive()) {
                focusObserver.removeOnGlobalFocusChangeListener(focusListener);
            } else if (getActivity() != null) {
                getActivity().getWindow().getDecorView().getViewTreeObserver()
                        .removeOnGlobalFocusChangeListener(focusListener);
            }
        }
        focusListener = null;
        focusObserver = null;
        super.onDestroyView();
        if (menuProvider != null) {
            activity.removeMenuProvider(menuProvider);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        disposables.clear();
        binding = null;
        menuProvider = null;
        // VideoPrime: the NUEVO marks belong to this page only
        if (url != null) {
            ChannelVisits.close(url);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Channel Subscription
    //////////////////////////////////////////////////////////////////////////*/

    private void monitorSubscription(final ChannelInfo info) {
        final Consumer<Throwable> onError = (final Throwable throwable) -> {
            animate(binding.channelSubscribeButton, false, 100);
            showSnackBarError(new ErrorInfo(throwable, UserAction.SUBSCRIPTION_GET,
                    "Get subscription status", currentInfo));
        };

        final Observable<List<SubscriptionEntity>> observable = subscriptionManager
                .subscriptionTable()
                .getSubscriptionFlowable(info.getServiceId(), info.getUrl())
                .toObservable();

        disposables.add(observable
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(getSubscribeUpdateMonitor(info), onError));

        disposables.add(observable
                .map(List::isEmpty)
                .distinctUntilChanged()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(isEmpty -> updateSubscribeButton(!isEmpty), onError));

    }

    private Function<Object, Object> mapOnSubscribe(final SubscriptionEntity subscription) {
        return (@NonNull final Object o) -> {
            subscriptionManager.insertSubscription(subscription);
            return o;
        };
    }

    private Function<Object, Object> mapOnUnsubscribe(final SubscriptionEntity subscription) {
        return (@NonNull final Object o) -> {
            subscriptionManager.deleteSubscription(subscription);
            return o;
        };
    }

    private void updateSubscription(final ChannelInfo info) {
        if (DEBUG) {
            Log.d(TAG, "updateSubscription() called with: info = [" + info + "]");
        }
        final Action onComplete = () -> {
            if (DEBUG) {
                Log.d(TAG, "Updated subscription: " + info.getUrl());
            }
        };

        final Consumer<Throwable> onError = (@NonNull Throwable throwable) ->
                showSnackBarError(new ErrorInfo(throwable, UserAction.SUBSCRIPTION_UPDATE,
                        "Updating subscription for " + info.getUrl(), info));

        disposables.add(subscriptionManager.updateChannelInfo(info)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(onComplete, onError));
    }

    private Disposable monitorSubscribeButton(final Function<Object, Object> action) {
        final Consumer<Object> onNext = (@NonNull final Object o) -> {
            if (DEBUG) {
                Log.d(TAG, "Changed subscription status to this channel!");
            }
        };

        final Consumer<Throwable> onError = (@NonNull Throwable throwable) ->
                showSnackBarError(new ErrorInfo(throwable, UserAction.SUBSCRIPTION_CHANGE,
                        "Changing subscription for " + currentInfo.getUrl(), currentInfo));

        /* Emit clicks from main thread unto io thread */
        return RxView.clicks(binding.channelSubscribeButton)
                .subscribeOn(AndroidSchedulers.mainThread())
                .observeOn(Schedulers.io())
                .debounce(BUTTON_DEBOUNCE_INTERVAL, TimeUnit.MILLISECONDS) // Ignore rapid clicks
                .map(action)
                .subscribe(onNext, onError);
    }

    private Consumer<List<SubscriptionEntity>> getSubscribeUpdateMonitor(final ChannelInfo info) {
        return (final List<SubscriptionEntity> subscriptionEntities) -> {
            if (DEBUG) {
                Log.d(TAG, "subscriptionManager.subscriptionTable.doOnNext() called with: "
                        + "subscriptionEntities = [" + subscriptionEntities + "]");
            }
            if (subscribeButtonMonitor != null) {
                subscribeButtonMonitor.dispose();
            }

            if (subscriptionEntities.isEmpty()) {
                if (DEBUG) {
                    Log.d(TAG, "No subscription to this channel!");
                }
                final SubscriptionEntity channel = new SubscriptionEntity();
                channel.setServiceId(info.getServiceId());
                channel.setUrl(info.getUrl());
                channel.setName(info.getName());
                channel.setAvatarUrl(ImageStrategy.imageListToDbUrl(info.getAvatars()));
                channel.setDescription(info.getDescription());
                channel.setSubscriberCount(info.getSubscriberCount());
                channelSubscription = null;
                updateNotifyButton(null);
                subscribeButtonMonitor = monitorSubscribeButton(mapOnSubscribe(channel));
            } else {
                if (DEBUG) {
                    Log.d(TAG, "Found subscription to this channel!");
                }
                channelSubscription = subscriptionEntities.get(0);
                updateNotifyButton(channelSubscription);
                subscribeButtonMonitor =
                        monitorSubscribeButton(mapOnUnsubscribe(channelSubscription));
            }
        };
    }

    private void updateSubscribeButton(final boolean isSubscribed) {
        if (DEBUG) {
            Log.d(TAG, "updateSubscribeButton() called with: "
                    + "isSubscribed = [" + isSubscribed + "]");
        }

        // VideoPrime: a round pill on the violet header; subscribed = translucent with a tick,
        // not subscribed = white (the bell only exists once subscribed)
        final Button button = binding.channelSubscribeButton;
        final float density = getResources().getDisplayMetrics().density;
        final GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(20 * density);
        if (isSubscribed) {
            button.setText(R.string.subscribed_button_title);
            pill.setColor(0x33FFFFFF);
            pill.setStroke(Math.round(density), 0x59FFFFFF);
            button.setTextColor(Color.WHITE);
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    R.drawable.videoprime_channel_check, 0, 0, 0);
        } else {
            button.setText(R.string.subscribe_button_title);
            pill.setColor(Color.WHITE);
            button.setTextColor(0xFF1A1822);
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0);
        }
        button.setCompoundDrawablePadding(Math.round(6 * density));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), pill, null));
        binding.channelNotifyButton.setVisibility(isSubscribed ? View.VISIBLE : View.GONE);

        animate(button, true, 100, AnimationType.LIGHT_SCALE_AND_ALPHA);
    }

    private void updateRssButton() {
        if (menuRssButton == null || currentInfo == null) {
            return;
        }
        menuRssButton.setVisible(!TextUtils.isEmpty(currentInfo.getFeedUrl()));
    }

    private void updateNotifyButton(@Nullable final SubscriptionEntity subscription) {
        // VideoPrime: the bell is a button in the header, not in the menu
        if (menuNotifyButton != null) {
            menuNotifyButton.setVisible(false);
        }
        if (binding == null || subscription == null) {
            return;
        }
        final boolean on = subscription.getNotificationMode() == NotificationMode.ENABLED;
        final ImageButton bell = binding.channelNotifyButton;
        bell.setImageResource(on ? R.drawable.ic_notifications : R.drawable.ic_notifications_off);
        bell.setContentDescription(getString(on
                ? R.string.videoprime_channel_bell_on : R.string.videoprime_channel_bell_off));
        bell.setTag(on);
        bell.setEnabled(true);
        bell.setOnClickListener(v -> {
            // disabled until the change comes back from the database (no double toggles)
            bell.setEnabled(false);
            setNotify(!Boolean.TRUE.equals(bell.getTag()));
        });
    }

    private void setNotify(final boolean isEnabled) {
        disposables.add(
                subscriptionManager
                        .updateNotificationMode(
                                currentInfo.getServiceId(),
                                currentInfo.getUrl(),
                                isEnabled ? NotificationMode.ENABLED : NotificationMode.DISABLED)
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(() -> { }, throwable -> {
                            if (binding != null) {
                                binding.channelNotifyButton.setEnabled(true);
                            }
                        })
        );
    }



    /*//////////////////////////////////////////////////////////////////////////
    // Init
    //////////////////////////////////////////////////////////////////////////*/

    private void updateTabs() {
        tabAdapter.clearAllItems();

        if (currentInfo != null && !channelContentNotSupported) {
            final Context context = requireContext();
            final SharedPreferences preferences = PreferenceManager
                    .getDefaultSharedPreferences(context);

            for (final ListLinkHandler linkHandler : currentInfo.getTabs()) {
                final String tab = linkHandler.getContentFilters().get(0);
                if (ChannelTabHelper.showChannelTab(context, preferences, tab)) {
                    final ChannelTabFragment channelTabFragment =
                            ChannelTabFragment.getInstance(serviceId, linkHandler, name);
                    channelTabFragment.useAsFrontPage(useAsFrontPage);
                    tabAdapter.addFragment(channelTabFragment,
                            context.getString(ChannelTabHelper.getTranslationKey(tab)));
                }
            }

            if (ChannelTabHelper.showChannelTab(
                    context, preferences, R.string.show_channel_tabs_about)) {
                tabAdapter.addFragment(
                        new ChannelAboutFragment(currentInfo),
                        context.getString(R.string.channel_tab_about));
            }
        }

        tabAdapter.notifyDataSetUpdate();

        for (int i = 0; i < tabAdapter.getCount(); i++) {
            binding.tabLayout.getTabAt(i).setText(tabAdapter.getItemTitle(i));
        }

        // Restore previously selected tab
        final TabLayout.Tab ltab = binding.tabLayout.getTabAt(lastTab);
        if (ltab != null) {
            binding.tabLayout.selectTab(ltab);
        }
    }


    /*//////////////////////////////////////////////////////////////////////////
    // State Saving
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public String generateSuffix() {
        return null;
    }

    @Override
    public void writeTo(final Queue<Object> objectsToSave) {
        objectsToSave.add(currentInfo);
        objectsToSave.add(binding == null ? 0 : binding.tabLayout.getSelectedTabPosition());
    }

    @Override
    public void readFrom(@NonNull final Queue<Object> savedObjects) {
        currentInfo = (ChannelInfo) savedObjects.poll();
        lastTab = (Integer) savedObjects.poll();
    }

    @Override
    public void onSaveInstanceState(final @NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (binding != null) {
            outState.putInt("LastTab", binding.tabLayout.getSelectedTabPosition());
        }
    }

    @Override
    protected void onRestoreInstanceState(@NonNull final Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        lastTab = savedInstanceState.getInt("LastTab", 0);
    }


    /*//////////////////////////////////////////////////////////////////////////
    // Contract
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected void doInitialLoadLogic() {
        if (currentInfo == null) {
            startLoading(false);
        } else {
            handleResult(currentInfo);
        }
    }

    @Override
    public void startLoading(final boolean forceLoad) {
        super.startLoading(forceLoad);

        currentInfo = null;
        updateTabs();
        if (currentWorker != null) {
            currentWorker.dispose();
        }

        runWorker(forceLoad);
    }

    private void runWorker(final boolean forceLoad) {
        currentWorker = ExtractorHelper.getChannelInfo(serviceId, url, forceLoad)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(result -> {
                    isLoading.set(false);
                    handleResult(result);
                }, throwable -> showError(new ErrorInfo(throwable, UserAction.REQUESTED_CHANNEL,
                        url == null ? "No URL" : url, serviceId, url)));
    }

    @Override
    public void showLoading() {
        super.showLoading();
        CoilUtils.dispose(binding.channelAvatarView);
        CoilUtils.dispose(binding.channelBannerImage);
        CoilUtils.dispose(binding.subChannelAvatarView);
        animate(binding.channelSubscribeButton, false, 100);
    }

    @Override
    public void handleResult(@NonNull final ChannelInfo result) {
        super.handleResult(result);
        currentInfo = result;
        setInitialData(result.getServiceId(), result.getOriginalUrl(), result.getName());

        if (ImageStrategy.shouldLoadImages() && !result.getBanners().isEmpty()
                && binding.channelBannerImage.getVisibility() != View.GONE) {
            CoilHelper.INSTANCE.loadBanner(binding.channelBannerImage, result.getBanners());
        } else {
            // do not waste space for the banner, if the user disabled images or there is not one
            binding.channelBannerImage.setImageDrawable(null);
        }

        CoilHelper.INSTANCE.loadAvatar(binding.channelAvatarView, result.getAvatars());
        CoilHelper.INSTANCE.loadAvatar(binding.subChannelAvatarView,
                result.getParentChannelAvatars());

        binding.channelTitleView.setText(result.getName());
        binding.channelSubscriberView.setVisibility(View.VISIBLE);
        if (result.getSubscriberCount() >= 0) {
            binding.channelSubscriberView.setText(Localization
                    .shortSubscriberCount(activity, result.getSubscriberCount(),
                            result.getServiceId()));
        } else {
            binding.channelSubscriberView.setText(R.string.subscribers_count_not_available);
        }

        if (!TextUtils.isEmpty(currentInfo.getParentChannelName())) {
            binding.subChannelTitleView.setText(String.format(
                    getString(R.string.channel_created_by),
                    currentInfo.getParentChannelName())
            );
            binding.subChannelTitleView.setVisibility(View.VISIBLE);
            binding.subChannelAvatarView.setVisibility(View.VISIBLE);
        }

        updateRssButton();

        channelContentNotSupported = false;
        for (final Throwable throwable : result.getErrors()) {
            if (throwable instanceof ContentNotSupportedException) {
                channelContentNotSupported = true;
                showContentNotSupportedIfNeeded();
                break;
            }
        }

        disposables.clear();
        if (subscribeButtonMonitor != null) {
            subscribeButtonMonitor.dispose();
        }

        updateTabs();
        updateSubscription(result);
        monitorSubscription(result);
    }

    private void showContentNotSupportedIfNeeded() {
        // channelBinding might not be initialized when handleResult() is called
        // (e.g. after rotating the screen, #6696)
        if (!channelContentNotSupported || binding == null) {
            return;
        }

        binding.errorContentNotSupported.setVisibility(View.VISIBLE);
        binding.channelKaomoji.setText("(︶︹︺)");
        binding.channelKaomoji.setTextSize(TypedValue.COMPLEX_UNIT_SP, 45f);
    }

    /**
     * PulsePlay (TV mock-up "canal A", any screen 600 dp wide or more): a big header on a violet
     * gradient instead of the banner strip, the avatar large with a cyan ring, the name big, and
     * the bell and "Subscribed" at full size.
     */
    private void styleWideHeader() {
        if (getResources().getConfiguration().screenWidthDp < WIDE_HEADER_MIN_DP) {
            return;
        }
        final Context context = requireContext();
        binding.channelBannerImage.setVisibility(View.GONE);
        binding.channelMetadata.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{
                Color.parseColor("#312E81"), Color.parseColor("#4C1D95"),
                Color.parseColor("#0F0E13")}));
        final int pad = DeviceUtils.dpToPx(24, context);
        binding.channelMetadata.setPadding(pad, pad / 2, pad, pad / 2);

        final int avatar = DeviceUtils.dpToPx(80, context);
        final ViewGroup.LayoutParams avatarParams = binding.channelAvatarView.getLayoutParams();
        avatarParams.width = avatar;
        avatarParams.height = avatar;
        binding.channelAvatarView.setLayoutParams(avatarParams);
        binding.channelAvatarView.setStrokeColor(
                ColorStateList.valueOf(Color.parseColor("#22D3EE")));
        binding.channelAvatarView.setStrokeWidth(DeviceUtils.dpToPx(3, context));
        binding.channelAvatarView.setPadding(DeviceUtils.dpToPx(2, context),
                DeviceUtils.dpToPx(2, context), DeviceUtils.dpToPx(2, context),
                DeviceUtils.dpToPx(2, context));

        // the name and the subscriber count shrink to fit their line (setTextSize does nothing
        // while auto-size is on)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(binding.channelTitleView,
                16, 26, 1, TypedValue.COMPLEX_UNIT_SP);
        binding.channelTitleView.setTypeface(binding.channelTitleView.getTypeface(),
                android.graphics.Typeface.BOLD);
        binding.channelTitleView.setTextColor(Color.WHITE);
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(binding.channelSubscriberView,
                11, 14, 1, TypedValue.COMPLEX_UNIT_SP);
        binding.channelSubscriberView.setTextColor(Color.parseColor("#B3FFFFFF"));
        final int start = DeviceUtils.dpToPx(20, context);
        for (final View v : new View[]{binding.channelTitleView,
                binding.subChannelTitleView, binding.channelSubscriberView}) {
            final ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            lp.setMarginStart(start);
            v.setLayoutParams(lp);
        }

        final int button = DeviceUtils.dpToPx(48, context);
        final ViewGroup.LayoutParams bell = binding.channelNotifyButton.getLayoutParams();
        bell.width = button;
        bell.height = button;
        binding.channelNotifyButton.setLayoutParams(bell);
        final ViewGroup.LayoutParams subscribe =
                binding.channelSubscribeButton.getLayoutParams();
        subscribe.height = button;
        binding.channelSubscribeButton.setLayoutParams(subscribe);
        binding.channelSubscribeButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        // round rings with the remote's focus, not the TV's square box
        binding.channelNotifyButton.setForeground(AppCompatResources.getDrawable(context,
                R.drawable.pulseplay_focus_ring_round));
        binding.channelSubscribeButton.setForeground(AppCompatResources.getDrawable(context,
                R.drawable.pulseplay_focus_ring_pill));
        FocusOverlayView.drawsOwnFocus(binding.channelNotifyButton,
                binding.channelSubscribeButton);

        // with the remote the videos scroll inside their list and the header never folded away:
        // it kept a third of the screen. Going into the videos folds it; going up shows it again
        if (focusListener == null) {
            focusListener = (oldFocus, newFocus) -> {
                if (binding == null || newFocus == null) {
                    return;
                }
                if (isInside(newFocus, binding.viewPager)) {
                    binding.appBarLayout.setExpanded(false, true);
                } else if (isInside(newFocus, binding.appBarLayout)
                        || isInside(newFocus, binding.tabLayout)) {
                    binding.appBarLayout.setExpanded(true, true);
                }
            };
            // the window's own observer (the page is not attached yet; a floating one would be
            // merged and could not be removed from later)
            focusObserver = requireActivity().getWindow().getDecorView().getViewTreeObserver();
            focusObserver.addOnGlobalFocusChangeListener(focusListener);
        }
    }

    @Nullable
    private ViewTreeObserver.OnGlobalFocusChangeListener focusListener;
    @Nullable
    private ViewTreeObserver focusObserver;

    private static boolean isInside(@NonNull final View view, @NonNull final View ancestor) {
        View current = view;
        while (current != null) {
            if (current == ancestor) {
                return true;
            }
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return false;
    }

    private static final int WIDE_HEADER_MIN_DP = 600;

    /**
     * PulsePlay: the channel's tabs as pills (TV mock-up "Canal A"): the chosen one with a violet
     * pill behind it, from the left, on the page's own background instead of a violet bar.
     */
    private void styleTabsAsPills() {
        final TabLayout tabs = binding.tabLayout;
        final int pad = DeviceUtils.dpToPx(6, requireContext());
        tabs.setBackgroundColor(Color.TRANSPARENT);
        tabs.setPadding(pad * 2, pad, pad * 2, pad);
        tabs.setTabMode(TabLayout.MODE_SCROLLABLE);
        tabs.setTabGravity(TabLayout.GRAVITY_START);
        tabs.setSelectedTabIndicator(R.drawable.pulseplay_tab_pill);
        tabs.setSelectedTabIndicatorGravity(TabLayout.INDICATOR_GRAVITY_STRETCH);
        tabs.setSelectedTabIndicatorColor(Color.parseColor("#7C3AED"));
        tabs.setTabIndicatorFullWidth(true);
        tabs.setTabTextColors(ThemeHelper.resolveColorFromAttr(requireContext(),
                android.R.attr.textColorSecondary), Color.WHITE);
    }
}
