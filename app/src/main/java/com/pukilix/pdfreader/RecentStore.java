package com.pukilix.pdfreader;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Stores recent PDF URIs, last-read page numbers, and theme preference locally in SharedPreferences.
 * Zero network, zero analytics.
 */
public final class RecentStore {

    public static final class Entry {
        public final String uri;
        public final String title;
        public final int lastPage;
        public final int pageCount;

        public Entry(String uri, String title, int lastPage, int pageCount) {
            this.uri = uri;
            this.title = title;
            this.lastPage = lastPage;
            this.pageCount = pageCount;
        }
    }

    private static final String PREFS = "pukilix_pdf_prefs";
    private static final String KEY_RECENT = "recent_list";
    private static final String KEY_NIGHT = "night_mode";
    private static final int MAX_RECENT = 15;

    private final SharedPreferences prefs;

    public RecentStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean isNightMode(boolean systemDefault) {
        if (!prefs.contains(KEY_NIGHT)) {
            return systemDefault;
        }
        return prefs.getBoolean(KEY_NIGHT, systemDefault);
    }

    public void setNightMode(boolean enabled) {
        prefs.edit().putBoolean(KEY_NIGHT, enabled).apply();
    }

    public List<Entry> getRecent() {
        List<Entry> result = new ArrayList<>();
        String raw = prefs.getString(KEY_RECENT, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                result.add(new Entry(
                        o.optString("uri", ""),
                        o.optString("title", "Document.pdf"),
                        o.optInt("page", 0),
                        o.optInt("count", 0)
                ));
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    public int getLastPage(String uri) {
        for (Entry e : getRecent()) {
            if (e.uri.equals(uri)) return e.lastPage;
        }
        return 0;
    }

    public void saveEntry(String uri, String title, int lastPage, int pageCount) {
        if (uri == null || uri.isEmpty()) return;
        List<Entry> list = getRecent();
        List<Entry> updated = new ArrayList<>();
        updated.add(new Entry(uri, title, Math.max(0, lastPage), Math.max(0, pageCount)));
        for (Entry e : list) {
            if (!e.uri.equals(uri) && updated.size() < MAX_RECENT) {
                updated.add(e);
            }
        }
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : updated) {
                JSONObject o = new JSONObject();
                o.put("uri", e.uri);
                o.put("title", e.title);
                o.put("page", e.lastPage);
                o.put("count", e.pageCount);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs.edit().putString(KEY_RECENT, arr.toString()).apply();
    }

    public void clearRecent() {
        prefs.edit().remove(KEY_RECENT).apply();
    }
}
