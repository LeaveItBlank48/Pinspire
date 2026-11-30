# Pinspire — Firebase setup (for login)

Pinspire runs without this. Login stays off until it's set up, and the Account tab says so. Follow these steps to turn on **email/password** and **Continue with Google**.

## 1. Create the project and register the app
1. Go to https://console.firebase.google.com and create a project (the free **Spark** plan is enough).
2. Add an **Android** app with package name **`com.jawshiwu.pinspire`**. It must match `applicationId` in `app/build.gradle`.
3. Skip the "Add Firebase SDK" step. The project already includes the Google services plugin and Firebase Auth.

## 2. Turn on sign-in methods
1. Left menu: **Security → Authentication** (or search "Authentication"). Click **Get started** if shown.
2. **Sign-in method** tab:
   - **Email/Password** → Enable → Save
   - **Google** → Enable, choose a project support email → Save

## 3. Add your signing fingerprints (needed for Google sign-in)
Get them from your debug keystore:

```powershell
& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android -keypass android
```

Then go to **⚙ Project settings → General → Your apps → Pinspire → Add fingerprint** and add:
- **SHA-1** (required for Google sign-in)
- **SHA-256** (optional; used by App Check and app links)

Firebase works out the type from the fingerprint's length. Each PC has its own debug keystore, and a release build has its own key too. Add the fingerprints for each one.

## 4. Download the config file (do this last)
1. On the same **Your apps** card, download **google-services.json**.
2. Put it in the **`app/`** folder (next to `app/build.gradle`).
3. Rebuild and install.

Download it **after** steps 2–3. The file only includes the Google sign-in client (`oauth_client` with `client_type: 3`) if Google was enabled first. A file with `"oauth_client": []` means Google sign-in isn't set up yet. In that case Pinspire hides the *Continue with Google* button.

`app/google-services.json` is in `.gitignore`, so it isn't committed.

## 5. Create the Firestore database (for cloud sync)
1. Left menu: **Databases & Storage → Firestore Database → Create database**.
2. Keep **Standard edition**, pick a location near you, choose **Start in production mode**, then **Create**.
3. Open the **Rules** tab, paste the contents of [`firestore.rules`](firestore.rules), and click **Publish**. These rules keep each user's library private, let group board members share boards, and let friends see each other's spark picks.

**Whenever `firestore.rules` changes in the repo, paste it into the Rules tab and publish again.** Features that need newer rules show "Not allowed. Make sure the latest firestore.rules are published."

No extra config file is needed: the app uses the same `google-services.json`. Cloud sync works on the free **Spark** plan (photos are stored compressed in Firestore, not Cloud Storage).

## Troubleshooting
- **Account tab says sign-in isn't set up:** `app/google-services.json` was missing when the app was built.
- **Build error "No matching client found for package name":** the package in `google-services.json` doesn't match `applicationId`.
- **Google sign-in fails:** check that the SHA-1 for the key that signed the APK is added in Firebase. Changes can take a few minutes to take effect.
- **See who signed up:** Firebase console → **Security → Authentication → Users**.
- **Settings shows "Sync paused: the Firestore database hasn't been created yet":** do step 5.
- **"Sync paused: the database rules don't allow access":** publish the rules from `firestore.rules`.
- **See synced data:** Firebase console → **Firestore Database → Data → users**.
