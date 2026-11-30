package com.example.pinspire.data;

import android.app.Activity;
import android.content.Context;
import android.os.CancellationSignal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.credentials.ClearCredentialStateRequest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.ClearCredentialException;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.NoCredentialException;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.android.gms.tasks.Task;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseNetworkException;
import com.google.firebase.FirebaseTooManyRequestsException;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.FirebaseAuthInvalidUserException;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.FirebaseAuthWeakPasswordException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;
import com.google.firebase.auth.UserInfo;
import com.google.firebase.auth.UserProfileChangeRequest;

/**
 * Accounts via Firebase Auth. Login is optional: boards and pins still live on the device.
 * If app/google-services.json was missing at build time, Firebase isn't initialized and
 * {@link #isConfigured()} is false, so the UI can say so instead of crashing.
 */
public final class AuthManager {
    public interface Result {
        /** null = success, "" = cancelled by the user (show nothing), otherwise a message to show. */
        void done(@Nullable String error);
    }

    private static AuthManager instance;

    private final Context app;
    @Nullable private final FirebaseAuth auth;
    private final MutableLiveData<FirebaseUser> user = new MutableLiveData<>(null);

    public static synchronized AuthManager get(Context c) {
        if (instance == null) instance = new AuthManager(c.getApplicationContext());
        return instance;
    }

    private AuthManager(Context app) {
        this.app = app;
        auth = FirebaseApp.getApps(app).isEmpty() ? null : FirebaseAuth.getInstance();
        if (auth != null) {
            user.setValue(auth.getCurrentUser());
            auth.addAuthStateListener(a -> user.setValue(a.getCurrentUser()));
        }
    }

    public boolean isConfigured() { return auth != null; }

    /** Google sign-in also needs the web client ID, which google-services.json only has once Google is enabled. */
    public boolean googleAvailable() { return auth != null && webClientId() != null; }

    public LiveData<FirebaseUser> user() { return user; }

    @Nullable public FirebaseUser current() { return auth == null ? null : auth.getCurrentUser(); }

    // ---------- Email + password ----------

    public void signIn(String email, String password, Result r) {
        if (auth == null) { r.done(notConfigured()); return; }
        finish(auth.signInWithEmailAndPassword(email.trim(), password), r);
    }

    public void signUp(String name, String email, String password, Result r) {
        if (auth == null) { r.done(notConfigured()); return; }
        auth.createUserWithEmailAndPassword(email.trim(), password).addOnCompleteListener(t -> {
            if (!t.isSuccessful()) { r.done(message(t.getException())); return; }
            FirebaseUser u = t.getResult().getUser();
            if (u == null) { r.done(null); return; }
            u.sendEmailVerification();
            String n = name.trim();
            if (n.isEmpty()) { r.done(null); return; }
            u.updateProfile(new UserProfileChangeRequest.Builder().setDisplayName(n).build())
                    .addOnCompleteListener(p -> {
                        user.setValue(auth.getCurrentUser()); // refresh so the new name shows
                        r.done(null);
                    });
        });
    }

    public void sendPasswordReset(String email, Result r) {
        if (auth == null) { r.done(notConfigured()); return; }
        finish(auth.sendPasswordResetEmail(email.trim()), r);
    }

    public void resendVerification(Result r) {
        FirebaseUser u = current();
        if (u == null) { r.done("You're not signed in."); return; }
        finish(u.sendEmailVerification(), r);
    }

    /** Re-reads the account from Firebase (e.g. after the user taps the verification link). */
    public void reload() {
        FirebaseUser u = current();
        if (u != null && auth != null) u.reload().addOnCompleteListener(t -> user.setValue(auth.getCurrentUser()));
    }

    // ---------- Google ----------

    private interface TokenResult { void done(@Nullable String idToken, @Nullable String error); }

    public void signInWithGoogle(Activity activity, Result r) {
        if (auth == null) { r.done(notConfigured()); return; }
        googleIdToken(activity, (token, err) -> {
            if (token == null) { r.done(err); return; }
            finish(auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)), r);
        });
    }

    /** Shows Google's account picker and returns an ID token ("" error = the user backed out). */
    private void googleIdToken(Activity activity, TokenResult r) {
        String clientId = webClientId();
        if (clientId == null) { r.done(null, "Google sign-in isn't enabled in Firebase yet."); return; }
        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(new GetSignInWithGoogleOption.Builder(clientId).build())
                .build();
        CredentialManager.create(activity).getCredentialAsync(activity, request, new CancellationSignal(),
                ContextCompat.getMainExecutor(activity),
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override public void onResult(GetCredentialResponse response) {
                        Credential c = response.getCredential();
                        if (!(c instanceof CustomCredential)
                                || !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(c.getType())) {
                            r.done(null, "Google didn't return an account.");
                            return;
                        }
                        r.done(GoogleIdTokenCredential.createFrom(c.getData()).getIdToken(), null);
                    }

                    @Override public void onError(@NonNull GetCredentialException e) {
                        String msg = e.getMessage() == null ? "" : e.getMessage();
                        // Google reports a rejected setup (unregistered package/SHA-1) as a "cancel" with code 16.
                        if (msg.contains("[16]")) r.done(null, "Google sign-in couldn't finish. The app's package name and SHA-1 fingerprint may not be registered in Firebase yet.");
                        else if (e instanceof GetCredentialCancellationException) r.done(null, ""); // user backed out: stop quietly
                        else if (e instanceof NoCredentialException) r.done(null, "No Google account found on this phone.");
                        else r.done(null, "Google sign-in failed. " + (e.getMessage() == null ? "" : e.getMessage()));
                    }
                });
    }

    // ---------- Account management ----------

    public boolean usesPassword() { return hasProvider("password"); }

    public boolean usesGoogle() { return hasProvider("google.com"); }

    private boolean hasProvider(String id) {
        FirebaseUser u = current();
        if (u == null) return false;
        for (UserInfo info : u.getProviderData()) if (id.equals(info.getProviderId())) return true;
        return false;
    }

    public void updateName(String name, Result r) {
        FirebaseUser u = current();
        if (u == null) { r.done("You're not signed in."); return; }
        u.updateProfile(new UserProfileChangeRequest.Builder().setDisplayName(name.trim()).build())
                .addOnCompleteListener(t -> {
                    if (auth != null) user.setValue(auth.getCurrentUser());
                    r.done(t.isSuccessful() ? null : message(t.getException()));
                });
    }

    /** Password accounts: confirms the current password, then sets the new one. */
    public void changePassword(String current, String next, Result r) {
        FirebaseUser u = current();
        if (u == null || u.getEmail() == null) { r.done("You're not signed in."); return; }
        u.reauthenticate(EmailAuthProvider.getCredential(u.getEmail(), current)).addOnCompleteListener(t -> {
            if (!t.isSuccessful()) { r.done(reauthMessage(t.getException())); return; }
            finish(u.updatePassword(next), r);
        });
    }

    /** Runs before the Firebase account is removed (e.g. to delete the user's cloud data). */
    public interface BeforeDelete { void run(FirebaseUser user, Result next); }

    private final java.util.ArrayList<BeforeDelete> beforeDelete = new java.util.ArrayList<>();

    /** Adds a cleanup step; steps run in order before the account is removed. */
    public void addBeforeDelete(BeforeDelete hook) { beforeDelete.add(hook); }

    /**
     * Permanently deletes the signed-in account. Firebase requires a fresh sign-in first: password
     * accounts pass their password; Google accounts are asked to pick their Google account again.
     */
    public void deleteAccount(Activity activity, @Nullable String password, Result r) {
        FirebaseUser u = current();
        if (u == null) { r.done("You're not signed in."); return; }
        if (usesPassword() && u.getEmail() != null) {
            if (password == null || password.isEmpty()) { r.done("Enter your password to confirm."); return; }
            u.reauthenticate(EmailAuthProvider.getCredential(u.getEmail(), password))
                    .addOnCompleteListener(t -> {
                        if (t.isSuccessful()) removeAccount(u, r);
                        else r.done(reauthMessage(t.getException()));
                    });
        } else if (usesGoogle()) {
            googleIdToken(activity, (token, err) -> {
                if (token == null) { r.done(err); return; }
                u.reauthenticate(GoogleAuthProvider.getCredential(token, null)).addOnCompleteListener(t -> {
                    if (t.isSuccessful()) removeAccount(u, r);
                    else r.done("That Google account doesn't match the one you're signed in with.");
                });
            });
        } else {
            removeAccount(u, r);
        }
    }

    private void removeAccount(FirebaseUser u, Result r) {
        Runnable delete = () -> u.delete().addOnCompleteListener(t -> {
            if (!t.isSuccessful()) { r.done(message(t.getException())); return; }
            signOut();
            r.done(null);
        });
        runCleanup(u, 0, r, delete);
    }

    private void runCleanup(FirebaseUser u, int i, Result r, Runnable then) {
        if (i >= beforeDelete.size()) { then.run(); return; }
        beforeDelete.get(i).run(u, err -> {
            if (err != null && !err.isEmpty()) r.done("Couldn't delete your saved data: " + err);
            else runCleanup(u, i + 1, r, then);
        });
    }

    private static String reauthMessage(@Nullable Exception e) {
        if (e instanceof FirebaseAuthInvalidCredentialsException) return "That password isn't right.";
        return message(e);
    }

    // ---------- Sign out ----------

    public void signOut() {
        if (auth == null) return;
        auth.signOut();
        // Forget the chosen Google account so the picker shows again next time.
        CredentialManager.create(app).clearCredentialStateAsync(new ClearCredentialStateRequest(),
                new CancellationSignal(), ContextCompat.getMainExecutor(app),
                new CredentialManagerCallback<Void, ClearCredentialException>() {
                    @Override public void onResult(Void v) { }
                    @Override public void onError(@NonNull ClearCredentialException e) { }
                });
    }

    // ---------- Helpers ----------

    /** Generated into resources by the google-services plugin; looked up by name so builds work without it. */
    @Nullable private String webClientId() {
        int id = app.getResources().getIdentifier("default_web_client_id", "string", app.getPackageName());
        if (id == 0) return null;
        String s = app.getString(id);
        return s.isEmpty() ? null : s;
    }

    private static void finish(Task<?> task, Result r) {
        task.addOnCompleteListener(t -> r.done(t.isSuccessful() ? null : message(t.getException())));
    }

    private static String notConfigured() { return "Sign-in isn't set up in this build yet."; }

    /** Friendly text for Firebase errors. */
    static String message(@Nullable Exception e) {
        if (e instanceof FirebaseNetworkException) return "No internet connection. Try again.";
        if (e instanceof FirebaseTooManyRequestsException) return "Too many attempts. Wait a bit and try again.";
        if (e instanceof FirebaseAuthWeakPasswordException) return "Pick a stronger password (at least 6 characters).";
        if (e instanceof FirebaseAuthUserCollisionException) return "An account with this email already exists. Try logging in.";
        if (e instanceof FirebaseAuthInvalidUserException) return "No account matches that email, or it was disabled.";
        if (e instanceof FirebaseAuthInvalidCredentialsException) {
            String code = ((FirebaseAuthInvalidCredentialsException) e).getErrorCode();
            if ("ERROR_INVALID_EMAIL".equals(code)) return "That email address doesn't look right.";
            return "Wrong email or password.";
        }
        return e == null || e.getMessage() == null ? "Something went wrong. Try again." : e.getMessage();
    }
}
