package com.example.pinspire.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Openverse (openverse.org): 800M+ openly licensed images from Flickr, Wikimedia and more, no key needed.
 * Used for specific searches (people, fandoms, events) where Pixabay's stock library has little or nothing.
 * Every result carries its creator and Creative Commons license.
 */
public final class OpenverseClient {
    private static final String API = "https://api.openverse.org/v1/images/";
    /** Anonymous requests are capped at 20 results per page. */
    private static final int PAGE_SIZE = 20;
    private static final long CACHE_MS = 24L * 60 * 60 * 1000;

    private OpenverseClient() {}

    public static PixabayClient.Page search(Context c, String query, int page, String label) throws IOException {
        String q = query.trim();
        if (q.isEmpty()) return new PixabayClient.Page(new ArrayList<>(), 0);
        if (q.length() > 100) q = q.substring(0, 100);
        String url = API + "?q=" + enc(q) + "&page=" + page + "&page_size=" + PAGE_SIZE + "&mature=false";
        JSONObject data = fetch(c, url);
        ArrayList<Pin> out = new ArrayList<>();
        JSONArray results = data.optJSONArray("results");
        if (results != null) for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null) continue;
            String id = r.optString("id", "");
            String thumb = r.optString("thumbnail", "");
            if (id.isEmpty() || !thumb.startsWith("https://")) continue;
            Pin p = new Pin("openverse-" + id);
            p.remote = true;
            p.images.add(thumb);
            p.uri = thumb;
            String full = r.optString("url", "");
            p.fullUrl = full.startsWith("https://") ? full : "";
            p.width = r.optInt("width", 0);
            p.height = r.optInt("height", 0);
            String title = r.optString("title", "").trim();
            p.title = title.isEmpty() || "null".equals(title) ? capitalize(q) : (title.length() > 70 ? title.substring(0, 70).trim() + "…" : title);
            p.tags = tags(r.optJSONArray("tags"), q);
            p.category = label;
            p.source = r.optString("foreign_landing_url", "");
            String creator = r.optString("creator", "");
            p.creator = creator.isEmpty() || "null".equals(creator) ? "Openverse contributor" : creator;
            p.license = license(r.optString("license", ""), r.optString("license_version", ""));
            out.add(p);
        }
        int pageCount = data.optInt("page_count", 0);
        // Report hits so the feed's "more pages?" check (page * 30 < hits) matches Openverse's own page count.
        int hits = page < pageCount ? 100_000 : page * PixabayClient.PER_PAGE;
        return new PixabayClient.Page(out, hits);
    }

    private static String tags(JSONArray arr, String query) {
        StringBuilder sb = new StringBuilder(query.toLowerCase(Locale.US));
        if (arr != null) for (int i = 0; i < arr.length() && i < 6; i++) {
            JSONObject t = arr.optJSONObject(i);
            String name = t == null ? "" : t.optString("name", "").trim().toLowerCase(Locale.US);
            if (name.length() < 2 || name.length() > 30 || sb.indexOf(name) >= 0) continue;
            sb.append(", ").append(name);
        }
        return sb.toString();
    }

    private static String license(String code, String version) {
        if (code.isEmpty()) return "See source for license";
        String c = code.toLowerCase(Locale.US);
        if (c.equals("cc0")) return "CC0 (public domain)";
        if (c.equals("pdm")) return "Public domain";
        return "CC " + code.toUpperCase(Locale.US) + (version.isEmpty() ? "" : " " + version);
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? "Photo inspiration" : s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return ""; }
    }

    private static JSONObject fetch(Context c, String url) throws IOException {
        File folder = new File(c.getCacheDir(), "openverse_api");
        if (!folder.exists()) //noinspection ResultOfMethodCallIgnored
            folder.mkdirs();
        File cached = new File(folder, Integer.toHexString(url.hashCode()) + "_" + url.length() + ".json");
        long age = System.currentTimeMillis() - cached.lastModified();
        if (cached.exists() && age >= 0 && age < CACHE_MS) {
            JSONObject j = read(cached);
            if (j != null) return j;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", CommonsClient.USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code == 429) throw new PixabayClient.FeedException("Too many searches right now. Wait a minute, then try again.", false);
            if (code != 200) throw new PixabayClient.FeedException("Openverse is unavailable right now (HTTP " + code + ").", false);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) != -1) {
                    if (buf.size() + n > 3_000_000) throw new IOException("Response too large");
                    buf.write(b, 0, n);
                }
            }
            JSONObject data = new JSONObject(buf.toString("UTF-8"));
            try (FileOutputStream out = new FileOutputStream(cached)) { out.write(buf.toByteArray()); } catch (IOException ignored) {}
            return data;
        } catch (PixabayClient.FeedException e) {
            throw e;
        } catch (Exception e) {
            JSONObject stale = cached.exists() ? read(cached) : null;
            if (stale != null) return stale;
            throw new PixabayClient.FeedException("Can't reach Openverse. Check your internet connection.", false);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONObject read(File f) {
        try (InputStream in = new FileInputStream(f); ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) != -1) buf.write(b, 0, n);
            return new JSONObject(buf.toString("UTF-8"));
        } catch (Exception e) { return null; }
    }
}
