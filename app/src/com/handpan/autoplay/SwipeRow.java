package com.handpan.autoplay;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.widget.FrameLayout;

/**
 * A song row with a hidden delete button revealed by swiping left.
 *
 * <p>Closed is the default: the action view is {@code GONE}, so it takes no visible space and no
 * touch area. Only a horizontal left drag opens it; a tap never does. An opened row closes itself
 * after a short idle period so a revealed delete button never gets left behind.
 */
public final class SwipeRow extends FrameLayout {

    /** How long the revealed delete button waits for a tap before it hides again. */
    private static final long AUTO_HIDE_MS = 3000L;

    /** Lets the list keep at most one row opened at a time. */
    public interface OnOpenListener {
        void onOpenChanged(SwipeRow row, boolean opened);
    }

    private final int slop;
    private final View content;
    private final View delete;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable reveal = new Runnable() {
        @Override
        public void run() {
            int width = delete.getWidth();
            if (width <= 0) width = Ui.dp(getContext(), 88);
            content.setTranslationX(-width);
        }
    };
    private final Runnable autoHide = new Runnable() {
        @Override
        public void run() {
            setOpened(false);
        }
    };

    private OnOpenListener listener;
    private boolean opened;
    private boolean dragging;
    private float downX;
    private float downY;

    public SwipeRow(Context context, View content, View delete) {
        super(context);
        this.content = content;
        this.delete = delete;
        this.slop = ViewConfiguration.get(context).getScaledTouchSlop();
        addView(delete, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, android.view.Gravity.END));
        addView(content, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        delete.setVisibility(View.GONE);
    }

    public View content() {
        return content;
    }

    public View deleteButton() {
        return delete;
    }

    public void setOnOpenListener(OnOpenListener l) {
        listener = l;
    }

    public boolean isOpened() {
        return opened;
    }

    public void setOpened(boolean value) {
        handler.removeCallbacks(reveal);
        handler.removeCallbacks(autoHide);
        opened = value;
        if (value) {
            delete.setVisibility(View.VISIBLE);
            // Wait for measurement before translating; meanwhile the opaque content covers it.
            handler.post(reveal);
            handler.postDelayed(autoHide, AUTO_HIDE_MS);
        } else {
            content.setTranslationX(0f);
            delete.setVisibility(View.GONE);
        }
        if (listener != null) listener.onOpenChanged(this, opened);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacks(reveal);
        handler.removeCallbacks(autoHide);
    }

    /**
     * Interception rather than a touch listener on the content: the row contains clickable children
     * (the group tag), and a swipe starting on one of those must still reveal the delete button.
     */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                dragging = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (!dragging && dx < -slop && Math.abs(dx) > Math.abs(dy)) {
                    dragging = true;
                    ViewParent parent = getParent();
                    if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                    setOpened(true);
                    return true;
                }
                return dragging;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                allowParentIntercept();
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            allowParentIntercept();
        }
        // Only reached after we intercepted a swipe, or for a DOWN nobody else wanted.
        return dragging || action != MotionEvent.ACTION_DOWN;
    }

    private void allowParentIntercept() {
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
    }
}
