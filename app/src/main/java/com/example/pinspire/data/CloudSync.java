package com.example.pinspire.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.firestore.Blob;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.MetadataChanges;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.WriteBatch;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Syncs boards and pins to Firestore while someone is logged in.
 *
 * Layout: {@code users/{uid}} holds the whole library as JSON (same format as on the phone) plus
 * which device wrote it; {@code users/{uid}/images/{key}} holds compressed copies of photos from
 * pins the user created (saved web images are re-downloaded from their source instead).
 *
 * Each time an account logs in on a phone, the phone's library and the account's are merged (nothing
 * is pushed until then). While logged in, the newest change wins: local edits are pushed, and edits
 * from another phone replace the local library.
 */
public final class CloudSync {
    private static final String CLOUD_PREFIX = "cloud:";
    /** File-name prefix for photos downloaded from the cloud (followed by their cloud key). */
    private static final String RESTORED = "cloud_";
    private static final int PHOTO_MAX_SIDE = 1080;
    /** Firestore documents are capped at 1 MiB. */
    private static final int PHOTO_MAX_BYTES = 750_000;
    private static final long PUSH_DELAY_MS = 2500;

    private static CloudSync instance;

    public static synchronized CloudSync get(Context c) {
        if (instance == null) instance = new CloudSync(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final PinRepository repo;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MutableLiveData<String> status = new MutableLiveData<>("");
    private final String device;

    @Nullable private FirebaseFirestore db;
    @Nullable private String uid;
    @Nullable private ListenerRegistration listener;
    private boolean firstSnapshot;
    /** True until the account's cloud copy has been merged in; local edits wait so they can't overwrite it. */
    private boolean pushBlocked;
    private boolean pushing, pushAgain, materializing;
    private long lastSynced;
    private String lastPushed = "";
    /** Library JSON last applied from the cloud, to skip repeat events. */
    @Nullable private String lastApplied;

    private final Runnable pushTask = this::push;

    private CloudSync(Context app) {
        this.app = app;
        this.repo = PinRepository.get(app);
        this.prefs = app.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE);
        String d = prefs.getString("device", null);
        if (d == null) { d = UUID.randomUUID().toString(); prefs.edit().putString("device", d).apply(); }
        device = d;
    }

    /** Starts following the logged-in account. Call once at app start. */
    public void start() {
        if (FirebaseApp.getApps(app).isEmpty()) return; // no google-services.json in this build
        db = FirebaseFirestore.getInstance();
        AuthManager auth = AuthManager.get(app);
        auth.addBeforeDelete((user, next) -> deleteCloudData(user.getUid(), next));
        auth.user().observeForever(u -> {
            String id = u == null ? null : u.getUid();
            if (id == null ? uid == null : id.equals(uid)) return;
            stop();
            if (id != null) begin(id);
        });
    }

    /** "Synced just now", "Syncing…", an error, or "" when logged out. */
    public LiveData<String> status() { return status; }

    /** Pushes now and re-downloads any missing images. */
    public void syncNow() {
        if (uid == null) return;
        lastPushed = "";
        main.removeCallbacks(pushTask);
        push();
        materialize();
    }

    // ---------- Lifecycle ----------

    private void begin(String id) {
        uid = id;
        firstSnapshot = true;
        pushBlocked = true;
        lastPushed = "";
        status.setValue("Syncing…");
        repo.setOnLocalChange(() -> {
            main.removeCallbacks(pushTask);
            main.postDelayed(pushTask, PUSH_DELAY_MS);
        });
        // INCLUDE metadata changes so we hear when cached data is confirmed by the server, even if it didn't change.
        listener = userDoc(id).addSnapshotListener(MetadataChanges.INCLUDE, (snap, e) -> {
            if (e != null) { status.setValue("Sync paused: " + friendly(e)); return; }
            if (snap != null && !snap.getMetadata().hasPendingWrites()) onRemote(snap);
        });
    }

    private void stop() {
        if (listener != null) listener.remove();
        listener = null;
        uid = null;
        main.removeCallbacks(pushTask);
        repo.setOnLocalChange(null);
        status.setValue("");
    }

    private DocumentReference userDoc(String id) {
        return db.collection("users").document(id);
    }

    // ---------- Pull ----------

    private void onRemote(DocumentSnapshot snap) {
        String id = uid;
        if (id == null) return;
        if (firstSnapshot) {
            // Wait for the server's answer: an empty offline cache must not look like a brand-new account.
            if (snap.getMetadata().isFromCache()) return;
            firstSnapshot = false;
            if (snap.exists()) {
                // Every login merges the account into this phone's library (never replaces it), so
                // logging back in after the phone was wiped or used by another account loses nothing.
                applyCloud(snap, true);
            }
            pushBlocked = false;
            push(); // upload the merged result (or this phone's library for a brand-new account)
            return;
        }
        if (!snap.exists() || snap.getMetadata().isFromCache()) return;
        if (device.equals(snap.getString("device"))) { markSynced(); return; } // our own write
        String raw = snap.getString("library");
        if (raw == null || raw.equals(lastApplied)) return; // metadata-only update
        applyCloud(snap, false);
    }

    /** merge=true combines the account with this phone's library; false replaces it. */
    private void applyCloud(DocumentSnapshot snap, boolean merge) {
        String raw = snap.getString("library");
        if (raw == null) return;
        lastApplied = raw;
        try {
            JSONObject lib = new JSONObject(raw);
            LinkedHashMap<String, Pin> local = new LinkedHashMap<>();
            for (Pin p : repo.allPins()) local.put(p.id, p);

            // Cloud pins, keeping this phone's image files for pins it already has.
            ArrayList<Pin> cloudPins = new ArrayList<>();
            HashMap<String, String> renamed = new HashMap<>();
            JSONArray a = lib.optJSONArray("posts");
            if (a != null) for (int i = 0; i < a.length(); i++) {
                JSONObject j = a.optJSONObject(i);
                Pin p = j == null ? null : Pin.fromJson(j);
                if (p == null) continue;
                Pin mine = local.get(p.id);
                if (merge && mine != null && !mine.remote && !p.remote && mine.createdAt != p.createdAt) {
                    // Two different pins created on different phones got the same old-style id.
                    String fresh = p.id + "-" + UUID.randomUUID().toString().substring(0, 6);
                    renamed.put(p.id, fresh);
                    p.id = fresh;
                    mine = null;
                }
                if (mine != null && hasLocalImages(mine)) {
                    p.images.clear();
                    p.images.addAll(mine.images);
                    p.uri = mine.uri;
                    if (p.palette.length == 0) p.palette = mine.palette;
                }
                cloudPins.add(p);
            }
            ArrayList<Board> cloudBoards = new ArrayList<>();
            JSONArray b = lib.optJSONArray("boards");
            if (b != null) for (int i = 0; i < b.length(); i++) {
                JSONObject j = b.optJSONObject(i);
                Board board = j == null ? null : Board.fromJson(j);
                if (board == null) continue;
                for (int k = 0; k < board.pins.size(); k++) {
                    String r = renamed.get(board.pins.get(k));
                    if (r != null) board.pins.set(k, r);
                }
                cloudBoards.add(board);
            }

            List<Pin> pins = cloudPins;
            List<Board> boards = cloudBoards;
            if (merge) {
                // Union: this phone's pins and boards first, then anything only in the account.
                LinkedHashMap<String, Pin> allPins = new LinkedHashMap<>(local);
                for (Pin p : cloudPins) {
                    Pin mine = allPins.get(p.id);
                    if (mine == null) allPins.put(p.id, p);
                    else if (mine.note.isEmpty() && !p.note.isEmpty()) mine.note = p.note;
                }
                LinkedHashMap<String, Board> allBoards = new LinkedHashMap<>();
                for (Board mine : repo.allBoards()) allBoards.put(mine.name, mine);
                for (Board theirs : cloudBoards) {
                    Board mine = allBoards.get(theirs.name);
                    if (mine == null) { allBoards.put(theirs.name, theirs); continue; }
                    for (String pid : theirs.pins) if (!mine.pins.contains(pid)) mine.pins.add(pid);
                    if (mine.description.isEmpty()) mine.description = theirs.description;
                    if (mine.studio.isEmpty()) mine.studio = theirs.studio;
                }
                pins = new ArrayList<>(allPins.values());
                boards = new ArrayList<>(allBoards.values());
            }
            repo.replaceLibrary(pins, boards);
            markSynced();
            materialize();
        } catch (Exception e) {
            status.setValue("Couldn't read your synced data");
        }
    }

    private static boolean hasLocalImages(Pin p) {
        if (p.images.isEmpty()) return !p.uri.startsWith(CLOUD_PREFIX);
        for (String img : p.images) if (!img.startsWith("file://") || !ImageStore.exists(img)) return false;
        return true;
    }

    // ---------- Push ----------

    // ---------- Log out ----------

    /**
     * Logs out keeping accounts separate: backs up the library to the account, then clears it from
     * the phone so the next account starts from its own boards. {@code done} gets an error if the
     * backup failed (e.g. offline); call {@link #logOutWithoutBackup()} to log out anyway.
     */
    public void logOut(AuthManager.Result done) {
        String id = uid;
        main.removeCallbacks(pushTask);
        if (id == null || db == null || pushBlocked) { finishLogOut(); done.done(null); return; }
        status.setValue("Syncing…");
        List<Pin> pins = repo.allPins();
        List<Board> boards = repo.allBoards();
        AppExecutors.io(() -> {
            String error = null;
            try {
                HashSet<String> referenced = new HashSet<>();
                JSONArray a = new JSONArray();
                for (Pin p : pins) a.put(toCloud(id, p, referenced).toJson());
                JSONArray b = new JSONArray();
                for (Board board : boards) b.put(board.toJson());
                String json = new JSONObject().put("version", 2).put("posts", a).put("boards", b).toString();
                if (!json.equals(lastPushed)) {
                    Map<String, Object> doc = new HashMap<>();
                    doc.put("library", json);
                    doc.put("device", device);
                    doc.put("updatedAt", FieldValue.serverTimestamp());
                    Tasks.await(userDoc(id).set(doc), 10, java.util.concurrent.TimeUnit.SECONDS);
                }
            } catch (Exception e) {
                error = e instanceof java.util.concurrent.TimeoutException ? "you're offline." : friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> {
                if (err != null) { status.setValue("Sync paused: " + err); done.done("Couldn't back up your latest changes: " + err); return; }
                finishLogOut();
                done.done(null);
            });
        });
    }

    /** Logs out and clears the phone without a final backup (unsynced changes are lost). */
    public void logOutWithoutBackup() { finishLogOut(); }

    private void finishLogOut() {
        stop();
        AuthManager.get(app).signOut();
        repo.eraseLibrary(); // the account's boards are in the cloud; the phone starts empty
    }

    private void push() {
        String id = uid;
        if (id == null || db == null) return;
        if (pushBlocked) return; // the merge after the first snapshot pushes everything
        if (pushing) { pushAgain = true; return; }
        pushing = true;
        status.setValue("Syncing…");
        List<Pin> pins = repo.allPins();
        List<Board> boards = repo.allBoards();
        AppExecutors.io(() -> {
            String error = null;
            try {
                HashSet<String> referenced = new HashSet<>();
                JSONArray a = new JSONArray();
                for (Pin p : pins) a.put(toCloud(id, p, referenced).toJson());
                JSONArray b = new JSONArray();
                for (Board board : boards) b.put(board.toJson());
                JSONObject lib = new JSONObject().put("version", 2).put("posts", a).put("boards", b);
                String json = lib.toString();
                if (!json.equals(lastPushed)) {
                    Map<String, Object> doc = new HashMap<>();
                    doc.put("library", json);
                    doc.put("device", device);
                    doc.put("updatedAt", FieldValue.serverTimestamp());
                    Tasks.await(userDoc(id).set(doc));
                    lastPushed = json;
                    deleteUnusedPhotos(id, referenced);
                }
            } catch (Exception e) {
                error = friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> {
                pushing = false;
                if (!id.equals(uid)) return;
                if (err != null) status.setValue("Sync paused: " + err);
                else markSynced();
                if (pushAgain) { pushAgain = false; push(); }
            });
        });
    }

    /** The pin as stored in the cloud: web images by URL, created photos by uploaded key. Runs on io. */
    private Pin toCloud(String id, Pin p, Set<String> referenced) throws Exception {
        Pin c = p.copy();
        c.images.clear();
        if (p.remote) {
            // Saved web image: other phones re-download it from its source.
            String url = p.fullUrl.startsWith("http") ? p.fullUrl : firstHttp(p);
            if (url != null) c.images.add(url);
            c.uri = url == null ? "" : url;
            return c;
        }
        for (String img : p.images) {
            if (img.startsWith(CLOUD_PREFIX)) { c.images.add(img); referenced.add(img.substring(CLOUD_PREFIX.length())); continue; }
            if (!img.startsWith("file://")) { c.images.add(img); continue; }
            String key = photoKey(p.id, img);
            if (!uploaded(id).contains(key)) {
                byte[] jpeg = ImageStore.compressForCloud(app, img, PHOTO_MAX_SIDE, PHOTO_MAX_BYTES);
                if (jpeg == null) continue; // unreadable or missing file: skip this photo
                Map<String, Object> doc = new HashMap<>();
                doc.put("jpeg", Blob.fromBytes(jpeg));
                doc.put("pin", p.id);
                Tasks.await(userDoc(id).collection("images").document(key).set(doc));
                markUploaded(id, key);
            }
            c.images.add(CLOUD_PREFIX + key);
            referenced.add(key);
        }
        c.uri = c.images.isEmpty() ? "" : c.images.get(0);
        return c;
    }

    @Nullable private static String firstHttp(Pin p) {
        for (String img : p.images) if (img.startsWith("http")) return img;
        return p.uri.startsWith("http") ? p.uri : null;
    }

    private static String photoKey(String pinId, String fileUri) {
        String name = Uri.parse(fileUri).getLastPathSegment();
        if (name != null && name.startsWith(RESTORED) && name.endsWith(".jpg")) {
            return name.substring(RESTORED.length(), name.length() - 4); // restored from the cloud: same key
        }
        return (pinId + "_" + (name == null ? Integer.toHexString(fileUri.hashCode()) : name)).replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    private Set<String> uploaded(String id) {
        return new HashSet<>(prefs.getStringSet("uploaded_" + id, new HashSet<>()));
    }

    private void markUploaded(String id, String key) {
        Set<String> s = uploaded(id);
        s.add(key);
        prefs.edit().putStringSet("uploaded_" + id, s).apply();
    }

    /** Removes cloud photos of pins that were deleted. Runs on io. */
    private void deleteUnusedPhotos(String id, Set<String> referenced) throws Exception {
        QuerySnapshot all = Tasks.await(userDoc(id).collection("images").get());
        WriteBatch batch = db.batch();
        int n = 0;
        Set<String> up = uploaded(id);
        for (QueryDocumentSnapshot d : all) {
            if (referenced.contains(d.getId())) continue;
            batch.delete(d.getReference());
            up.remove(d.getId());
            if (++n == 400) break;
        }
        if (n > 0) {
            Tasks.await(batch.commit());
            prefs.edit().putStringSet("uploaded_" + id, up).apply();
        }
    }

    // ---------- Download missing images ----------

    /** Downloads images for synced pins that don't have files on this phone yet. */
    private void materialize() {
        String id = uid;
        if (id == null || materializing) return;
        ArrayList<Pin> todo = new ArrayList<>();
        for (Pin p : repo.allPins()) if (!hasLocalImages(p) && (!p.images.isEmpty() || p.uri.startsWith(CLOUD_PREFIX))) todo.add(p);
        if (todo.isEmpty()) return;
        materializing = true;
        AppExecutors.io(() -> {
            for (Pin p : todo) {
                ArrayList<String> files = new ArrayList<>();
                int w = 0, h = 0;
                for (String img : p.images) {
                    String local = null;
                    try {
                        if (img.startsWith(CLOUD_PREFIX)) {
                            DocumentSnapshot d = Tasks.await(userDoc(id).collection("images").document(img.substring(CLOUD_PREFIX.length())).get());
                            Blob blob = d.getBlob("jpeg");
                            if (blob != null) {
                                // Named after its cloud key so it's recognized as already uploaded.
                                String key = img.substring(CLOUD_PREFIX.length());
                                local = Uri.fromFile(ImageStore.saveBytes(app, blob.toBytes(), RESTORED + key)).toString();
                                markUploaded(id, key);
                            }
                        } else if (img.startsWith("http")) {
                            local = Uri.fromFile(download(p, img)).toString();
                        } else if (img.startsWith("file://") && ImageStore.exists(img)) {
                            local = img;
                        }
                    } catch (Exception ignored) {
                        // Leave this image out; it can be retried with "Sync now".
                    }
                    if (local != null) {
                        files.add(local);
                        if (w == 0) { int[] size = ImageStore.bounds(app, local); w = size[0]; h = size[1]; }
                    }
                }
                if (files.isEmpty()) continue;
                final int fw = w, fh = h;
                // Created photos keep their cloud key so they aren't uploaded again.
                AppExecutors.main(() -> repo.setPinImages(p.id, files, fw, fh));
            }
            AppExecutors.main(() -> materializing = false);
        });
    }

    /** Saved web image: try its stored URL, then (Pixabay URLs expire) ask Pixabay for a fresh one. */
    private File download(Pin p, String url) throws Exception {
        try {
            return ImageStore.download(app, url, p.id);
        } catch (Exception first) {
            if (p.id.startsWith("pixabay-")) {
                try {
                    String fresh = PixabayClient.freshImageUrl(app, Long.parseLong(p.id.substring("pixabay-".length())));
                    if (fresh != null) return ImageStore.download(app, fresh, p.id);
                } catch (NumberFormatException ignored) { }
            }
            throw first;
        }
    }

    // ---------- Delete ----------

    /** Deletes everything this account stored in the cloud (used before deleting the account). */
    private void deleteCloudData(String id, AuthManager.Result done) {
        if (db == null) { done.done(null); return; }
        AppExecutors.io(() -> {
            String error = null;
            try {
                while (true) {
                    QuerySnapshot page = Tasks.await(userDoc(id).collection("images").limit(400).get());
                    if (page.isEmpty()) break;
                    WriteBatch batch = db.batch();
                    for (QueryDocumentSnapshot d : page) batch.delete(d.getReference());
                    Tasks.await(batch.commit());
                }
                Tasks.await(userDoc(id).delete());
                prefs.edit().remove("merged_" + id).remove("uploaded_" + id).apply();
            } catch (Exception e) {
                error = friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    // ---------- Helpers ----------

    private void markSynced() {
        lastSynced = System.currentTimeMillis();
        prefs.edit().putLong("lastSynced", lastSynced).apply();
        status.setValue("Synced");
    }

    /** When this phone last synced successfully (0 = never). */
    public long lastSynced() { return prefs.getLong("lastSynced", 0); }

    private static String friendly(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        if (m.contains("PERMISSION_DENIED")) return "the database rules don't allow access.";
        if (m.contains("NOT_FOUND")) return "the Firestore database hasn't been created yet.";
        if (m.contains("UNAVAILABLE") || m.contains("offline")) return "you're offline. It'll catch up later.";
        return m.isEmpty() ? "something went wrong." : m;
    }
}
