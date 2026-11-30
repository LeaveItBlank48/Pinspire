package com.example.pinspire.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.example.pinspire.MainActivity;
import com.example.pinspire.R;
import com.example.pinspire.data.Palettes;
import com.google.android.material.button.MaterialButton;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Color Lens: point the camera at anything and Pinspire reads its palette live. Capture keeps the
 * colors; tapping one finds ideas in that shade. Frames are analyzed on the phone and never stored.
 */
public class ColorLensFragment extends Fragment {
    private static final long ANALYZE_EVERY_MS = 350;

    private PreviewView preview;
    private ImageView frozenView;
    private LinearLayout swatches;
    private TextView hint, subhint;
    private MaterialButton primary, secondary;
    private View permissionPanel, panel, reticle;

    @Nullable private ExecutorService analyzer;
    @Nullable private ProcessCameraProvider provider;
    private volatile boolean frozen;
    private long lastAnalyzed;
    private int[] colors = new int[0];

    private final ActivityResultLauncher<String> askCamera =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) startCamera();
                else showPermission(true);
            });

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        return inflater.inflate(R.layout.fragment_color_lens, container, false);
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        preview = v.findViewById(R.id.preview);
        frozenView = v.findViewById(R.id.frozen);
        swatches = v.findViewById(R.id.swatches);
        hint = v.findViewById(R.id.hint);
        subhint = v.findViewById(R.id.subhint);
        primary = v.findViewById(R.id.primary);
        secondary = v.findViewById(R.id.secondary);
        permissionPanel = v.findViewById(R.id.permission);
        panel = v.findViewById(R.id.panel);
        reticle = v.findViewById(R.id.reticle);

        v.findViewById(R.id.close).setOnClickListener(x -> ((MainActivity) requireActivity()).goBack());
        primary.setOnClickListener(x -> { if (frozen) findIdeas(colors.length > 0 ? colors[0] : 0); else capture(); });
        secondary.setOnClickListener(x -> retake());
        renderSwatches();

        if (hasCamera()) startCamera();
        else askCamera.launch(Manifest.permission.CAMERA);
    }

    @Override public void onDestroyView() {
        super.onDestroyView();
        if (provider != null) provider.unbindAll();
        if (analyzer != null) analyzer.shutdown();
        analyzer = null;
    }

    private boolean hasCamera() {
        return ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- Camera ----------

    private void startCamera() {
        showPermission(false);
        Context c = requireContext();
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(c);
        future.addListener(() -> {
            if (getView() == null) return;
            try {
                provider = future.get();
                Preview p = new Preview.Builder().build();
                p.setSurfaceProvider(preview.getSurfaceProvider());
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();
                analyzer = Executors.newSingleThreadExecutor();
                analysis.setAnalyzer(analyzer, this::analyze);
                provider.unbindAll();
                provider.bindToLifecycle(getViewLifecycleOwner(), CameraSelector.DEFAULT_BACK_CAMERA, p, analysis);
            } catch (Exception e) {
                hint.setText("Camera unavailable");
                subhint.setText("Another app may be using it. Close it and try again.");
                primary.setEnabled(false);
            }
        }, ContextCompat.getMainExecutor(c));
    }

    /** Reads the palette from the middle of the frame a few times a second. Runs on the analyzer thread. */
    private void analyze(ImageProxy image) {
        try {
            long now = SystemClock.uptimeMillis();
            if (frozen || now - lastAnalyzed < ANALYZE_EVERY_MS) return;
            lastAnalyzed = now;
            Bitmap frame = image.toBitmap();
            int side = (int) (Math.min(frame.getWidth(), frame.getHeight()) * 0.6f);
            Bitmap center = Bitmap.createBitmap(frame, (frame.getWidth() - side) / 2, (frame.getHeight() - side) / 2, side, side);
            Bitmap small = Bitmap.createScaledBitmap(center, 96, 96, true);
            int[] found = Palettes.fromBitmap(small);
            if (small != center) small.recycle();
            if (center != frame) center.recycle();
            sortByHue(found);
            preview.post(() -> {
                if (frozen || getView() == null || found.length == 0) return;
                colors = found;
                renderSwatches();
            });
        } catch (Exception ignored) {
            // Skip a bad frame.
        } finally {
            image.close();
        }
    }

    /** Keeps swatches in a steady order (by hue, neutrals last) so they don't jump around between frames. */
    private static void sortByHue(int[] c) {
        Integer[] boxed = new Integer[c.length];
        for (int i = 0; i < c.length; i++) boxed[i] = c[i];
        Arrays.sort(boxed, (a, b) -> Float.compare(hueKey(a), hueKey(b)));
        for (int i = 0; i < c.length; i++) c[i] = boxed[i];
    }

    private static float hueKey(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        return hsv[1] < 0.15f ? 1000 + (1 - hsv[2]) : hsv[0];
    }

    // ---------- Capture ----------

    private void capture() {
        if (colors.length == 0) return;
        frozen = true;
        Bitmap still = preview.getBitmap();
        if (still != null) {
            frozenView.setImageBitmap(still);
            frozenView.setVisibility(View.VISIBLE);
        }
        reticle.setVisibility(View.GONE);
        hint.setText("Your palette");
        subhint.setText("Tap a color for ideas in that shade. Long-press to copy its hex code.");
        primary.setText("Find ideas");
        secondary.setVisibility(View.VISIBLE);
        renderSwatches();
    }

    private void retake() {
        frozen = false;
        frozenView.setVisibility(View.GONE);
        frozenView.setImageDrawable(null);
        reticle.setVisibility(View.VISIBLE);
        hint.setText("Point at anything colorful");
        subhint.setText("Colors update live. Tap Capture to keep them.");
        primary.setText("Capture");
        secondary.setVisibility(View.GONE);
    }

    private void findIdeas(int color) {
        if (color == 0) return;
        ((MainActivity) requireActivity()).openSearch(null, Palettes.nearestFilter(color));
    }

    // ---------- UI ----------

    private void renderSwatches() {
        Context c = requireContext();
        swatches.removeAllViews();
        int count = Math.max(colors.length, 5);
        for (int i = 0; i < count; i++) {
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            boolean has = i < colors.length;
            int color = has ? colors[i] : Ui.color(c, R.color.surface2);
            cell.addView(Ui.swatch(c, color, 48));
            TextView hex = new TextView(c);
            hex.setText(has ? Palettes.hex(color) : "—");
            hex.setTextSize(11);
            hex.setTextColor(Ui.color(c, R.color.muted));
            hex.setPadding(0, Ui.dp(c, 6), 0, 0);
            cell.addView(hex);
            if (has) {
                cell.setContentDescription("Color " + Palettes.hex(color) + ", " + Palettes.nearestFilter(color));
                cell.setOnClickListener(x -> { if (frozen) findIdeas(color); else capture(); });
                cell.setOnLongClickListener(x -> { copyHex(color); return true; });
            }
            swatches.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        primary.setEnabled(colors.length > 0);
    }

    private void copyHex(int color) {
        ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Color", Palettes.hex(color)));
        MainActivity.notify("Copied " + Palettes.hex(color), null, null);
    }

    private void showPermission(boolean denied) {
        permissionPanel.setVisibility(denied ? View.VISIBLE : View.GONE);
        panel.setVisibility(denied ? View.GONE : View.VISIBLE);
        reticle.setVisibility(denied ? View.GONE : View.VISIBLE);
        if (!denied) return;
        MaterialButton allow = requireView().findViewById(R.id.allow);
        boolean canAsk = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        allow.setText(canAsk ? "Allow camera" : "Open settings");
        allow.setOnClickListener(x -> {
            if (canAsk) askCamera.launch(Manifest.permission.CAMERA);
            else startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().getPackageName(), null)));
        });
    }

    @Override public void onResume() {
        super.onResume();
        // Coming back from system settings with the permission granted.
        if (permissionPanel != null && permissionPanel.getVisibility() == View.VISIBLE && hasCamera()) startCamera();
    }
}
