package com.pukilix.pdfreader;

/**
 * Pure, deterministic viewport math for 2D pinch-to-zoom, focal-point tracking,
 * horizontal/vertical bounds clamping, and 1:1 vertical RecyclerView rebalancing.
 */
final class ZoomMath {

    private ZoomMath() {
    }

    static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * Computes new translate component after shifting the two-finger focal point by focusDelta
     * and scaling by ratio = nextScale / prevScale around focusPos.
     */
    static float translateAfterScale(float currentTranslate, float focusPos, float focusDelta, float ratio) {
        return focusPos - (focusPos - (currentTranslate + focusDelta)) * ratio;
    }

    /**
     * Clamps horizontal translation to [width * (1 - scale), 0].
     */
    static float clampHorizontal(float translateX, int viewportWidth, float scale) {
        if (viewportWidth <= 0 || scale <= 1.005f) return 0f;
        float minX = viewportWidth * (1f - scale);
        return clamp(translateX, minX, 0f);
    }

    /**
     * Computes the minimum allowed vertical translation (most negative = scrolled to bottom).
     * Handles both multi-page documents and short/1-page PDFs so every pixel down to the
     * bottom of the last page is reachable above the floating page pill.
     */
    static float computeMinTranslateY(int viewportHeight, float scale,
                                      boolean canScrollDown, boolean hasChildren,
                                      float lastChildBottom, int paddingBottom) {
        if (viewportHeight <= 0 || scale <= 1.005f) return 0f;
        float viewportMin = viewportHeight * (1f - scale);
        if (!canScrollDown && hasChildren) {
            float bottomMin = (viewportHeight - paddingBottom) - lastChildBottom * scale;
            return Math.min(0f, Math.max(viewportMin, bottomMin));
        }
        return viewportMin;
    }

    /**
     * Computes the integer RecyclerView scroll delta needed to keep translateY near midY
     * while preserving exact 1:1 screen-pixel tracking (caller adds actualScrolled * scale back to translateY).
     */
    static int computeRebalanceScrollRequest(float translateY, int viewportHeight, float scale,
                                             boolean canScrollUp, boolean canScrollDown) {
        if (viewportHeight <= 0 || scale <= 1.005f) return 0;
        float midY = viewportHeight * (1f - scale) * 0.5f;
        if (translateY < midY && canScrollDown) {
            int req = (int) ((midY - translateY) / scale);
            return Math.max(0, req);
        } else if (translateY > midY && canScrollUp) {
            int req = (int) ((midY - translateY) / scale);
            return Math.min(0, req);
        }
        return 0;
    }
}
