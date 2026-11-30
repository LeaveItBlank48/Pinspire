package com.example.pinspire.data;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.Nullable;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.Blob;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.Consumer;

/**
 * Daily Game: once a day each group board gets a theme. Members submit the image they think matches it
 * best (hidden from others until 6 PM), then everyone votes for the closest match (one vote, not your
 * own) until midnight. The winner and a points leaderboard come out of the votes.
 *
 * Firestore: {@code sharedBoards/{id}/rounds/{day}} (theme + deadlines + result once decided),
 * {@code .../entries/{uid}} (pick, with a compressed image) and {@code .../votes/{uid}}.
 * The rules enforce the deadlines and voting rules using the server's clock.
 */
public final class DailyGame {
    public enum Phase { SUBMIT, VOTE, DONE }

    public static final class Theme {
        public final String title, hint, query;
        Theme(String title, String hint, String query) { this.title = title; this.hint = hint; this.query = query; }
    }

    public static final class Round {
        public String boardId = "", day = "";
        public Theme theme;
        public long submitEnd, voteEnd;
        @Nullable public Result result;

        public Phase phase(long now) { return now < submitEnd ? Phase.SUBMIT : now < voteEnd ? Phase.VOTE : Phase.DONE; }
    }

    public static final class Entry {
        public String uid = "", name = "";
        public Pin pin;
        public long at;
    }

    public static final class Result {
        public final List<String> winners = new ArrayList<>();
        public final Map<String, Integer> votes = new HashMap<>();
        public final Map<String, String> names = new HashMap<>();
    }

    public static final class Standing {
        public String uid = "", name = "";
        public int points, wins, streak;
    }

    public static final Theme[] THEMES = {
            new Theme("Golden hour", "Warm, low sunlight and long shadows", "golden hour"),
            new Theme("Cozy rainy day", "Soft light, blankets, rain on the window", "cozy rainy"),
            new Theme("Retro future", "How the past imagined tomorrow", "retro futuristic"),
            new Theme("Ocean calm", "Still water, blues and quiet", "calm ocean"),
            new Theme("Neon nights", "City glow after dark", "neon night city"),
            new Theme("Cottagecore", "Wildflowers, linen and slow living", "cottagecore"),
            new Theme("Minimal white", "Clean lines and lots of space", "minimal white interior"),
            new Theme("Autumn walk", "Leaves, scarves and crisp air", "autumn forest path"),
            new Theme("Street food", "Steam, color and night markets", "street food"),
            new Theme("Desert tones", "Sand, terracotta and sun-bleached hues", "desert landscape"),
            new Theme("Pastel dream", "Soft candy colors", "pastel aesthetic"),
            new Theme("Mountain escape", "Peaks, fog and fresh air", "mountain cabin"),
            new Theme("Vintage cafe", "Old wood, warm coffee, worn books", "vintage cafe"),
            new Theme("Botanical", "Green leaves everywhere", "botanical plants"),
            new Theme("Monochrome", "One color, many shades", "monochrome"),
            new Theme("Festival lights", "Lanterns, string lights and celebration", "festival lights"),
            new Theme("Snow day", "White, hush and warm drinks", "snowy cozy"),
            new Theme("Sunset sky", "Orange, pink and purple skies", "sunset sky"),
            new Theme("Bold & bright", "Loud colors, big shapes", "colorful pop art"),
            new Theme("Old library", "Leather, dust and endless shelves", "old library"),
            new Theme("Tropical", "Palms, fruit and bright water", "tropical beach"),
    };

    private static final int SUBMIT_HOUR = 18;
    private static final int PHOTO_MAX_SIDE = 900;
    private static final int PHOTO_MAX_BYTES = 600_000;

    private static DailyGame instance;

    public static synchronized DailyGame get(Context c) {
        if (instance == null) instance = new DailyGame(c.getApplicationContext());
        return instance;
    }

    private final Context app;

    private DailyGame(Context app) { this.app = app; }

    private FirebaseFirestore db() { return FirebaseFirestore.getInstance(); }

    private DocumentReference round(String boardId, String day) {
        return db().collection("sharedBoards").document(boardId).collection("rounds").document(day);
    }

    // ---------- Clock ----------

    private static TimeZone zone(@Nullable Integer tzMin) {
        if (tzMin == null) return TimeZone.getDefault();
        int h = Math.abs(tzMin) / 60, m = Math.abs(tzMin) % 60;
        return TimeZone.getTimeZone(String.format(Locale.US, "GMT%s%02d:%02d", tzMin < 0 ? "-" : "+", h, m));
    }

    /** Today's date on the board's clock, e.g. "2026-11-30". */
    public static String today(@Nullable Integer tzMin) { return dayKey(tzMin, System.currentTimeMillis()); }

    public static String yesterday(@Nullable Integer tzMin) { return dayKey(tzMin, System.currentTimeMillis() - 24L * 3600 * 1000); }

    private static String dayKey(@Nullable Integer tzMin, long at) {
        Calendar c = Calendar.getInstance(zone(tzMin));
        c.setTimeInMillis(at);
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static Calendar startOf(String day, @Nullable Integer tzMin) {
        Calendar c = Calendar.getInstance(zone(tzMin));
        c.clear();
        c.set(Integer.parseInt(day.substring(0, 4)), Integer.parseInt(day.substring(5, 7)) - 1, Integer.parseInt(day.substring(8, 10)), 0, 0, 0);
        return c;
    }

    public static Theme themeFor(String day) {
        long epochDay = startOf(day, 0).getTimeInMillis() / (24L * 3600 * 1000);
        return THEMES[(int) (Math.floorMod(epochDay * 7 + 3, THEMES.length))];
    }

    // ---------- Rounds ----------

    /** Loads (or starts) a day's round on a board. */
    public void round(Social.GroupBoard b, String day, Consumer<Round> result, Consumer<String> error) {
        AppExecutors.io(() -> {
            try {
                DocumentReference ref = round(b.id, day);
                DocumentSnapshot snap = Tasks.await(ref.get());
                if (!snap.exists() && day.equals(today(b.tzMin))) {
                    Calendar start = startOf(day, b.tzMin);
                    Calendar submit = (Calendar) start.clone();
                    submit.set(Calendar.HOUR_OF_DAY, SUBMIT_HOUR);
                    Calendar end = (Calendar) start.clone();
                    end.add(Calendar.DAY_OF_MONTH, 1);
                    Map<String, Object> doc = new HashMap<>();
                    doc.put("theme", themeFor(day).title);
                    doc.put("submitEnd", submit.getTimeInMillis());
                    doc.put("voteEnd", end.getTimeInMillis());
                    try { Tasks.await(ref.set(doc)); } catch (Exception ignored) { /* someone else started it */ }
                    snap = Tasks.await(ref.get());
                }
                if (!snap.exists()) { AppExecutors.main(() -> result.accept(null)); return; }
                Round r = new Round();
                r.boardId = b.id;
                r.day = day;
                r.theme = themeFor(day);
                Long se = snap.getLong("submitEnd"), ve = snap.getLong("voteEnd");
                r.submitEnd = se == null ? 0 : se;
                r.voteEnd = ve == null ? 0 : ve;
                r.result = parseResult(snap.get("result"));
                AppExecutors.main(() -> result.accept(r));
            } catch (Exception e) {
                String m = Social.friendly(e);
                AppExecutors.main(() -> error.accept(m));
            }
        });
    }

    @Nullable private static Result parseResult(@Nullable Object o) {
        if (!(o instanceof Map)) return null;
        Map<?, ?> m = (Map<?, ?>) o;
        Result r = new Result();
        if (m.get("winners") instanceof List) for (Object w : (List<?>) m.get("winners")) r.winners.add(String.valueOf(w));
        if (m.get("votes") instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("votes")).entrySet())
            r.votes.put(String.valueOf(e.getKey()), e.getValue() instanceof Number ? ((Number) e.getValue()).intValue() : 0);
        if (m.get("names") instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("names")).entrySet())
            r.names.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
        return r;
    }

    // ---------- Entries ----------

    /** Submits (or replaces) your pick for the round. Uploads a compressed copy of the image. */
    public void submit(Round r, Pin pin, Social.Done done) {
        FirebaseUser u = AuthManager.get(app).current();
        if (u == null) { done.done("Log in first."); return; }
        Pin snapshot = pin.copy();
        AppExecutors.io(() -> {
            String error = null;
            try {
                String local = localImage(snapshot);
                if (local == null) throw new IllegalStateException("Couldn't load that image. Check your connection.");
                byte[] jpeg = ImageStore.compressForCloud(app, local, PHOTO_MAX_SIDE, PHOTO_MAX_BYTES);
                if (jpeg == null) throw new IllegalStateException("Couldn't read that image.");
                Pin shared = snapshot.copy();
                shared.images.clear();
                shared.uri = "";
                shared.note = "";
                Map<String, Object> doc = new HashMap<>();
                doc.put("name", Social.nameOf(u));
                doc.put("json", shared.toJson().toString());
                doc.put("jpeg", Blob.fromBytes(jpeg));
                doc.put("at", System.currentTimeMillis());
                Tasks.await(round(r.boardId, r.day).collection("entries").document(u.getUid()).set(doc));
                try (FileOutputStream out = new FileOutputStream(entryFile(r, u.getUid()))) { out.write(jpeg); }
            } catch (IllegalStateException e) {
                error = e.getMessage();
            } catch (Exception e) {
                String m = e.getMessage() == null ? "" : e.getMessage();
                error = m.contains("PERMISSION_DENIED") ? "Submissions closed at 6 PM." : Social.friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    @Nullable private String localImage(Pin p) {
        String cover = p.cover();
        if (cover.startsWith("file://") && ImageStore.exists(cover)) return cover;
        for (String url : new String[]{p.fullUrl, cover}) {
            if (url == null || !url.startsWith("http")) continue;
            try { return Uri.fromFile(ImageStore.download(app, url, "game-" + p.id)).toString(); } catch (Exception ignored) { }
        }
        return null;
    }

    private File entryFile(Round r, String uid) {
        File dir = new File(app.getFilesDir(), "game/" + r.boardId.replaceAll("[^A-Za-z0-9_-]", "_") + "/" + r.day);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, uid.replaceAll("[^A-Za-z0-9_-]", "_") + ".jpg");
    }

    /** Your own pick for the round (always readable), or null. */
    public void myEntry(Round r, Consumer<Entry> result) {
        FirebaseUser u = AuthManager.get(app).current();
        if (u == null) { result.accept(null); return; }
        AppExecutors.io(() -> {
            Entry e = null;
            try {
                DocumentSnapshot d = Tasks.await(round(r.boardId, r.day).collection("entries").document(u.getUid()).get());
                if (d.exists()) e = parseEntry(r, d);
            } catch (Exception ignored) { }
            final Entry out = e;
            AppExecutors.main(() -> result.accept(out));
        });
    }

    /** Everyone's picks (only readable after 6 PM). */
    public void entries(Round r, Consumer<List<Entry>> result, Consumer<String> error) {
        AppExecutors.io(() -> {
            try {
                QuerySnapshot q = Tasks.await(round(r.boardId, r.day).collection("entries").get());
                ArrayList<Entry> list = new ArrayList<>();
                for (QueryDocumentSnapshot d : q) { Entry e = parseEntry(r, d); if (e != null) list.add(e); }
                Collections.sort(list, (a, b) -> Long.compare(a.at, b.at));
                AppExecutors.main(() -> result.accept(list));
            } catch (Exception e) {
                String m = Social.friendly(e);
                AppExecutors.main(() -> error.accept(m));
            }
        });
    }

    @Nullable private Entry parseEntry(Round r, DocumentSnapshot d) {
        try {
            Pin p = Pin.fromJson(new JSONObject(String.valueOf(d.getString("json"))));
            if (p == null) return null;
            File f = entryFile(r, d.getId());
            Blob blob = d.getBlob("jpeg");
            if (blob != null) try (FileOutputStream out = new FileOutputStream(f)) { out.write(blob.toBytes()); }
            p.images.clear();
            if (f.length() > 0) { p.uri = Uri.fromFile(f).toString(); p.images.add(p.uri); }
            Entry e = new Entry();
            e.uid = d.getId();
            e.name = d.getString("name") == null ? "Player" : d.getString("name");
            e.pin = p;
            Long at = d.getLong("at");
            e.at = at == null ? 0 : at;
            return e;
        } catch (Exception ex) {
            return null;
        }
    }

    // ---------- Votes ----------

    /** Who you voted for in the round, or null. */
    public void myVote(Round r, Consumer<String> result) {
        FirebaseUser u = AuthManager.get(app).current();
        if (u == null) { result.accept(null); return; }
        round(r.boardId, r.day).collection("votes").document(u.getUid()).get()
                .addOnCompleteListener(t -> result.accept(t.isSuccessful() && t.getResult().exists() ? t.getResult().getString("for") : null));
    }

    public void vote(Round r, String forUid, Social.Done done) {
        FirebaseUser u = AuthManager.get(app).current();
        if (u == null) { done.done("Log in first."); return; }
        if (forUid.equals(u.getUid())) { done.done("You can't vote for your own pick."); return; }
        Map<String, Object> doc = new HashMap<>();
        doc.put("for", forUid);
        round(r.boardId, r.day).collection("votes").document(u.getUid()).set(doc).addOnCompleteListener(t -> {
            if (t.isSuccessful()) { done.done(null); return; }
            String m = t.getException() == null || t.getException().getMessage() == null ? "" : t.getException().getMessage();
            done.done(m.contains("PERMISSION_DENIED") ? "Voting is closed." : Social.friendly(t.getException()));
        });
    }

    // ---------- Results ----------

    /** Tallies a finished round (after midnight) and saves the result once for everyone. */
    public void results(Round r, Consumer<Result> result, Consumer<String> error) {
        if (r.result != null) { result.accept(r.result); return; }
        AppExecutors.io(() -> {
            try {
                DocumentReference ref = round(r.boardId, r.day);
                QuerySnapshot entries = Tasks.await(ref.collection("entries").get());
                QuerySnapshot votes = Tasks.await(ref.collection("votes").get());
                Result res = new Result();
                for (QueryDocumentSnapshot e : entries) {
                    res.votes.put(e.getId(), 0);
                    res.names.put(e.getId(), e.getString("name") == null ? "Player" : e.getString("name"));
                }
                for (QueryDocumentSnapshot v : votes) {
                    String to = v.getString("for");
                    if (to != null && res.votes.containsKey(to) && !to.equals(v.getId())) res.votes.put(to, res.votes.get(to) + 1);
                }
                int best = 0;
                for (int n : res.votes.values()) best = Math.max(best, n);
                if (best > 0) for (Map.Entry<String, Integer> e : res.votes.entrySet()) if (e.getValue() == best) res.winners.add(e.getKey());
                Map<String, Object> doc = new HashMap<>();
                doc.put("winners", res.winners);
                doc.put("votes", res.votes);
                doc.put("names", res.names);
                try { Tasks.await(ref.update("result", doc)); } catch (Exception ignored) { /* already saved by someone else */ }
                DocumentSnapshot saved = Tasks.await(ref.get());
                Result stored = parseResult(saved.get("result"));
                Result out = stored != null ? stored : res;
                r.result = out;
                AppExecutors.main(() -> result.accept(out));
            } catch (Exception e) {
                String m = Social.friendly(e);
                AppExecutors.main(() -> error.accept(m));
            }
        });
    }

    /** Points (3 per win + 1 per vote received), wins and current win streak across finished rounds. */
    public void leaderboard(Social.GroupBoard b, Consumer<List<Standing>> result) {
        AppExecutors.io(() -> {
            LinkedHashMap<String, Standing> table = new LinkedHashMap<>();
            try {
                QuerySnapshot q = Tasks.await(db().collection("sharedBoards").document(b.id).collection("rounds").get());
                ArrayList<DocumentSnapshot> rounds = new ArrayList<>(q.getDocuments());
                rounds.sort((x, y) -> x.getId().compareTo(y.getId())); // day keys sort by date
                Map<String, Integer> running = new HashMap<>();
                for (DocumentSnapshot d : rounds) {
                    Result r = parseResult(d.get("result"));
                    if (r == null) continue;
                    for (Map.Entry<String, Integer> e : r.votes.entrySet()) {
                        Standing s = table.computeIfAbsent(e.getKey(), k -> new Standing());
                        s.uid = e.getKey();
                        String n = r.names.get(e.getKey());
                        if (n != null) s.name = n;
                        s.points += e.getValue();
                    }
                    for (String w : r.winners) {
                        Standing s = table.computeIfAbsent(w, k -> new Standing());
                        s.uid = w;
                        s.points += 3;
                        s.wins++;
                    }
                    // Streak: consecutive finished rounds won, ending with the latest one.
                    for (String uid : new ArrayList<>(table.keySet())) running.put(uid, r.winners.contains(uid) ? running.getOrDefault(uid, 0) + 1 : 0);
                }
                for (Standing s : table.values()) {
                    s.streak = running.getOrDefault(s.uid, 0);
                    if (s.name.isEmpty()) s.name = b.memberNames.containsKey(s.uid) ? b.memberNames.get(s.uid) : "Player";
                }
            } catch (Exception ignored) { }
            ArrayList<Standing> list = new ArrayList<>(table.values());
            list.sort((x, y) -> y.points != x.points ? y.points - x.points : y.wins - x.wins);
            AppExecutors.main(() -> result.accept(list));
        });
    }
}
