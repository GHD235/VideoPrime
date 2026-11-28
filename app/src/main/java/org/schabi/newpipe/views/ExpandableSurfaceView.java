package org.schabi.newpipe.views;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;

import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.videoprime.PipLog;


import static com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT;
import static com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM;

public class ExpandableSurfaceView extends SurfaceView {
    private int resizeMode = RESIZE_MODE_FIT;
    private int baseHeight = 0;
    private int maxHeight = 0;
    private float videoAspectRatio = 0.0f;
    private float scaleX = 1.0f;
    private float scaleY = 1.0f;
    private final int[] location = new int[2];
    private long leftPipAt = 0;
    private static final long LEFT_PIP_MILLIS = 1000;
    /** Below this part of the screen's area, the window is the small picture-in-picture one. */
    private static final float PIP_MAX_AREA = 0.6f;
    /**
     * PulsePlay: in the picture-in-picture window the view keeps the size it had on the page and
     * is scaled to the window. Resizing a SurfaceView throws its picture away (black until the
     * next frame: the whole opening animation, or a black square at its end); scaling it does not.
     */
    private int pipWidth = 0;
    private int pipHeight = 0;
    /** The width last measured on the page (the window's first layout may already be small). */
    private int pageWidth = 0;
    private final ViewTreeObserver.OnGlobalLayoutListener pipLayoutListener =
            this::updatePipTransform;
    /**
     * PulsePlay: in full screen the video is kept in the middle of the screen whatever its
     * parents do. On the user's phone (landscape, full screen) the page under the player moved
     * ~135 px (the status bar's height) when the controls came in and back when they went, and
     * the video with it, after two fixes of the moving parts that could not be measured here.
     */
    private boolean pinned = false;
    private final ViewTreeObserver.OnPreDrawListener pinListener = () -> {
        pinToWindow();
        return true;
    };

    public ExpandableSurfaceView(final Context context, final AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (videoAspectRatio == 0.0f) {
            return;
        }

        final Rect window = currentWindowBounds();
        if (window != null && window.width() > 0 && window.height() > 0) {
            if (pipWidth == 0) {
                // the size it had on the page (or the window's, if it had none yet)
                pipWidth = pageWidth > 0 ? pageWidth : window.width();
                PipLog.log("surfaceView pip start page=" + pageWidth + " window=" + window
                        + " view=" + getWidth() + "x" + getHeight());
                getViewTreeObserver().addOnGlobalLayoutListener(pipLayoutListener);
            }
            // the shape of the video (it may be another video by now)
            pipHeight = Math.max(1, Math.round(pipWidth / videoAspectRatio));
            super.onMeasure(MeasureSpec.makeMeasureSpec(pipWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(pipHeight, MeasureSpec.EXACTLY));
            return;
        }
        stopPip();

        int width = MeasureSpec.getSize(widthMeasureSpec);
        final boolean verticalVideo = videoAspectRatio < 1;
        // Use maxHeight only on non-fit resize mode and in vertical videos
        int height = maxHeight != 0
                && resizeMode != RESIZE_MODE_FIT
                && verticalVideo ? maxHeight : baseHeight;
        if (SystemClock.uptimeMillis() - leftPipAt < LEFT_PIP_MILLIS
                && (resizeMode == RESIZE_MODE_FIT || !verticalVideo)
                && getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_PORTRAIT) {
            // PulsePlay: back from the window to the page, the height of the page's player is
            // set a moment later: until then use it already (16:9 of the width, as the page does)
            // instead of the window's height, which made the picture ripple on the way back
            height = (int) (width / (16.0f / 9.0f));
        }

        if (width == 0 || height == 0) {
            return;
        }

        final float viewAspectRatio = width / ((float) height);
        final float aspectDeformation = (videoAspectRatio / viewAspectRatio) - 1;
        scaleX = 1.0f;
        scaleY = 1.0f;

        if (resizeMode == RESIZE_MODE_FIT) {
            if (aspectDeformation > 0) {
                height = (int) (width / videoAspectRatio);
            } else {
                width = (int) (height * videoAspectRatio);
            }
        } else if (resizeMode == RESIZE_MODE_ZOOM) {
            if (aspectDeformation < 0) {
                scaleY = viewAspectRatio / videoAspectRatio;
            } else {
                scaleX = videoAspectRatio / viewAspectRatio;
            }
        }

        final int[] reference = referenceSize();
        if (reference != null) {
            // PulsePlay: the surface keeps the size of the whole screen and is only scaled to
            // the place the video has (page, full screen, a TV's small view). Changing the size
            // of a SurfaceView makes Android redo its picture a few frames after the page moves
            // (the black frame grew first and the picture after it; going small, the picture
            // stayed big for a moment). A scale moves with the page in the same frame, as in the
            // picture-in-picture window.
            scaleX = width * scaleX / reference[0];
            scaleY = height * scaleY / reference[1];
            width = reference[0];
            height = reference[1];
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        pageWidth = width;
    }

    /**
     * PulsePlay: the size the surface always has: the video's shape fitted in the screen (as
     * if turned to the video's orientation, so it does not change when the phone turns).
     *
     * @return width and height, or null before Android 7 (a scaled SurfaceView is not drawn
     * where its view is) and on the TV
     */
    @Nullable
    private int[] referenceSize() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || videoAspectRatio <= 0) {
            return null;
        }
        final Activity activity = findActivity();
        if (activity == null) {
            return null; // the old popup window (not in a screen of the app): as before
        }
        if (DeviceUtils.isTv(activity)) {
            // on the TV the picture goes straight to the TV's hardware (tunneling), which does
            // not scale it: the video went black for minutes. Resized there, as before
            return null;
        }
        final android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        // PulsePlay: the same size in both orientations (the screen's long side across for a
        // wide video, down for a tall one). It used to follow the screen as it was, so turning
        // the phone resized the surface (1280x720 → 2276x1280 in the user's log) and Android
        // threw its picture away: black until the next frame, in the middle of going full screen
        final int longSide = Math.max(metrics.widthPixels, metrics.heightPixels);
        final int shortSide = Math.min(metrics.widthPixels, metrics.heightPixels);
        final int screenWidth = videoAspectRatio >= 1 ? longSide : shortSide;
        final int screenHeight = videoAspectRatio >= 1 ? shortSide : longSide;
        if (screenWidth <= 0 || screenHeight <= 0) {
            return null;
        }
        if (videoAspectRatio > screenWidth / (float) screenHeight) {
            return new int[]{screenWidth, Math.max(1, Math.round(screenWidth / videoAspectRatio))};
        }
        return new int[]{Math.max(1, Math.round(screenHeight * videoAspectRatio)), screenHeight};
    }

    /**
     * Scale view only in {@link #onLayout} to make transition for ZOOM mode as smooth as possible.
     */
    @Override
    protected void onLayout(final boolean changed,
                            final int left, final int top, final int right, final int bottom) {
        if (pipWidth != 0) {
            updatePipTransform();
            return;
        }
        setScaleX(scaleX);
        setScaleY(scaleY);
        setTranslationX(0);
        setTranslationY(0);
    }

    /**
     * PulsePlay: in the picture-in-picture window, the video scaled to fill it and centred on it
     * (also while the window is being resized: called after every layout of the window). Its
     * parents may keep the page's size for a moment; the position comes from the window itself.
     */
    private void updatePipTransform() {
        if (pipWidth == 0 || pipHeight == 0) {
            return;
        }
        final Rect window = currentWindowBounds();
        if (window == null) {
            // the window was left (also when nothing measures this view again, e.g. hidden)
            stopPip();
            return;
        }
        if (window.width() <= 0 || window.height() <= 0 || getWidth() <= 0
                || !(getParent() instanceof View)) {
            return;
        }
        if (!isSmallWindow(window)) {
            // PulsePlay: Android says "in the window" before the window shrinks: it is still
            // the whole screen while it animates from the video's place on the page (the
            // source rect). Moving the video to the middle of the screen then left that place
            // black for the whole animation: the video stays where it was until the window
            // is the small one.
            // (the scale the page gave it: 1 for a surface the size of the page, less for one
            // the size of the screen, see referenceSize)
            setScaleX(scaleX);
            setScaleY(scaleY);
            setTranslationX(0);
            setTranslationY(0);
            return;
        }
        final float scale = Math.min(window.width() / (float) pipWidth,
                window.height() / (float) pipHeight);
        if (Math.abs(getScaleX() - scale) > 0.001f) {
            PipLog.log("surfaceView scale " + scale + " size=" + getWidth() + "x" + getHeight()
                    + " window=" + window.width() + "x" + window.height());
        }
        setScaleX(scale);
        setScaleY(scale);
        // where the view is without translation (its parent's place + its own); scaling keeps
        // its centre (the default pivot), which is moved to the window's centre
        ((View) getParent()).getLocationInWindow(location);
        final float centerX = location[0] + getLeft() + getWidth() / 2f;
        final float centerY = location[1] + getTop() + getHeight() / 2f;
        setTranslationX(window.width() / 2f - centerX);
        setTranslationY(window.height() / 2f - centerY);
    }

    /**
     * @param window the bounds of the picture-in-picture window
     * @return whether the window is already the small one, not the whole screen it starts from
     * (the shape can't tell: the screen may have about the video's shape, and the window can be
     * almost as wide as the screen, so its area is compared)
     */
    private boolean isSmallWindow(final Rect window) {
        final Activity activity = findActivity();
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return true;
        }
        final Rect screen = activity.getWindowManager().getMaximumWindowMetrics().getBounds();
        return (long) window.width() * window.height()
                < PIP_MAX_AREA * ((long) screen.width() * screen.height());
    }

    /** PulsePlay: back to normal size and place, out of the picture-in-picture window. */
    private void stopPip() {
        if (pipWidth == 0) {
            return;
        }
        PipLog.log("surfaceView pip stop");
        pipWidth = 0;
        pipHeight = 0;
        getViewTreeObserver().removeOnGlobalLayoutListener(pipLayoutListener);
        setScaleX(scaleX);
        setScaleY(scaleY);
        setTranslationX(0);
        setTranslationY(0);
        requestLayout();
    }

    /**
     * PulsePlay: keep the video in the middle of the screen (full screen) or let it follow its
     * parents again.
     *
     * @param pin whether the player is in full screen
     */
    public void setPinnedToWindow(final boolean pin) {
        if (pinned == pin) {
            return;
        }
        pinned = pin;
        getViewTreeObserver().removeOnPreDrawListener(pinListener);
        if (pin) {
            getViewTreeObserver().addOnPreDrawListener(pinListener);
            invalidate();
        } else if (pipWidth == 0) {
            setTranslationX(0);
            setTranslationY(0);
        }
    }

    /** Before each frame: the centre of the view on the centre of the screen. */
    private void pinToWindow() {
        if (!pinned || pipWidth != 0 || getWidth() <= 0 || getHeight() <= 0
                || !(getParent() instanceof View)) {
            return;
        }
        final Activity activity = findActivity();
        if (activity == null || DeviceUtils.isTv(activity)
                || Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && (activity.isInMultiWindowMode() || activity.isInPictureInPictureMode())) {
            return;
        }
        final View root = getRootView();
        if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0) {
            return;
        }
        // where the view is without its own translation (its parent's place + its own)
        ((View) getParent()).getLocationInWindow(location);
        final float centerX = location[0] + getLeft() + getWidth() / 2f;
        final float centerY = location[1] + getTop() + getHeight() / 2f;
        final float x = root.getWidth() / 2f - centerX;
        final float y = root.getHeight() / 2f - centerY;
        if (Math.abs(getTranslationY() - y) > 2 || Math.abs(getTranslationX() - x) > 2) {
            PipLog.log("surfaceView pinned x=" + Math.round(x) + " y=" + Math.round(y)
                    + " chain=" + describeAncestors());
        }
        if (Math.abs(getTranslationX() - x) > 0.5f) {
            setTranslationX(x);
        }
        if (Math.abs(getTranslationY() - y) > 0.5f) {
            setTranslationY(y);
        }
    }

    // PulsePlay: diagnostic for the black band while rotating to full screen: every ancestor up
    // to the window that is not at 0 (top, padding, translation or scroll)
    private String describeAncestors() {
        final StringBuilder out = new StringBuilder();
        View view = this;
        int depth = 0;
        while (view != null && depth < 40) {
            final int top = view.getTop();
            final int pad = view.getPaddingTop();
            final float ty = view.getTranslationY();
            final int sy = view.getScrollY();
            if (top != 0 || pad != 0 || ty != 0 || sy != 0) {
                String name = view.getClass().getSimpleName();
                if (view.getId() != View.NO_ID) {
                    try {
                        name += "/" + getResources().getResourceEntryName(view.getId());
                    } catch (final Exception ignored) {
                        // a generated id without a name
                    }
                }
                out.append(" [").append(depth).append(' ').append(name)
                        .append(" t=").append(top).append(" p=").append(pad)
                        .append(" ty=").append(Math.round(ty)).append(" sy=").append(sy)
                        .append(" h=").append(view.getHeight()).append(']');
            }
            view = view.getParent() instanceof View ? (View) view.getParent() : null;
            depth++;
        }
        return out.length() == 0 ? " none" : out.toString();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (pinned) {
            getViewTreeObserver().removeOnPreDrawListener(pinListener);
            getViewTreeObserver().addOnPreDrawListener(pinListener);
        }
        // a new window (the activity recreated): the listener goes to its observer
        if (pipWidth != 0) {
            getViewTreeObserver().removeOnGlobalLayoutListener(pipLayoutListener);
            getViewTreeObserver().addOnGlobalLayoutListener(pipLayoutListener);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnGlobalLayoutListener(pipLayoutListener);
        getViewTreeObserver().removeOnPreDrawListener(pinListener);
        super.onDetachedFromWindow();
    }

    /** PulsePlay: the app came back from the picture-in-picture window to the page. */
    public void onLeftPictureInPicture() {
        stopPip();
        leftPipAt = SystemClock.uptimeMillis();
        requestLayout();
        // and once more when that second is over, with the page's own height
        postDelayed(this::requestLayout, LEFT_PIP_MILLIS + 50);
    }

    /**
     * @param base The height that will be used in every resize mode as a minimum height
     * @param max  The max height for vertical videos in non-FIT resize modes
     */
    public void setHeights(final int base, final int max) {
        if (baseHeight == base && maxHeight == max) {
            return;
        }
        baseHeight = base;
        maxHeight = max;
        requestLayout();
    }

    /**
     * @return the bounds of the window this view is in, as they are now, or null before
     * Android 11
     */
    private Rect currentWindowBounds() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null;
        }
        // the view is made by the player service: the window is the activity it is shown in
        // asked to the activity each time: a remembered flag could outlive a closed window
        final Activity activity = findActivity();
        return activity == null || !activity.isInPictureInPictureMode()
                ? null
                : activity.getWindowManager().getCurrentWindowMetrics().getBounds();
    }

    @Nullable
    private Activity findActivity() {
        ViewParent parent = getParent();
        while (parent instanceof View) {
            Context context = ((View) parent).getContext();
            while (context instanceof ContextWrapper) {
                if (context instanceof Activity) {
                    return (Activity) context;
                }
                context = ((ContextWrapper) context).getBaseContext();
            }
            parent = parent.getParent();
        }
        return null;
    }

    public void setResizeMode(@AspectRatioFrameLayout.ResizeMode final int newResizeMode) {
        if (resizeMode == newResizeMode) {
            return;
        }

        resizeMode = newResizeMode;
        requestLayout();
    }

    @AspectRatioFrameLayout.ResizeMode
    public int getResizeMode() {
        return resizeMode;
    }

    public void setAspectRatio(final float aspectRatio) {
        if (videoAspectRatio == aspectRatio || aspectRatio == 0 || !Float.isFinite(aspectRatio)) {
            return;
        }

        videoAspectRatio = aspectRatio;
        requestLayout();
    }
}
