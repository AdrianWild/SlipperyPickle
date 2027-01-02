package org.slipperypickle.android;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.Parcelable;

import org.slipperypickle.core.Engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Bluetooth Classic, under Active mode only, because both actions transmit:
 *  - search(): one discovery run (about 12 s). Devices that are discoverable answer with their
 *    factory address, name and class of device. Most phones are discoverable only while their
 *    Bluetooth settings are open, so this mainly finds headsets, speakers, cars, TVs and computers.
 *  - services(): asks ONE device the user picked for its list of services. No pairing.
 * One run per tap; nothing here repeats by itself.
 */
final class ClassicScan {
    static final ClassicScan I = new ClassicScan();
    private ClassicScan() {}

    private static final int SEARCH_MS = 20_000, SDP_MS = 20_000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, BluetoothDevice> devices = Collections.synchronizedMap(new HashMap<>());
    private BroadcastReceiver searchRx, sdpRx;
    private volatile boolean searching;
    private int found, run;
    // the "Read services" job, shown on the same result screen as the other active tools
    private boolean busy, done, ok;
    private String mac = "", label = "", message = "", phase = "";
    private final List<String[]> lines = new ArrayList<>();

    /** true while a search runs: the Bluetooth LE scan shares the radio and may go quiet meanwhile */
    boolean searching() { return searching; }

    private static BluetoothAdapter adapter(Context ctx) {
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        return bm == null ? null : bm.getAdapter();
    }

    /** the class of device in plain words ("" when it says nothing) */
    static String className(BluetoothClass c) {
        if (c == null) return "";
        switch (c.getMajorDeviceClass()) {
            case BluetoothClass.Device.Major.COMPUTER: return "Computer";
            case BluetoothClass.Device.Major.PHONE: return "Phone";
            case BluetoothClass.Device.Major.NETWORKING: return "Network device";
            case BluetoothClass.Device.Major.AUDIO_VIDEO:
                switch (c.getDeviceClass()) {
                    case BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET: case BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES: return "Headset";
                    case BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE: case BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO: return "Car audio";
                    case BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER: case BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO: return "Speaker";
                    case BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER: case BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX: return "TV";
                    default: return "Audio / video";
                }
            case BluetoothClass.Device.Major.PERIPHERAL: return "Keyboard / mouse / controller";
            case BluetoothClass.Device.Major.IMAGING: return "Printer / camera";
            case BluetoothClass.Device.Major.WEARABLE: return "Wearable";
            case BluetoothClass.Device.Major.TOY: return "Toy";
            case BluetoothClass.Device.Major.HEALTH: return "Health device";
            default: return "";
        }
    }

    synchronized void search(Context context, Engine engine) {
        if (searching || busy) return;
        final Context ctx = context.getApplicationContext();
        BluetoothAdapter ad = adapter(ctx);
        if (ad == null || !ad.isEnabled()) { engine.classicNote = ""; return; }
        found = 0;
        final int id = ++run;
        searchRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent in) {
                if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(in.getAction())) { endSearch(ctx, engine, id); return; }
                BluetoothDevice dev = in.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (dev == null) return;
                try {
                    if (dev.getType() == BluetoothDevice.DEVICE_TYPE_LE) return;        // the LE scan already covers these
                    String name = in.getStringExtra(BluetoothDevice.EXTRA_NAME);
                    if (name == null) name = dev.getName();
                    BluetoothClass cls = in.getParcelableExtra(BluetoothDevice.EXTRA_CLASS);
                    int rssi = in.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                    String addr = dev.getAddress().toUpperCase();
                    if (devices.put(addr, dev) == null) synchronized (ClassicScan.this) { found++; engine.classicNote = "Searching\u2026 " + found + " found"; }
                    engine.observeClassic(addr, rssi, name, className(cls));
                } catch (SecurityException ignored) { }
            }
        };
        try {
            IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            ctx.registerReceiver(searchRx, f);
            if (!ad.startDiscovery()) { endSearch(ctx, engine, id); return; }
        } catch (SecurityException e) { endSearch(ctx, engine, id); return; }
        searching = true;
        engine.classicNote = "Searching\u2026";
        handler.postDelayed(() -> endSearch(ctx, engine, id), SEARCH_MS);
    }

    private synchronized void endSearch(Context ctx, Engine engine, int id) {
        if (id != run || searchRx == null) return;
        try { BluetoothAdapter ad = adapter(ctx); if (ad != null) ad.cancelDiscovery(); } catch (SecurityException ignored) { }
        try { ctx.unregisterReceiver(searchRx); } catch (Exception ignored) { }
        searchRx = null; searching = false;
        engine.classicNote = "";
    }

    /** well-known Classic services, by their 16-bit number */
    private static String profile(String u) {
        switch (u) {
            case "1101": return "Serial port";
            case "1105": return "File push";
            case "1106": return "File transfer";
            case "1108": case "1112": return "Headset";
            case "110a": return "Audio source";
            case "110b": return "Audio sink";
            case "110c": case "110e": return "Remote control";
            case "1115": case "1116": return "Network sharing";
            case "111e": return "Hands-free";
            case "111f": return "Hands-free gateway";
            case "1124": return "Keyboard / mouse";
            case "112f": return "Phone book server";
            case "1132": return "Message server";
            case "1200": return "Device ID";
            default: return "";
        }
    }

    synchronized String statusJson() {
        StringBuilder s = new StringBuilder("{\"busy\":").append(busy).append(",\"done\":").append(done).append(",\"ok\":").append(ok)
            .append(",\"kind\":\"sdp\",\"mac\":").append(Engine.q(mac)).append(",\"label\":").append(Engine.q(label))
            .append(",\"phase\":").append(Engine.q(phase)).append(",\"message\":").append(Engine.q(message)).append(",\"lines\":[");
        for (int i = 0; i < lines.size(); i++) s.append(i > 0 ? "," : "").append("[").append(Engine.q(lines.get(i)[0])).append(",").append(Engine.q(lines.get(i)[1])).append("]");
        return s.append("]}").toString();
    }

    /** ask one device found by search() for its list of services */
    synchronized void services(Context context, Engine engine, String addr, String name) {
        if (busy) return;
        final Context ctx = context.getApplicationContext();
        mac = addr; label = name == null ? "" : name; lines.clear(); done = false; ok = false; message = ""; phase = "Asking for its services...";
        BluetoothDevice dev = devices.get(addr);
        if (dev == null) { finish(ctx, false, "This device was not found by a search in this run of the app. Search again first."); return; }
        if (searching) endSearch(ctx, engine, run);                 // a search and a query cannot share the radio
        busy = true;
        final int id = ++run;
        sdpRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent in) {
                BluetoothDevice d = in.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d == null || !d.getAddress().equalsIgnoreCase(addr)) return;
                Parcelable[] uu = in.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID);
                synchronized (ClassicScan.this) {
                    if (id != run || !busy) return;
                    TreeSet<String> ids = new TreeSet<>(), names = new TreeSet<>();
                    if (uu != null) for (Parcelable p : uu) {
                        String u = ((ParcelUuid) p).getUuid().toString();
                        boolean shortForm = u.startsWith("0000") && u.endsWith("-0000-1000-8000-00805f9b34fb");
                        String sh = shortForm ? u.substring(4, 8) : u;
                        if (sh.equals("0000")) continue;
                        ids.add(sh);
                        if (shortForm && !profile(sh).isEmpty()) names.add(profile(sh));
                    }
                    if (ids.isEmpty()) return;      // Android sends an empty first answer before the real one: keep waiting
                    lines.add(new String[]{"Services", String.join(" ", ids)});
                    if (!names.isEmpty()) lines.add(new String[]{"Offers", String.join(", ", names)});
                    engine.noteProbe(addr, lines);
                    finish(ctx, true, "The list is kept on this device's screen and in probes.txt.");
                }
            }
        };
        try {
            ctx.registerReceiver(sdpRx, new IntentFilter(BluetoothDevice.ACTION_UUID));
            if (!dev.fetchUuidsWithSdp()) { finish(ctx, false, "Android could not start the query."); return; }
        } catch (SecurityException e) { finish(ctx, false, "The Nearby devices permission is needed to connect."); return; }
        handler.postDelayed(() -> { synchronized (ClassicScan.this) { if (id == run && busy) finish(ctx, false, "No services came back. The device may be out of range, switched off, or not accepting connections."); } }, SDP_MS);
    }

    private void finish(Context ctx, boolean success, String msg) {
        ok = success; message = msg; done = true; busy = false; phase = ""; run++;
        if (sdpRx != null) { try { ctx.unregisterReceiver(sdpRx); } catch (Exception ignored) { } sdpRx = null; }
    }
}
