package com.example.pinspire.data;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.example.pinspire.MainActivity;
import com.example.pinspire.R;

import java.util.Calendar;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Optional daily notification with today's Daily Spark, skipped once you've already sparked that day. */
public final class SparkReminder {
    private static final String PREFS = "spark_reminder";
    private static final String WORK = "spark_reminder";
    private static final String CHANNEL = "daily_spark";
    public static final int DEFAULT_MINUTES = 9 * 60;

    private SparkReminder() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }

    /** Minutes after midnight. */
    public static int time(Context c) { return prefs(c).getInt("minutes", DEFAULT_MINUTES); }

    /** Whether we've already offered the reminder (after the first spark save). */
    public static boolean offered(Context c) { return prefs(c).getBoolean("offered", false); }

    public static void markOffered(Context c) { prefs(c).edit().putBoolean("offered", true).apply(); }

    public static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean("enabled", on).putBoolean("offered", true).apply();
        schedule(c);
    }

    public static void setTime(Context c, int minutes) {
        prefs(c).edit().putInt("minutes", minutes).apply();
        schedule(c);
    }

    public static String label(Context c) {
        int m = time(c);
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, m / 60);
        cal.set(Calendar.MINUTE, m % 60);
        return android.text.format.DateFormat.getTimeFormat(c).format(cal.getTime());
    }

    /** Can notifications be shown right now (Android 13+ asks for permission)? */
    public static boolean canNotify(Context c) {
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return NotificationManagerCompat.from(c).areNotificationsEnabled();
    }

    /** (Re)schedules the next reminder, or cancels it when turned off. */
    public static void schedule(Context c) { schedule(c, ExistingWorkPolicy.REPLACE); }

    private static void schedule(Context c, ExistingWorkPolicy policy) {
        WorkManager wm = WorkManager.getInstance(c.getApplicationContext());
        if (!enabled(c)) { wm.cancelUniqueWork(WORK); return; }
        Calendar now = Calendar.getInstance();
        Calendar next = (Calendar) now.clone();
        int m = time(c);
        next.set(Calendar.HOUR_OF_DAY, m / 60);
        next.set(Calendar.MINUTE, m % 60);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (!next.after(now)) next.add(Calendar.DAY_OF_YEAR, 1);
        long delay = next.getTimeInMillis() - now.getTimeInMillis();
        OneTimeWorkRequest req = new OneTimeWorkRequest.Builder(Work.class)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .build();
        wm.enqueueUniqueWork(WORK, policy, req);
    }

    private static boolean sparkedToday(Context c) {
        SharedPreferences repo = c.getApplicationContext().getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
        return repo.getLong("sparkDay", -10) == PinRepository.today();
    }

    private static int streak(Context c) {
        SharedPreferences repo = c.getApplicationContext().getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
        long last = repo.getLong("sparkDay", -10);
        return last >= PinRepository.today() - 1 ? repo.getInt("sparkStreak", 0) : 0;
    }

    static void show(Context c) {
        if (!canNotify(c) || sparkedToday(c)) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Daily Spark", NotificationManager.IMPORTANCE_DEFAULT));
        }
        Discovery.Spark spark = Discovery.todaysSpark();
        int streak = streak(c);
        String text = spark.prompt + (streak > 0 ? String.format(Locale.US, " · Keep your %d-day streak going", streak) : "");
        Intent open = new Intent(c, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_SPARK, true);
        PendingIntent pi = PendingIntent.getActivity(c, 7, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_spark)
                .setContentTitle("Today's spark: " + spark.title + " ✦")
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true);
        try {
            NotificationManagerCompat.from(c).notify(7, b.build());
        } catch (SecurityException ignored) {
            // Permission was revoked between the check and now.
        }
    }

    /** Posts today's reminder, then schedules tomorrow's. */
    public static class Work extends Worker {
        public Work(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

        @NonNull @Override public Result doWork() {
            Context c = getApplicationContext();
            if (enabled(c)) show(c);
            // Queue tomorrow's after this one finishes (REPLACE would cancel this running job).
            if (enabled(c)) schedule(c, ExistingWorkPolicy.APPEND_OR_REPLACE);
            return Result.success();
        }
    }
}
