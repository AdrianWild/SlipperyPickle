package org.slipperypickle.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.LocationManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.slipperypickle.core.Engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Listens. A foreground service (so Android keeps it alive with the screen off) that hands every
 * Bluetooth advert and Wi-Fi scan result to the Engine. This class never connects to or transmits
 * at a device; the only code that does is ActiveTools, behind the Active mode switch.
 */
public class ScanService extends Service {
    private static final String CH_SCAN = "scan", CH_ALERT = "alerts";
    private static final int WIFI_EVERY_MS = 40_000;      // Android allows a foreground app 4 Wi-Fi scans per 2 minutes
    // Android silently stops delivering results to a scan that has run "too long" (it is moved to
    // "opportunistic"): after 30 minutes on stock Android, after 5 minutes on some makers' builds
    // (seen on the test phone). So the scan is renewed well inside that limit, and a watchdog renews
    // it early if results stop arriving anyway.
    // How long a scan lasts differs a lot: on the test phone an unfiltered scan was demoted 30 seconds
    // after each start. So the watchdog also LEARNS it: when results were flowing and then stop, the
    // scan is restarted at once and the next ones are renewed a little before that age.
    private static final int BLE_RENEW_MS = 4 * 60_000, BLE_CHECK_MS = 3_000, BLE_QUIET_MS = 60_000,
        BLE_STALL_MS = 8_000, BLE_MIN_RUN_MS = 12_000, BLE_FLOWING = 20;
    private volatile long lastBleResult, bleStartedAt;
    private volatile int bleResults, bleRenewMs = BLE_RENEW_MS;
    static volatile boolean running;
    /** devices heard by this scan, newest last, so an active tool can connect with the right address type */
    static final java.util.Map<String, android.bluetooth.BluetoothDevice> devices = java.util.Collections.synchronizedMap(
        new java.util.LinkedHashMap<String, android.bluetooth.BluetoothDevice>(256, 0.75f, true) {
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, android.bluetooth.BluetoothDevice> e) { return size() > 600; }
        });

    private Engine engine;
    private BluetoothLeScanner scanner;
    private boolean scanStarted, filtered;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int alertId = 100;

    private final ScanCallback callback = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) { feed(r); }
        @Override public void onBatchScanResults(List<ScanResult> results) { for (ScanResult r : results) feed(r); }
        @Override public void onScanFailed(int code) { scanStarted = false; engine.statusNote = "Bluetooth scan could not start (code " + code + ")."; }
    };

    /** access points from the latest Wi-Fi scans, for the active distance tool */
    static final java.util.Map<String, android.net.wifi.ScanResult> aps = new java.util.concurrent.ConcurrentHashMap<>();

    private void feed(ScanResult r) {
        lastBleResult = android.os.SystemClock.elapsedRealtime();
        bleResults++;
        if (r.getDevice() == null || r.getScanRecord() == null) return;
        int addrType = -1;
        if (Build.VERSION.SDK_INT >= 35) {                 // public / random is only reported from Android 15
            int t = r.getDevice().getAddressType();
            addrType = t == 0 ? 0 : t == 1 ? 1 : -1;
        }
        devices.put(r.getDevice().getAddress().toUpperCase(), r.getDevice());
        engine.observeBle(r.getDevice().getAddress(), r.getRssi(), r.getScanRecord().getBytes(), addrType, r.isConnectable(), r.getTimestampNanos() / 1_000_000);
    }

    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (a == null) return;
            if (a.equals(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)) readWifi();
            else restartBle();                             // screen on/off, Bluetooth switched on/off, location toggled
        }
    };
    private final Runnable wifiLoop = new Runnable() {
        @Override public void run() {
            try {
                WifiManager w = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (w != null && w.isWifiEnabled()) w.startScan();
            } catch (Exception ignored) { }
            handler.postDelayed(this, WIFI_EVERY_MS);
        }
    };

    private final Runnable bleWatch = new Runnable() {
        @Override public void run() {
            long now = android.os.SystemClock.elapsedRealtime();
            // filtered (screen-off, tags only) scans can be legitimately quiet, so only their age counts
            // a Bluetooth Classic search borrows the radio: silence during it is not a stalled scan
            if (ClassicScan.I.searching()) lastBleResult = now;
            long age = now - bleStartedAt, silent = now - lastBleResult;
            boolean old = age > (filtered ? BLE_RENEW_MS : bleRenewMs);
            boolean quiet = !filtered && age > BLE_QUIET_MS && silent > BLE_QUIET_MS;
            // results were arriving steadily and stopped: Android has demoted this scan
            boolean stalled = !filtered && bleResults >= BLE_FLOWING && age > BLE_MIN_RUN_MS && silent > BLE_STALL_MS;
            if (scanStarted && stalled) {
                long lived = lastBleResult - bleStartedAt;
                if (lived > 15_000 && lived < BLE_RENEW_MS) bleRenewMs = (int) Math.max(20_000, Math.min(bleRenewMs, lived - 6_000));
            }
            if (scanStarted && (old || quiet || stalled)) restartBle();
            handler.postDelayed(this, BLE_CHECK_MS);
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        engine = App.engine(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_SCAN, "Scanning", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_ALERT, "Tracker tag alerts", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = new Notification.Builder(this, CH_SCAN).setSmallIcon(R.drawable.ic_radar)
            .setContentTitle("SlipperyPickle is listening").setContentText("Passive Bluetooth + Wi-Fi scan. Nothing is sent to nearby devices.")
            .setContentIntent(open()).setOngoing(true).build();
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION | ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(1, n);
        } catch (Exception e) {                            // e.g. permission withdrawn between the tap and here
            engine.statusNote = "Android refused to start the scan service: " + e.getMessage();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON); f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED); f.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
            f.addAction(LocationManager.MODE_CHANGED_ACTION);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(events, f, Context.RECEIVER_EXPORTED); else registerReceiver(events, f);
            engine.listener = this::alert;
            engine.scanning = true;
            SnapWhere.I.sync(this, engine);
            restartBle();
            RootAdapter.I.resume(this, engine);            // the radios that were listening when scanning was paused
            handler.post(wifiLoop);
            handler.postDelayed(bleWatch, BLE_CHECK_MS);
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(events); } catch (Exception ignored) { }
        stopBle();
        RootAdapter.I.pause();
        engine.scanning = false;
        SnapWhere.I.sync(this, engine);
        engine.listener = null;
        engine.statusNote = "";
        super.onDestroy();
    }

    private PendingIntent open() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private boolean granted(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void stopBle() {
        if (scanner != null && scanStarted) try { scanner.stopScan(callback); } catch (Exception ignored) { }
        scanStarted = false;
    }

    /** (Re)start the Bluetooth scan to match the current state: screen on = everything, screen off = tags only. */
    private void restartBle() {
        handler.removeCallbacks(restart);
        handler.postDelayed(restart, 400);                 // debounce: Android blocks apps that restart scans too often
    }
    private final Runnable restart = new Runnable() { @Override public void run() {
        stopBle();
        StringBuilder note = new StringBuilder();
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 28 && lm != null && !lm.isLocationEnabled()) note.append("Location is switched off - Android returns no scan results without it. ");
        if (Build.VERSION.SDK_INT >= 31 && !granted("android.permission.BLUETOOTH_SCAN")) note.append("The Nearby devices permission is missing. ");
        else if (ad == null) note.append("This device has no Bluetooth. ");
        else if (!ad.isEnabled()) note.append("Bluetooth is switched off. ");
        else try {
            scanner = ad.getBluetoothLeScanner();
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            boolean screenOn = pm == null || pm.isInteractive();
            ScanSettings.Builder sb = new ScanSettings.Builder().setScanMode(screenOn ? ScanSettings.SCAN_MODE_LOW_LATENCY : ScanSettings.SCAN_MODE_LOW_POWER);
            sb.setLegacy(false);                           // include Bluetooth 5 extended adverts
            // With the screen off Android pauses unfiltered scans. Keep hearing tracker tags by asking
            // for their signatures only; everything else resumes when the screen comes back on.
            filtered = !screenOn;
            scanner.startScan(filtered ? tagFilters() : null, sb.build(), callback);
            scanStarted = true;
            bleStartedAt = lastBleResult = android.os.SystemClock.elapsedRealtime();
            bleResults = 0;
        } catch (Exception e) { note.append("Bluetooth scan failed: ").append(e.getMessage()); }
        engine.statusNote = note.toString().trim();
    } };

    private static ParcelUuid u16(String hex) { return ParcelUuid.fromString("0000" + hex + "-0000-1000-8000-00805F9B34FB"); }
    private static List<ScanFilter> tagFilters() {
        List<ScanFilter> f = new ArrayList<>();
        f.add(new ScanFilter.Builder().setManufacturerData(0x004C, new byte[]{0x12}, new byte[]{(byte) 0xFF}).build());   // Apple Find My
        for (String u : new String[]{"FD5A", "FEED", "FEAA", "FCB2", "FA25"}) f.add(new ScanFilter.Builder().setServiceData(u16(u), new byte[0]).build());
        for (String u : new String[]{"FE33", "FA25"}) f.add(new ScanFilter.Builder().setServiceUuid(u16(u)).build());
        return f;
    }

    private void readWifi() {
        try {
            if (!granted("android.permission.ACCESS_FINE_LOCATION")) return;
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (w == null) return;
            for (android.net.wifi.ScanResult r : w.getScanResults()) {
                // only results from the last scan pass; Android also returns older cached ones
                if (android.os.SystemClock.elapsedRealtime() - r.timestamp / 1000 > 60_000) continue;
                engine.observeWifi(r.BSSID, r.SSID, r.level, r.frequency);
                if (r.BSSID == null) continue;
                if (aps.size() > 800) aps.clear();
                aps.put(r.BSSID.toUpperCase(), r);
                String std = WifiRange.standard(r);
                if (!std.isEmpty()) { int mhz = WifiRange.widthMhz(r); engine.markRanging(r.BSSID, std + (mhz > 0 ? ", " + mhz + " MHz" : "")); }
            }
        } catch (Exception ignored) { }
    }

    /** First sighting of a tag that is away from its owner (once per tag per session). */
    private void alert(String mac, String type, int rssi) {
        try {
            Notification n = new Notification.Builder(this, CH_ALERT).setSmallIcon(R.drawable.ic_radar)
                .setContentTitle("Tracker tag away from its owner")
                .setContentText(type + "  " + mac.substring(Math.max(0, mac.length() - 8)) + "  (" + rssi + " dBm)")
                .setContentIntent(open()).setAutoCancel(true).build();
            getSystemService(NotificationManager.class).notify(alertId++, n);
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 150, 100, 150, 100, 150}, -1));
        } catch (Exception ignored) { }
    }
}
