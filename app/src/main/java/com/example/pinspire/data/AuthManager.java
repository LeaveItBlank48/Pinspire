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
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.FirebaseAuthInvalidUserException;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.FirebaseAuthWeakPasswordException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;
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

    public void signInWithGoogle(Activity activity, Result r) {
        if (auth == null) { r.done(notConfigured()); return; }
        String clientId = webClientId();
        if (clientId == null) { r.done("Google sign-in isn't enabled in Firebase yet."); return; }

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
                            r.done("Google didn't return an account.");
                            return;
                        }
                        String idToken = GoogleIdTokenCredential.createFrom(c.getData()).getIdToken();
                        finish(auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)), r);
                    }

                    @Override public void onError(@NonNull GetCredentialException e) {
                        if (e instanceof GetCredentialCancellationException) r.done(""); // user backed out: stop quietly
                        else if (e instanceof NoCredentialException) r.done("No Google account found on this phone.");
                        else r.done("Google sign-in failed. " + (e.getMessage() == null ? "" : e.getMessage()));
                    }
                });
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
