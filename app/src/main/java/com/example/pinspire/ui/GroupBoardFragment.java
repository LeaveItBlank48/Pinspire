package com.example.pinspire.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.Board;
import com.example.pinspire.data.Palettes;
import com.example.pinspire.data.Pin;
import com.example.pinspire.data.PinRepository;
import com.example.pinspire.data.Social;
import com.example.pinspire.ui.feed.PinAdapter;
import com.example.pinspire.ui.feed.SingleViewAdapter;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

/** A group board shared with other Pinspire users: members, invite code, and everyone's pins. */
public class GroupBoardFragment extends Fragment {
    private static final String ARG_ID = "id";

    private Social social;
    private String id;
    private View header;
    private LinearLayout membersPanel;
    private PinAdapter adapter;

    public static GroupBoardFragment newInstance(String boardId) {
        GroupBoardFragment f = new GroupBoardFragment();
        Bundle b = new Bundle();
        b.putString(ARG_ID, boardId);
        f.setArguments(b);
        return f;
    }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        return inflater.inflate(R.layout.fragment_board, container, false);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        MainActivity main = (MainActivity) requireActivity();
        social = Social.get(requireContext());
        id = requireArguments().getString(ARG_ID);
        view.findViewById(R.id.back).setOnClickListener(v -> main.goBack());

        RecyclerView list = view.findViewById(R.id.list);
        StaggeredGridLayoutManager layout = new StaggeredGridLayoutManager(Ui.spanCount(requireContext()), StaggeredGridLayoutManager.VERTICAL);
        list.setLayoutManager(layout);
        header = getLayoutInflater().inflate(R.layout.header_board, new android.widget.FrameLayout(requireContext()), false);
        membersPanel = new LinearLayout(requireContext());
        membersPanel.setOrientation(LinearLayout.VERTICAL);
        ((LinearLayout) header).addView(membersPanel, 3);

        adapter = new PinAdapter(PinRepository.get(requireContext()), new PinAdapter.Listener() {
            @Override public void open(Pin p) { main.openPin(p); }
            @Override public void longPress(Pin p, View anchor) { pinMenu(main, p, anchor); }
            @Override public void more(Pin p, View anchor) { pinMenu(main, p, anchor); }
        });
        list.setAdapter(new ConcatAdapter(new ConcatAdapter.Config.Builder().setIsolateViewTypes(false).build(),
                new SingleViewAdapter(header), adapter));

        // Reuse the board header: Studio is personal-only; Edit/Delete become owner actions.
        header.findViewById(R.id.studio).setVisibility(View.GONE);
        header.findViewById(R.id.more_ideas).setOnClickListener(v -> {
            Social.GroupBoard b = social.board(id);
            if (b != null) main.openSearch(b.name, null);
        });
        header.findViewById(R.id.edit).setOnClickListener(v -> rename());
        header.findViewById(R.id.delete).setOnClickListener(v -> leaveOrDelete(main));

        social.boards().observe(getViewLifecycleOwner(), boards -> refresh(main));
    }

    private void refresh(MainActivity main) {
        Social.GroupBoard b = social.board(id);
        if (b == null) { if (isResumed()) main.goBack(); return; }
        boolean owner = b.owner.equals(social.uid());
        adapter.submit(new ArrayList<>(b.pins));
        ((TextView) header.findViewById(R.id.name)).setText(b.name);
        TextView desc = header.findViewById(R.id.description);
        desc.setText(b.description);
        desc.setVisibility(b.description.isEmpty() ? View.GONE : View.VISIBLE);
        ((TextView) header.findViewById(R.id.count)).setText(Ui.count(b.pins.size(), "pin", "pins") + " · group board");
        int[] mood = Palettes.blend(b.pins, 8);
        Ui.moodStrip(header.findViewById(R.id.mood_strip), mood);
        header.findViewById(R.id.mood_section).setVisibility(mood.length == 0 ? View.GONE : View.VISIBLE);
        header.findViewById(R.id.edit).setVisibility(owner ? View.VISIBLE : View.GONE);
        header.findViewById(R.id.delete).setContentDescription(owner ? "Delete group board" : "Leave group board");
        header.findViewById(R.id.empty).setVisibility(b.pins.isEmpty() ? View.VISIBLE : View.GONE);
        showMembers(b, owner);
    }

    private void showMembers(Social.GroupBoard b, boolean owner) {
        Context c = requireContext();
        membersPanel.removeAllViews();

        // Daily Game entry: today's theme on the board's clock.
        LinearLayout gameCard = new LinearLayout(c);
        gameCard.setOrientation(LinearLayout.VERTICAL);
        gameCard.setBackgroundResource(R.drawable.spark_card_bg);
        gameCard.setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12));
        TextView gTitle = new TextView(c);
        gTitle.setText("🎲 Daily Game · " + com.example.pinspire.data.DailyGame.themeFor(com.example.pinspire.data.DailyGame.today(b.tzMin)).title);
        gTitle.setTextColor(0xFFFFFFFF);
        gTitle.setTextSize(16);
        gTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        gameCard.addView(gTitle);
        TextView gSub = new TextView(c);
        gSub.setText("Pick the image that fits the theme best (till 6 PM), then vote (till midnight) →");
        gSub.setTextColor(0xE6FFFFFF);
        gSub.setTextSize(13);
        gameCard.addView(gSub);
        gameCard.setOnClickListener(v -> ((MainActivity) requireActivity()).openDailyGame(b.id, null));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
        glp.setMargins(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), 0);
        membersPanel.addView(gameCard, glp);
        LinearLayout avatars = new LinearLayout(c);
        avatars.setOrientation(LinearLayout.HORIZONTAL);
        avatars.setGravity(Gravity.CENTER_VERTICAL);
        avatars.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), 0);
        for (String m : b.members) {
            String name = b.memberNames.containsKey(m) ? b.memberNames.get(m) : "Member";
            View a = Ui.avatar(c, name, null, 34);
            ((LinearLayout.LayoutParams) a.getLayoutParams()).setMarginEnd(Ui.dp(c, 6));
            a.setContentDescription(name + (m.equals(b.owner) ? " (owner)" : ""));
            a.setOnClickListener(v -> memberMenu(b, m, name, owner, v));
            avatars.addView(a);
        }
        TextView count = FriendsFragment.text(c, Ui.count(b.members.size(), "member", "members"), 13, false);
        count.setPadding(Ui.dp(c, 6), 0, 0, 0);
        avatars.addView(count);
        membersPanel.addView(avatars);

        LinearLayout invite = new LinearLayout(c);
        invite.setOrientation(LinearLayout.HORIZONTAL);
        invite.setGravity(Gravity.CENTER_VERTICAL);
        invite.setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), 0);
        TextView code = FriendsFragment.text(c, "Invite code: " + Social.display(b.code), 14, true);
        invite.addView(code, new LinearLayout.LayoutParams(0, -2, 1));
        MaterialButton share = new MaterialButton(c, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        share.setText("Invite");
        share.setTextColor(Ui.color(c, R.color.ink));
        share.setOnClickListener(v -> inviteMenu(b, v));
        invite.addView(share);
        membersPanel.addView(invite);
    }

    private void inviteMenu(Social.GroupBoard b, View anchor) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.getMenu().add(0, 1, 0, "Copy code");
        menu.getMenu().add(0, 2, 1, "Share invite");
        menu.setOnMenuItemClickListener(item -> {
            String code = Social.display(b.code);
            if (item.getItemId() == 1) {
                ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Pinspire board code", code));
                MainActivity.notify("Copied " + code, null, null);
            } else {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "Join my Pinspire group board \"" + b.name + "\"! In Pinspire: Saved → + → Join group board, then enter " + code),
                        "Invite to group board"));
            }
            return true;
        });
        menu.show();
    }

    private void memberMenu(Social.GroupBoard b, String member, String name, boolean owner, View anchor) {
        boolean isOwnerRow = member.equals(b.owner);
        if (!owner || isOwnerRow) { MainActivity.notify(name + (isOwnerRow ? " · owner" : ""), null, null); return; }
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.getMenu().add(0, 1, 0, "Remove " + name);
        menu.setOnMenuItemClickListener(item -> {
            Dialogs.confirm(requireContext(), "Remove " + name + "?", "They'll lose access to this board. Pins they added stay.", "Remove",
                    () -> social.removeMember(b, member, err -> MainActivity.notify(err == null ? "Removed " + name : err, null, null)));
            return true;
        });
        menu.show();
    }

    private void rename() {
        Social.GroupBoard b = social.board(id);
        if (b == null) return;
        Board shape = new Board(b.name);
        shape.description = b.description;
        Dialogs.boardEditor(requireContext(), "Edit group board", shape, "Save", (n, d) -> {
            social.renameBoard(b, n, d, err -> { if (err != null) MainActivity.notify(err, null, null); });
            return null;
        });
    }

    private void leaveOrDelete(MainActivity main) {
        Social.GroupBoard b = social.board(id);
        if (b == null) return;
        boolean owner = b.owner.equals(social.uid());
        Dialogs.confirm(main, owner ? "Delete \"" + b.name + "\" for everyone?" : "Leave \"" + b.name + "\"?",
                owner ? "All members lose this board and its pins. This can't be undone."
                        : "You'll stop seeing this board. Pins you added stay for the others.",
                owner ? "Delete" : "Leave",
                () -> social.leaveBoard(b, err -> MainActivity.notify(err == null ? (owner ? "Group board deleted" : "Left " + b.name) : err, null, null)));
    }

    private void pinMenu(MainActivity main, Pin p, View anchor) {
        Social.GroupBoard b = social.board(id);
        if (b == null) return;
        PopupMenu menu = new PopupMenu(main, anchor);
        Menu m = menu.getMenu();
        m.add(0, 1, 0, "Remove from group board");
        m.add(0, 2, 1, "Save to my boards…");
        m.add(0, 3, 2, "Share");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    social.removePin(b, p.id, err -> MainActivity.notify(err == null ? "Removed from " + b.name : err, null, null));
                    return true;
                case 2: main.showSaveSheet(p); return true;
                case 3: PinActions.share(main, p); return true;
            }
            return false;
        });
        menu.show();
    }

    /** Lets the board list show who's in a group board. */
    static List<String> names(Social.GroupBoard b) {
        List<String> out = new ArrayList<>();
        for (String m : b.members) out.add(b.memberNames.containsKey(m) ? b.memberNames.get(m) : "Member");
        return out;
    }
}
