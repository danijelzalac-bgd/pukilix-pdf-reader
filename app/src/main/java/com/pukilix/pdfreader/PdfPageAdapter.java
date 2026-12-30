package com.pukilix.pdfreader;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Renders PDF pages asynchronously on a single serial worker thread (required by PdfRenderer)
 * with an in-memory LruCache and hue-preserving Smart Dark Mode filter.
 */
public class PdfPageAdapter extends RecyclerView.Adapter<PdfPageAdapter.PageHolder> {

    private static final Object PAYLOAD_THEME = new Object();

    static final int DARK_PAPER_COLOR = 0xFF16181C;
    static final int LIGHT_PAPER_COLOR = 0xFFFFFFFF;

    /**
     * Hue-preserving luminance inversion matrix (Rec.709):
     * - White paper (#FFFFFF) -> matte dark charcoal (#16181C)
     * - Black ink (#000000)   -> soft off-white text (#E2E5EA)
     * - Red/Blue/Green/Yellow preserve natural hues instead of turning into photo negatives.
     */
    static final float[] DARK_MATRIX = new float[]{
            +0.4756f, -1.1586f, -0.1170f, 0f, 226.0f,
            -0.3452f, -0.3414f, -0.1172f, 0f, 229.0f,
            -0.3461f, -1.1642f, +0.7025f, 0f, 234.0f,
            0f,       0f,       0f,       1f, 0f
    };

    private static ColorMatrixColorFilter nightFilter;

    private static ColorMatrixColorFilter getNightFilter() {
        if (nightFilter == null) {
            nightFilter = new ColorMatrixColorFilter(DARK_MATRIX);
        }
        return nightFilter;
    }

    private final PdfRenderer renderer;
    private final int pageCount;
    private final int screenWidthPx;
    private final int targetWidthPx;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<Integer, Bitmap> cache;
    private boolean nightMode;
    private volatile boolean closed = false;

    public PdfPageAdapter(@NonNull PdfRenderer renderer, int screenWidthPx, boolean nightMode) {
        this.renderer = renderer;
        this.pageCount = renderer.getPageCount();
        this.screenWidthPx = Math.max(480, screenWidthPx);
        this.nightMode = nightMode;

        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        boolean highRam = maxKb >= 192 * 1024;
        // Crisp 2x rendering (up to 2160px on normal devices) so zoomed text stays sharp
        int maxRenderWidth = highRam ? 2160 : 1600;
        this.targetWidthPx = Math.min(maxRenderWidth, Math.max(900, Math.round(this.screenWidthPx * 2.0f)));

        int cacheKb = highRam
                ? Math.min(96 * 1024, maxKb / 4)
                : Math.min(36 * 1024, maxKb / 6);
        this.cache = new LruCache<Integer, Bitmap>(Math.max(4096, cacheKb)) {
            @Override
            protected int sizeOf(@NonNull Integer key, @NonNull Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
    }

    public void setNightMode(boolean enabled) {
        if (this.nightMode != enabled) {
            this.nightMode = enabled;
            // Payload update changes filter/colors in place with zero bitmap reload or flicker
            notifyItemRangeChanged(0, pageCount, PAYLOAD_THEME);
        }
    }

    public void close() {
        closed = true;
        executor.shutdownNow();
        cache.evictAll();
    }

    @NonNull
    @Override
    public PageHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_pdf_page, parent, false);
        return new PageHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull PageHolder holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_THEME)) {
            applyThemeToHolder(holder);
            return;
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public void onBindViewHolder(@NonNull PageHolder holder, int position) {
        holder.boundPage = position;
        holder.pageNumBadge.setText(String.valueOf(position + 1));
        applyThemeToHolder(holder);

        Bitmap cached = cache.get(position);
        if (cached != null && !cached.isRecycled()) {
            holder.pageImage.setMinimumHeight(0);
            holder.pageImage.setImageBitmap(cached);
            applyThemeToHolder(holder);
            return;
        }

        holder.pageImage.setImageBitmap(null);
        holder.pageImage.setMinimumHeight(Math.round(screenWidthPx * 1.3f));

        executor.execute(() -> {
            if (closed) return;
            Bitmap bmp = renderPage(position);
            if (bmp == null || closed) return;
            cache.put(position, bmp);
            mainHandler.post(() -> {
                if (!closed && holder.boundPage == position) {
                    holder.pageImage.setMinimumHeight(0);
                    holder.pageImage.setImageBitmap(bmp);
                    applyThemeToHolder(holder);
                }
            });
        });
    }

    private void applyThemeToHolder(@NonNull PageHolder holder) {
        if (nightMode) {
            holder.pageImage.setColorFilter(getNightFilter());
            holder.pageImage.setBackgroundColor(DARK_PAPER_COLOR);
            holder.pageNumBadge.setTextColor(0xFFCBD5E1);
            holder.badgeBackground.setColor(0xCC1E293B);
        } else {
            holder.pageImage.clearColorFilter();
            holder.pageImage.setBackgroundColor(LIGHT_PAPER_COLOR);
            holder.pageNumBadge.setTextColor(0xFFF8FAFC);
            holder.badgeBackground.setColor(0xB3334155);
        }
    }

    private Bitmap renderPage(int index) {
        synchronized (renderer) {
            if (closed) return null;
            PdfRenderer.Page page = null;
            try {
                page = renderer.openPage(index);
                int w = page.getWidth();
                int h = page.getHeight();
                if (w <= 0 || h <= 0) return null;
                float scale = (float) targetWidthPx / (float) w;
                int bmpW = Math.max(1, Math.round(w * scale));
                int bmpH = Math.max(1, Math.round(h * scale));
                // Guard against unusually tall/wide pages exceeding GPU max texture size or RAM
                final int maxDim = 4096;
                if (bmpW > maxDim || bmpH > maxDim) {
                    float down = Math.min((float) maxDim / bmpW, (float) maxDim / bmpH);
                    bmpW = Math.max(1, Math.round(bmpW * down));
                    bmpH = Math.max(1, Math.round(bmpH * down));
                }
                final long maxPixels = 8_000_000L; // ~32 MB ARGB_8888 cap
                long pixels = (long) bmpW * (long) bmpH;
                if (pixels > maxPixels) {
                    float down = (float) Math.sqrt((double) maxPixels / (double) pixels);
                    bmpW = Math.max(1, Math.round(bmpW * down));
                    bmpH = Math.max(1, Math.round(bmpH * down));
                }
                Bitmap bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bmp);
                canvas.drawColor(Color.WHITE);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return bmp;
            } catch (Throwable ignored) {
                return null;
            } finally {
                if (page != null) {
                    try {
                        page.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    @Override
    public int getItemCount() {
        return pageCount;
    }

    static final class PageHolder extends RecyclerView.ViewHolder {
        final ImageView pageImage;
        final TextView pageNumBadge;
        final GradientDrawable badgeBackground;
        int boundPage = -1;

        PageHolder(@NonNull View itemView) {
            super(itemView);
            pageImage = itemView.findViewById(R.id.pageImage);
            pageNumBadge = itemView.findViewById(R.id.pageNumBadge);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                pageImage.setForceDarkAllowed(false);
            }
            float density = itemView.getResources().getDisplayMetrics().density;
            badgeBackground = new GradientDrawable();
            badgeBackground.setCornerRadius(10f * density);
            pageNumBadge.setBackground(badgeBackground);
        }
    }
}
