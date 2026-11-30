package com.example.pinspire.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;

import com.bumptech.glide.Glide;

import java.io.File;

/** App-wide preferences (theme) and storage helpers used by the Settings screen. */
public final class AppSettings {
    public static final int THEME_SYSTEM = 0, THEME_LIGHT = 1, THEME_DARK = 2;
    public static final String[] THEME_LABELS = {"System default", "Light", "Dark"};

    private static final String PREFS = "settings";
    /** API response caches kept in cacheDir by the image sources. */
    private static final String[] API_CACHES = {"pixabay_api", "openverse_api", "commons_api"};

    private AppSettings() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int theme(Context c) { return prefs(c).getInt("theme", THEME_SYSTEM); }

    public static void setTheme(Context c, int theme) {
        prefs(c).edit().putInt("theme", theme).apply();
        applyTheme(c);
    }

    /** Call once at startup and whenever the theme setting changes. */
    public static void applyTheme(Context c) {
        int t = theme(c);
        AppCompatDelegate.setDefaultNightMode(t == THEME_LIGHT ? AppCompatDelegate.MODE_NIGHT_NO
                : t == THEME_DARK ? AppCompatDelegate.MODE_NIGHT_YES
                : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    /** Bytes used by downloaded-image and search caches (not saved pins, which live in app files). Slow: call off the main thread. */
    public static long cacheSize(Context c) { return size(c.getCacheDir()); }

    /** Clears image and search caches. Saved pins are untouched. Slow: call off the main thread. */
    public static void clearCaches(Context c) {
        Glide.get(c).clearDiskCache();
        for (String name : API_CACHES) deleteTree(new File(c.getCacheDir(), name));
    }

    private static long size(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long total = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) total += size(k);
        return total;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024 * 1024) return Math.max(1, bytes / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
