package com.pukilix.pdfreader;

import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Pukilix PDF Reader — zero-permission, ad-free, tracker-free, 100% offline Android PDF Reader.
 */
public class MainActivity extends AppCompatActivity {

    private TextView titleView;
    private Button btnNight;
    private View homeView;
    private ListView recentList;
    private TextView emptyRecentText;
    private TextView btnClearRecent;
    private ZoomableRecyclerView pdfRecycler;
    private View pageBar;
    private TextView pageIndicator;
    private TextView zoomIndicator;

    private RecentStore store;
    private LinearLayoutManager layoutManager;

    private ParcelFileDescriptor currentPfd;
    private PdfRenderer currentRenderer;
    private PdfPageAdapter currentAdapter;
    private Uri currentUri;
    private String currentTitle = "";
    private int currentPageIndex = 0;
    private int currentPageCount = 0;
    private boolean nightMode = false;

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

        store = new RecentStore(this);
        nightMode = store.isNightMode();

        titleView = findViewById(R.id.titleView);
        btnNight = findViewById(R.id.btnNight);
        Button btnOpen = findViewById(R.id.btnOpen);
        homeView = findViewById(R.id.homeView);
        recentList = findViewById(R.id.recentList);
        emptyRecentText = findViewById(R.id.emptyRecentText);
        btnClearRecent = findViewById(R.id.btnClearRecent);
        pdfRecycler = findViewById(R.id.pdfRecycler);
        pageBar = findViewById(R.id.pageBar);
        pageIndicator = findViewById(R.id.pageIndicator);
        zoomIndicator = findViewById(R.id.zoomIndicator);

        layoutManager = new LinearLayoutManager(this);
        pdfRecycler.setLayoutManager(layoutManager);
        pdfRecycler.setItemViewCacheSize(4);

        pdfRecycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                int first = layoutManager.findFirstVisibleItemPosition();
                if (first != RecyclerView.NO_POSITION && first != currentPageIndex) {
                    currentPageIndex = first;
                    updatePageIndicator();
                    if (currentUri != null) {
                        store.saveEntry(currentUri.toString(), currentTitle, currentPageIndex, currentPageCount);
                    }
                }
            }
        });

        pdfRecycler.setOnZoomChangeListener(scale -> {
            if (scale > 1.05f) {
                zoomIndicator.setText(Math.round(scale * 100) + "%");
                zoomIndicator.setVisibility(View.VISIBLE);
            } else {
                zoomIndicator.setVisibility(View.GONE);
            }
        });

        zoomIndicator.setOnClickListener(v -> pdfRecycler.resetZoom());
        pageIndicator.setOnClickListener(v -> showJumpToPageDialog());

        btnOpen.setOnClickListener(v -> openPdfLauncher.launch(new String[]{"application/pdf"}));
        btnNight.setOnClickListener(v -> {
            nightMode = !nightMode;
            store.setNightMode(nightMode);
            updateNightButton();
            if (currentAdapter != null) {
                currentAdapter.setNightMode(nightMode);
            }
        });

        btnClearRecent.setOnClickListener(v -> {
            store.clearRecent();
            refreshRecentList();
        });

        updateNightButton();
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
            btnNight.setVisibility(View.VISIBLE);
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
        btnNight.setVisibility(View.GONE);
        homeView.setVisibility(View.VISIBLE);
        refreshRecentList();
    }

    private void refreshRecentList() {
        List<RecentStore.Entry> entries = store.getRecent();
        if (entries.isEmpty()) {
            emptyRecentText.setVisibility(View.VISIBLE);
            btnClearRecent.setVisibility(View.GONE);
            recentList.setAdapter(null);
            return;
        }
        emptyRecentText.setVisibility(View.GONE);
        btnClearRecent.setVisibility(View.VISIBLE);

        List<String> labels = new ArrayList<>();
        for (RecentStore.Entry e : entries) {
            String suffix = e.pageCount > 0 ? "  (" + (e.lastPage + 1) + "/" + e.pageCount + ")" : "";
            labels.add(e.title + suffix);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, labels);
        recentList.setAdapter(adapter);
        recentList.setOnItemClickListener((parent, view, pos, id) -> {
            RecentStore.Entry clicked = entries.get(pos);
            openPdf(Uri.parse(clicked.uri));
        });
    }

    private void updatePageIndicator() {
        pageIndicator.setText(getString(R.string.page_of, currentPageIndex + 1, currentPageCount));
    }

    private void updateNightButton() {
        btnNight.setText(nightMode ? R.string.day_mode : R.string.night_mode);
    }

    private void showJumpToPageDialog() {
        if (currentPageCount <= 1) return;
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint(getString(R.string.page_hint, currentPageCount));
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle(R.string.go_to_page)
                .setView(input)
                .setPositiveButton(R.string.go, (d, w) -> {
                    try {
                        int page = Integer.parseInt(input.getText().toString().trim());
                        if (page >= 1 && page <= currentPageCount) {
                            currentPageIndex = page - 1;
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
}
