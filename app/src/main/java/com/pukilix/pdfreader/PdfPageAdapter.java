package com.pukilix.pdfreader;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.pdf.PdfRenderer;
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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Renders PDF pages asynchronously on a single serial worker thread (required by PdfRenderer)
 * with an in-memory LruCache and optional Night Mode inversion filter.
 */
public class PdfPageAdapter extends RecyclerView.Adapter<PdfPageAdapter.PageHolder> {

    private static final ColorMatrixColorFilter NIGHT_FILTER = new ColorMatrixColorFilter(new float[]{
            -0.92f, 0f, 0f, 0f, 240f,
            0f, -0.92f, 0f, 0f, 240f,
            0f, 0f, -0.92f, 0f, 240f,
            0f, 0f, 0f, 1f, 0f
    });

    private final PdfRenderer renderer;
    private final int pageCount;
    private final int targetWidthPx;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<Integer, Bitmap> cache;
    private boolean nightMode;
    private volatile boolean closed = false;

    public PdfPageAdapter(@NonNull PdfRenderer renderer, int screenWidthPx, boolean nightMode) {
        this.renderer = renderer;
        this.pageCount = renderer.getPageCount();
        // Crisp rendering up to 1.5x screen width, capped at 1800px to stay light on RAM
        this.targetWidthPx = Math.min(1800, Math.max(720, (int) (screenWidthPx * 1.5f)));
        this.nightMode = nightMode;

        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int cacheKb = Math.min(48 * 1024, maxKb / 6);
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
            notifyDataSetChanged();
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
    public void onBindViewHolder(@NonNull PageHolder holder, int position) {
        holder.boundPage = position;
        holder.pageNumBadge.setText(String.valueOf(position + 1));
        holder.pageImage.setColorFilter(nightMode ? NIGHT_FILTER : null);
        holder.pageImage.setBackgroundColor(nightMode ? 0xFF111827 : Color.WHITE);

        Bitmap cached = cache.get(position);
        if (cached != null && !cached.isRecycled()) {
            holder.pageImage.setImageBitmap(cached);
            return;
        }

        holder.pageImage.setImageBitmap(null);
        holder.pageImage.setMinimumHeight((int) (targetWidthPx * 0.9f));

        executor.execute(() -> {
            if (closed) return;
            Bitmap bmp = renderPage(position);
            if (bmp == null || closed) return;
            cache.put(position, bmp);
            mainHandler.post(() -> {
                if (!closed && holder.boundPage == position) {
                    holder.pageImage.setMinimumHeight(0);
                    holder.pageImage.setImageBitmap(bmp);
                }
            });
        });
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
                int bmpW = targetWidthPx;
                int bmpH = Math.max(1, Math.round(h * scale));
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
        int boundPage = -1;

        PageHolder(@NonNull View itemView) {
            super(itemView);
            pageImage = itemView.findViewById(R.id.pageImage);
            pageNumBadge = itemView.findViewById(R.id.pageNumBadge);
        }
    }
}
