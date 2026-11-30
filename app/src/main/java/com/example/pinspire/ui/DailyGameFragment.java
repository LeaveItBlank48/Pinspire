package com.example.pinspire.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.AppExecutors;
import com.example.pinspire.data.CommonsClient;
import com.example.pinspire.data.DailyGame;
import com.example.pinspire.data.OpenverseClient;
import com.example.pinspire.data.Pin;
import com.example.pinspire.data.PixabayClient;
import com.example.pinspire.data.Social;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One group board's Daily Game round: pick an image for the theme, vote, see results and the leaderboard. */
public class DailyGameFragment extends Fragment {
    private static final String ARG_BOARD = "board", ARG_DAY = "day";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private DailyGame game;
    private Social.GroupBoard board;
    @Nullable private DailyGame.Round round;
    private LinearLayout content;
    private TextView phaseLine;

    public static DailyGameFragment newInstance(String boardId, @Nullable String day) {
        DailyGameFragment f = new DailyGameFragment();
        Bundle b = new Bundle();
        b.putString(ARG_BOARD, boardId);
        if (day != null) b.putString(ARG_DAY, day);
        f.setArguments(b);
        return f;
    }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        Context c = requireContext();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(FriendsFragment.topBar(c, "Daily Game"));
        ScrollView scroll = new ScrollView(c);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 32));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        game = DailyGame.get(requireContext());
        board = Social.get(requireContext()).board(requireArguments().getString(ARG_BOARD));
        if (board == null) { message("This group board isn't available."); return; }
        String day = requireArguments().getString(ARG_DAY, DailyGame.today(board.tzMin));
        message("Loading…");
        game.round(board, day, r -> {
            if (getView() == null) return;
            if (r == null) { message("No game was played on that day."); return; }
            round = r;
            render();
        }, err -> { if (getView() != null) message(err); });
    }

    @Override public void onDestroyView() {
        super.onDestroyView();
        handler.removeCallbacksAndMessages(null);
    }

    private void message(String text) {
        content.removeAllViews();
        content.addView(FriendsFragment.text(requireContext(), text, 15, false), FriendsFragment.lp(requireContext(), -2, 12));
    }

    // ---------- Layout ----------

    private void render() {
        Context c = requireContext();
        content.removeAllViews();
        DailyGame.Round r = round;

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.spark_card_bg);
        card.setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16));
        TextView label = whiteText(c, (r.day.equals(DailyGame.today(board.tzMin)) ? "TODAY'S THEME" : "THEME FOR " + r.day) + " · " + board.name, 12, true);
        label.setLetterSpacing(0.1f);
        card.addView(label);
        card.addView(whiteText(c, r.theme.title, 26, true));
        card.addView(whiteText(c, r.theme.hint, 14, false));
        phaseLine = whiteText(c, "", 13, true);
        phaseLine.setPadding(0, Ui.dp(c, 10), 0, 0);
        card.addView(phaseLine);
        content.addView(card, FriendsFragment.lp(c, -1, 4));
        tick();

        if (r.day.equals(DailyGame.today(board.tzMin))) {
            TextView prev = FriendsFragment.text(c, "Yesterday's results →", 14, true);
            prev.setTextColor(Ui.color(c, R.color.spark));
            prev.setPadding(0, Ui.dp(c, 10), 0, 0);
            prev.setOnClickListener(v -> ((MainActivity) requireActivity()).openDailyGame(board.id, DailyGame.yesterday(board.tzMin)));
            content.addView(prev);
        }
        switch (r.phase(System.currentTimeMillis())) {
            case SUBMIT: renderSubmit(); break;
            case VOTE: renderVote(); break;
            default: renderResults(); break;
        }
    }

    /** Updates the countdown once a minute and re-renders when the phase changes. */
    private void tick() {
        if (round == null || getView() == null) return;
        long now = System.currentTimeMillis();
        DailyGame.Phase phase = round.phase(now);
        String text;
        if (phase == DailyGame.Phase.SUBMIT) text = "Submit your pick · picks stay hidden · " + left(round.submitEnd - now) + " left";
        else if (phase == DailyGame.Phase.VOTE) text = "Voting is open · " + left(round.voteEnd - now) + " left";
        else text = "Round finished";
        phaseLine.setText(text);
        handler.removeCallbacksAndMessages(null);
        if (phase != DailyGame.Phase.DONE) {
            long next = Math.min(60_000, (phase == DailyGame.Phase.SUBMIT ? round.submitEnd : round.voteEnd) - now + 500);
            handler.postDelayed(() -> {
                if (round != null && round.phase(System.currentTimeMillis()) != phase) render();
                else tick();
            }, Math.max(1000, next));
        }
    }

    private static String left(long ms) {
        long min = Math.max(0, ms / 60000);
        return min >= 60 ? (min / 60) + "h " + (min % 60) + "m" : min + "m";
    }

    // ---------- Submit ----------

    private void renderSubmit() {
        Context c = requireContext();
        content.addView(heading(c, "Your pick"));
        FrameLayout mine = new FrameLayout(c);
        content.addView(mine, FriendsFragment.lp(c, -1, 6));
        mine.addView(FriendsFragment.text(c, "Checking…", 14, false));
        game.myEntry(round, e -> {
            if (getView() == null) return;
            mine.removeAllViews();
            if (e == null) mine.addView(FriendsFragment.text(c, "No pick yet. Search below and tap the image that fits the theme best. You can change it until voting opens.", 14, false));
            else {
                LinearLayout row = new LinearLayout(c);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(thumb(c, e.pin, 96, 120));
                TextView t = FriendsFragment.text(c, e.pin.title + "\nTap another image below to change it.", 14, false);
                t.setPadding(Ui.dp(c, 12), 0, 0, 0);
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                mine.addView(row);
            }
        });

        content.addView(heading(c, "Find an image"));
        EditText search = new EditText(c);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setText(round.theme.query);
        search.setBackgroundResource(R.drawable.search_bar_bg);
        search.setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12));
        content.addView(search, FriendsFragment.lp(c, -1, 6));
        LinearLayout results = new LinearLayout(c);
        results.setOrientation(LinearLayout.VERTICAL);
        content.addView(results, FriendsFragment.lp(c, -1, 10));
        search.setOnEditorActionListener((tv, action, ev) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                Ui.hideKeyboard(search);
                runSearch(String.valueOf(search.getText()), results);
                return true;
            }
            return false;
        });
        runSearch(round.theme.query, results);
    }

    private void runSearch(String query, LinearLayout results) {
        Context c = requireContext();
        results.removeAllViews();
        results.addView(FriendsFragment.text(c, "Searching…", 14, false));
        Context app = c.getApplicationContext();
        AppExecutors.io(() -> {
            ArrayList<Pin> pins = new ArrayList<>();
            String error = null;
            try {
                if (PixabayClient.hasKey()) pins.addAll(PixabayClient.search(app, query, "", "", 1, "Other").pins);
                else pins.addAll(CommonsClient.search(app, query, "", 1, "Other").pins);
                if (pins.size() < 12) pins.addAll(OpenverseClient.search(app, query, 1, "Other").pins);
            } catch (Exception e) {
                if (pins.isEmpty()) error = e.getMessage() == null ? "Search failed." : e.getMessage();
            }
            final String err = error;
            AppExecutors.main(() -> {
                if (getView() == null) return;
                results.removeAllViews();
                if (err != null) { results.addView(FriendsFragment.text(c, err, 14, false)); return; }
                if (pins.isEmpty()) { results.addView(FriendsFragment.text(c, "No images found. Try other words.", 14, false)); return; }
                grid(results, pins, null, p -> confirmPick(p));
            });
        });
    }

    private void confirmPick(Pin p) {
        Dialogs.confirm(requireContext(), "Submit this pick?", "\"" + p.title + "\" for " + round.theme.title
                + ". Others won't see it until voting opens at 6 PM.", "Submit", () -> {
            MainActivity.notify("Submitting…", null, null);
            game.submit(round, p, err -> {
                MainActivity.notify(err == null ? "Pick submitted ✦" : err, null, null);
                if (err == null && getView() != null) render();
            });
        });
    }

    // ---------- Vote ----------

    private void renderVote() {
        Context c = requireContext();
        content.addView(heading(c, "Which is closest to \"" + round.theme.title + "\"?"));
        content.addView(FriendsFragment.text(c, "Picks are anonymous until the results. One vote each, and not for your own.", 13, false));
        LinearLayout area = new LinearLayout(c);
        area.setOrientation(LinearLayout.VERTICAL);
        content.addView(area, FriendsFragment.lp(c, -1, 10));
        area.addView(FriendsFragment.text(c, "Loading picks…", 14, false));
        String me = Social.get(c).uid();
        game.entries(round, entries -> game.myVote(round, voted -> {
            if (getView() == null) return;
            area.removeAllViews();
            if (entries.isEmpty()) { area.addView(FriendsFragment.text(c, "Nobody submitted a pick today.", 14, false)); return; }
            ArrayList<Pin> pins = new ArrayList<>();
            ArrayList<String> labels = new ArrayList<>();
            for (DailyGame.Entry e : entries) {
                pins.add(e.pin);
                labels.add(e.uid.equals(me) ? "Your pick" : e.uid.equals(voted) ? "✓ Your vote" : "");
            }
            grid(area, pins, labels, p -> {
                DailyGame.Entry e = entries.get(pins.indexOf(p));
                if (e.uid.equals(me)) { MainActivity.notify("That's your own pick.", null, null); return; }
                game.vote(round, e.uid, err -> {
                    MainActivity.notify(err == null ? "Vote saved. You can change it until midnight." : err, null, null);
                    if (err == null && getView() != null) render();
                });
            });
        }), err -> { if (getView() != null) { area.removeAllViews(); area.addView(FriendsFragment.text(c, err, 14, false)); } });
    }

    // ---------- Results ----------

    private void renderResults() {
        Context c = requireContext();
        LinearLayout area = new LinearLayout(c);
        area.setOrientation(LinearLayout.VERTICAL);
        content.addView(area, FriendsFragment.lp(c, -1, 12));
        area.addView(FriendsFragment.text(c, "Counting votes…", 14, false));
        game.results(round, res -> game.entries(round, entries -> {
            if (getView() == null) return;
            area.removeAllViews();
            if (entries.isEmpty()) {
                area.addView(FriendsFragment.text(c, "Nobody played this round.", 14, false));
            } else {
                StringBuilder winners = new StringBuilder();
                for (String w : res.winners) winners.append(winners.length() > 0 ? " & " : "").append(name(res, w));
                area.addView(heading(c, res.winners.isEmpty() ? "No votes this round" : "👑 " + winners + (res.winners.size() > 1 ? " tie!" : " wins!")));
                ArrayList<DailyGame.Entry> sorted = new ArrayList<>(entries);
                sorted.sort((a, b) -> votes(res, b.uid) - votes(res, a.uid));
                ArrayList<Pin> pins = new ArrayList<>();
                ArrayList<String> labels = new ArrayList<>();
                for (DailyGame.Entry e : sorted) {
                    pins.add(e.pin);
                    labels.add((res.winners.contains(e.uid) ? "👑 " : "") + e.name + " · " + Ui.count(votes(res, e.uid), "vote", "votes"));
                }
                grid(area, pins, labels, p -> { MainActivity m = MainActivity.current(); if (m != null) m.openPin(p); });
            }
            leaderboard(area);
        }, err -> leaderboard(area)), err -> { if (getView() != null) { area.removeAllViews(); area.addView(FriendsFragment.text(c, err, 14, false)); } });
    }

    private void leaderboard(LinearLayout area) {
        Context c = requireContext();
        area.addView(heading(c, "Leaderboard"));
        area.addView(FriendsFragment.text(c, "3 points per win, 1 per vote received.", 12, false));
        game.leaderboard(board, list -> {
            if (getView() == null) return;
            if (list.isEmpty()) { area.addView(FriendsFragment.text(c, "No finished rounds yet.", 14, false)); return; }
            int rank = 1;
            for (DailyGame.Standing s : list) {
                LinearLayout row = new LinearLayout(c);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
                TextView n = FriendsFragment.text(c, rank + ".  " + s.name, 16, true);
                row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
                row.addView(FriendsFragment.text(c, s.points + " pts · " + Ui.count(s.wins, "win", "wins")
                        + (s.streak > 1 ? " · 🔥" + s.streak : ""), 14, false));
                area.addView(row);
                rank++;
            }
        });
    }

    private static int votes(DailyGame.Result r, String uid) { Integer v = r.votes.get(uid); return v == null ? 0 : v; }

    private String name(DailyGame.Result r, String uid) {
        String n = r.names.get(uid);
        return n != null ? n : board.memberNames.containsKey(uid) ? board.memberNames.get(uid) : "Player";
    }

    // ---------- Helpers ----------

    private interface PinClick { void on(Pin p); }

    /** Two-column grid of images with optional captions. */
    private void grid(LinearLayout into, List<Pin> pins, @Nullable List<String> labels, PinClick click) {
        Context c = requireContext();
        LinearLayout row = null;
        for (int i = 0; i < pins.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                into.addView(row, FriendsFragment.lp(c, -1, i == 0 ? 0 : 10));
            }
            Pin p = pins.get(i);
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(LinearLayout.VERTICAL);
            View img = thumb(c, p, -1, 190);
            img.setOnClickListener(v -> click.on(p));
            cell.addView(img);
            String label = labels == null ? null : labels.get(i);
            if (label != null && !label.isEmpty()) {
                TextView t = FriendsFragment.text(c, label, 13, true);
                cell.addView(t);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i % 2 == 0) lp.setMarginEnd(Ui.dp(c, 10));
            row.addView(cell, lp);
        }
        if (pins.size() % 2 == 1 && row != null) row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
    }

    private static View thumb(Context c, Pin p, int widthDp, int heightDp) {
        ShapeableImageView img = new ShapeableImageView(c);
        img.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(Ui.dp(c, 14)).build());
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackgroundColor(Ui.color(c, R.color.surface2));
        img.setContentDescription(p.title);
        img.setLayoutParams(new LinearLayout.LayoutParams(widthDp < 0 ? -1 : Ui.dp(c, widthDp), Ui.dp(c, heightDp)));
        Ui.loadPin(img, p);
        return img;
    }

    private static TextView heading(Context c, String s) {
        TextView t = FriendsFragment.text(c, s, 18, true);
        t.setPadding(0, Ui.dp(c, 20), 0, Ui.dp(c, 4));
        return t;
    }

    private static TextView whiteText(Context c, String s, int sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(0xFFFFFFFF);
        if (bold) t.setTypeface(null, Typeface.BOLD);
        return t;
    }
}
