package com.example.ui.common;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * Custom {@link SwipeRefreshLayout} that strictly yields touch interception whenever the user
 * drags horizontally (e.g. horizontal chip rails, hourly forecast strips, or carousels).
 * Eliminates horizontal swipe lag and accidental pull-to-refresh triggers across all devices.
 */
public class SmoothSwipeRefreshLayout extends SwipeRefreshLayout {

    private final int touchSlop;
    private float initialDownX;
    private float initialDownY;
    private boolean horizontalDragLocked;

    public SmoothSwipeRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public SmoothSwipeRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                initialDownX = event.getX();
                initialDownY = event.getY();
                horizontalDragLocked = false;
                break;

            case MotionEvent.ACTION_MOVE:
                if (horizontalDragLocked) {
                    return false;
                }
                float dx = Math.abs(event.getX() - initialDownX);
                float dy = Math.abs(event.getY() - initialDownY);
                // If user moves horizontally (even slightly diagonally), lock out vertical refresh
                if (dx > touchSlop && dx > dy * 0.85f) {
                    horizontalDragLocked = true;
                    return false;
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                horizontalDragLocked = false;
                break;

            default:
                break;
        }
        return super.onInterceptTouchEvent(event);
    }
}
