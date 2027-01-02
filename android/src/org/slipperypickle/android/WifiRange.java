package org.slipperypickle.android;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.wifi.ScanResult;
import android.net.wifi.rtt.RangingRequest;
import android.net.wifi.rtt.RangingResult;
import android.net.wifi.rtt.RangingResultCallback;
import android.net.wifi.rtt.WifiRttManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.slipperypickle.core.Engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * ACTIVE tool: distance to ONE Wi-Fi access point with the standard time-of-flight exchange
 * (IEEE 802.11mc Fine Timing Measurement, "Wi-Fi RTT"; 802.11az where the phone and AP have it).
 * Works only with access points that advertise they answer it. Like the other active tools it is
 * reachable only with Active mode on, for a device the user tapped, after a confirmation.
 *
 * Choices taken from the literature (see docs/PAPERS.md at the top of the repository):
 *  - Several rounds, then the MEDIAN: single readings jump with reflections (Ibrahim et al. 2018).
 *  - The spread is shown next to the result, and a negative reading is shown as "under 1 m":
 *    uncalibrated chipsets read short at close range (Ibrahim et al. 2018).
 *  - The channel width is shown, with a caution on 20 MHz where errors reach several metres
 *    (Singh et al. 2023: error roughly halves each time the width doubles).
 *  - No one-sided ranging to access points that do not support it (less accurate; survey 2025).
 *  - The result is worded as an estimate: the 802.11mc exchange is unprotected and can be altered
 *    (Schepers et al. 2021), and measuring makes the phone transmit, which a nearby observer can
 *    use to place it (Schepers & Ranganathan 2022). Hence Active mode, and one run per tap.
 */
final class WifiRange {
    static final WifiRange I = new WifiRange();
    private WifiRange() {}
    private static final int ROUNDS = 5, GAP_MS = 350, TIMEOUT_MS = 20_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String[]> lines = new ArrayList<>();
    private final List<Integer> mm = new ArrayList<>(), sd = new ArrayList<>();
    private boolean busy, done, ok;
    private String mac = "", label = "", message = "", phase = "";
    private int run, round, attempted, succeeded, lastRssi;
    private ScanResult ap;
    private WifiRttManager rtt;
    private Context ctx;

    synchronized String statusJson() {
        StringBuilder s = new StringBuilder("{\"busy\":").append(busy).append(",\"done\":").append(done).append(",\"ok\":").append(ok)
            .append(",\"kind\":\"range\",\"mac\":").append(Engine.q(mac)).append(",\"label\":").append(Engine.q(label))
            .append(",\"phase\":").append(Engine.q(phase)).append(",\"message\":").append(Engine.q(message)).append(",\"lines\":[");
        for (int i = 0; i < lines.size(); i++) s.append(i > 0 ? "," : "").append("[").append(Engine.q(lines.get(i)[0])).append(",").append(Engine.q(lines.get(i)[1])).append("]");
        return s.append("]}").toString();
    }

    /** true when this phone can measure at all (hardware + Android 9) */
    static boolean supported(Context c) {
        return Build.VERSION.SDK_INT >= 28 && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI_RTT);
    }
    /** which ranging standard an access point advertises, or "" */
    static String standard(ScanResult r) {
        if (Build.VERSION.SDK_INT >= 35) try { if (r.is80211azNtbResponder()) return "802.11az"; } catch (Throwable ignored) { }
        return r.is80211mcResponder() ? "802.11mc" : "";
    }
    static int widthMhz(ScanResult r) {
        switch (r.channelWidth) {
            case ScanResult.CHANNEL_WIDTH_20MHZ: return 20;
            case ScanResult.CHANNEL_WIDTH_40MHZ: return 40;
            case ScanResult.CHANNEL_WIDTH_80MHZ: case ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ: return 80;
            case ScanResult.CHANNEL_WIDTH_160MHZ: return 160;
            case 5: return 320;                     // CHANNEL_WIDTH_320MHZ (Android 13+)
            default: return 0;
        }
    }

    synchronized void start(Context context, String mac, String label) {
        if (busy) return;
        this.mac = mac; this.label = label == null ? "" : label; ctx = context.getApplicationContext();
        lines.clear(); mm.clear(); sd.clear(); done = false; ok = false; message = ""; round = 0; attempted = 0; succeeded = 0; lastRssi = 0;
        ap = ScanService.aps.get(mac);
        if (!supported(ctx)) { finish(false, "This phone has no Wi-Fi distance measurement (Wi-Fi RTT) hardware."); return; }
        if (ap == null) { finish(false, "This access point has not been heard by the current scan."); return; }
        if (standard(ap).isEmpty()) { finish(false, "This access point does not offer distance measurement."); return; }
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED) {
            finish(false, "The Nearby devices permission is needed. Switch Active mode off and on again to be asked for it."); return;
        }
        rtt = (WifiRttManager) ctx.getSystemService(Context.WIFI_RTT_RANGING_SERVICE);
        if (rtt == null || !rtt.isAvailable()) { finish(false, "Wi-Fi distance measurement is unavailable right now. Wi-Fi and Location must both be switched on."); return; }
        busy = true;
        final int id = ++run;
        handler.postDelayed(() -> { synchronized (WifiRange.this) { if (id == run && busy) conclude(); } }, TIMEOUT_MS);
        nextRound();
    }

    private void nextRound() {
        if (round >= ROUNDS) { conclude(); return; }
        round++;
        phase = "Measuring... round " + round + " of " + ROUNDS;
        final int id = run;
        try {
            RangingRequest req = new RangingRequest.Builder().addAccessPoint(ap).build();
            rtt.startRanging(req, ctx.getMainExecutor(), new RangingResultCallback() {
                @Override public void onRangingFailure(int code) { step(id, null); }
                @Override public void onRangingResults(List<RangingResult> results) { step(id, results); }
            });
        } catch (SecurityException | IllegalArgumentException e) { conclude(); }
    }

    private void step(int id, List<RangingResult> results) {
        synchronized (this) {
            if (id != run || !busy) return;
            if (results != null) for (RangingResult r : results) {
                if (r.getStatus() != RangingResult.STATUS_SUCCESS) continue;
                mm.add(r.getDistanceMm()); sd.add(r.getDistanceStdDevMm()); lastRssi = r.getRssi();
                attempted += r.getNumAttemptedMeasurements(); succeeded += r.getNumSuccessfulMeasurements();
            }
            handler.postDelayed(() -> { synchronized (WifiRange.this) { if (id == run && busy) nextRound(); } }, GAP_MS);
        }
    }

    private static String metres(int millimetres) { return String.format(Locale.US, "%.1f m", millimetres / 1000.0); }

    private void conclude() {
        if (mm.isEmpty()) { finish(false, "No answer. The access point did not reply to the distance request; it may be too far, busy, or have the feature switched off."); return; }
        List<Integer> sorted = new ArrayList<>(mm);
        Collections.sort(sorted);
        int median = sorted.get(sorted.size() / 2), lo = sorted.get(0), hi = sorted.get(sorted.size() - 1);
        int width = widthMhz(ap);
        lines.add(new String[]{"Distance", median < 1000 ? "under 1 m" : "about " + metres(median)});
        lines.add(new String[]{"Readings", mm.size() + " of " + ROUNDS + " rounds, from " + metres(Math.max(lo, 0)) + " to " + metres(Math.max(hi, 0))});
        long s = 0; for (int v : sd) s += v;
        lines.add(new String[]{"Scatter in a round", "\u00b1" + metres((int) (s / sd.size()))});
        if (attempted > 0) lines.add(new String[]{"Exchanges", succeeded + " of " + attempted + " answered"});
        lines.add(new String[]{"Standard", standard(ap) + (width > 0 ? ", " + width + " MHz channel" : "")});
        if (lastRssi != 0) lines.add(new String[]{"Signal", lastRssi + " dBm"});
        String note = "An estimate, typically within 1 to 2 m in clear line of sight. Walls and reflections usually make it read longer.";
        if (width == 20) note += " This access point uses a narrow 20 MHz channel, where errors of several metres are common.";
        if (hi - lo > 3000) note += " The readings disagree by more than 3 m, so there is probably no clear path to it.";
        note += " The exchange is not protected, so do not treat it as proof of where the access point is.";
        finish(true, note);
    }

    private void finish(boolean success, String msg) { ok = success; message = msg; done = true; busy = false; phase = ""; run++; }
}
