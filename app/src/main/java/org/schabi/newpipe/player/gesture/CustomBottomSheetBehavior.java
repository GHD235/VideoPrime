package org.schabi.newpipe.player.gesture;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import org.schabi.newpipe.R;

import java.util.List;

public class CustomBottomSheetBehavior extends BottomSheetBehavior<FrameLayout> {

    public CustomBottomSheetBehavior(@NonNull final Context context,
                                     @Nullable final AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * PulsePlay: in full screen the sheet sits at the very top. Material keeps it below the
     * status bar's height (the last insets it saw); on the first frame after turning the phone
     * those were still the portrait ones, so a band (the app's bar behind) showed above the
     * video, and the whole page moved down when Android sent them again.
     */
    private boolean fullscreen = false;

    public void setFullscreen(final boolean value) {
        fullscreen = value;
    }

    @Override
    public int getExpandedOffset() {
        return fullscreen ? 0 : super.getExpandedOffset();
    }

    /**
     * PulsePlay: Material gives the sheet a window-insets animation callback (meant to follow the
     * keyboard) that, on ANY insets animation, moves the sheet back by translationY to where it
     * was before and only brings it to 0 when the animation ends. Turning the phone to full
     * screen hides the status bar: the whole video page stayed 152 px down for ~330 ms and the
     * app's bar behind it showed as a band (seen in the user's log: fragment_player_holder
     * ty=152). The video page has no text field, so the keyboard part is not needed. Removed
     * after every layout (Material sets it again if it lays out a new sheet view).
     */
    @Override
    public boolean onLayoutChild(@NonNull final CoordinatorLayout parent,
                                 @NonNull final FrameLayout child,
                                 final int layoutDirection) {
        final boolean result = super.onLayoutChild(parent, child, layoutDirection);
        ViewCompat.setWindowInsetsAnimationCallback(child, null);
        if (child.getTranslationY() != 0f) {
            child.setTranslationY(0f);
        }
        return result;
    }

    Rect globalRect = new Rect();
    private boolean skippingInterception = false;
    private final List<Integer> skipInterceptionOfElements = List.of(
            R.id.detail_content_root_layout, R.id.relatedItemsLayout,
            R.id.itemsListPanel, R.id.view_pager, R.id.tab_layout, R.id.bottomControls,
            R.id.playPauseButton, R.id.playPreviousButton, R.id.playNextButton);

    @Override
    public boolean onInterceptTouchEvent(@NonNull final CoordinatorLayout parent,
                                         @NonNull final FrameLayout child,
                                         @NonNull final MotionEvent event) {
        // Drop following when action ends
        if (event.getAction() == MotionEvent.ACTION_CANCEL
                || event.getAction() == MotionEvent.ACTION_UP) {
            skippingInterception = false;
        }

        // Found that user still swiping, continue following
        if (skippingInterception || getState() == BottomSheetBehavior.STATE_SETTLING) {
            return false;
        }

        // The interception listens for the child view with the id "fragment_player_holder",
        // so the following two-finger gesture will be triggered only for the player view on
        // portrait and for the top controls (visible) on landscape.
        setSkipCollapsed(event.getPointerCount() == 2);
        if (event.getPointerCount() == 2) {
            return super.onInterceptTouchEvent(parent, child, event);
        }

        // Don't need to do anything if bottomSheet isn't expanded
        if (getState() == BottomSheetBehavior.STATE_EXPANDED
                && event.getAction() == MotionEvent.ACTION_DOWN) {
            // Without overriding scrolling will not work when user touches these elements
            for (final int element : skipInterceptionOfElements) {
                final View view = child.findViewById(element);
                if (view != null) {
                    final boolean visible = view.getGlobalVisibleRect(globalRect);
                    if (visible
                            && globalRect.contains((int) event.getRawX(), (int) event.getRawY())) {
                        // Makes bottom part of the player draggable in portrait when
                        // playbackControlRoot is hidden
                        if (element == R.id.bottomControls
                                && child.findViewById(R.id.playbackControlRoot)
                                .getVisibility() != View.VISIBLE) {
                            return super.onInterceptTouchEvent(parent, child, event);
                        }
                        skippingInterception = true;
                        return false;
                    }
                }
            }
        }

        return super.onInterceptTouchEvent(parent, child, event);
    }

}
