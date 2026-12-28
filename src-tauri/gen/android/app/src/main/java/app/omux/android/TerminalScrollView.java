package app.omux.android;

import android.content.Context;
import android.graphics.Paint;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LeadingMarginSpan;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.widget.AppCompatTextView;

final class TerminalScrollView extends ScrollView {
    // Keep the host's characters and style offsets intact, including for selection and copy.
    static CharSequence alignRows(CharSequence source, Paint paint, boolean wrap) {
        if (!wrap && !(source instanceof Spanned)) return source;
        SpannableString rows = new SpannableString(source);
        for (var margin : rows.getSpans(0, rows.length(), LeadingMarginSpan.Standard.class)) {
            rows.removeSpan(margin);
        }
        if (!wrap) return rows;
        String text = rows.toString();
        int limit = Math.round(paint.measureText("        "));
        for (int start = 0; start < text.length();) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            int body = start;
            while (body < end && text.charAt(body) == ' ') body++;
            if (body + 1 < end && "•◦▸▹‣›❯>│|*-".indexOf(text.charAt(body)) >= 0
                    && text.charAt(body + 1) == ' ') {
                body++;
                while (body < end && text.charAt(body) == ' ') body++;
            }
            if (body > start && body < end) {
                int indent = Math.min(limit, Math.round(paint.measureText(text, start, body)));
                rows.setSpan(new LeadingMarginSpan.Standard(0, indent), start, Math.min(end + 1, text.length()),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            start = end + 1;
        }
        return rows;
    }

    static final class Output extends AppCompatTextView {
        Output(Context context) {
            super(context);
            setTextIsSelectable(true);
            setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
            setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
            setHorizontallyScrolling(true);
        }

        // Replacing a selectable frame resets the caret to zero. During pre-draw,
        // TextView would scroll both parents back to that caret, after our layout.
        @Override public boolean bringPointIntoView(int offset) {
            if (offset == 0 && !hasSelection()) return false;
            return super.bringPointIntoView(offset);
        }
    }

    static final class Width extends HorizontalScrollView {
        Width(Context context) {
            super(context);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setSmoothScrollingEnabled(false);
        }

        @Override public void fling(int velocityX) {
            // The user is lining up columns. Stop at the release point.
        }

        @Override public void requestChildFocus(android.view.View child, android.view.View focused) {
            if (getParent() != null) getParent().requestChildFocus(this, focused);
        }
    }

    private boolean ownsTouchSequence;
    private float startX, startY;
    private int axis;
    private final int slop;
    private Runnable earlier;
    private int heightBeforePrepend = -1;
    private boolean horizontal;
    private boolean scrolling;
    private float previousCenter;

    TerminalScrollView(Context context) {
        super(context);
        slop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    void onEarlier(Runnable callback) { earlier = callback; }
    boolean isTouching() { return touching; }

    void beforePrepend() {
        heightBeforePrepend = getChildAt(0).getHeight();
        anchor = getScrollY();
        pinBottom = false;
    }

    private boolean touching;
    private boolean pinBottom;
    private int anchor = -1;

    // Hold a stable frame during a gesture, selection or scrollback read.
    // A full 400-line history shifts even if its pixel offset stays constant.
    boolean reading(TextView output) {
        return touching || output.hasSelection() || canScrollVertically(1)
                || (getChildAt(0) instanceof Width width && width.getScrollX() > 0);
    }

    void beforeFrame(boolean follow) {
        if (touching || pinBottom || anchor >= 0) return;
        pinBottom = follow && !canScrollVertically(1);
        if (!pinBottom) anchor = getScrollY();
    }

    void latest() {
        if (getChildAt(0) instanceof Width width) width.scrollTo(0, 0);
        heightBeforePrepend = -1;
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
        if (heightBeforePrepend >= 0 && anchor >= 0) anchor += getChildAt(0).getHeight() - heightBeforePrepend;
        heightBeforePrepend = -1;
        if (pinBottom) scrollTo(getScrollX(), getChildAt(0).getHeight());
        else if (anchor >= 0) scrollTo(getScrollX(), anchor);
        anchor = -1;
        pinBottom = false;
    }

    // Selectable output can request focus at character zero after a frame replacement.
    @Override public void requestChildFocus(android.view.View child, android.view.View focused) {
        if (getParent() != null) getParent().requestChildFocus(this, focused);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (axis == 1 && event.getActionMasked() == MotionEvent.ACTION_MOVE) return false;
        return super.onInterceptTouchEvent(event);
    }

    private void cancelChildren(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        ownsTouchSequence = true;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        Width width = getChildAt(0) instanceof Width child ? child : null;
        if (action == MotionEvent.ACTION_DOWN) {
            touching = true;
            anchor = -1;
            pinBottom = false;
            ownsTouchSequence = scrolling = horizontal = false;
            axis = 0;
            startX = event.getX();
            startY = event.getY();
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() == 2) {
            if (!ownsTouchSequence) cancelChildren(event);
            axis = 2;
            horizontal = false;
            scrolling = true;
            previousCenter = verticalCenter(event);
        }
        if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1 && !ownsTouchSequence && axis == 0) {
            float dx = Math.abs(event.getX() - startX);
            float dy = Math.abs(event.getY() - startY);
            if (Math.max(dx, dy) > slop) {
                axis = width != null && dx > dy ? 1 : 2;
                if (axis == 1 && width.getChildAt(0) instanceof Output output && !output.hasSelection()) {
                    cancelChildren(event);
                    horizontal = true;
                }
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touching = false;
        boolean handled = ownsTouchSequence || super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_MOVE && horizontal && width != null) {
            int dx = Math.round(startX - event.getX());
            width.scrollBy(dx, 0);
            startX -= dx;
        } else if (action == MotionEvent.ACTION_MOVE && scrolling && event.getPointerCount() == 2) {
            float center = verticalCenter(event);
            int delta = Math.round((previousCenter - center) * 2);
            scrollBy(0, delta);
            previousCenter -= delta / 2f;
        } else if (event.getPointerCount() > 2 || action == MotionEvent.ACTION_POINTER_UP
                || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            scrolling = false;
        }
        if (action == MotionEvent.ACTION_UP && axis == 2 && getScrollY() == 0 && earlier != null) earlier.run();
        return handled;
    }

    private static float verticalCenter(MotionEvent event) {
        return (event.getY(0) + event.getY(1)) / 2;
    }
}
