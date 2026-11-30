package com.example.pinspire.data;

import android.graphics.Color;

import java.util.Locale;

/**
 * Sound Lens: turns a few seconds of audio into a mood and a color palette, entirely on the phone.
 *
 * Measured: loudness (energy), spectral centroid (bright vs warm/bassy), tempo (onset autocorrelation)
 * and key/mode (chroma vs Krumhansl major/minor profiles). These map onto two axes, energy and
 * positivity ("valence"), which pick the mood words and the palette. It reads the feel of the sound,
 * not the song's identity, so the result is an informed guess.
 */
public final class SoundAnalyzer {
    public static final int SAMPLE_RATE = 22050;
    private static final int FRAME = 2048;
    private static final int HOP = 512;

    private static final String[] NOTES = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
    // Krumhansl-Kessler key profiles.
    private static final double[] MAJOR = {6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88};
    private static final double[] MINOR = {6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17};

    public static final class Result {
        public boolean tooQuiet;
        public int bpm;
        public String key = "";
        public boolean major;
        /** 0..1 */
        public double energy, brightness, valence;
        public String mood = "", words = "", query = "";
        public int[] palette = new int[0];

        public String details() {
            return String.format(Locale.US, "~%d BPM · %s %s · %s", bpm, key, major ? "major" : "minor",
                    brightness > 0.55 ? "bright" : brightness < 0.35 ? "warm & bassy" : "balanced");
        }
    }

    private SoundAnalyzer() {}

    /** Analyzes mono 16-bit samples recorded at {@link #SAMPLE_RATE}. Slow: call off the main thread. */
    public static Result analyze(short[] pcm, int length) {
        Result r = new Result();
        int frames = (length - FRAME) / HOP;
        if (frames < 20) { r.tooQuiet = true; return r; }

        double[] window = new double[FRAME];
        for (int i = 0; i < FRAME; i++) window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FRAME - 1));
        double[] re = new double[FRAME], im = new double[FRAME];
        double[] prevMag = new double[FRAME / 2];
        double[] flux = new double[frames];
        double[] chroma = new double[12];
        double rmsSum = 0, centroidSum = 0, centroidWeight = 0;
        double binHz = (double) SAMPLE_RATE / FRAME;

        for (int f = 0; f < frames; f++) {
            int off = f * HOP;
            double sq = 0;
            for (int i = 0; i < FRAME; i++) {
                double s = pcm[off + i] / 32768.0;
                sq += s * s;
                re[i] = s * window[i];
                im[i] = 0;
            }
            double rms = Math.sqrt(sq / FRAME);
            rmsSum += rms;
            fft(re, im);
            double num = 0, den = 0, fl = 0;
            for (int k = 1; k < FRAME / 2; k++) {
                double mag = Math.hypot(re[k], im[k]);
                double hz = k * binHz;
                num += hz * mag;
                den += mag;
                double d = mag - prevMag[k];
                if (d > 0) fl += d;
                prevMag[k] = mag;
                // Chroma from 55 Hz to 2 kHz (where pitch is clearest).
                if (hz >= 55 && hz <= 2000) {
                    double midi = 69 + 12 * Math.log(hz / 440.0) / Math.log(2);
                    int pc = ((int) Math.round(midi) % 12 + 12) % 12;
                    chroma[pc] += mag * mag;
                }
            }
            flux[f] = fl;
            if (den > 0) { centroidSum += (num / den) * rms; centroidWeight += rms; }
        }

        double meanRms = rmsSum / frames;
        double db = 20 * Math.log10(Math.max(meanRms, 1e-6));
        if (db < -52) { r.tooQuiet = true; return r; }

        // Loudness: about -45 dBFS (quiet) .. -12 dBFS (loud) through a phone mic.
        double loud = clamp((db + 45) / 33.0);
        double centroid = centroidWeight > 0 ? centroidSum / centroidWeight : 1000;
        r.brightness = clamp((centroid - 900) / 2600.0);
        r.bpm = tempo(flux);
        double tempoNorm = clamp((r.bpm - 70) / 90.0);

        // Key: best-correlating major/minor profile over all 12 roots.
        double best = -2;
        for (int root = 0; root < 12; root++) {
            double cMaj = corr(chroma, MAJOR, root), cMin = corr(chroma, MINOR, root);
            if (cMaj > best) { best = cMaj; r.key = NOTES[root]; r.major = true; }
            if (cMin > best) { best = cMin; r.key = NOTES[root]; r.major = false; }
        }

        // Onset density adds to energy (busy, percussive music feels more energetic).
        double fluxMean = 0, fluxVar = 0;
        for (double v : flux) fluxMean += v;
        fluxMean /= flux.length;
        for (double v : flux) fluxVar += (v - fluxMean) * (v - fluxMean);
        double punch = clamp(Math.sqrt(fluxVar / flux.length) / (fluxMean + 1e-9) / 1.5);

        r.energy = clamp(0.45 * loud + 0.35 * tempoNorm + 0.20 * punch);
        r.valence = clamp(0.45 * (r.major ? 1 : 0) + 0.30 * r.brightness + 0.25 * tempoNorm);
        describe(r);
        return r;
    }

    /** Tempo from autocorrelation of the onset envelope, 60–180 BPM. */
    private static int tempo(double[] flux) {
        int n = flux.length;
        double mean = 0;
        for (double v : flux) mean += v;
        mean /= n;
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = Math.max(0, flux[i] - mean);
        double framesPerSec = (double) SAMPLE_RATE / HOP;
        int minLag = (int) Math.floor(framesPerSec * 60 / 180), maxLag = (int) Math.ceil(framesPerSec * 60 / 60);
        double best = -1;
        int bestLag = minLag;
        for (int lag = minLag; lag <= Math.min(maxLag, n - 1); lag++) {
            double s = 0;
            for (int i = lag; i < n; i++) s += x[i] * x[i - lag];
            s /= (n - lag);
            // Gentle preference for common tempos around 120 BPM.
            double bpm = framesPerSec * 60 / lag;
            s *= Math.exp(-0.5 * Math.pow(Math.log(bpm / 120) / Math.log(2) / 1.2, 2));
            if (s > best) { best = s; bestLag = lag; }
        }
        return (int) Math.round(framesPerSec * 60 / bestLag);
    }

    private static double corr(double[] chroma, double[] profile, int root) {
        double ma = 0, mb = 0;
        for (int i = 0; i < 12; i++) { ma += chroma[i]; mb += profile[i]; }
        ma /= 12; mb /= 12;
        double num = 0, da = 0, dbb = 0;
        for (int i = 0; i < 12; i++) {
            double a = chroma[(i + root) % 12] - ma, b = profile[i] - mb;
            num += a * b; da += a * a; dbb += b * b;
        }
        return da == 0 || dbb == 0 ? 0 : num / Math.sqrt(da * dbb);
    }

    /** Mood words, search query and palette from energy × valence (+ brightness for lightness). */
    private static void describe(Result r) {
        boolean hiE = r.energy >= 0.5, hiV = r.valence >= 0.5;
        float[] hues;
        float sat, val;
        if (hiE && hiV) {
            r.mood = r.energy > 0.75 ? "Euphoric" : "Upbeat";
            r.words = "joyful · sunny · playful";
            r.query = "vibrant summer";
            hues = new float[]{48, 18, 340, 175, 28};
        } else if (hiE) {
            r.mood = r.energy > 0.75 ? "Intense" : "Dramatic";
            r.words = "bold · edgy · electric";
            r.query = "dark neon";
            hues = new float[]{350, 280, 8, 220, 320};
        } else if (hiV) {
            r.mood = r.energy < 0.25 ? "Serene" : "Dreamy";
            r.words = "calm · soft · hopeful";
            r.query = "dreamy pastel";
            hues = new float[]{265, 25, 150, 200, 330};
        } else {
            r.mood = r.energy < 0.25 ? "Melancholy" : "Moody";
            r.words = "nostalgic · rainy · introspective";
            r.query = "moody aesthetic";
            hues = new float[]{220, 260, 185, 300, 30};
        }
        // Energy drives saturation; brightness of the sound drives lightness.
        sat = (float) (0.25 + 0.6 * r.energy);
        val = (float) (0.35 + 0.55 * (hiV ? 0.6 + 0.4 * r.brightness : 0.2 + 0.5 * r.brightness));
        if (hiV && !hiE) sat *= 0.55f; // pastels
        r.palette = new int[hues.length];
        for (int i = 0; i < hues.length; i++) {
            float s = Math.max(0.08f, Math.min(1f, sat * (i % 2 == 0 ? 1f : 0.8f)));
            float v = Math.max(0.12f, Math.min(1f, val * (i == 3 ? 0.75f : i == 4 ? 1.1f : 1f)));
            r.palette[i] = Color.HSVToColor(new float[]{hues[i], s, v});
        }
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }

    /** In-place radix-2 FFT (n must be a power of two). */
    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = i + k + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                    double nr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = nr;
                }
            }
        }
    }
}
