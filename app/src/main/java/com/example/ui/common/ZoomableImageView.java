package com.example.ui.common;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/**
 * Native pinch-to-zoom, drag, and programmatic +/- button zoom ImageView
 * for inspecting live BAF radar imagery smoothly.
 */
public class ZoomableImageView extends AppCompatImageView {

    private final Matrix drawMatrix = new Matrix();
    private final float[] matrixValues = new float[9];
    private final PointF lastTouch = new PointF();

    private float currentScale = 1f;
    private static final float MIN_SCALE = 1f;
    private static final float MAX_SCALE = 4.5f;
    private static final float BUTTON_ZOOM_STEP = 1.45f;
    private boolean dragging = false;

    private ScaleGestureDetector scaleDetector;
    private GestureDetector gestureDetector;

    public ZoomableImageView(@NonNull Context context) {
        super(context);
        init(context);
    }

    public ZoomableImageView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public ZoomableImageView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        setScaleType(ScaleType.FIT_CENTER);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                applyScaleFactor(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                if (currentScale > 1.25f) {
                    resetZoom();
                } else {
                    applyScaleFactor(2.0f, e.getX(), e.getY());
                }
                return true;
            }
        });
    }

    private void applyScaleFactor(float factor, float focusX, float focusY) {
        if (getDrawable() == null) return;
        if (getScaleType() != ScaleType.MATRIX) {
            drawMatrix.set(getImageMatrix());
            setScaleType(ScaleType.MATRIX);
        }
        float targetScale = currentScale * factor;
        if (targetScale <= MIN_SCALE + 0.03f) {
            resetZoom();
            return;
        }
        if (targetScale > MAX_SCALE) {
            factor = MAX_SCALE / currentScale;
            currentScale = MAX_SCALE;
        } else {
            currentScale = targetScale;
        }
        drawMatrix.postScale(factor, factor, focusX, focusY);
        setImageMatrix(drawMatrix);
    }

    public void zoomIn() {
        applyScaleFactor(BUTTON_ZOOM_STEP, getWidth() * 0.5f, getHeight() * 0.5f);
    }

    public void zoomOut() {
        applyScaleFactor(1f / BUTTON_ZOOM_STEP, getWidth() * 0.5f, getHeight() * 0.5f);
    }

    public float getCurrentScale() {
        return currentScale;
    }

    public void resetZoom() {
        currentScale = 1f;
        drawMatrix.reset();
        setScaleType(ScaleType.FIT_CENTER);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);

        if (currentScale > 1.05f && getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastTouch.set(event.getX(), event.getY());
                dragging = currentScale > 1.05f;
                break;
            case MotionEvent.ACTION_MOVE:
                if (dragging && !scaleDetector.isInProgress() && currentScale > 1.05f) {
                    float dx = event.getX() - lastTouch.x;
                    float dy = event.getY() - lastTouch.y;
                    drawMatrix.postTranslate(dx, dy);
                    drawMatrix.getValues(matrixValues);
                    setImageMatrix(drawMatrix);
                    lastTouch.set(event.getX(), event.getY());
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                break;
        }
        return true;
    }
}
