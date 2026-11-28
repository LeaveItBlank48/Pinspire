# Pinspire 2.0

A visual discovery app for Android (Java). It has the familiar Pinterest loop (discover, save, organize) with its own **color-first** twist: every idea has a *Color DNA*, every board has a *mood*, and any board can become a shareable **moodboard collage**.

## What makes Pinspire different

| | Pinterest | Savee | **Pinspire** |
|---|---|---|---|
| Core idea | Algorithmic feed + boards | Minimal bookmarking for designers | **Inspiration → moods** |
| Color | — | — | **Color DNA** on every pin, browse & filter by color, tap a swatch to copy its hex or find ideas in that shade |
| Boards | Grid of pins | Grid of saves | **Board mood strip** (blended palette) + **Moodboard Studio**: free-form collage you can drag, pinch, rotate, recolor, then save or share as an image |
| Habit | Notifications | — | **Daily Spark**: one shared creative theme per day, with a streak for saving an idea from it |

## Features

**Discover**
- Masonry grid with real image proportions, infinite scroll, pull-to-refresh
- For you (learns locally from what you open/save/hide), Explore, 10 categories
- Color filter row on every feed
- Daily Spark card at the top of Discover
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

**Account** (optional login, powered by Firebase Authentication)
- *Account* tab in the bottom bar, reachable from every screen
- Create an account with email + password (optional name), log in, *Forgot password?* reset emails
- Email verification with *Resend email*
- **Continue with Google** (one-tap via Android Credential Manager)
- Signed-in view with profile photo or initial, name, email, and *Log out*
- Login is optional: everything works without an account, and boards/pins stay on the device either way

## Image sources
- **Pixabay** (recommended) — add your key to `local.properties` (see `PIXABAY_SETUP.md`). Responses are cached for 24 hours as Pixabay requires.
- **Specific searches: Openverse + Flickr.** Pixabay is a stock library, so niche searches (K-pop, people, fandoms, events) find little there. When a text search returns fewer than 60 Pixabay hits, Pinspire shows results from these first, mixed together, and keeps scrolling through them:
  - **Openverse** (automatic, no key): openly licensed images from Flickr, Wikimedia and more. Anonymous use is rate limited and capped at about 240 results per search.
  - **Flickr** (optional, free key): add `flickrApiKey=YOUR_KEY` to `local.properties` (get a non-commercial key at https://www.flickr.com/services/apps/create/). Every Flickr pin shows the photographer and license and links back to its Flickr page. Many Flickr photos are *All rights reserved*, so check the license before reusing an image.
  - Neither has a color filter, so color-filtered searches stay Pixabay-only.
- **No key? It still works.** Without a key, Pinspire uses **Wikimedia Commons** (free, no key). Results there are more varied/archival. Every image shows creator and license; check them before reusing an image.

Saved images are downloaded into private app storage, so boards keep working offline and after remote URLs expire.

## Accounts (Firebase)
Login uses **Firebase Authentication** (email/password and Google). The app reads its Firebase config from `app/google-services.json`, which is **gitignored** (each developer downloads their own from the Firebase console).

- **No config file? It still builds.** The Google services plugin is only applied when `app/google-services.json` exists. Without it, the app runs normally and the Account tab says sign-in isn't set up.
- **Continue with Google** only appears when the config includes Google sign-in (enable Google in Firebase and add your SHA-1 *before* downloading the file).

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
2. Optional: add `pixabayApiKey=YOUR_KEY` (see `PIXABAY_SETUP.md`) and `flickrApiKey=YOUR_KEY` to `local.properties`.
3. Optional: put your `google-services.json` in `app/` to enable login (see `FIREBASE_SETUP.md`).
4. Pick your phone or an emulator and press **Run**, or `gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.

**Installing on a phone over USB:** turn on *Developer options → USB debugging*, plug the phone in, tap **Allow** on the phone's prompt, then press **Run** in Android Studio (or `adb install -r app/build/outputs/apk/debug/app-debug.apk`). Installing over an existing copy keeps its data.

**Kept out of git:** `local.properties` (Pixabay and Flickr keys) and `app/google-services.json` (Firebase config) are both in `.gitignore`.

Minimum Android 7.0 (API 24).

## Code map
```
app/src/main/java/com/example/pinspire/
  MainActivity.java          tabs, back stack, navigation, snackbars
  data/                      Pin, Board, PinRepository (storage), PixabayClient, CommonsClient, OpenverseClient, FlickrClient,
                             ImageStore (files, gallery, share), Palettes (Color DNA), Discovery (categories, sparks),
                             AuthManager (Firebase Auth: email/password, Google, sign-out)
  ui/                        Discover / Search / PinDetail / Boards / BoardDetail / Create / Studio / Account screens,
                             SaveSheet, PinActions, Dialogs, ColorRow
  ui/feed/                   FeedViewModel (paging), FeedController (grid wiring), adapters
  ui/widget/                 RatioImageView, MoodCanvasView (studio canvas), AbstractArtDrawable
```

## Limitations
- Accounts don't sync data yet: boards and pins live on the device (back up before uninstalling). Cloud sync (e.g. Firestore) is a planned next step.
- Google sign-in is set up for the debug signing key; a release build needs its own SHA-1/SHA-256 added in Firebase.
- A Pixabay key in an APK can be extracted; a public release should proxy API calls through a server.
- Personalization is a simple on-device heuristic, not machine learning.

---
This product uses the Flickr API but is not endorsed or certified by SmugMug, Inc.
