package com.pukilix.pdfreader;

import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;
import java.util.List;

/**
 * Pukilix PDF Reader — zero-permission, ad-free, tracker-free, 100% offline Android PDF Reader.
 */
public class MainActivity extends AppCompatActivity {

    private View rootLayout;
    private View topBar;
    private View topBarDivider;
    private TextView titleView;
    private TextView btnNight;
    private TextView btnOpen;
    private View homeView;
    private TextView taglineView;
    private TextView recentHeader;
    private ListView recentList;
    private TextView emptyRecentText;
    private TextView btnClearRecent;
    private ZoomableRecyclerView pdfRecycler;
    private View pageBar;
    private TextView pageIndicator;
    private TextView zoomIndicator;

    private RecentStore store;
    private LinearLayoutManager layoutManager;
    private RecentListAdapter recentAdapter;

    private ParcelFileDescriptor currentPfd;
    private PdfRenderer currentRenderer;
    private PdfPageAdapter currentAdapter;
    private Uri currentUri;
    private String currentTitle = "";
    private int currentPageIndex = 0;
    private int currentPageCount = 0;
    private boolean nightMode = true;

    private final ActivityResultLauncher<String[]> openPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(
                                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (SecurityException ignored) {
                    }
                    openPdf(uri);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getWindow().getDecorView().setForceDarkAllowed(false);
        }

        store = new RecentStore(this);
        boolean systemDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        nightMode = store.isNightMode(systemDark);

        rootLayout = findViewById(R.id.rootLayout);
        topBar = findViewById(R.id.topBar);
        topBarDivider = findViewById(R.id.topBarDivider);
        titleView = findViewById(R.id.titleView);
        btnNight = findViewById(R.id.btnNight);
        btnOpen = findViewById(R.id.btnOpen);
        homeView = findViewById(R.id.homeView);
        taglineView = findViewById(R.id.taglineView);
        recentHeader = findViewById(R.id.recentHeader);
        recentList = findViewById(R.id.recentList);
        emptyRecentText = findViewById(R.id.emptyRecentText);
        btnClearRecent = findViewById(R.id.btnClearRecent);
        pdfRecycler = findViewById(R.id.pdfRecycler);
        pageBar = findViewById(R.id.pageBar);
        pageIndicator = findViewById(R.id.pageIndicator);
        zoomIndicator = findViewById(R.id.zoomIndicator);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pdfRecycler.setForceDarkAllowed(false);
        }

        layoutManager = new LinearLayoutManager(this);
        pdfRecycler.setLayoutManager(layoutManager);
        pdfRecycler.setItemViewCacheSize(4);
        // Disable change animations so Dark/Light theme toggle is instant with zero white flash
        pdfRecycler.setItemAnimator(null);

        pdfRecycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                syncCurrentPageFromViewport();
            }
        });

        pdfRecycler.setOnViewportChangeListener(this::syncCurrentPageFromViewport);

        pdfRecycler.setOnZoomChangeListener(scale -> {
            if (scale > 1.05f) {
                zoomIndicator.setText(Math.round(scale * 100) + "%");
                zoomIndicator.setVisibility(View.VISIBLE);
            } else {
                zoomIndicator.setVisibility(View.GONE);
            }
        });

        zoomIndicator.setOnClickListener(v -> pdfRecycler.resetZoomAnimated());
        pageIndicator.setOnClickListener(v -> showJumpToPageDialog());

        btnOpen.setOnClickListener(v -> openPdfLauncher.launch(new String[]{"application/pdf"}));
        btnNight.setOnClickListener(v -> {
            nightMode = !nightMode;
            store.setNightMode(nightMode);
            applyTheme(nightMode);
        });

        btnClearRecent.setOnClickListener(v -> {
            store.clearRecent();
            refreshRecentList();
        });

        recentAdapter = new RecentListAdapter();
        recentList.setAdapter(recentAdapter);
        recentList.setOnItemClickListener((parent, view, pos, id) -> {
            RecentStore.Entry clicked = recentAdapter.getItem(pos);
            if (clicked != null) {
                openPdf(Uri.parse(clicked.uri));
            }
        });

        applyTheme(nightMode);
        refreshRecentList();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            openPdf(intent.getData());
        }
    }

    private void syncCurrentPageFromViewport() {
        if (currentPageCount <= 0) return;
        int page = pdfRecycler.getCenterVisiblePage();
        if (page == RecyclerView.NO_POSITION) {
            page = layoutManager.findFirstVisibleItemPosition();
        }
        if (page != RecyclerView.NO_POSITION && page != currentPageIndex) {
            currentPageIndex = page;
            updatePageIndicator();
            if (currentUri != null) {
                store.saveEntry(currentUri.toString(), currentTitle, currentPageIndex, currentPageCount);
            }
        }
    }

    private void applyTheme(boolean dark) {
        float density = getResources().getDisplayMetrics().density;

        // System status & navigation bars
        Window window = getWindow();
        int statusColor = dark ? 0xFF0F172A : 0xFFFFFFFF;
        boolean supportsLightNav = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
        int navColor = (dark || !supportsLightNav) ? 0xFF0B1120 : 0xFFF1F5F9;
        window.setStatusBarColor(statusColor);
        window.setNavigationBarColor(navColor);
        WindowInsetsControllerCompat insetsController =
                new WindowInsetsControllerCompat(window, window.getDecorView());
        insetsController.setAppearanceLightStatusBars(!dark);
        if (supportsLightNav) {
            insetsController.setAppearanceLightNavigationBars(!dark);
        }

        // Main chrome
        rootLayout.setBackgroundColor(dark ? 0xFF0B1120 : 0xFFF1F5F9);
        topBar.setBackgroundColor(dark ? 0xFF0F172A : 0xFFFFFFFF);
        topBarDivider.setBackgroundColor(dark ? 0xFF1E293B : 0xFFE2E8F0);
        titleView.setTextColor(dark ? 0xFFF8FAFC : 0xFF0F172A);

        // Theme toggle button (always visible on Home & Viewer)
        btnNight.setText(dark ? R.string.day_mode : R.string.night_mode);
        btnNight.setTextColor(dark ? 0xFFFDE68A : 0xFF1E293B);
        btnNight.setBackground(makeRoundedRect(
                dark ? 0xFF1E293B : 0xFFE2E8F0,
                dark ? 0xFF334155 : 0xFFCBD5E1,
                Math.round(1 * density),
                10f * density
        ));

        // Open PDF button
        btnOpen.setTextColor(Color.WHITE);
        btnOpen.setBackground(makeRoundedRect(
                0xFF0284C7,
                0x00000000,
                0,
                10f * density
        ));

        // Home view
        taglineView.setTextColor(dark ? 0xFF38BDF8 : 0xFF0369A1);
        taglineView.setBackground(makeRoundedRect(
                dark ? 0xFF131F38 : 0xFFE0F2FE,
                dark ? 0xFF1E3A5F : 0xFFBAE6FD,
                Math.round(1 * density),
                10f * density
        ));
        recentHeader.setTextColor(dark ? 0xFFCBD5E1 : 0xFF334155);
        btnClearRecent.setTextColor(dark ? 0xFF94A3B8 : 0xFF64748B);
        emptyRecentText.setTextColor(dark ? 0xFF94A3B8 : 0xFF64748B);
        recentList.setDivider(new ColorDrawable(dark ? 0xFF1E293B : 0xFFE2E8F0));
        recentList.setDividerHeight(Math.max(1, Math.round(density)));
        if (recentAdapter != null) {
            recentAdapter.setDark(dark);
        }

        // PDF canvas & bottom floating page pill
        pdfRecycler.setBackgroundColor(dark ? 0xFF0B0F17 : 0xFFCBD5E1);
        pageBar.setBackground(makeRoundedRect(
                dark ? 0xEB111827 : 0xF2FFFFFF,
                dark ? 0xFF334155 : 0xFFCBD5E1,
                Math.round(1 * density),
                20f * density
        ));
        pageIndicator.setTextColor(dark ? 0xFFF8FAFC : 0xFF0F172A);
        zoomIndicator.setTextColor(dark ? 0xFF38BDF8 : 0xFF0284C7);

        // Live-update open PDF pages without reloading bitmaps
        if (currentAdapter != null) {
            currentAdapter.setNightMode(dark);
        }
    }

    private static GradientDrawable makeRoundedRect(int fillColor, int strokeColor, int strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0 && strokeColor != 0) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    private void openPdf(@NonNull Uri uri) {
        closeDocument();
        try {
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) {
                Toast.makeText(this, R.string.error_open, Toast.LENGTH_LONG).show();
                showHome();
                return;
            }
            PdfRenderer renderer = new PdfRenderer(pfd);
            int count = renderer.getPageCount();
            if (count <= 0) {
                renderer.close();
                pfd.close();
                Toast.makeText(this, R.string.error_open, Toast.LENGTH_LONG).show();
                showHome();
                return;
            }

            currentPfd = pfd;
            currentRenderer = renderer;
            currentUri = uri;
            currentTitle = resolveDisplayName(uri);
            currentPageCount = count;

            int savedPage = store.getLastPage(uri.toString());
            currentPageIndex = Math.max(0, Math.min(count - 1, savedPage));

            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            currentAdapter = new PdfPageAdapter(renderer, screenWidth, nightMode);
            pdfRecycler.setAdapter(currentAdapter);
            pdfRecycler.resetZoom();
            layoutManager.scrollToPositionWithOffset(currentPageIndex, 0);

            titleView.setText(currentTitle);
            homeView.setVisibility(View.GONE);
            pdfRecycler.setVisibility(View.VISIBLE);
            pageBar.setVisibility(View.VISIBLE);
            updatePageIndicator();

            store.saveEntry(uri.toString(), currentTitle, currentPageIndex, currentPageCount);
        } catch (Throwable e) {
            Toast.makeText(this, R.string.error_open, Toast.LENGTH_LONG).show();
            showHome();
        }
    }

    private void showHome() {
        closeDocument();
        titleView.setText(R.string.app_name);
        pdfRecycler.setVisibility(View.GONE);
        pageBar.setVisibility(View.GONE);
        homeView.setVisibility(View.VISIBLE);
        refreshRecentList();
    }

    private void refreshRecentList() {
        List<RecentStore.Entry> entries = store.getRecent();
        if (entries.isEmpty()) {
            emptyRecentText.setVisibility(View.VISIBLE);
            btnClearRecent.setVisibility(View.GONE);
            recentAdapter.setEntries(Collections.emptyList());
            return;
        }
        emptyRecentText.setVisibility(View.GONE);
        btnClearRecent.setVisibility(View.VISIBLE);
        recentAdapter.setEntries(entries);
    }

    private void updatePageIndicator() {
        pageIndicator.setText(getString(R.string.page_of, currentPageIndex + 1, currentPageCount));
    }

    private void showJumpToPageDialog() {
        if (currentPageCount <= 1) return;

        int dialogTheme = nightMode
                ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert;
        ContextThemeWrapper themedContext = new ContextThemeWrapper(this, dialogTheme);

        EditText input = new EditText(themedContext);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint(getString(R.string.page_hint, currentPageCount));
        input.setTextColor(nightMode ? 0xFFF8FAFC : 0xFF0F172A);
        input.setHintTextColor(nightMode ? 0xFF94A3B8 : 0xFF64748B);

        float density = getResources().getDisplayMetrics().density;
        int hPad = Math.round(20 * density);
        int vPad = Math.round(12 * density);
        FrameLayout container = new FrameLayout(themedContext);
        container.setPadding(hPad, vPad, hPad, vPad);
        container.addView(input);

        new AlertDialog.Builder(themedContext)
                .setTitle(R.string.go_to_page)
                .setView(container)
                .setPositiveButton(R.string.go, (d, w) -> {
                    try {
                        int page = Integer.parseInt(input.getText().toString().trim());
                        if (page >= 1 && page <= currentPageCount) {
                            currentPageIndex = page - 1;
                            pdfRecycler.resetZoom();
                            layoutManager.scrollToPositionWithOffset(currentPageIndex, 0);
                            updatePageIndicator();
                            if (currentUri != null) {
                                store.saveEntry(currentUri.toString(), currentTitle, currentPageIndex, currentPageCount);
                            }
                        }
                    } catch (NumberFormatException ignored) {
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String resolveDisplayName(@NonNull Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = c.getString(idx);
                    if (name != null && !name.trim().isEmpty()) return name;
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return (last != null && !last.isEmpty()) ? last : "Document.pdf";
    }

    private void closeDocument() {
        if (currentAdapter != null) {
            currentAdapter.close();
            currentAdapter = null;
        }
        pdfRecycler.setAdapter(null);
        if (currentRenderer != null) {
            try {
                currentRenderer.close();
            } catch (Throwable ignored) {
            }
            currentRenderer = null;
        }
        if (currentPfd != null) {
            try {
                currentPfd.close();
            } catch (Throwable ignored) {
            }
            currentPfd = null;
        }
        currentUri = null;
        currentPageCount = 0;
        currentPageIndex = 0;
    }

    @Override
    public void onBackPressed() {
        if (currentRenderer != null) {
            showHome();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        closeDocument();
        super.onDestroy();
    }

    private final class RecentListAdapter extends BaseAdapter {
        private List<RecentStore.Entry> entries = Collections.emptyList();
        private boolean dark = true;

        void setEntries(@NonNull List<RecentStore.Entry> items) {
            this.entries = items;
            notifyDataSetChanged();
        }

        void setDark(boolean dark) {
            this.dark = dark;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return entries.size();
        }

        @Override
        public RecentStore.Entry getItem(int position) {
            return (position >= 0 && position < entries.size()) ? entries.get(position) : null;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            if (row == null) {
                row = LayoutInflater.from(MainActivity.this)
                        .inflate(R.layout.item_recent_pdf, parent, false);
            }
            RecentStore.Entry e = entries.get(position);
            TextView title = row.findViewById(R.id.recentTitle);
            TextView meta = row.findViewById(R.id.recentMeta);

            title.setText(e.title);
            title.setTextColor(dark ? 0xFFF1F5F9 : 0xFF0F172A);

            if (e.pageCount > 0) {
                meta.setText(getString(R.string.page_progress, e.lastPage + 1, e.pageCount));
                meta.setVisibility(View.VISIBLE);
            } else {
                meta.setVisibility(View.GONE);
            }
            meta.setTextColor(dark ? 0xFF94A3B8 : 0xFF64748B);
            return row;
        }
    }
}
