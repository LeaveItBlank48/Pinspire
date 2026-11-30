package com.example.pinspire.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.Social;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.List;

/** Your friend code, adding friends by code, and your friends list. */
public class FriendsFragment extends Fragment {
    private Social social;
    private LinearLayout content;
    private TextView codeView;
    private LinearLayout list;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        Context c = requireContext();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(topBar(c, "Friends"));
        ScrollView scroll = new ScrollView(c);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(c, 20), Ui.dp(c, 4), Ui.dp(c, 20), Ui.dp(c, 24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        social = Social.get(requireContext());
        Context c = requireContext();
        if (!social.signedIn()) {
            content.addView(text(c, "Log in to add friends", 18, true));
            content.addView(text(c, "Friends see the ideas you save from each Daily Spark, and you can make group boards together.", 14, false));
            MaterialButton login = new MaterialButton(c);
            login.setText("Log in");
            login.setOnClickListener(x -> ((MainActivity) requireActivity()).openAccount());
            content.addView(login, lp(c, -2, 16));
            return;
        }

        // Your code
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_soft_bg);
        card.setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 12));
        TextView label = text(c, "YOUR FRIEND CODE", 12, true);
        label.setTextColor(Ui.color(c, R.color.muted));
        label.setLetterSpacing(0.12f);
        card.addView(label);
        codeView = text(c, "Creating…", 30, true);
        codeView.setTextColor(Ui.color(c, R.color.spark));
        codeView.setLetterSpacing(0.06f);
        card.addView(codeView);
        TextView hint = text(c, "Share it with friends. When they enter it, you're friends on Pinspire.", 13, false);
        card.addView(hint);
        LinearLayout buttons = new LinearLayout(c);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton copy = new MaterialButton(c, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        copy.setText("Copy");
        copy.setTextColor(Ui.color(c, R.color.ink));
        copy.setOnClickListener(x -> copyCode());
        MaterialButton share = new MaterialButton(c);
        share.setText("Share");
        share.setOnClickListener(x -> shareCode());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1);
        half.setMarginEnd(Ui.dp(c, 8));
        buttons.addView(copy, half);
        buttons.addView(share, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(buttons, lp(c, -1, 8));
        content.addView(card);

        MaterialButton add = new MaterialButton(c);
        add.setText("Add a friend");
        add.setOnClickListener(x -> addFriend());
        content.addView(add, lp(c, -1, 16));

        content.addView(text(c, "Your friends", 18, true), lp(c, -2, 24));
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list);

        social.myCode().observe(getViewLifecycleOwner(), code ->
                codeView.setText(code == null || code.isEmpty() ? "Creating…" : Social.display(code)));
        social.friends().observe(getViewLifecycleOwner(), this::showFriends);
    }

    private void showFriends(List<Social.Friend> friends) {
        Context c = requireContext();
        list.removeAllViews();
        if (friends.isEmpty()) {
            list.addView(text(c, "No friends yet. Share your code or add a friend's.", 14, false));
            return;
        }
        for (Social.Friend f : friends) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 8));
            row.addView(Ui.avatar(c, f.name, f.photo, 40));
            TextView n = text(c, f.name, 16, false);
            n.setPadding(Ui.dp(c, 12), 0, 0, 0);
            row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
            ImageButton remove = new ImageButton(c);
            remove.setImageResource(R.drawable.ic_close);
            remove.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.color(c, R.color.muted)));
            android.util.TypedValue tv = new android.util.TypedValue();
            c.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
            remove.setBackgroundResource(tv.resourceId);
            remove.setContentDescription("Remove " + f.name);
            remove.setOnClickListener(x -> Dialogs.confirm(c, "Remove " + f.name + "?",
                    "You'll stop seeing each other's spark picks. Group boards you share aren't affected.", "Remove",
                    () -> social.removeFriend(f.uid, err -> MainActivity.notify(err == null ? "Removed " + f.name : err, null, null))));
            row.addView(remove, new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
            list.addView(row);
        }
    }

    private void addFriend() {
        Context c = requireContext();
        TextInputLayout layout = new TextInputLayout(c, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        layout.setHint("Friend code, e.g. PIN-7K3Q9X");
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        layout.addView(input);
        LinearLayout form = new LinearLayout(c);
        form.setPadding(Ui.dp(c, 22), Ui.dp(c, 8), Ui.dp(c, 22), 0);
        form.addView(layout, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog d = new MaterialAlertDialogBuilder(c)
                .setTitle("Add a friend")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add", null)
                .create();
        d.setOnShowListener(x -> {
            input.requestFocus();
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
                layout.setError(null);
                d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                social.addFriend(input.getText() == null ? "" : input.getText().toString(), err -> {
                    if (d.isShowing()) d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    if (err == null) { d.dismiss(); MainActivity.notify("Friend added", null, null); }
                    else layout.setError(err);
                });
            });
        });
        d.show();
    }

    private void copyCode() {
        String code = Social.display(social.myCode().getValue());
        if (code.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Pinspire friend code", code));
        MainActivity.notify("Copied " + code, null, null);
    }

    private void shareCode() {
        String code = Social.display(social.myCode().getValue());
        if (code.isEmpty()) return;
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Add me on Pinspire! My friend code is " + code);
        startActivity(Intent.createChooser(send, "Share your friend code"));
    }

    // ---------- small view helpers (shared with other social screens) ----------

    static View topBar(Context c, String title) {
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
        ImageButton back = new ImageButton(c);
        back.setImageResource(R.drawable.ic_back);
        back.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.color(c, R.color.ink)));
        android.util.TypedValue tv = new android.util.TypedValue();
        c.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        back.setBackgroundResource(tv.resourceId);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> { MainActivity m = MainActivity.current(); if (m != null) m.goBack(); });
        bar.addView(back, new LinearLayout.LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44)));
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextAppearance(R.style.TextAppearance_Pinspire_Title);
        t.setPadding(Ui.dp(c, 8), 0, 0, 0);
        bar.addView(t);
        return bar;
    }

    static TextView text(Context c, String s, int sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Ui.color(c, bold ? R.color.ink : R.color.muted));
        if (bold) t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 2));
        return t;
    }

    static LinearLayout.LayoutParams lp(Context c, int width, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, -2);
        p.topMargin = Ui.dp(c, topDp);
        return p;
    }
}
