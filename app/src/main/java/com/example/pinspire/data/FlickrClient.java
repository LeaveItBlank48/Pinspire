package com.example.pinspire.data;

import android.content.Context;

import com.example.pinspire.BuildConfig;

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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Flickr photo search (needs a free key: flickrApiKey in local.properties).
 * Billions of photos including concerts, events and fan photography, so it fills in specific searches
 * where Pixabay's stock library is thin. Every pin links back to its Flickr page, as Flickr's API terms require.
 */
public final class FlickrClient {
    private static final String API = "https://www.flickr.com/services/rest/";
    private static final long CACHE_MS = 24L * 60 * 60 * 1000;

    private FlickrClient() {}

    public static boolean hasKey() {
        String k = BuildConfig.FLICKR_API_KEY.trim();
        return !k.isEmpty() && !k.toUpperCase(Locale.US).contains("YOUR");
    }

    public static PixabayClient.Page search(Context c, String query, int page, String label) throws IOException {
        String q = query.trim();
        if (!hasKey() || q.isEmpty()) return new PixabayClient.Page(new ArrayList<>(), 0);
        if (q.length() > 100) q = q.substring(0, 100);
        String params = "method=flickr.photos.search&text=" + enc(q)
                + "&sort=relevance&safe_search=1&content_type=1&media=photos"
                + "&extras=" + enc("url_z,url_l,owner_name,license,tags")
                + "&per_page=" + PixabayClient.PER_PAGE + "&page=" + page
                + "&format=json&nojsoncallback=1";
        JSONObject data = fetch(c, params);
        if (!"ok".equals(data.optString("stat"))) {
            String msg = data.optString("message", "");
            throw new PixabayClient.FeedException("Flickr: " + (msg.isEmpty() ? "request failed" : msg), msg.toLowerCase(Locale.US).contains("key"));
        }
        JSONObject photos = data.optJSONObject("photos");
        ArrayList<Pin> out = new ArrayList<>();
        JSONArray arr = photos == null ? null : photos.optJSONArray("photo");
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject ph = arr.optJSONObject(i);
            if (ph == null) continue;
            String id = ph.optString("id", "");
            String thumb = ph.optString("url_z", "");
            if (id.isEmpty() || !thumb.startsWith("https://")) continue;
            Pin p = new Pin("flickr-" + id);
            p.remote = true;
            p.images.add(thumb);
            p.uri = thumb;
            String large = ph.optString("url_l", "");
            p.fullUrl = large.startsWith("https://") ? large : "";
            p.width = ph.optInt("width_z", 0);
            p.height = ph.optInt("height_z", 0);
            String title = ph.optString("title", "").trim();
            p.title = title.isEmpty() ? capitalize(q) : (title.length() > 70 ? title.substring(0, 70).trim() + "…" : title);
            p.tags = tags(ph.optString("tags", ""), q);
            p.category = label;
            p.source = "https://www.flickr.com/photos/" + ph.optString("owner", "") + "/" + id;
            String owner = ph.optString("ownername", "");
            p.creator = owner.isEmpty() ? "Flickr member" : owner;
            p.license = license(ph.optString("license", ""));
            out.add(p);
        }
        int pages = photos == null ? 0 : photos.optInt("pages", 0);
        int hits = page < pages ? 100_000 : page * PixabayClient.PER_PAGE;
        return new PixabayClient.Page(out, hits);
    }

    /** Flickr license ids (flickr.photos.licenses.getInfo). */
    private static String license(String id) {
        switch (id) {
            case "1": return "CC BY-NC-SA 2.0";
            case "2": return "CC BY-NC 2.0";
            case "3": return "CC BY-NC-ND 2.0";
            case "4": return "CC BY 2.0";
            case "5": return "CC BY-SA 2.0";
            case "6": return "CC BY-ND 2.0";
            case "7": return "No known copyright restrictions";
            case "8": return "United States Government Work";
            case "9": return "CC0 (public domain)";
            case "10": return "Public domain";
            default: return "All rights reserved (see Flickr page)";
        }
    }

    private static String tags(String flickrTags, String query) {
        StringBuilder sb = new StringBuilder(query.toLowerCase(Locale.US));
        int n = 0;
        for (String t : flickrTags.split("\\s+")) {
            if (t.length() < 2 || t.length() > 30 || sb.indexOf(t) >= 0) continue;
            sb.append(", ").append(t);
            if (++n == 6) break;
        }
        return sb.toString();
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? "Photo inspiration" : s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return ""; }
    }

    private static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) { return Integer.toHexString(s.hashCode()); }
    }

    private static JSONObject fetch(Context c, String params) throws IOException {
        File folder = new File(c.getCacheDir(), "flickr_api");
        if (!folder.exists()) //noinspection ResultOfMethodCallIgnored
            folder.mkdirs();
        // Cache key excludes the API key.
        File cached = new File(folder, sha1(params) + ".json");
        long age = System.currentTimeMillis() - cached.lastModified();
        if (cached.exists() && age >= 0 && age < CACHE_MS) {
            JSONObject j = read(cached);
            if (j != null) return j;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API + "?api_key=" + enc(BuildConfig.FLICKR_API_KEY.trim()) + "&" + params).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code == 429) throw new PixabayClient.FeedException("Too many searches right now. Wait a minute, then try again.", false);
            if (code != 200) throw new PixabayClient.FeedException("Flickr is unavailable right now (HTTP " + code + ").", false);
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
            // Only cache successful responses (an invalid key shouldn't stick for a day).
            if ("ok".equals(data.optString("stat"))) {
                try (FileOutputStream out = new FileOutputStream(cached)) { out.write(buf.toByteArray()); } catch (IOException ignored) {}
            }
            return data;
        } catch (PixabayClient.FeedException e) {
            throw e;
        } catch (Exception e) {
            JSONObject stale = cached.exists() ? read(cached) : null;
            if (stale != null) return stale;
            throw new PixabayClient.FeedException("Can't reach Flickr. Check your internet connection.", false);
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
