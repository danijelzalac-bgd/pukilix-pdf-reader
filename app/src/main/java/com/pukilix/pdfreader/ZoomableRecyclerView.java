package com.pukilix.pdfreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * RecyclerView with true 2D pinch-to-zoom, focal-point tracking, smooth 1-finger
 * omnidirectional (horizontal, vertical, diagonal) panning with 1:1 finger speed,
 * seamless cross-page scrolling, 2D fling inertia, and animated double-tap zoom.
 */
public class ZoomableRecyclerView extends RecyclerView {

    public interface OnZoomChangeListener {
        void onZoomChanged(float scale);
    }

    public interface OnViewportChangeListener {
        void onViewportChanged();
    }

    static final float MIN_SCALE = 1.0f;
    static final float MAX_SCALE = 5.0f;
    static final float DOUBLE_TAP_SCALE = 2.5f;
    private static final float ZOOM_EPSILON = 1.005f;

    private float scale = 1.0f;
    private float translateX = 0f;
    private float translateY = 0f;

    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private float lastTouchX = 0f;
    private float lastTouchY = 0f;
    private float downTouchX = 0f;
    private float downTouchY = 0f;
    private float prevFocusX = 0f;
    private float prevFocusY = 0f;

    private boolean isDraggingZoomed = false;
    private boolean ignoreNextMoveDelta = false;
    private boolean wasScalingInGesture = false;

    private int lastInternalScrollDy = 0;

    private final int touchSlop;
    private final int minFlingVelocity;
    private final int maxFlingVelocity;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private final OverScroller flinger;
    private VelocityTracker velocityTracker;
    private ValueAnimator zoomAnimator;

    private boolean isFlinging = false;
    private int lastFlingX = 0;
    private int lastFlingY = 0;

    private OnZoomChangeListener zoomListener;
    private OnViewportChangeListener viewportListener;

    private final Runnable flingRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFlinging || !flinger.computeScrollOffset()) {
                isFlinging = false;
                return;
            }
            int curX = flinger.getCurrX();
            int curY = flinger.getCurrY();
            float dx = curX - lastFlingX;
            float dy = curY - lastFlingY;
            lastFlingX = curX;
            lastFlingY = curY;

            float prevTx = translateX;
            float prevTy = translateY;
            int beforeRvAccum = 0;
            lastInternalScrollDy = 0;
            panByInternal(dx, dy);
            beforeRvAccum = lastInternalScrollDy;

            boolean movedX = Math.abs(translateX - prevTx) > 0.05f;
            boolean movedY = Math.abs(translateY - prevTy) > 0.05f || beforeRvAccum != 0;
            if (!movedX && !movedY) {
                flinger.forceFinished(true);
                isFlinging = false;
                return;
            }
            postOnAnimation(this);
        }
    };

    public ZoomableRecyclerView(@NonNull Context context) {
        this(context, null);
    }

    public ZoomableRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ZoomableRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);

        ViewConfiguration vc = ViewConfiguration.get(context);
        touchSlop = vc.getScaledTouchSlop();
        minFlingVelocity = vc.getScaledMinimumFlingVelocity();
        maxFlingVelocity = vc.getScaledMaximumFlingVelocity();
        flinger = new OverScroller(context);

        // Disable stretch overscroll so zoomed canvas never distorts at document bounds
        setOverScrollMode(OVER_SCROLL_NEVER);

        // Capture exact pixels scrolled synchronously during scrollBy(0, rvReq)
        addOnScrollListener(new OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                lastInternalScrollDy += dy;
            }
        });

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                stopFling();
                cancelZoomAnimation();
                stopScroll();
                prevFocusX = detector.getFocusX();
                prevFocusY = detector.getFocusY();
                wasScalingInGesture = true;
                return true;
            }

            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                if (Float.isNaN(factor) || Float.isInfinite(factor) || factor <= 0f) {
                    return true;
                }
                float prevScale = scale;
                float nextScale = clamp(prevScale * factor, MIN_SCALE, MAX_SCALE);

                float focusX = detector.getFocusX();
                float focusY = detector.getFocusY();
                float focusDx = focusX - prevFocusX;
                float focusDy = focusY - prevFocusY;
                prevFocusX = focusX;
                prevFocusY = focusY;

                float ratio = nextScale / prevScale;
                translateX = ZoomMath.translateAfterScale(translateX, focusX, focusDx, ratio);
                translateY = ZoomMath.translateAfterScale(translateY, focusY, focusDy, ratio);
                scale = nextScale;

                rebalanceAndClamp();
                invalidate();
                notifyZoomChanged();
                notifyViewportChanged();
                return true;
            }

            @Override
            public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
                ignoreNextMoveDelta = true;
                if (scale < 1.04f) {
                    scale = 1.0f;
                    translateX = 0f;
                    translateY = 0f;
                    invalidate();
                    notifyZoomChanged();
                    notifyViewportChanged();
                }
            }
        });
        // Prevent single-finger double-tap-drag from triggering ScaleGestureDetector
        scaleDetector.setQuickScaleEnabled(false);

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                stopFling();
                stopScroll();
                if (scale > 1.05f) {
                    animateZoomTo(1.0f, getWidth() * 0.5f, getHeight() * 0.5f);
                } else {
                    animateZoomTo(DOUBLE_TAP_SCALE, e.getX(), e.getY());
                }
                return true;
            }
        });
    }

    public void setOnZoomChangeListener(@Nullable OnZoomChangeListener listener) {
        this.zoomListener = listener;
    }

    public void setOnViewportChangeListener(@Nullable OnViewportChangeListener listener) {
        this.viewportListener = listener;
    }

    public float getZoomScale() {
        return scale;
    }

    /**
     * Smoothly animates zoom back to 100% (used when tapping the zoom pill).
     */
    public void resetZoomAnimated() {
        if (scale <= ZOOM_EPSILON) {
            resetZoom();
            return;
        }
        animateZoomTo(1.0f, getWidth() * 0.5f, getHeight() * 0.5f);
    }

    /**
     * Immediately resets zoom to 100% (used when opening a new PDF).
     */
    public void resetZoom() {
        stopFling();
        cancelZoomAnimation();
        scale = 1.0f;
        translateX = 0f;
        translateY = 0f;
        invalidate();
        notifyZoomChanged();
        notifyViewportChanged();
    }

    /**
     * Returns the adapter position of the page currently visible at the visual center of the screen,
     * taking current zoom scale and vertical pan offset into account.
     */
    public int getCenterVisiblePage() {
        int count = getChildCount();
        if (count == 0) return NO_POSITION;
        float targetY = (scale > ZOOM_EPSILON)
                ? ((getHeight() * 0.5f - translateY) / scale)
                : (getHeight() * 0.35f);
        View best = null;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            int top = child.getTop();
            int bottom = child.getBottom();
            if (targetY >= top && targetY <= bottom) {
                return getChildAdapterPosition(child);
            }
            float center = (top + bottom) * 0.5f;
            float dist = Math.abs(center - targetY);
            if (dist < bestDist) {
                bestDist = dist;
                best = child;
            }
        }
        return best != null ? getChildAdapterPosition(best) : NO_POSITION;
    }

    private void animateZoomTo(float targetScale, float focusX, float focusY) {
        cancelZoomAnimation();
        final float startScale = scale;
        if (Math.abs(targetScale - startScale) < 0.001f) {
            if (targetScale <= ZOOM_EPSILON) {
                resetZoom();
            }
            return;
        }
        zoomAnimator = ValueAnimator.ofFloat(0f, 1f);
        zoomAnimator.setDuration(220);
        zoomAnimator.setInterpolator(new DecelerateInterpolator(2f));
        zoomAnimator.addUpdateListener(anim -> {
            float fraction = (float) anim.getAnimatedValue();
            float nextScale = startScale + (targetScale - startScale) * fraction;
            float ratio = nextScale / scale;
            translateX = ZoomMath.translateAfterScale(translateX, focusX, 0f, ratio);
            translateY = ZoomMath.translateAfterScale(translateY, focusY, 0f, ratio);
            scale = nextScale;
            rebalanceAndClamp();
            invalidate();
            notifyZoomChanged();
            notifyViewportChanged();
        });
        zoomAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (targetScale <= ZOOM_EPSILON) {
                    scale = 1.0f;
                    translateX = 0f;
                    translateY = 0f;
                    invalidate();
                    notifyZoomChanged();
                    notifyViewportChanged();
                }
                zoomAnimator = null;
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                zoomAnimator = null;
            }
        });
        zoomAnimator.start();
    }

    private boolean isZoomAnimating() {
        return zoomAnimator != null && zoomAnimator.isRunning();
    }

    private void cancelZoomAnimation() {
        if (zoomAnimator != null) {
            zoomAnimator.cancel();
            zoomAnimator = null;
        }
    }

    private void stopFling() {
        if (isFlinging) {
            flinger.forceFinished(true);
            isFlinging = false;
            removeCallbacks(flingRunnable);
        }
    }

    private void startFling(int vx, int vy) {
        stopFling();
        flinger.fling(0, 0, vx, vy, -200000, 200000, -200000, 200000);
        lastFlingX = 0;
        lastFlingY = 0;
        isFlinging = true;
        postOnAnimation(flingRunnable);
    }

    private void panBy(float dx, float dy) {
        lastInternalScrollDy = 0;
        panByInternal(dx, dy);
    }

    private void panByInternal(float dx, float dy) {
        if (scale <= ZOOM_EPSILON) return;
        translateX += dx;
        translateY += dy;
        rebalanceAndClamp();
        invalidate();
        notifyViewportChanged();
    }

    /**
     * Clamps horizontal pan to [W*(1-scale), 0], rebalances vertical pan seamlessly
     * against RecyclerView scrolling at exact 1:1 visual speed, and clamps vertical
     * pan so the top of Page 1 and bottom of the last page (including 1-page PDFs)
     * are always completely reachable.
     */
    private void rebalanceAndClamp() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (scale <= ZOOM_EPSILON) {
            scale = 1.0f;
            translateX = 0f;
            translateY = 0f;
            return;
        }

        // 1. Clamp horizontal pan
        translateX = ZoomMath.clampHorizontal(translateX, w, scale);

        // 2. Rebalance vertical pan against RecyclerView scrolling around midY
        int rvReq = ZoomMath.computeRebalanceScrollRequest(
                translateY, h, scale, canScrollVertically(-1), canScrollVertically(1));
        if (rvReq != 0) {
            int actual = scrollRecyclerVertically(rvReq);
            translateY += actual * scale;
        }

        // 3. Clamp vertical pan
        boolean hasChildren = getChildCount() > 0;
        float lastBottom = hasChildren ? getChildAt(getChildCount() - 1).getBottom() : 0f;
        float minY = ZoomMath.computeMinTranslateY(
                h, scale, canScrollVertically(1), hasChildren, lastBottom, getPaddingBottom());
        translateY = ZoomMath.clamp(translateY, minY, 0f);
    }

    private int scrollRecyclerVertically(int dy) {
        if (dy == 0) return 0;
        if (dy > 0 && !canScrollVertically(1)) return 0;
        if (dy < 0 && !canScrollVertically(-1)) return 0;
        int before = lastInternalScrollDy;
        scrollBy(0, dy);
        return lastInternalScrollDy - before;
    }

    private void initVelocityTracker(@NonNull MotionEvent e) {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        } else {
            velocityTracker.clear();
        }
        velocityTracker.addMovement(e);
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void cancelSuperTouch(@NonNull MotionEvent source) {
        MotionEvent cancel = MotionEvent.obtain(source);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.onTouchEvent(cancel);
        cancel.recycle();
    }

    private void notifyZoomChanged() {
        if (zoomListener != null) {
            zoomListener.onZoomChanged(scale);
        }
    }

    private void notifyViewportChanged() {
        if (viewportListener != null) {
            viewportListener.onViewportChanged();
        }
    }

    private static float clamp(float value, float min, float max) {
        return ZoomMath.clamp(value, min, max);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (scale > ZOOM_EPSILON) {
            rebalanceAndClamp();
            invalidate();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopFling();
        cancelZoomAnimation();
        recycleVelocityTracker();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (scale > ZOOM_EPSILON || e.getPointerCount() > 1 || scaleDetector.isInProgress() || isZoomAnimating()) {
            return true;
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        final int action = e.getActionMasked();

        scaleDetector.onTouchEvent(e);
        boolean doubleTapHandled = gestureDetector.onTouchEvent(e);
        if (doubleTapHandled || isZoomAnimating()) {
            if (doubleTapHandled) {
                cancelSuperTouch(e);
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                recycleVelocityTracker();
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                isDraggingZoomed = false;
                wasScalingInGesture = false;
                ignoreNextMoveDelta = false;
            }
            return true;
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                stopFling();
                activePointerId = e.getPointerId(0);
                lastTouchX = e.getX(0);
                lastTouchY = e.getY(0);
                downTouchX = lastTouchX;
                downTouchY = lastTouchY;
                isDraggingZoomed = false;
                ignoreNextMoveDelta = false;
                wasScalingInGesture = false;
                if (scale > ZOOM_EPSILON) {
                    stopScroll();
                    initVelocityTracker(e);
                    return true;
                }
                break;

            case MotionEvent.ACTION_POINTER_DOWN:
                stopFling();
                stopScroll();
                wasScalingInGesture = true;
                ignoreNextMoveDelta = true;
                recycleVelocityTracker();
                cancelSuperTouch(e);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (scaleDetector.isInProgress() || e.getPointerCount() > 1) {
                    wasScalingInGesture = true;
                    ignoreNextMoveDelta = true;
                    return true;
                }
                if (scale > ZOOM_EPSILON || wasScalingInGesture) {
                    int idx = (activePointerId != MotionEvent.INVALID_POINTER_ID)
                            ? e.findPointerIndex(activePointerId) : -1;
                    if (idx < 0) {
                        activePointerId = e.getPointerId(0);
                        idx = 0;
                        ignoreNextMoveDelta = true;
                    }
                    float x = e.getX(idx);
                    float y = e.getY(idx);
                    if (ignoreNextMoveDelta) {
                        lastTouchX = x;
                        lastTouchY = y;
                        ignoreNextMoveDelta = false;
                        initVelocityTracker(e);
                    } else {
                        float dx = x - lastTouchX;
                        float dy = y - lastTouchY;
                        lastTouchX = x;
                        lastTouchY = y;
                        if (!isDraggingZoomed) {
                            if (Math.hypot(x - downTouchX, y - downTouchY) >= touchSlop * 0.5f
                                    || wasScalingInGesture) {
                                isDraggingZoomed = true;
                            }
                        }
                        if (velocityTracker == null) {
                            initVelocityTracker(e);
                        } else {
                            velocityTracker.addMovement(e);
                        }
                        if (scale > ZOOM_EPSILON) {
                            panBy(dx, dy);
                        } else {
                            // Seamless 1-finger vertical scroll right after pinching back to 100%
                            int rvDy = Math.round(-dy);
                            if (rvDy != 0) {
                                scrollRecyclerVertically(rvDy);
                                notifyViewportChanged();
                            }
                        }
                    }
                    return true;
                }
                break;

            case MotionEvent.ACTION_POINTER_UP: {
                int pointerIndex = e.getActionIndex();
                int pointerId = e.getPointerId(pointerIndex);
                if (pointerId == activePointerId) {
                    int newIndex = (pointerIndex == 0) ? 1 : 0;
                    if (newIndex < e.getPointerCount()) {
                        activePointerId = e.getPointerId(newIndex);
                        lastTouchX = e.getX(newIndex);
                        lastTouchY = e.getY(newIndex);
                    } else {
                        activePointerId = MotionEvent.INVALID_POINTER_ID;
                    }
                } else if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    int idx = e.findPointerIndex(activePointerId);
                    if (idx >= 0) {
                        lastTouchX = e.getX(idx);
                        lastTouchY = e.getY(idx);
                    }
                }
                ignoreNextMoveDelta = true;
                recycleVelocityTracker();
                return true;
            }

            case MotionEvent.ACTION_UP: {
                boolean handled = (scale > ZOOM_EPSILON || wasScalingInGesture);
                if (handled && isDraggingZoomed && scale > ZOOM_EPSILON && velocityTracker != null) {
                    velocityTracker.addMovement(e);
                    velocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                    int pid = (activePointerId != MotionEvent.INVALID_POINTER_ID)
                            ? activePointerId : e.getPointerId(0);
                    float vx = velocityTracker.getXVelocity(pid);
                    float vy = velocityTracker.getYVelocity(pid);
                    if (Math.hypot(vx, vy) >= minFlingVelocity) {
                        startFling(Math.round(vx), Math.round(vy));
                    }
                }
                recycleVelocityTracker();
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                isDraggingZoomed = false;
                wasScalingInGesture = false;
                ignoreNextMoveDelta = false;
                if (handled) {
                    return true;
                }
                break;
            }

            case MotionEvent.ACTION_CANCEL: {
                boolean handled = (scale > ZOOM_EPSILON || wasScalingInGesture);
                recycleVelocityTracker();
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                isDraggingZoomed = false;
                wasScalingInGesture = false;
                ignoreNextMoveDelta = false;
                if (handled) {
                    return true;
                }
                break;
            }
        }

        if (scaleDetector.isInProgress() || e.getPointerCount() > 1) {
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        if (scale > ZOOM_EPSILON) {
            canvas.save();
            canvas.translate(translateX, translateY);
            canvas.scale(scale, scale);
            super.dispatchDraw(canvas);
            canvas.restore();
        } else {
            super.dispatchDraw(canvas);
        }
    }
}
