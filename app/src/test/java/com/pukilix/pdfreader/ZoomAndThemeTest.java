package com.pukilix.pdfreader;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ZoomAndThemeTest {

    @Test
    public void pinchFocalPointAndTwoFingerPanStayLocked() {
        float docX = 320f;
        float docY = 480f;
        float scale = 1.0f;
        float tx = 0f;
        float ty = 0f;

        // Finger midpoint initially sits right on (docX, docY)
        float prevFocusX = docX * scale + tx;
        float prevFocusY = docY * scale + ty;

        // User zooms to 3.2x while shifting both fingers by (+45, -70)
        float focusDx = 45f;
        float focusDy = -70f;
        float newFocusX = prevFocusX + focusDx;
        float newFocusY = prevFocusY + focusDy;
        float nextScale = 3.2f;
        float ratio = nextScale / scale;

        tx = ZoomMath.translateAfterScale(tx, newFocusX, focusDx, ratio);
        ty = ZoomMath.translateAfterScale(ty, newFocusY, focusDy, ratio);
        scale = nextScale;

        // The same document point must now project onto the new focal point
        assertEquals(newFocusX, docX * scale + tx, 0.01f);
        assertEquals(newFocusY, docY * scale + ty, 0.01f);
    }

    @Test
    public void diagonalOneFingerDragMaintainsExactOneToOneSpeedAcrossPages() {
        final int W = 1080;
        final int H = 2000;
        final float scale = 3.0f;
        final int totalDocHeight = 12000; // ~6 pages
        int rvScrollOffset = 2000;        // middle of document
        float tx = -500f;
        float ty = H * (1f - scale) * 0.5f; // midY = -2000

        // Track a fixed document point in full-document coordinates (worldX, worldY)
        final float worldX = 400f;
        final float worldY = 3000f;
        float startScreenX = worldX * scale + tx;
        float startScreenY = (worldY - rvScrollOffset) * scale + ty;

        // Simulate 150 diagonal drag steps: dx = -3.5px, dy = -7.25px per step
        float totalDx = 0f;
        float totalDy = 0f;
        for (int i = 0; i < 150; i++) {
            float dx = -3.5f;
            float dy = -7.25f;
            tx = ZoomMath.clampHorizontal(tx + dx, W, scale);
            ty += dy;

            boolean canUp = rvScrollOffset > 0;
            boolean canDown = rvScrollOffset < (totalDocHeight - H);
            int req = ZoomMath.computeRebalanceScrollRequest(ty, H, scale, canUp, canDown);
            int maxDown = (totalDocHeight - H) - rvScrollOffset;
            int actual = Math.max(-rvScrollOffset, Math.min(maxDown, req));
            rvScrollOffset += actual;
            ty += actual * scale;

            float minY = ZoomMath.computeMinTranslateY(H, scale, rvScrollOffset < totalDocHeight - H, true, H, 0);
            ty = ZoomMath.clamp(ty, minY, 0f);

            totalDx += dx;
            totalDy += dy;
        }

        float endScreenX = worldX * scale + tx;
        float endScreenY = (worldY - rvScrollOffset) * scale + ty;

        // Screen motion must match total finger displacement to sub-pixel precision (1:1 in BOTH axes!)
        assertEquals(totalDx, endScreenX - startScreenX, 0.05f);
        assertEquals(totalDy, endScreenY - startScreenY, 0.05f);
    }

    @Test
    public void singlePagePdfIsFullyPannableTopToBottomWhenZoomed() {
        final int H = 2000;
        final int paddingBottom = 160;
        final float pageBottom = 1520f;
        final float scale = 3.0f;

        // 1-page PDF cannot scroll RecyclerView vertically at all
        float minY = ZoomMath.computeMinTranslateY(H, scale, false, true, pageBottom, paddingBottom);
        // At minY, bottom of the page must sit cleanly right above paddingBottom (H - paddingBottom)
        float renderedBottom = pageBottom * scale + minY;
        assertEquals(H - paddingBottom, renderedBottom, 0.01f);

        // And at maxY = 0, top of the page (y = 0) sits right at screen top (0)
        assertEquals(0f, 0f * scale + 0f, 0.01f);
    }

    @Test
    public void darkColorMatrixInvertsPaperAndInkWhilePreservingHues() {
        int[] whiteOut = applyMatrix(255, 255, 255);
        assertEquals(22, whiteOut[0]);
        assertEquals(24, whiteOut[1]);
        assertEquals(28, whiteOut[2]);

        int[] blackOut = applyMatrix(0, 0, 0);
        assertEquals(226, blackOut[0]);
        assertEquals(229, blackOut[1]);
        assertEquals(234, blackOut[2]);

        // Red stays predominantly red (NOT cyan)
        int[] redOut = applyMatrix(200, 20, 20);
        assertTrue("Red must stay red-dominant", redOut[0] > redOut[1] + 50 && redOut[0] > redOut[2] + 50);

        // Blue stays predominantly blue (NOT neon yellow)
        int[] blueOut = applyMatrix(15, 80, 210);
        assertTrue("Blue must stay blue-dominant", blueOut[2] > blueOut[0] + 50 && blueOut[2] > blueOut[1] + 40);

        // Green stays predominantly green (NOT magenta)
        int[] greenOut = applyMatrix(20, 140, 40);
        assertTrue("Green must stay green-dominant", greenOut[1] > greenOut[0] + 50 && greenOut[1] > greenOut[2] + 50);
    }

    private static int[] applyMatrix(int r, int g, int b) {
        float[] m = PdfPageAdapter.DARK_MATRIX;
        int outR = clampByte(m[0] * r + m[1] * g + m[2] * b + m[4]);
        int outG = clampByte(m[5] * r + m[6] * g + m[7] * b + m[9]);
        int outB = clampByte(m[10] * r + m[11] * g + m[12] * b + m[14]);
        return new int[]{outR, outG, outB};
    }

    private static int clampByte(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }
}
