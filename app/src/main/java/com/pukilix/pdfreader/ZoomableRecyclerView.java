package com.pukilix.pdfreader;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * RecyclerView with photo-like two-finger pinch-to-zoom around the focal point,
 * double-tap zoom, smooth horizontal panning, and seamless multi-pointer handling.
 */
public class ZoomableRecyclerView extends RecyclerView {

    public interface OnZoomChangeListener {
        void onZoomChanged(float scale);
    }

    private static final float MIN_SCALE = 1.0f;
    private static final float MAX_SCALE = 4.0f;

    private float scaleFactor = 1.0f;
    private float panX = 0f;
    private float lastTouchX = 0f;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private OnZoomChangeListener zoomListener;

    public ZoomableRecyclerView(@NonNull Context context) {
        this(context, null);
    }

    public ZoomableRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ZoomableRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                float prev = scaleFactor;
                float next = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scaleFactor * detector.getScaleFactor()));
                if (next != prev) {
                    float cx = getWidth() / 2f;
                    float focusOffset = detector.getFocusX() - cx;
                    float ratio = next / prev;
                    panX = (panX - focusOffset) * ratio + focusOffset;
                    scaleFactor = next;
                    clampPan();
                    invalidate();
                    if (zoomListener != null) zoomListener.onZoomChanged(scaleFactor);
                }
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                if (scaleFactor > 1.05f) {
                    resetZoom();
                } else {
                    float cx = getWidth() / 2f;
                    scaleFactor = 2.2f;
                    panX = (cx - e.getX()) * (scaleFactor - 1f);
                    clampPan();
                    invalidate();
                    if (zoomListener != null) zoomListener.onZoomChanged(scaleFactor);
                }
                return true;
            }
        });
    }

    public void setOnZoomChangeListener(@Nullable OnZoomChangeListener listener) {
        this.zoomListener = listener;
    }

    public void resetZoom() {
        scaleFactor = 1.0f;
        panX = 0f;
        invalidate();
        if (zoomListener != null) zoomListener.onZoomChanged(scaleFactor);
    }

    private void clampPan() {
        if (scaleFactor <= 1.01f) {
            panX = 0f;
            return;
        }
        float maxPan = (getWidth() * (scaleFactor - 1f)) / 2f;
        panX = Math.max(-maxPan, Math.min(maxPan, panX));
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getPointerCount() > 1) {
            return true;
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        gestureDetector.onTouchEvent(e);

        final int action = e.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                lastTouchX = e.getX();
                activePointerId = e.getPointerId(0);
                break;

            case MotionEvent.ACTION_MOVE:
                if (scaleFactor > 1.01f && !scaleDetector.isInProgress() && activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    int idx = e.findPointerIndex(activePointerId);
                    if (idx >= 0) {
                        float x = e.getX(idx);
                        float dx = x - lastTouchX;
                        lastTouchX = x;
                        panX += dx;
                        clampPan();
                        invalidate();
                    }
                }
                break;

            case MotionEvent.ACTION_POINTER_UP: {
                int pointerIndex = e.getActionIndex();
                int pointerId = e.getPointerId(pointerIndex);
                if (pointerId == activePointerId) {
                    int newIndex = pointerIndex == 0 ? 1 : 0;
                    lastTouchX = e.getX(newIndex);
                    activePointerId = e.getPointerId(newIndex);
                }
                break;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                break;
        }

        if (scaleDetector.isInProgress() || e.getPointerCount() > 1) {
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        if (scaleFactor > 1.001f) {
            canvas.save();
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            canvas.translate(panX, 0f);
            canvas.scale(scaleFactor, scaleFactor, cx, cy);
            super.dispatchDraw(canvas);
            canvas.restore();
        } else {
            super.dispatchDraw(canvas);
        }
    }
}
