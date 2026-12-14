package app.omux.android;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.ScrollView;
import android.widget.TextView;

final class TerminalScrollView extends ScrollView {
    static final class Output extends TextView {
        Output(Context context) {
            super(context);
            setTextIsSelectable(true);
            setHorizontallyScrolling(true);
        }

        // Replacing a selectable frame resets the caret to zero. During pre-draw,
        // TextView would scroll both parents back to that caret, after our layout.
        @Override public boolean bringPointIntoView(int offset) {
            if (offset == 0 && !hasSelection()) return false;
            return super.bringPointIntoView(offset);
        }
    }

    private boolean ownsTouchSequence;
    private boolean scrolling;
    private float previousCenter;

    TerminalScrollView(Context context) {
        super(context);
    }

    private boolean touching;
    private boolean pinBottom;
    private int anchor = -1;

    void beforeFrame(boolean follow) {
        if (touching || pinBottom || anchor >= 0) return;
        pinBottom = follow && !canScrollVertically(1);
        if (!pinBottom) anchor = getScrollY();
    }

    void latest() {
        anchor = -1;
        pinBottom = true;
        // Stop ScrollView's private scroller before jumping. Even a zero-speed
        // fling can restore the previous offset when the next frame grows.
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent stop = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 0, 0, 0);
        try {
            super.onTouchEvent(stop);
            stop.setAction(MotionEvent.ACTION_CANCEL);
            super.onTouchEvent(stop);
        } finally {
            stop.recycle();
        }
        scrollTo(getScrollX(), getChildAt(0).getHeight());
        requestLayout();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        boolean atEnd = oldH > 0 && getChildCount() > 0 && getScrollY() + oldH >= getChildAt(0).getHeight();
        super.onSizeChanged(w, h, oldW, oldH);
        if (atEnd && !touching && anchor < 0) pinBottom = true;
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (pinBottom) scrollTo(getScrollX(), getChildAt(0).getHeight());
        else if (anchor >= 0) scrollTo(getScrollX(), anchor);
        anchor = -1;
        pinBottom = false;
    }

    // Selectable output can request focus at character zero after a frame replacement.
    @Override public void requestChildFocus(android.view.View child, android.view.View focused) {
        if (getParent() != null) getParent().requestChildFocus(this, focused);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touching = true;
            anchor = -1;
            pinBottom = false;
            ownsTouchSequence = false;
            scrolling = false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touching = false;
        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() == 2) {
            if (!ownsTouchSequence) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                ownsTouchSequence = true;
            }
            scrolling = true;
            previousCenter = verticalCenter(event);
        }
        if (!ownsTouchSequence) return super.dispatchTouchEvent(event);

        if (action == MotionEvent.ACTION_MOVE && scrolling && event.getPointerCount() == 2) {
            float center = verticalCenter(event);
            int delta = Math.round(previousCenter - center);
            if (delta != 0) {
                scrollBy(0, delta);
                previousCenter -= delta;
            }
        } else if (event.getPointerCount() > 2 || action == MotionEvent.ACTION_POINTER_UP
                || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            scrolling = false;
        }
        return true;
    }

    private static float verticalCenter(MotionEvent event) {
        return (event.getY(0) + event.getY(1)) / 2;
    }
}
