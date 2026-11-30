package com.example.pinspire.ui;

import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.example.pinspire.BuildConfig;
import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.AppExecutors;
import com.example.pinspire.data.AppSettings;
import com.example.pinspire.data.AuthManager;
import com.example.pinspire.data.CloudSync;
import com.example.pinspire.data.PinRepository;
import com.example.pinspire.data.Social;
import com.example.pinspire.data.SparkReminder;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.FirebaseUser;

/** Settings: account (edit profile, password, log out, delete), appearance, feed, storage, about. */
public class SettingsFragment extends Fragment {
    private AuthManager auth;
    private PinRepository repo;
    private LinearLayout content;
    private View progress;
    private TextView cacheRow;
    @Nullable private TextView syncRow;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        auth = AuthManager.get(requireContext());
        repo = PinRepository.get(requireContext());
        content = v.findViewById(R.id.content);
        progress = v.findViewById(R.id.progress);
        v.findViewById(R.id.back).setOnClickListener(x -> ((MainActivity) requireActivity()).goBack());
        auth.user().observe(getViewLifecycleOwner(), u -> build(u));
        CloudSync.get(requireContext()).status().observe(getViewLifecycleOwner(), s -> {
            if (syncRow != null && syncRow.getTag() instanceof TextView) ((TextView) syncRow.getTag()).setText(syncText());
        });
    }

    private String syncText() {
        CloudSync sync = CloudSync.get(requireContext());
        String s = sync.status().getValue();
        if (s != null && !s.isEmpty() && !"Synced".equals(s)) return s;
        long t = sync.lastSynced();
        if (t == 0) return "Boards and pins back up to your account. Tap to sync now";
        if (System.currentTimeMillis() - t < 60_000) return "Synced just now. Tap to sync again";
        return "Synced " + android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(),
                android.text.format.DateUtils.MINUTE_IN_MILLIS) + ". Tap to sync now";
    }

    private void build(@Nullable FirebaseUser u) {
        content.removeAllViews();
        syncRow = null;
        Context c = requireContext();

        section("Account");
        if (u == null) {
            row("Log in or create an account", "Optional. Back up your boards and sync them across phones.",
                    x -> ((MainActivity) requireActivity()).openAccount());
        } else {
            String name = TextUtils.isEmpty(u.getDisplayName()) ? "Add your name" : u.getDisplayName();
            row("Edit profile", name, x -> editProfile(u));
            syncRow = row("Cloud sync", syncText(), x -> {
                CloudSync.get(requireContext()).syncNow();
                MainActivity.notify("Syncing your boards…", null, null);
            });
            if (auth.usesPassword()) row("Change password", null, x -> changePassword());
            String code = Social.get(c).myCode().getValue();
            row("Friends", code == null || code.isEmpty() ? "Add friends with a code" : "Your code: " + Social.display(code),
                    x -> ((MainActivity) requireActivity()).openFriends());
            boolean share = Social.get(c).shareSparks();
            row("Share my spark picks with friends", share ? "On · friends see ideas you save from the Daily Spark" : "Off", x -> {
                Social.get(c).setShareSparks(!Social.get(c).shareSparks());
                build(auth.current());
            });
            row("Log out", u.getEmail(), x -> {
                auth.signOut();
                ((MainActivity) requireActivity()).showAccountHome();
                MainActivity.notify("Logged out", null, null);
            });
            TextView del = row("Delete account", "Permanently remove your Pinspire account", x -> deleteAccount());
            del.setTextColor(Color.parseColor("#E5484D"));
        }

        section("Notifications");
        boolean on = SparkReminder.enabled(c);
        row("Daily Spark reminder", on ? "On · " + SparkReminder.label(c) : "Off", x -> {
            if (SparkReminder.enabled(c)) { SparkReminder.setEnabled(c, false); build(auth.current()); }
            else ((MainActivity) requireActivity()).enableSparkReminder(() -> { if (getView() != null) build(auth.current()); });
        });
        if (on) row("Reminder time", SparkReminder.label(c), x -> pickReminderTime());

        section("Appearance");
        row("Theme", AppSettings.THEME_LABELS[AppSettings.theme(c)], x -> chooseTheme());

        section("Feed & search");
        row("Clear search history", null, x -> confirm("Clear search history?", "Your recent searches will be removed.", "Clear", () -> {
            repo.clearRecentSearches();
            MainActivity.notify("Search history cleared", null, null);
        }));
        row("Reset recommendations", "Start For You fresh and show hidden pins again", x -> confirm("Reset recommendations?",
                "For You forgets what it learned from your views and saves, and pins you marked \"Not interested\" can show up again.", "Reset", () -> {
                    repo.resetRecommendations();
                    MainActivity.notify("Recommendations reset", null, null);
                }));

        section("Storage");
        cacheRow = row("Clear image cache", "Calculating…", x -> clearCache());
        refreshCacheSize();

        section("About");
        row("Version", BuildConfig.VERSION_NAME, null);
        row("Image sources", "Pixabay, Openverse, Wikimedia Commons", x -> new MaterialAlertDialogBuilder(c)
                .setTitle("Image sources")
                .setMessage("Discover and search images come from Pixabay, Openverse (openly licensed images from Flickr, Wikimedia and more) and Wikimedia Commons.\n\n"
                        + "Every pin shows its creator and license, with a link to the original. Check the license before reusing an image.")
                .setPositiveButton("OK", null)
                .show());
    }

    // ---------- Account ----------

    private void editProfile(FirebaseUser u) {
        Context c = requireContext();
        TextInputLayout layout = field(c, "Name");
        TextInputEditText name = (TextInputEditText) layout.getEditText();
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setText(u.getDisplayName());
        AlertDialog d = new MaterialAlertDialogBuilder(c)
                .setTitle("Edit profile")
                .setView(form(c, layout))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String n = text(name).trim();
            if (n.isEmpty()) { layout.setError("Enter a name"); return; }
            if (n.length() > 50) { layout.setError("50 characters max"); return; }
            d.dismiss();
            setBusy(true);
            auth.updateName(n, err -> {
                setBusy(false);
                MainActivity.notify(err == null ? "Profile updated" : err, null, null);
            });
        }));
        d.show();
    }

    private void changePassword() {
        Context c = requireContext();
        TextInputLayout current = passwordField(c, "Current password");
        TextInputLayout next = passwordField(c, "New password");
        TextInputLayout confirm = passwordField(c, "Confirm new password");
        AlertDialog d = new MaterialAlertDialogBuilder(c)
                .setTitle("Change password")
                .setView(form(c, current, next, confirm))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Change", null)
                .create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            current.setError(null); next.setError(null); confirm.setError(null);
            String cur = text(current.getEditText()), nw = text(next.getEditText()), cf = text(confirm.getEditText());
            if (cur.isEmpty()) { current.setError("Enter your current password"); return; }
            if (nw.length() < 6) { next.setError("At least 6 characters"); return; }
            if (!nw.equals(cf)) { confirm.setError("Passwords don't match"); return; }
            setBusy(true);
            auth.changePassword(cur, nw, err -> {
                setBusy(false);
                if (err == null) { d.dismiss(); MainActivity.notify("Password changed", null, null); }
                else current.setError(err);
            });
        }));
        d.show();
    }

    private void deleteAccount() {
        Context c = requireContext();
        boolean needsPassword = auth.usesPassword();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView msg = new TextView(c);
        msg.setText("This permanently deletes your Pinspire account and the boards and photos backed up to it. It can't be undone."
                + (needsPassword ? "\n\nEnter your password to confirm." : "\n\nYou'll be asked to choose your Google account to confirm."));
        msg.setTextColor(Ui.color(c, R.color.muted));
        box.addView(msg);
        TextInputLayout pw = null;
        if (needsPassword) {
            pw = passwordField(c, "Password");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Ui.dp(c, 12);
            box.addView(pw, lp);
        }
        CheckBox erase = new CheckBox(c);
        erase.setText("Also erase my boards and pins on this phone");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = Ui.dp(c, 8);
        box.addView(erase, lp);

        final TextInputLayout pwLayout = pw;
        AlertDialog d = new MaterialAlertDialogBuilder(c)
                .setTitle("Delete your account?")
                .setView(form(c, box))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete account", null)
                .create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.parseColor("#E5484D"));
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
                String password = pwLayout == null ? null : text(pwLayout.getEditText());
                if (pwLayout != null) {
                    pwLayout.setError(null);
                    if (password.isEmpty()) { pwLayout.setError("Enter your password"); return; }
                }
                setBusy(true);
                d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                auth.deleteAccount(requireActivity(), password, err -> {
                    setBusy(false);
                    if (d.isShowing()) d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    if (err == null) {
                        d.dismiss();
                        if (erase.isChecked()) repo.eraseLibrary();
                        MainActivity main = MainActivity.current();
                        if (main != null) main.showAccountHome(); // back to the login page
                        MainActivity.notify("Your account was deleted", null, null);
                    } else if (!err.isEmpty()) {
                        if (pwLayout != null) pwLayout.setError(err);
                        else MainActivity.notify(err, null, null);
                    }
                });
            });
        });
        d.show();
    }

    // ---------- Appearance & storage ----------

    private void chooseTheme() {
        Context c = requireContext();
        new MaterialAlertDialogBuilder(c)
                .setTitle("Theme")
                .setSingleChoiceItems(AppSettings.THEME_LABELS, AppSettings.theme(c), (d, which) -> {
                    d.dismiss();
                    AppSettings.setTheme(c, which); // recreates the screen with the new theme
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickReminderTime() {
        Context c = requireContext();
        int m = SparkReminder.time(c);
        new android.app.TimePickerDialog(c, (view, h, min) -> {
            SparkReminder.setTime(c, h * 60 + min);
            build(auth.current());
            MainActivity.notify("Reminder set for " + SparkReminder.label(c), null, null);
        }, m / 60, m % 60, android.text.format.DateFormat.is24HourFormat(c)).show();
    }

    private void clearCache() {
        Context app = requireContext().getApplicationContext();
        confirm("Clear image cache?", "Frees space used by images and searches you've browsed. Your saved pins and boards are kept.", "Clear", () -> {
            setBusy(true);
            com.bumptech.glide.Glide.get(app).clearMemory();
            AppExecutors.io(() -> {
                AppSettings.clearCaches(app);
                AppExecutors.main(() -> {
                    setBusy(false);
                    refreshCacheSize();
                    MainActivity.notify("Cache cleared", null, null);
                });
            });
        });
    }

    private void refreshCacheSize() {
        Context app = requireContext().getApplicationContext();
        AppExecutors.io(() -> {
            long size = AppSettings.cacheSize(app);
            AppExecutors.main(() -> {
                if (getView() == null || cacheRow == null) return;
                TextView sub = (TextView) cacheRow.getTag();
                if (sub != null) sub.setText(AppSettings.formatSize(size) + " used");
            });
        });
    }

    // ---------- UI helpers ----------

    private void section(String title) {
        Context c = requireContext();
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextAppearance(R.style.TextAppearance_Pinspire_Overline);
        t.setTextColor(Ui.color(c, R.color.muted));
        t.setPadding(Ui.dp(c, 20), Ui.dp(c, 22), Ui.dp(c, 20), Ui.dp(c, 6));
        content.addView(t);
    }

    /** Adds a tappable row; returns its title view (subtitle view is stored in the title's tag). */
    private TextView row(String title, @Nullable String subtitle, @Nullable View.OnClickListener click) {
        Context c = requireContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 20), Ui.dp(c, 12));
        row.setMinimumHeight(Ui.dp(c, 56));
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        if (click != null) {
            android.util.TypedValue tv = new android.util.TypedValue();
            c.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            row.setBackgroundResource(tv.resourceId);
            row.setOnClickListener(click);
        }
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(Ui.color(c, R.color.ink));
        row.addView(t);
        TextView s = new TextView(c);
        s.setTextSize(13);
        s.setTextColor(Ui.color(c, R.color.muted));
        s.setVisibility(TextUtils.isEmpty(subtitle) ? View.GONE : View.VISIBLE);
        s.setText(subtitle);
        row.addView(s);
        t.setTag(s);
        content.addView(row);
        return t;
    }

    private void confirm(String title, String message, String action, Runnable onYes) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(action, (d, w) -> onYes.run())
                .show();
    }

    private static TextInputLayout field(Context c, String hint) {
        TextInputLayout layout = new TextInputLayout(c, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        layout.setHint(hint);
        TextInputEditText e = new TextInputEditText(layout.getContext());
        e.setSingleLine(true);
        layout.addView(e);
        return layout;
    }

    private static TextInputLayout passwordField(Context c, String hint) {
        TextInputLayout layout = field(c, hint);
        layout.setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        layout.getEditText().setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return layout;
    }

    private static View form(Context c, View... views) {
        LinearLayout f = new LinearLayout(c);
        f.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 22);
        f.setPadding(pad, Ui.dp(c, 8), pad, 0);
        for (int i = 0; i < views.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) lp.topMargin = Ui.dp(c, 8);
            f.addView(views[i], lp);
        }
        return f;
    }

    private static String text(@Nullable android.widget.EditText e) {
        return e == null || e.getText() == null ? "" : e.getText().toString();
    }

    private void setBusy(boolean b) {
        if (progress != null) progress.setVisibility(b ? View.VISIBLE : View.INVISIBLE);
    }
}
