package com.example.pinspire.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.AppExecutors;
import com.example.pinspire.data.Palettes;
import com.example.pinspire.data.SoundAnalyzer;
import com.google.android.material.progressindicator.LinearProgressIndicator;

/**
 * Sound Lens: listens for 8 seconds, then shows the sound's mood and a matching palette.
 * Audio is analyzed in memory on the phone and never saved or uploaded.
 */
public class SoundLensFragment extends Fragment {
    private static final int SECONDS = 8;
    private static final int BARS = 24;

    private TextView status, substatus, mood, words, details;
    private View mic, result;
    private LinearLayout meter, swatches;
    private LinearProgressIndicator progress;
    private volatile boolean listening;
    @Nullable private SoundAnalyzer.Result last;

    private final ActivityResultLauncher<String> askMic =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) listen();
                else micDenied();
            });

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        return inflater.inflate(R.layout.fragment_sound_lens, container, false);
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        status = v.findViewById(R.id.status);
        substatus = v.findViewById(R.id.substatus);
        mood = v.findViewById(R.id.mood);
        words = v.findViewById(R.id.words);
        details = v.findViewById(R.id.details);
        mic = v.findViewById(R.id.mic);
        result = v.findViewById(R.id.result);
        meter = v.findViewById(R.id.meter);
        swatches = v.findViewById(R.id.swatches);
        progress = v.findViewById(R.id.progress);
        v.findViewById(R.id.back).setOnClickListener(x -> ((MainActivity) requireActivity()).goBack());
        mic.setOnClickListener(x -> start());
        v.findViewById(R.id.find).setOnClickListener(x -> {
            if (last != null) ((MainActivity) requireActivity()).openSearch(last.query, null);
        });
        buildMeter();
    }

    @Override public void onDestroyView() {
        super.onDestroyView();
        listening = false; // stops the recording thread
    }

    private void start() {
        if (listening) return;
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen();
        else askMic.launch(Manifest.permission.RECORD_AUDIO);
    }

    private void micDenied() {
        boolean canAsk = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
        status.setText("Sound Lens needs the microphone");
        substatus.setText(canAsk ? "Tap the mic to allow it. Audio is analyzed on your phone and never saved or uploaded."
                : "Allow the microphone for Pinspire in system settings. Audio never leaves your phone.");
        if (!canAsk) mic.setOnClickListener(x -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", requireContext().getPackageName(), null))));
    }

    @SuppressLint("MissingPermission") // checked in start()
    private void listen() {
        mic.setOnClickListener(x -> start());
        int rate = SoundAnalyzer.SAMPLE_RATE;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) { status.setText("Microphone unavailable"); return; }
        listening = true;
        result.setVisibility(View.GONE);
        meter.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        progress.setProgressCompat(0, false);
        mic.setAlpha(0.6f);
        status.setText("Listening…");
        substatus.setText("Hold your phone near the music.");

        short[] pcm = new short[rate * SECONDS];
        AppExecutors.io(() -> {
            AudioRecord rec = null;
            int total = 0;
            String error = null;
            try {
                rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate / 5) * 2);
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException();
                rec.startRecording();
                short[] chunk = new short[rate / 10];
                while (listening && total < pcm.length) {
                    int n = rec.read(chunk, 0, Math.min(chunk.length, pcm.length - total));
                    if (n <= 0) break;
                    System.arraycopy(chunk, 0, pcm, total, n);
                    total += n;
                    double sq = 0;
                    for (int i = 0; i < n; i++) sq += (chunk[i] / 32768.0) * (chunk[i] / 32768.0);
                    double level = Math.min(1, Math.sqrt(sq / n) * 6);
                    int pct = total * 100 / pcm.length;
                    AppExecutors.main(() -> { if (listening && getView() != null) { pushLevel(level); progress.setProgressCompat(pct, true); } });
                }
            } catch (Exception e) {
                error = "Couldn't use the microphone. Another app may be using it.";
            } finally {
                if (rec != null) { try { rec.stop(); } catch (Exception ignored) { } rec.release(); }
            }
            if (!listening) return; // left the screen
            if (error != null) { final String err = error; AppExecutors.main(() -> finish(null, err)); return; }
            AppExecutors.main(() -> { if (getView() != null) { status.setText("Reading the mood…"); substatus.setText(""); } });
            SoundAnalyzer.Result r = SoundAnalyzer.analyze(pcm, total);
            AppExecutors.main(() -> finish(r, null));
        });
    }

    private void finish(@Nullable SoundAnalyzer.Result r, @Nullable String error) {
        listening = false;
        if (getView() == null) return;
        mic.setAlpha(1f);
        meter.setVisibility(View.INVISIBLE);
        progress.setVisibility(View.INVISIBLE);
        if (error != null) { status.setText("Something went wrong"); substatus.setText(error); return; }
        if (r == null || r.tooQuiet) {
            status.setText("Couldn't hear much");
            substatus.setText("Turn the music up or move closer, then tap the mic again.");
            return;
        }
        last = r;
        status.setText("Tap the mic to listen again");
        substatus.setText("");
        mood.setText(r.mood);
        words.setText(r.words);
        details.setText(r.details());
        showSwatches(r.palette);
        result.setVisibility(View.VISIBLE);
    }

    private void showSwatches(int[] palette) {
        Context c = requireContext();
        swatches.removeAllViews();
        for (int color : palette) {
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.addView(Ui.swatch(c, color, 46));
            TextView hex = new TextView(c);
            hex.setText(Palettes.hex(color));
            hex.setTextSize(11);
            hex.setTextColor(Ui.color(c, R.color.muted));
            hex.setPadding(0, Ui.dp(c, 6), 0, 0);
            cell.addView(hex);
            cell.setContentDescription("Color " + Palettes.hex(color) + ", " + Palettes.nearestFilter(color));
            cell.setOnClickListener(x -> ((MainActivity) requireActivity()).openSearch(null, Palettes.nearestFilter(color)));
            cell.setOnLongClickListener(x -> {
                ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Color", Palettes.hex(color)));
                MainActivity.notify("Copied " + Palettes.hex(color), null, null);
                return true;
            });
            swatches.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    // ---------- Level meter ----------

    private void buildMeter() {
        Context c = requireContext();
        for (int i = 0; i < BARS; i++) {
            View bar = new View(c);
            GradientDrawable g = new GradientDrawable();
            g.setColor(Ui.color(c, R.color.spark));
            g.setCornerRadius(Ui.dp(c, 3));
            bar.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, 5), Ui.dp(c, 6));
            lp.setMarginStart(Ui.dp(c, 2));
            lp.setMarginEnd(Ui.dp(c, 2));
            meter.addView(bar, lp);
        }
    }

    /** Scrolls the bars left and adds the newest level on the right. */
    private void pushLevel(double level) {
        Context c = requireContext();
        for (int i = 0; i < BARS - 1; i++) {
            View a = meter.getChildAt(i), b = meter.getChildAt(i + 1);
            a.getLayoutParams().height = b.getLayoutParams().height;
        }
        meter.getChildAt(BARS - 1).getLayoutParams().height = Ui.dp(c, 6) + (int) (level * Ui.dp(c, 48));
        meter.requestLayout();
    }
}
