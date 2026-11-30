package com.example.pinspire.ui;

import android.os.Bundle;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.bumptech.glide.Glide;
import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.AuthManager;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.UserInfo;

/** Optional account: log in, create an account, reset a password, or log out. */
public class AccountFragment extends Fragment {
    private static final String STATE_SIGN_UP = "signUp";

    private AuthManager auth;
    private boolean signUp;
    private boolean busy;

    private View progress, signedOut, signedIn, nameLayout, forgot, googleGroup, verifyCard;
    private TextView title, subtitle, error, displayName, accountEmail, avatarInitial;
    private TextView submit, switchMode;
    private TextInputLayout emailLayout, passwordLayout;
    private EditText name, email, password;

    private static final String ARG_TAB = "tab";

    /** The Account tab in the bottom bar (no back button). */
    public static AccountFragment asTab() {
        AccountFragment f = new AccountFragment();
        Bundle b = new Bundle();
        b.putBoolean(ARG_TAB, true);
        f.setArguments(b);
        return f;
    }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        return inflater.inflate(R.layout.fragment_account, container, false);
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        auth = AuthManager.get(requireContext());
        signUp = state != null && state.getBoolean(STATE_SIGN_UP);

        progress = v.findViewById(R.id.progress);
        signedOut = v.findViewById(R.id.signed_out);
        signedIn = v.findViewById(R.id.signed_in);
        nameLayout = v.findViewById(R.id.name_layout);
        forgot = v.findViewById(R.id.forgot);
        googleGroup = v.findViewById(R.id.google_group);
        verifyCard = v.findViewById(R.id.verify_card);
        title = v.findViewById(R.id.title);
        subtitle = v.findViewById(R.id.subtitle);
        error = v.findViewById(R.id.error);
        displayName = v.findViewById(R.id.display_name);
        accountEmail = v.findViewById(R.id.account_email);
        avatarInitial = v.findViewById(R.id.avatar_initial);
        submit = v.findViewById(R.id.submit);
        switchMode = v.findViewById(R.id.switch_mode);
        emailLayout = v.findViewById(R.id.email_layout);
        passwordLayout = v.findViewById(R.id.password_layout);
        name = v.findViewById(R.id.name);
        email = v.findViewById(R.id.email);
        password = v.findViewById(R.id.password);

        View back = v.findViewById(R.id.back);
        boolean isTab = getArguments() != null && getArguments().getBoolean(ARG_TAB);
        back.setVisibility(isTab ? View.GONE : View.VISIBLE);
        back.setOnClickListener(x -> ((MainActivity) requireActivity()).goBack());
        v.findViewById(R.id.settings).setOnClickListener(x -> ((MainActivity) requireActivity()).openSettings());
        v.findViewById(R.id.friends).setOnClickListener(x -> ((MainActivity) requireActivity()).openFriends());

        boolean configured = auth.isConfigured();
        v.findViewById(R.id.not_configured).setVisibility(configured ? View.GONE : View.VISIBLE);
        googleGroup.setVisibility(auth.googleAvailable() ? View.VISIBLE : View.GONE);

        submit.setOnClickListener(x -> submit());
        password.setOnEditorActionListener((tv, action, e) -> {
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); return true; }
            return false;
        });
        switchMode.setOnClickListener(x -> { signUp = !signUp; clearErrors(); applyMode(); });
        forgot.setOnClickListener(x -> forgotPassword());
        v.findViewById(R.id.google).setOnClickListener(x -> {
            clearErrors();
            setBusy(true);
            auth.signInWithGoogle(requireActivity(), this::onResult);
        });
        v.findViewById(R.id.sign_out).setOnClickListener(x -> {
            auth.signOut();
            MainActivity.notify("Logged out", null, null);
        });
        v.findViewById(R.id.resend).setOnClickListener(x -> {
            setBusy(true);
            auth.resendVerification(err -> {
                setBusy(false);
                MainActivity.notify(err == null ? "Verification email sent" : err, null, null);
            });
        });

        applyMode();
        auth.user().observe(getViewLifecycleOwner(), this::showUser);
    }

    @Override public void onResume() {
        super.onResume();
        auth.reload(); // picks up email verification done in the mail app
    }

    @Override public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(STATE_SIGN_UP, signUp);
    }

    private void applyMode() {
        title.setText(signUp ? "Create your account" : "Log in to Pinspire");
        subtitle.setText(signUp ? "Free. Your boards back up and sync to every phone you log in on." : "Log in to back up and sync your boards across phones.");
        nameLayout.setVisibility(signUp ? View.VISIBLE : View.GONE);
        forgot.setVisibility(signUp ? View.GONE : View.VISIBLE);
        submit.setText(signUp ? "Create account" : "Log in");
        switchMode.setText(signUp ? "Already have an account? Log in" : "New to Pinspire? Create an account");
        password.setAutofillHints(signUp ? "newPassword" : "password");
        submit.setEnabled(auth.isConfigured() && !busy);
    }

    private void showUser(@Nullable FirebaseUser u) {
        signedOut.setVisibility(u == null ? View.VISIBLE : View.GONE);
        signedIn.setVisibility(u == null ? View.GONE : View.VISIBLE);
        if (u == null) return;

        String n = u.getDisplayName();
        String e = u.getEmail();
        String shown = !TextUtils.isEmpty(n) ? n : (!TextUtils.isEmpty(e) ? e.substring(0, e.indexOf('@') > 0 ? e.indexOf('@') : e.length()) : "Pinspire user");
        displayName.setText(shown);
        accountEmail.setText(e == null ? "" : e);
        avatarInitial.setText(shown.substring(0, 1).toUpperCase());

        android.widget.ImageView photo = requireView().findViewById(R.id.avatar_photo);
        if (u.getPhotoUrl() != null) {
            photo.setVisibility(View.VISIBLE);
            Glide.with(photo).load(u.getPhotoUrl()).into(photo);
        } else {
            photo.setVisibility(View.GONE);
        }
        verifyCard.setVisibility(usesPassword(u) && !u.isEmailVerified() ? View.VISIBLE : View.GONE);
    }

    private static boolean usesPassword(FirebaseUser u) {
        for (UserInfo info : u.getProviderData()) if ("password".equals(info.getProviderId())) return true;
        return false;
    }

    private void submit() {
        if (busy || !auth.isConfigured()) return;
        clearErrors();
        String em = text(email).trim();
        String pw = text(password);
        boolean ok = true;
        if (!Patterns.EMAIL_ADDRESS.matcher(em).matches()) { emailLayout.setError("Enter a valid email"); ok = false; }
        if (pw.isEmpty()) { passwordLayout.setError("Enter your password"); ok = false; }
        else if (signUp && pw.length() < 6) { passwordLayout.setError("At least 6 characters"); ok = false; }
        if (!ok) return;

        Ui.hideKeyboard(password);
        setBusy(true);
        if (signUp) auth.signUp(text(name), em, pw, this::onResult);
        else auth.signIn(em, pw, this::onResult);
    }

    private void forgotPassword() {
        clearErrors();
        String em = text(email).trim();
        if (!Patterns.EMAIL_ADDRESS.matcher(em).matches()) {
            emailLayout.setError("Enter your email first");
            email.requestFocus();
            return;
        }
        setBusy(true);
        auth.sendPasswordReset(em, err -> {
            setBusy(false);
            if (err == null) MainActivity.notify("If an account exists for " + em + ", a reset link is on its way", null, null);
            else showError(err);
        });
    }

    private void onResult(@Nullable String err) {
        setBusy(false);
        if (err == null) {
            password.setText("");
            MainActivity.notify(signUp ? "Welcome to Pinspire! Check your email to verify it." : "Logged in", null, null);
        } else if (!err.isEmpty()) {
            showError(err);
        }
    }

    private void setBusy(boolean b) {
        busy = b;
        if (getView() == null) return;
        progress.setVisibility(b ? View.VISIBLE : View.INVISIBLE);
        submit.setEnabled(!b && auth.isConfigured());
        requireView().findViewById(R.id.google).setEnabled(!b);
    }

    private void showError(String msg) {
        if (getView() == null) return;
        error.setText(msg);
        error.setVisibility(View.VISIBLE);
    }

    private void clearErrors() {
        error.setVisibility(View.GONE);
        emailLayout.setError(null);
        passwordLayout.setError(null);
    }

    private static String text(EditText e) { return e.getText() == null ? "" : e.getText().toString(); }
}
