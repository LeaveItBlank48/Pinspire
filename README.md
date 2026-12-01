# Pinspire 2.0

A visual discovery app for Android (Java). It has the familiar Pinterest loop (discover, save, organize) with its own **color-first** twist: every idea has a *Color DNA*, every board has a *mood*, and any board can become a shareable **moodboard collage**.

## What makes Pinspire different

| | Pinterest | Savee | **Pinspire** |
|---|---|---|---|
| Core idea | Algorithmic feed + boards | Minimal bookmarking for designers | **Inspiration → moods** |
| Color | — | — | **Color DNA** on every pin, browse & filter by color, tap a swatch to copy its hex or find ideas in that shade |
| Boards | Grid of pins | Grid of saves | **Board mood strip** (blended palette) + **Moodboard Studio**: free-form collage you can drag, pinch, rotate, recolor, then save or share as an image |
| Habit | Notifications | — | **Daily Spark**: one shared creative theme per day, with a streak for saving an idea from it |
| Camera | Lens (find similar objects) | — | **Color Lens**: point the camera at anything and get its live palette, then find ideas in those colors |
| Sound | — | — | **Sound Lens**: let it hear a song and it describes the mood and a matching color palette |

## Features

**Discover**
- Masonry grid with real image proportions, infinite scroll, pull-to-refresh
- For you (learns locally from what you open/save/hide), Explore, 10 categories
- Color filter row on every feed
- Daily Spark card at the top of Discover, with an optional **daily reminder notification** (offered after your first spark save; on/off and time in Settings; skipped on days you've already sparked)
- Your own pins lead the For you feed
- Tap **pinspire.** (or Discover again when already at the top) for a fresh home feed

**Pins**
- Swipeable multi-image gallery, high-res image on the detail page
- Save to any board (bottom sheet; tap a checked board to remove), or long-press *Save* for one-tap save to your last board
- Share (image + link), download to *Pictures/Pinspire*
- Tags (tap to search), creator + license attribution, link to the original
- Color DNA swatches
- **Private notes** on saved pins
- *More like this* related grid
- *Not interested* removes it and tunes your For you feed

**Friends & group boards** (needs an account)
- **Friends:** everyone gets a friend code like `PIN-7K3Q9X`; entering someone's code makes you friends (Account → Friends). No one can look you up by email
- **Group boards:** Saved → **+** → *New group board*, then share its invite code; others join with *Join group board*. Every member can add or remove pins; only the owner can rename, remove members or delete it. Pins are stored as compressed images so everyone sees them
- **Daily Game** (on every group board): one theme a day, like Wordle for images. Members search for the image that fits the theme best and submit it; picks stay hidden until **6 PM**, then everyone votes for the closest match until **midnight** (one vote each, never your own; picks are anonymous while voting). The round's winner gets a crown and the group has a **leaderboard** (3 points per win, 1 per vote received, plus win streaks). The board's clock is set when it's created, so everyone plays the same day; deadlines are enforced by Firestore rules using the server's time
- **Spark with friends:** ideas you save from the Daily Spark are visible to your friends that day ("✦ 2 friends sparked today" on Discover). Turn it off in Settings

**Color Lens** (camera icon on Discover)
- Live camera palette: the 5 main colors inside the frame update as you move
- *Capture* freezes the photo and palette; tap a color to find ideas in that shade, long-press to copy its hex code
- Frames are analyzed on the phone and never saved or uploaded; camera permission is asked the first time

**Sound Lens** (mic icon on Discover)
- Listens for 8 seconds, then shows the sound's mood (e.g. *Dreamy · calm · soft · hopeful*), tempo, key and a 5-color palette
- Tap a color for ideas in that shade, long-press to copy it, or *Find ideas with this mood*
- All on the phone: tempo (onset autocorrelation), loudness, brightness (spectral centroid) and major/minor key (chroma vs key profiles) map to energy and positivity, which pick the mood and colors. No song recognition, no network, nothing recorded or uploaded

**Search**
- Recent searches, browse by color, idea chips, today's spark
- Results with a color filter

**Saved**
- Board covers (3-image collage) with mood strips; *Your creations* pseudo-board
- Board page: mood (tap for hex codes), Moodboard Studio, More ideas (based on the board's top tags), edit name/description, delete
- Remove (with Undo) or move pins between boards

**Create**
- Up to 10 photos per pin via the system photo picker; photos are copied into app storage so they survive the originals being moved/deleted
- Title, description, tags, topic, save straight to a board
- Edit / delete your own pins

**Account & settings** (optional login, powered by Firebase)
- *Account* tab in the bottom bar, reachable from every screen
- Create an account with email + password (optional name), log in, *Forgot password?* reset emails
- Email verification with *Resend email*
- **Continue with Google** (one-tap via Android Credential Manager)
- Signed-in view with profile photo or initial, name, email, and *Log out*
- Login is optional: everything works without an account
- **Cloud sync:** while logged in, boards, saved pins, notes and pins you created back up to your account and sync to every phone you log in on
- **Settings** (gear on the Account tab): edit profile, change password, cloud sync status / *Sync now*, log out, **delete account**, theme (system / light / dark), clear search history, reset recommendations, clear image cache, version and image sources

## Image sources
- **Pixabay** (recommended) — add your key to `local.properties` (see `PIXABAY_SETUP.md`). Responses are cached for 24 hours as Pixabay requires.
- **Openverse** (automatic, no key) — for specific searches (K-pop, people, fandoms, events) where Pixabay's stock library has little or nothing. When a text search returns fewer than 60 Pixabay hits, Openverse's openly licensed images (Flickr, Wikimedia and more) are shown first, and scrolling continues with more Openverse results. Openverse has no color filter, so color-filtered searches stay Pixabay-only. Anonymous use is rate limited and capped at about 240 results per search.
- **No key? It still works.** Without a key, Pinspire uses **Wikimedia Commons** (free, no key). Results there are more varied/archival. Every image shows creator and license; check them before reusing an image.

Saved images are downloaded into private app storage, so boards keep working offline and after remote URLs expire.

## Accounts (Firebase)
Login uses **Firebase Authentication** (email/password and Google). The app reads its Firebase config from `app/google-services.json`, which is **gitignored** (each developer downloads their own from the Firebase console).

- **No config file? It still builds.** The Google services plugin is only applied when `app/google-services.json` exists. Without it, the app runs normally and the Account tab says sign-in isn't set up.
- **Continue with Google** only appears when the config includes Google sign-in (enable Google in Firebase and add your SHA-1 *before* downloading the file).

**Cloud sync (Firestore).** `users/{uid}` stores the library as JSON (the same format as on the phone); `users/{uid}/images/{key}` stores pins you created as compressed JPEGs (max 1080px, under 750 KB), so it works on the free Spark plan without Cloud Storage. Saved web images aren't uploaded: other phones re-download them from their source (Pixabay pins are looked up again by id, since their URLs expire).
- **Each account has its own library.** Logging out backs your boards up to your account and then clears them from the phone, so the next account sees only its own boards (if you're offline, Pinspire asks before logging out without a final backup). Logging in downloads that account's boards; anything you saved while logged out is added to the account you log into.
- While logged in, the newest change wins: edits push automatically, and edits made on another phone update this one.
- **Delete account** removes the synced data from Firestore before deleting the login, and can also erase the phone's boards.
- Access is limited by [`firestore.rules`](firestore.rules): your library is yours only; group boards are visible to their members; spark picks to your friends; profiles show only name, photo and friend code.

**Social data (Firestore).** `profiles/{uid}` (+ `friends/`), `codes/{CODE}`, `sharedBoards/{id}` (+ `images/`, and `rounds/{day}` with `entries/` and `votes/` for the Daily Game), `boardCodes/{CODE}`, `sparkSaves/{uid}/days/{day}`. Deleting your account removes your profile, code, friend links and spark picks, deletes group boards you own and leaves the others.

Step-by-step setup: see [`FIREBASE_SETUP.md`](FIREBASE_SETUP.md).

## Stability changes in 2.0
- Rebuilt on RecyclerView + Fragments + ViewModel (AndroidX/Material 3); views are recycled instead of rebuilding the whole screen on every change
- Images loaded by Glide, downsampled to view size off the main thread (no more full-size decodes on the UI thread / out-of-memory crashes with camera photos)
- Feed and scroll position survive opening a pin, going back, and rotating the screen
- Stale network results are discarded when you switch feeds; errors show a message with *Try again* instead of failing silently; offline falls back to cached pages
- Corrupted saved data is **backed up, not wiped** (1.x silently reset everything)
- Edge-to-edge layout with proper system-bar and keyboard insets (targetSdk 35), light & dark theme
- Saved Pixabay/Commons pins removed from every board are cleaned up (with their files) on the next launch

## Package name
The app ID is **`com.jawshiwu.pinspire`** (it must match the Android app registered in Firebase and the `package_name` in `google-services.json`). The Java source still lives under `com.example.pinspire` (that's only the code namespace and doesn't affect installs or Firebase).

Earlier builds used `com.example.pinspire`. Android treats a different app ID as a separate app, so the new build installs **alongside** an old one instead of replacing it, and boards saved in the old app don't carry over. Uninstall the old `com.example.pinspire` once you no longer need its data. Future updates install over `com.jawshiwu.pinspire` and keep your data, as long as they're signed with the same key.

## Build & run
1. Open the project folder in Android Studio and let Gradle sync (needs Android SDK 35; dependencies download from Google/Maven Central).
2. Optional: add `pixabayApiKey=YOUR_KEY` to `local.properties` (see `PIXABAY_SETUP.md`).
3. Optional: put your `google-services.json` in `app/` to enable login (see `FIREBASE_SETUP.md`).
4. Pick your phone or an emulator and press **Run**, or `gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.

**Installing on a phone over USB:** turn on *Developer options → USB debugging*, plug the phone in, tap **Allow** on the phone's prompt, then press **Run** in Android Studio (or `adb install -r app/build/outputs/apk/debug/app-debug.apk`). Installing over an existing copy keeps its data.

**Kept out of git:** `local.properties` (Pixabay key) and `app/google-services.json` (Firebase config) are both in `.gitignore`.

Minimum Android 7.0 (API 24).

## Code map
```
app/src/main/java/com/example/pinspire/
  MainActivity.java          tabs, back stack, navigation, snackbars
  data/                      Pin, Board, PinRepository (storage), PixabayClient, CommonsClient, OpenverseClient,
                             ImageStore (files, gallery, share), Palettes (Color DNA), SoundAnalyzer (audio mood), Discovery (categories, sparks),
                             AuthManager (Firebase Auth: sign-in, profile, password, delete account),
                             CloudSync (Firestore backup/sync), Social (friends, group boards, spark picks),
                             SparkReminder (daily notification), DailyGame (group theme game), AppSettings (theme, caches)
  ui/                        Discover / Search / PinDetail / Boards / BoardDetail / GroupBoard / Create / Studio / Account /
                             Settings / Friends / FriendSparks / DailyGame screens,
                             ColorLens (CameraX live palette), SoundLens (mic mood + palette), SaveSheet, PinActions, Dialogs, ColorRow
  ui/feed/                   FeedViewModel (paging), FeedController (grid wiring), adapters
  ui/widget/                 RatioImageView, MoodCanvasView (studio canvas), AbstractArtDrawable
```

## Limitations
- Sync is "newest change wins" after the first merge: editing the same library on two phones at the same moment can drop one of the edits. Search history and recommendations stay on each phone.
- Deleting your account also clears its boards from the phone.
- Google sign-in is set up for the debug signing key; a release build needs its own SHA-1/SHA-256 added in Firebase.
- A Pixabay key in an APK can be extracted; a public release should proxy API calls through a server.
- Personalization is a simple on-device heuristic, not machine learning.
