package com.example.pinspire;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.example.pinspire.data.Discovery;
import com.example.pinspire.data.Pin;
import com.example.pinspire.data.PinCache;
import com.example.pinspire.data.PinRepository;
import com.example.pinspire.data.SparkReminder;
import com.example.pinspire.ui.AccountFragment;
import com.example.pinspire.ui.BoardDetailFragment;
import com.example.pinspire.ui.BoardsFragment;
import com.example.pinspire.ui.ColorLensFragment;
import com.example.pinspire.ui.DailyGameFragment;
import com.example.pinspire.ui.FriendSparksFragment;
import com.example.pinspire.ui.FriendsFragment;
import com.example.pinspire.ui.GroupBoardFragment;
import com.example.pinspire.ui.CreateFragment;
import com.example.pinspire.ui.DiscoverFragment;
import com.example.pinspire.ui.PinDetailFragment;
import com.example.pinspire.ui.SaveSheet;
import com.example.pinspire.ui.SearchFragment;
import com.example.pinspire.ui.SettingsFragment;
import com.example.pinspire.ui.SoundLensFragment;
import com.example.pinspire.ui.StudioFragment;
import com.example.pinspire.ui.feed.FeedSpec;
import com.example.pinspire.ui.feed.FeedViewModel;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.snackbar.Snackbar;

import java.lang.ref.WeakReference;

/** Single activity: bottom tabs plus a back stack of detail screens. */
public class MainActivity extends AppCompatActivity {
    private static final String TAB_TAG = "tab";
    private static WeakReference<MainActivity> live = new WeakReference<>(null);

    /** Set on the Daily Spark notification's intent: open today's spark feed. */
    public static final String EXTRA_OPEN_SPARK = "open_spark";

    @Nullable private Runnable afterNotifPermission;
    private final androidx.activity.result.ActivityResultLauncher<String> notifPermission =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(), granted -> {
                Runnable r = this.afterNotifPermission;
                this.afterNotifPermission = null;
                if (r != null) r.run();
            });

    private BottomNavigationView nav;
    private View navDivider;
    private int currentTab = R.id.tab_discover;

    /** The visible activity, or null (used by callbacks that finish after a rotation). */
    @Nullable public static MainActivity current() {
        MainActivity a = live.get();
        return a == null || a.isFinishing() || a.isDestroyed() ? null : a;
    }

    /** Shows a message on whichever activity is currently alive. */
    public static void notify(String message, @Nullable String action, @Nullable Runnable onAction) {
        MainActivity a = current();
        if (a == null) return;
        Snackbar s = Snackbar.make(a.findViewById(R.id.container), message, Snackbar.LENGTH_LONG);
        if (a.nav.getVisibility() == View.VISIBLE) s.setAnchorView(a.nav);
        if (action != null && onAction != null) s.setAction(action, v -> onAction.run());
        s.show();
    }

    @Override protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        live = new WeakReference<>(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        nav = findViewById(R.id.nav);
        navDivider = findViewById(R.id.nav_divider);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            boolean imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            v.setPadding(bars.left, bars.top, bars.right, imeVisible ? Math.max(ime, bars.bottom) : 0);
            nav.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
            navDivider.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
            nav.setPadding(0, 0, 0, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        nav.setOnItemSelectedListener(item -> { showTab(item.getItemId()); return true; });
        nav.setOnItemReselectedListener(item -> onTabReselected(item.getItemId()));

        if (saved == null) showTab(R.id.tab_discover);
        else currentTab = saved.getInt("tab", R.id.tab_discover);
        if (saved == null) handleIntent(getIntent());
        PinRepository.get(this).sparkSaves().observe(this, day -> {
            if (day != null && !SparkReminder.offered(this)) offerSparkReminder();
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                FragmentManager fm = getSupportFragmentManager();
                if (fm.getBackStackEntryCount() > 0) {
                    fm.popBackStack();
                } else if (currentTab != R.id.tab_discover) {
                    nav.setSelectedItemId(R.id.tab_discover);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                }
            }
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(@Nullable Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_OPEN_SPARK, false)) return;
        intent.removeExtra(EXTRA_OPEN_SPARK);
        Discovery.Spark spark = Discovery.todaysSpark();
        new ViewModelProvider(this).get(DiscoverFragment.VM_KEY, FeedViewModel.class)
                .restart(new FeedSpec(FeedSpec.Mode.SPARK, spark.title, "", ""));
        if (currentTab != R.id.tab_discover) nav.setSelectedItemId(R.id.tab_discover);
        else onTabReselected(R.id.tab_discover);
    }

    /** After the first spark save: offer a daily reminder. */
    private void offerSparkReminder() {
        SparkReminder.markOffered(this);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Get a daily spark? ✦")
                .setMessage("A reminder with each day's creative theme at " + SparkReminder.label(this)
                        + ", so you keep your streak going. You can change the time or turn it off in Settings.")
                .setNegativeButton("Not now", null)
                .setPositiveButton("Turn on", (d, w) -> enableSparkReminder(null))
                .show();
    }

    /** Turns the reminder on, asking for notification permission first where needed. */
    public void enableSparkReminder(@Nullable Runnable after) {
        Runnable finish = () -> {
            boolean ok = SparkReminder.canNotify(this);
            SparkReminder.setEnabled(this, ok);
            notify(ok ? "Daily spark reminder on at " + SparkReminder.label(this)
                    : "Notifications are blocked. Allow them for Pinspire in system settings.", null, null);
            if (after != null) after.run();
        };
        if (android.os.Build.VERSION.SDK_INT >= 33 && !SparkReminder.canNotify(this)) {
            afterNotifPermission = finish;
            notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        } else {
            finish.run();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        live = new WeakReference<>(this);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", currentTab);
    }

    // ---------- Navigation ----------

    private void showTab(int id) {
        FragmentManager fm = getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        if (fm.getBackStackEntryCount() > 0) fm.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        Fragment f;
        if (id == R.id.tab_search) f = SearchFragment.newInstance(null, null, false);
        else if (id == R.id.tab_create) f = CreateFragment.newInstance(null);
        else if (id == R.id.tab_saved) f = new BoardsFragment();
        else if (id == R.id.tab_account) f = AccountFragment.asTab();
        else f = new DiscoverFragment();
        currentTab = id;
        fm.beginTransaction().setReorderingAllowed(true)
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.container, f, TAB_TAG).commit();
    }

    private void onTabReselected(int id) {
        FragmentManager fm = getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        if (fm.getBackStackEntryCount() > 0) {
            fm.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
            return;
        }
        Fragment f = fm.findFragmentByTag(TAB_TAG);
        if (f instanceof DiscoverFragment) ((DiscoverFragment) f).onReselected();
    }

    public void selectTab(int id) { nav.setSelectedItemId(id); }

    private void push(Fragment f) {
        FragmentManager fm = getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        fm.beginTransaction().setReorderingAllowed(true)
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out, android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.container, f)
                .addToBackStack(null)
                .commit();
    }

    public void goBack() { getOnBackPressedDispatcher().onBackPressed(); }

    /** Logo / Discover tap: a fresh For You feed with filters cleared. Saved data is untouched. */
    public void freshHome() {
        new ViewModelProvider(this).get(DiscoverFragment.VM_KEY, FeedViewModel.class).restart(FeedSpec.forYou());
        if (currentTab != R.id.tab_discover || getSupportFragmentManager().getBackStackEntryCount() > 0) {
            if (currentTab == R.id.tab_discover) onTabReselected(R.id.tab_discover);
            else nav.setSelectedItemId(R.id.tab_discover);
        } else {
            Fragment f = getSupportFragmentManager().findFragmentByTag(TAB_TAG);
            if (f instanceof DiscoverFragment) ((DiscoverFragment) f).scrollToTop();
        }
    }

    public void openPin(Pin p) {
        PinCache.put(p);
        PinRepository.get(this).track(p, "view");
        push(PinDetailFragment.newInstance(p.id));
    }

    public void openBoard(String name) { push(BoardDetailFragment.newInstance(name)); }

    public void openStudio(String board) { push(StudioFragment.newInstance(board)); }

    public void openColorLens() { push(new ColorLensFragment()); }

    public void openFriends() { push(new FriendsFragment()); }

    public void openFriendSparks() { push(new FriendSparksFragment()); }

    public void openGroupBoard(String id) { push(GroupBoardFragment.newInstance(id)); }

    public void openDailyGame(String boardId, @Nullable String day) { push(DailyGameFragment.newInstance(boardId, day)); }

    public void openSoundLens() { push(new SoundLensFragment()); }

    public void openSearch(@Nullable String query, @Nullable String color) {
        push(SearchFragment.newInstance(query, color, true));
    }

    public void openSettings() { push(new SettingsFragment()); }

    public void openAccount() { nav.setSelectedItemId(R.id.tab_account); }

    /**
     * Logs out keeping accounts separate: backs the boards up to the account, then clears them from
     * this phone so the next account sees only its own. Offers to log out anyway if offline.
     */
    public void logOut() {
        notify("Backing up your boards…", null, null);
        com.example.pinspire.data.CloudSync sync = com.example.pinspire.data.CloudSync.get(this);
        sync.logOut(err -> {
            if (err == null) { showAccountHome(); notify("Logged out. Your boards are saved to your account.", null, null); return; }
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("Log out anyway?")
                    .setMessage(err + "\n\nIf you log out now, changes made since the last sync are removed from this phone and won't reach your account.")
                    .setNegativeButton("Stay logged in", null)
                    .setPositiveButton("Log out", (d, w) -> {
                        sync.logOutWithoutBackup();
                        showAccountHome();
                        notify("Logged out", null, null);
                    })
                    .show();
        });
    }

    /** Back to the Account tab's main page (the login form when signed out), closing any screens on top. */
    public void showAccountHome() {
        FragmentManager fm = getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        if (currentTab != R.id.tab_account) { nav.setSelectedItemId(R.id.tab_account); return; }
        if (fm.getBackStackEntryCount() > 0) fm.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
    }

    public void editPin(String id) { push(CreateFragment.newInstance(id)); }

    public void showSaveSheet(Pin p) {
        if (getSupportFragmentManager().isStateSaved()) return;
        PinCache.put(p);
        SaveSheet.newInstance(p.id).show(getSupportFragmentManager(), "save");
    }
}
