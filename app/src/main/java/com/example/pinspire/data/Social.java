package com.example.pinspire.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.Blob;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldPath;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.firestore.WriteBatch;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Friends, group boards and Spark with friends (Firestore, logged-in users only).
 *
 * <ul>
 *   <li>{@code profiles/{uid}}: display name, photo and friend code (no email), plus
 *       {@code profiles/{uid}/friends/{friendUid}}. Adding a friend by code writes both sides.</li>
 *   <li>{@code codes/{CODE}} → uid, {@code boardCodes/{CODE}} → board id. Codes are the only way to
 *       find someone, so nobody can look users up by email.</li>
 *   <li>{@code sharedBoards/{id}}: name, owner, members, and pins keyed by id; each pin's image is a
 *       compressed JPEG in {@code sharedBoards/{id}/images/{key}} so every member can see it.</li>
 *   <li>{@code sparkSaves/{uid}/days/{day}}: ideas saved from that day's Daily Spark, readable by friends.</li>
 * </ul>
 */
public final class Social {
    public interface Done { void done(@Nullable String error); }

    public static final class Friend {
        public String uid = "", name = "", photo = "";
    }

    public static final class GroupBoard {
        public String id = "", name = "", description = "", owner = "", code = "";
        public final List<String> members = new ArrayList<>();
        public final Map<String, String> memberNames = new HashMap<>();
        /** Newest first. Images point at local files once downloaded. */
        public final List<Pin> pins = new ArrayList<>();
        /** Pin id → key in the board's pins map. */
        public final Map<String, String> keys = new HashMap<>();
        public long createdAt;
        /** UTC offset (minutes) of the board's Daily Game clock; null = use this phone's. */
        @Nullable public Integer tzMin;

        public boolean contains(String pinId) { return keys.containsKey(pinId); }
    }

    public static final class FriendSpark {
        public Friend friend;
        public final List<Pin> pins = new ArrayList<>();
    }

    private static final String CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int PHOTO_MAX_SIDE = 1080;
    private static final int PHOTO_MAX_BYTES = 750_000;

    private static Social instance;

    public static synchronized Social get(Context c) {
        if (instance == null) instance = new Social(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final SharedPreferences prefs;
    private final SecureRandom random = new SecureRandom();
    private final MutableLiveData<String> myCode = new MutableLiveData<>("");
    private final MutableLiveData<List<Friend>> friends = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<GroupBoard>> boards = new MutableLiveData<>(new ArrayList<>());

    @Nullable private FirebaseFirestore db;
    @Nullable private String uid;
    @Nullable private ListenerRegistration friendsListener, boardsListener;
    private final Set<String> downloading = new HashSet<>();

    private Social(Context app) {
        this.app = app;
        this.prefs = app.getSharedPreferences("social", Context.MODE_PRIVATE);
    }

    /** Call once at app start. */
    public void start() {
        if (FirebaseApp.getApps(app).isEmpty()) return;
        db = FirebaseFirestore.getInstance();
        AuthManager auth = AuthManager.get(app);
        auth.addBeforeDelete((user, next) -> deleteAll(user.getUid(), next::done));
        auth.user().observeForever(u -> {
            String id = u == null ? null : u.getUid();
            if (id != null && id.equals(uid)) { saveProfile(u); return; } // e.g. name changed
            stop();
            if (u != null) begin(u);
        });
        PinRepository.get(app).sparkPins().observeForever(p -> { if (p != null) publishSpark(p); });
    }

    public boolean signedIn() { return uid != null; }

    @Nullable public String uid() { return uid; }

    public LiveData<String> myCode() { return myCode; }

    public LiveData<List<Friend>> friends() { return friends; }

    public LiveData<List<GroupBoard>> boards() { return boards; }

    @Nullable public GroupBoard board(String id) {
        List<GroupBoard> list = boards.getValue();
        if (list != null) for (GroupBoard b : list) if (b.id.equals(id)) return b;
        return null;
    }

    // ---------- Lifecycle ----------

    private void begin(FirebaseUser u) {
        uid = u.getUid();
        myCode.setValue(prefs.getString("code_" + uid, ""));
        saveProfile(u);
        friendsListener = profile(uid).collection("friends").addSnapshotListener((snap, e) -> {
            if (snap == null) return;
            ArrayList<Friend> list = new ArrayList<>();
            for (QueryDocumentSnapshot d : snap) {
                Friend f = new Friend();
                f.uid = d.getId();
                f.name = str(d.getString("name"), "Pinspire friend");
                f.photo = str(d.getString("photo"), "");
                list.add(f);
            }
            Collections.sort(list, (a, b) -> a.name.compareToIgnoreCase(b.name));
            friends.setValue(list);
        });
        boardsListener = db.collection("sharedBoards").whereArrayContains("members", uid)
                .addSnapshotListener((snap, e) -> { if (snap != null) onBoards(snap); });
    }

    private void stop() {
        if (friendsListener != null) friendsListener.remove();
        if (boardsListener != null) boardsListener.remove();
        friendsListener = boardsListener = null;
        uid = null;
        myCode.setValue("");
        friends.setValue(new ArrayList<>());
        boards.setValue(new ArrayList<>());
    }

    private DocumentReference profile(String id) { return db.collection("profiles").document(id); }

    static String nameOf(FirebaseUser u) {
        if (!TextUtils.isEmpty(u.getDisplayName())) return u.getDisplayName();
        String e = u.getEmail();
        if (e != null && e.indexOf('@') > 0) return e.substring(0, e.indexOf('@'));
        return "Pinspire user";
    }

    private static String photoOf(FirebaseUser u) { return u.getPhotoUrl() == null ? "" : u.getPhotoUrl().toString(); }

    /** Creates or updates the public profile (name, photo, friend code). */
    private void saveProfile(FirebaseUser u) {
        String id = u.getUid();
        String name = nameOf(u), photo = photoOf(u);
        AppExecutors.io(() -> {
            try {
                DocumentSnapshot p = Tasks.await(profile(id).get());
                String code = p.getString("code");
                if (code == null || code.isEmpty()) {
                    code = claimCode("codes", "uid", id);
                }
                Map<String, Object> doc = new HashMap<>();
                doc.put("name", name);
                doc.put("photo", photo);
                doc.put("code", code);
                Tasks.await(profile(id).set(doc, SetOptions.merge()));
                prefs.edit().putString("code_" + id, code).apply();
                final String c = code;
                AppExecutors.main(() -> { if (id.equals(uid)) myCode.setValue(c); });
            } catch (Exception ignored) {
                // Offline or rules not published yet; retried on next login or name change.
            }
        });
    }

    /** Reserves a new random code in {@code collection} (creating an existing one is refused by the rules). Runs on io. */
    private String claimCode(String collection, String field, String value) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 6; attempt++) {
            String code = newCode();
            Map<String, Object> doc = new HashMap<>();
            doc.put(field, value);
            try {
                Tasks.await(db.collection(collection).document(code).set(doc));
                return code;
            } catch (Exception e) {
                last = e; // taken (or offline): try another
            }
        }
        throw last;
    }

    private String newCode() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) sb.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        return sb.toString();
    }

    /** "PIN-7K3Q9X" for display. */
    public static String display(String code) { return code == null || code.isEmpty() ? "" : "PIN-" + code; }

    /** Accepts "pin-7k3q9x", "7K3Q9X", spaces, etc. */
    public static String normalize(String input) {
        String s = input == null ? "" : input.toUpperCase(java.util.Locale.US).replaceAll("[^A-Z0-9]", "");
        if (s.startsWith("PIN") && s.length() > 6) s = s.substring(3);
        return s;
    }

    // ---------- Friends ----------

    public void addFriend(String codeInput, Done done) {
        String me = uid;
        FirebaseUser u = AuthManager.get(app).current();
        if (me == null || u == null) { done.done("Log in to add friends."); return; }
        String code = normalize(codeInput);
        if (code.length() != 6) { done.done("Friend codes look like PIN-7K3Q9X."); return; }
        AppExecutors.io(() -> {
            String error = null;
            try {
                DocumentSnapshot c = Tasks.await(db.collection("codes").document(code).get());
                String other = c.getString("uid");
                if (other == null) error = "No one has that code. Check it and try again.";
                else if (other.equals(me)) error = "That's your own code.";
                else {
                    DocumentSnapshot p = Tasks.await(profile(other).get());
                    long now = System.currentTimeMillis();
                    WriteBatch b = db.batch();
                    b.set(profile(me).collection("friends").document(other),
                            friendDoc(str(p.getString("name"), "Pinspire friend"), str(p.getString("photo"), ""), now));
                    b.set(profile(other).collection("friends").document(me), friendDoc(nameOf(u), photoOf(u), now));
                    Tasks.await(b.commit());
                }
            } catch (Exception e) {
                error = friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    private static Map<String, Object> friendDoc(String name, String photo, long since) {
        Map<String, Object> m = new HashMap<>();
        m.put("name", name);
        m.put("photo", photo);
        m.put("since", since);
        return m;
    }

    public void removeFriend(String other, Done done) {
        String me = uid;
        if (me == null) { done.done("Log in first."); return; }
        WriteBatch b = db.batch();
        b.delete(profile(me).collection("friends").document(other));
        b.delete(profile(other).collection("friends").document(me));
        b.commit().addOnCompleteListener(t -> done.done(t.isSuccessful() ? null : friendly(t.getException())));
    }

    // ---------- Group boards ----------

    private void onBoards(QuerySnapshot snap) {
        ArrayList<GroupBoard> list = new ArrayList<>();
        for (QueryDocumentSnapshot d : snap) {
            GroupBoard b = new GroupBoard();
            b.id = d.getId();
            b.name = str(d.getString("name"), "Group board");
            b.description = str(d.getString("description"), "");
            b.owner = str(d.getString("owner"), "");
            b.code = str(d.getString("code"), "");
            Long tz = d.getLong("tzMin");
            b.tzMin = tz == null ? null : tz.intValue();
            Long created = d.getLong("createdAt");
            b.createdAt = created == null ? 0 : created;
            Object members = d.get("members");
            if (members instanceof List) for (Object m : (List<?>) members) b.members.add(String.valueOf(m));
            Object names = d.get("memberNames");
            if (names instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) names).entrySet()) b.memberNames.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
            Object pins = d.get("pins");
            ArrayList<Object[]> sorted = new ArrayList<>();
            if (pins instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) pins).entrySet()) {
                if (!(e.getValue() instanceof Map)) continue;
                Map<?, ?> m = (Map<?, ?>) e.getValue();
                try {
                    Pin p = Pin.fromJson(new JSONObject(String.valueOf(m.get("json"))));
                    if (p == null) continue;
                    String key = String.valueOf(e.getKey());
                    File f = imageFile(b.id, key);
                    p.images.clear();
                    if (f.length() > 0) { p.uri = Uri.fromFile(f).toString(); p.images.add(p.uri); }
                    else p.uri = "";
                    Object at = m.get("addedAt");
                    sorted.add(new Object[]{p, key, at instanceof Number ? ((Number) at).longValue() : 0L});
                } catch (Exception ignored) { }
            }
            sorted.sort((x, y) -> Long.compare((Long) y[2], (Long) x[2]));
            for (Object[] o : sorted) { Pin p = (Pin) o[0]; b.pins.add(p); b.keys.put(p.id, (String) o[1]); }
            list.add(b);
        }
        Collections.sort(list, (a, b) -> Long.compare(b.createdAt, a.createdAt));
        boards.setValue(list);
        downloadMissing(list);
    }

    private File imageFile(String boardId, String key) {
        File dir = new File(app.getFilesDir(), "shared/" + boardId.replaceAll("[^A-Za-z0-9_-]", "_"));
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, key.replaceAll("[^A-Za-z0-9_.-]", "_") + ".jpg");
    }

    /** Downloads pin images other members added, then refreshes the list. */
    private void downloadMissing(List<GroupBoard> list) {
        ArrayList<String[]> todo = new ArrayList<>();
        for (GroupBoard b : list) for (Pin p : b.pins) {
            String key = b.keys.get(p.id);
            if (p.uri.isEmpty() && key != null && downloading.add(b.id + "/" + key)) todo.add(new String[]{b.id, key});
        }
        if (todo.isEmpty()) return;
        AppExecutors.io(() -> {
            boolean any = false;
            for (String[] t : todo) {
                try {
                    DocumentSnapshot d = Tasks.await(db.collection("sharedBoards").document(t[0]).collection("images").document(t[1]).get());
                    Blob blob = d.getBlob("jpeg");
                    if (blob != null) {
                        try (FileOutputStream out = new FileOutputStream(imageFile(t[0], t[1]))) { out.write(blob.toBytes()); }
                        any = true;
                    }
                } catch (Exception ignored) { }
                downloading.remove(t[0] + "/" + t[1]);
            }
            if (any) AppExecutors.main(this::refreshFromFiles);
        });
    }

    /** Re-points pins at freshly downloaded files. */
    private void refreshFromFiles() {
        List<GroupBoard> list = boards.getValue();
        if (list == null) return;
        for (GroupBoard b : list) for (Pin p : b.pins) {
            if (!p.uri.isEmpty()) continue;
            String key = b.keys.get(p.id);
            File f = key == null ? null : imageFile(b.id, key);
            if (f != null && f.length() > 0) { p.uri = Uri.fromFile(f).toString(); p.images.clear(); p.images.add(p.uri); }
        }
        boards.setValue(new ArrayList<>(list));
    }

    public void createBoard(String name, String description, Done done) {
        String me = uid;
        FirebaseUser u = AuthManager.get(app).current();
        if (me == null || u == null) { done.done("Log in to create group boards."); return; }
        String clean = name.trim();
        if (clean.isEmpty()) { done.done("Give your board a name"); return; }
        AppExecutors.io(() -> {
            String error = null;
            try {
                DocumentReference ref = db.collection("sharedBoards").document();
                String code = claimCode("boardCodes", "board", ref.getId());
                Map<String, Object> doc = new HashMap<>();
                doc.put("name", clean);
                doc.put("description", description == null ? "" : description.trim());
                doc.put("owner", me);
                doc.put("members", Collections.singletonList(me));
                Map<String, Object> names = new HashMap<>();
                names.put(me, nameOf(u));
                doc.put("memberNames", names);
                doc.put("code", code);
                doc.put("pins", new HashMap<String, Object>());
                doc.put("createdAt", System.currentTimeMillis());
                // The board's clock for the Daily Game (submit till 6 PM, vote till midnight).
                doc.put("tzMin", java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000);
                doc.put("updatedAt", FieldValue.serverTimestamp());
                Tasks.await(ref.set(doc));
            } catch (Exception e) {
                error = friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    public void joinBoard(String codeInput, Done done) {
        String me = uid;
        FirebaseUser u = AuthManager.get(app).current();
        if (me == null || u == null) { done.done("Log in to join group boards."); return; }
        String code = normalize(codeInput);
        if (code.length() != 6) { done.done("Board codes look like PIN-7K3Q9X."); return; }
        AppExecutors.io(() -> {
            String error = null;
            try {
                DocumentSnapshot c = Tasks.await(db.collection("boardCodes").document(code).get());
                String boardId = c.getString("board");
                if (boardId == null) error = "No group board has that code.";
                else {
                    Map<String, Object> up = new HashMap<>();
                    up.put("members", FieldValue.arrayUnion(me));
                    up.put("memberNames." + me, nameOf(u));
                    up.put("updatedAt", FieldValue.serverTimestamp());
                    Tasks.await(db.collection("sharedBoards").document(boardId).update(up));
                }
            } catch (Exception e) {
                error = friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    public void renameBoard(GroupBoard b, String name, String description, Done done) {
        String clean = name.trim();
        if (clean.isEmpty()) { done.done("Give your board a name"); return; }
        Map<String, Object> up = new HashMap<>();
        up.put("name", clean);
        up.put("description", description == null ? "" : description.trim());
        up.put("updatedAt", FieldValue.serverTimestamp());
        db.collection("sharedBoards").document(b.id).update(up)
                .addOnCompleteListener(t -> done.done(t.isSuccessful() ? null : friendly(t.getException())));
    }

    public void removeMember(GroupBoard b, String member, Done done) {
        Map<String, Object> up = new HashMap<>();
        up.put("members", FieldValue.arrayRemove(member));
        up.put("memberNames." + member, FieldValue.delete());
        up.put("updatedAt", FieldValue.serverTimestamp());
        db.collection("sharedBoards").document(b.id).update(up)
                .addOnCompleteListener(t -> done.done(t.isSuccessful() ? null : friendly(t.getException())));
    }

    /** Members leave; the owner deletes the board for everyone. */
    public void leaveBoard(GroupBoard b, Done done) {
        String me = uid;
        if (me == null) { done.done("Log in first."); return; }
        if (me.equals(b.owner)) { deleteBoard(b.id, b.code, done); return; }
        removeMember(b, me, done);
    }

    private void deleteBoard(String id, String code, Done done) {
        AppExecutors.io(() -> {
            String error = null;
            try { deleteBoardNow(id, code); } catch (Exception e) { error = friendly(e); }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    /** Runs on io. */
    private void deleteBoardNow(String id, String code) throws Exception {
        DocumentReference ref = db.collection("sharedBoards").document(id);
        while (true) {
            QuerySnapshot page = Tasks.await(ref.collection("images").limit(400).get());
            if (page.isEmpty()) break;
            WriteBatch batch = db.batch();
            for (QueryDocumentSnapshot d : page) batch.delete(d.getReference());
            Tasks.await(batch.commit());
        }
        // Daily Game rounds, entries and votes: best effort (hidden entries can't be listed before
        // 6 PM; leftovers are unreachable once the board is gone, since the rules check membership).
        try {
            QuerySnapshot rounds = Tasks.await(ref.collection("rounds").get());
            for (QueryDocumentSnapshot r : rounds) {
                for (String sub : new String[]{"entries", "votes"}) {
                    try {
                        QuerySnapshot docs = Tasks.await(r.getReference().collection(sub).get());
                        for (QueryDocumentSnapshot d : docs) Tasks.await(d.getReference().delete());
                    } catch (Exception ignored) { }
                }
                try { Tasks.await(r.getReference().delete()); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        if (!code.isEmpty()) Tasks.await(db.collection("boardCodes").document(code).delete());
        Tasks.await(ref.delete());
    }

    /** Uploads a compressed copy of the pin's image so every member can see it, then adds the pin. */
    public void addPin(GroupBoard b, Pin pin, Done done) {
        String me = uid;
        if (me == null) { done.done("Log in first."); return; }
        if (b.contains(pin.id)) { done.done(null); return; }
        Pin snapshot = pin.copy();
        AppExecutors.io(() -> {
            String error = null;
            try {
                String local = localImage(snapshot);
                if (local == null) throw new IllegalStateException("Couldn't load the image. Check your connection.");
                byte[] jpeg = ImageStore.compressForCloud(app, local, PHOTO_MAX_SIDE, PHOTO_MAX_BYTES);
                if (jpeg == null) throw new IllegalStateException("Couldn't read the image.");
                String key = snapshot.id.replaceAll("[^A-Za-z0-9_-]", "_");
                DocumentReference ref = db.collection("sharedBoards").document(b.id);
                Map<String, Object> img = new HashMap<>();
                img.put("jpeg", Blob.fromBytes(jpeg));
                Tasks.await(ref.collection("images").document(key).set(img));
                try (FileOutputStream out = new FileOutputStream(imageFile(b.id, key))) { out.write(jpeg); }

                Pin shared = snapshot.copy();
                shared.images.clear();
                shared.uri = "";
                shared.remote = true;
                shared.note = ""; // private notes stay private
                Map<String, Object> entry = new HashMap<>();
                entry.put("json", shared.toJson().toString());
                entry.put("addedBy", me);
                entry.put("addedAt", System.currentTimeMillis());
                Tasks.await(ref.update(FieldPath.of("pins", key), entry, "updatedAt", FieldValue.serverTimestamp()));
            } catch (Exception e) {
                error = e instanceof IllegalStateException ? e.getMessage() : friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    /** A file on this phone with the pin's image, downloading it if needed. Runs on io. */
    @Nullable private String localImage(Pin p) {
        String cover = p.cover();
        if (cover.startsWith("file://") && ImageStore.exists(cover)) return cover;
        String[] urls = {p.fullUrl, cover};
        for (String url : urls) {
            if (url == null || !url.startsWith("http")) continue;
            try { return Uri.fromFile(ImageStore.download(app, url, "share-" + p.id)).toString(); } catch (Exception ignored) { }
        }
        return null;
    }

    public void removePin(GroupBoard b, String pinId, Done done) {
        String key = b.keys.get(pinId);
        if (key == null) { done.done(null); return; }
        DocumentReference ref = db.collection("sharedBoards").document(b.id);
        ref.update(FieldPath.of("pins", key), FieldValue.delete(), "updatedAt", FieldValue.serverTimestamp())
                .addOnCompleteListener(t -> {
                    if (!t.isSuccessful()) { done.done(friendly(t.getException())); return; }
                    ref.collection("images").document(key).delete();
                    //noinspection ResultOfMethodCallIgnored
                    imageFile(b.id, key).delete();
                    done.done(null);
                });
    }

    // ---------- Spark with friends ----------

    public boolean shareSparks() { return prefs.getBoolean("shareSparks", true); }

    public void setShareSparks(boolean on) {
        prefs.edit().putBoolean("shareSparks", on).apply();
        String me = uid;
        if (!on && me != null) sparkDoc(me, String.valueOf(PinRepository.today())).delete();
    }

    private DocumentReference sparkDoc(String who, String day) {
        return db.collection("sparkSaves").document(who).collection("days").document(day);
    }

    private void publishSpark(Pin p) {
        String me = uid;
        FirebaseUser u = AuthManager.get(app).current();
        if (me == null || u == null || !shareSparks()) return;
        Pin shared = p.copy();
        shared.note = "";
        shared.images.clear();
        String url = p.fullUrl.startsWith("http") ? p.fullUrl : null;
        if (url == null) for (String img : p.images) if (img.startsWith("http")) { url = img; break; }
        if (url == null && p.uri.startsWith("http")) url = p.uri;
        if (url == null) return; // only web images can be shown to friends without uploading
        shared.images.add(url);
        shared.uri = url;
        try {
            Map<String, Object> entry = new HashMap<>();
            entry.put("json", shared.toJson().toString());
            entry.put("at", System.currentTimeMillis());
            Map<String, Object> pins = new HashMap<>();
            pins.put(p.id.replaceAll("[^A-Za-z0-9_-]", "_"), entry);
            Map<String, Object> doc = new HashMap<>();
            doc.put("name", nameOf(u));
            doc.put("photo", photoOf(u));
            doc.put("pins", pins);
            sparkDoc(me, String.valueOf(PinRepository.today())).set(doc, SetOptions.merge());
        } catch (Exception ignored) { }
    }

    /** Today's spark picks from friends who shared some. */
    public void friendSparks(java.util.function.Consumer<List<FriendSpark>> result) {
        List<Friend> list = friends.getValue();
        if (uid == null || list == null || list.isEmpty()) { result.accept(new ArrayList<>()); return; }
        String day = String.valueOf(PinRepository.today());
        ArrayList<Friend> copy = new ArrayList<>(list);
        AppExecutors.io(() -> {
            ArrayList<FriendSpark> out = new ArrayList<>();
            for (Friend f : copy) {
                try {
                    DocumentSnapshot d = Tasks.await(sparkDoc(f.uid, day).get());
                    Object pins = d.get("pins");
                    if (!(pins instanceof Map) || ((Map<?, ?>) pins).isEmpty()) continue;
                    FriendSpark fs = new FriendSpark();
                    fs.friend = f;
                    for (Object v : ((Map<?, ?>) pins).values()) {
                        if (!(v instanceof Map)) continue;
                        Pin p = Pin.fromJson(new JSONObject(String.valueOf(((Map<?, ?>) v).get("json"))));
                        if (p != null) fs.pins.add(p);
                    }
                    if (!fs.pins.isEmpty()) out.add(fs);
                } catch (Exception ignored) { }
            }
            AppExecutors.main(() -> result.accept(out));
        });
    }

    // ---------- Delete account ----------

    /** Removes friends links, group boards (leaving or deleting), spark picks, profile and code. */
    private void deleteAll(String id, Done done) {
        if (db == null) { done.done(null); return; }
        String code = prefs.getString("code_" + id, "");
        AppExecutors.io(() -> {
            String error = null;
            try {
                QuerySnapshot fr = Tasks.await(profile(id).collection("friends").get());
                for (QueryDocumentSnapshot d : fr) {
                    WriteBatch b = db.batch();
                    b.delete(profile(d.getId()).collection("friends").document(id));
                    b.delete(d.getReference());
                    Tasks.await(b.commit());
                }
                QuerySnapshot owned = Tasks.await(db.collection("sharedBoards").whereArrayContains("members", id).get());
                for (QueryDocumentSnapshot d : owned) {
                    if (id.equals(d.getString("owner"))) deleteBoardNow(d.getId(), str(d.getString("code"), ""));
                    else {
                        Map<String, Object> up = new HashMap<>();
                        up.put("members", FieldValue.arrayRemove(id));
                        up.put("memberNames." + id, FieldValue.delete());
                        Tasks.await(d.getReference().update(up));
                    }
                }
                QuerySnapshot days = Tasks.await(db.collection("sparkSaves").document(id).collection("days").get());
                for (QueryDocumentSnapshot d : days) Tasks.await(d.getReference().delete());
                DocumentSnapshot p = Tasks.await(profile(id).get());
                String c = str(p.getString("code"), code);
                if (!c.isEmpty()) Tasks.await(db.collection("codes").document(c).delete());
                Tasks.await(profile(id).delete());
                prefs.edit().remove("code_" + id).apply();
            } catch (Exception e) {
                error = friendly(e);
            }
            final String err = error;
            AppExecutors.main(() -> done.done(err));
        });
    }

    // ---------- Helpers ----------

    private static String str(@Nullable String s, String fallback) { return s == null || s.isEmpty() ? fallback : s; }

    static String friendly(@Nullable Exception e) {
        String m = e == null || e.getMessage() == null ? "" : e.getMessage();
        if (m.contains("PERMISSION_DENIED")) return "Not allowed. Make sure the latest firestore.rules are published.";
        if (m.contains("NOT_FOUND")) return "That doesn't exist anymore.";
        if (m.contains("UNAVAILABLE") || m.contains("offline")) return "You're offline. Try again when connected.";
        return m.isEmpty() ? "Something went wrong. Try again." : m;
    }
}
