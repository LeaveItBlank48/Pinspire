package com.example.pinspire.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.Discovery;
import com.example.pinspire.data.Pin;
import com.example.pinspire.data.Social;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.List;

/** Spark with friends: what each friend saved from today's Daily Spark. */
public class FriendSparksFragment extends Fragment {
    private LinearLayout content;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        Context c = requireContext();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(FriendsFragment.topBar(c, "Friends' sparks"));
        ScrollView scroll = new ScrollView(c);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        Context c = requireContext();
        Discovery.Spark spark = Discovery.todaysSpark();
        content.addView(FriendsFragment.text(c, "Today's spark: " + spark.title + " ✦", 18, true));
        content.addView(FriendsFragment.text(c, spark.prompt, 14, false));
        content.addView(FriendsFragment.text(c, "Loading…", 14, false), FriendsFragment.lp(c, -2, 16));
        Social.get(c).friendSparks(this::show);
    }

    private void show(List<Social.FriendSpark> sparks) {
        if (getView() == null) return;
        Context c = requireContext();
        content.removeViewAt(content.getChildCount() - 1);
        if (sparks.isEmpty()) {
            content.addView(FriendsFragment.text(c, "None of your friends have sparked yet today. Save an idea from today's spark and they'll see yours.", 14, false),
                    FriendsFragment.lp(c, -2, 16));
            return;
        }
        for (Social.FriendSpark fs : sparks) {
            LinearLayout who = new LinearLayout(c);
            who.setOrientation(LinearLayout.HORIZONTAL);
            who.setGravity(Gravity.CENTER_VERTICAL);
            who.addView(Ui.avatar(c, fs.friend.name, fs.friend.photo, 32));
            android.widget.TextView name = FriendsFragment.text(c, fs.friend.name + " · " + Ui.count(fs.pins.size(), "idea", "ideas"), 16, true);
            name.setPadding(Ui.dp(c, 10), 0, 0, 0);
            who.addView(name);
            content.addView(who, FriendsFragment.lp(c, -1, 20));

            HorizontalScrollView scroll = new HorizontalScrollView(c);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (Pin p : fs.pins) {
                ShapeableImageView img = new ShapeableImageView(c);
                img.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(Ui.dp(c, 14)).build());
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setBackgroundColor(Ui.color(c, R.color.surface2));
                img.setContentDescription(p.title);
                Ui.loadPin(img, p);
                img.setOnClickListener(x -> { MainActivity m = MainActivity.current(); if (m != null) m.openPin(p); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, 130), Ui.dp(c, 170));
                lp.setMarginEnd(Ui.dp(c, 10));
                row.addView(img, lp);
            }
            scroll.addView(row);
            content.addView(scroll, FriendsFragment.lp(c, -1, 8));
        }
    }
}
