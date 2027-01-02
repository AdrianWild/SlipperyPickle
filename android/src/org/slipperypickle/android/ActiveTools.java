package org.slipperypickle.android;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.slipperypickle.core.Engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The ACTIVE tools, ported from the Pineapple payload: Ring, Read info (tracker tags) and Probe
 * (any Bluetooth device). Unlike everything else in the app these open a connection to ONE device
 * the user picked. They are reachable only while Active mode is on (off at every launch), one
 * action at a time, each started by a tap on that device's own screen. Nothing here runs by itself.
 *
 * Byte rules are the payload's (from the AirGuard app and the DULT specification):
 *   AirTag      characteristic 7DFC9001-7D1C-4951-86AA-8D9728F8D66C  write AF
 *   FindMy-tag  characteristic 4F860003-943B-49EF-BED4-2F730304427A  write 01 00 03
 *   DULT        characteristic 8E0C0001-1D68-FB92-BF61-48377421680E  write 00 03 (Sound_Start)
 *   Pebblebee   characteristic 00002C02-0000-1000-8000-00805F9B34FB  write 01
 * Tile, Chipolo and SmartTag expose no non-owner sound service.
 */
final class ActiveTools {
    static final ActiveTools I = new ActiveTools();
    private ActiveTools() {}

    private static final UUID CCCD = u16("2902");
    private static final UUID AIRTAG = UUID.fromString("7dfc9001-7d1c-4951-86aa-8d9728f8d66c");
    private static final UUID FINDMY = UUID.fromString("4f860003-943b-49ef-bed4-2f730304427a");
    private static final UUID DULT = UUID.fromString("8e0c0001-1d68-fb92-bf61-48377421680e");
    private static final UUID PEBBLEBEE = u16("2c02");
    private static final int TIMEOUT_MS = 25_000;
    private static UUID u16(String hex) { return UUID.fromString("0000" + hex + "-0000-1000-8000-00805f9b34fb"); }

    /** one queued GATT operation */
    private static final class Step {
        final char type; final UUID uuid; final byte[] value; final String name; final int waitMs;   // type: R read, W write, N enable indications, P pause
        Step(char type, UUID uuid, byte[] value, String name, int waitMs) { this.type = type; this.uuid = uuid; this.value = value; this.name = name; this.waitMs = waitMs; }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Step> steps = new ArrayDeque<>();
    private final List<String[]> lines = new ArrayList<>();
    private BluetoothGatt gatt;
    private Step current;
    private boolean busy, done, ok, wrote;
    private String kind = "", mac = "", label = "", message = "", phase = "";
    private int run;                                    // guards late callbacks/timeouts from an earlier action
    private Engine engine;                              // what was read is kept on the device's row

    synchronized String statusJson() {
        StringBuilder s = new StringBuilder("{\"busy\":").append(busy).append(",\"done\":").append(done).append(",\"ok\":").append(ok)
            .append(",\"kind\":").append(Engine.q(kind)).append(",\"mac\":").append(Engine.q(mac)).append(",\"label\":").append(Engine.q(label))
            .append(",\"phase\":").append(Engine.q(phase)).append(",\"message\":").append(Engine.q(message)).append(",\"lines\":[");
        for (int i = 0; i < lines.size(); i++) s.append(i > 0 ? "," : "").append("[").append(Engine.q(lines.get(i)[0])).append(",").append(Engine.q(lines.get(i)[1])).append("]");
        return s.append("]}").toString();
    }

    /** kind: "ring" | "info" | "probe". The device must have been heard by the current scan. */
    synchronized void start(Context ctx, String kind, String mac, String label) {
        if (busy) return;
        this.kind = kind; this.mac = mac; this.label = label == null ? "" : label;
        engine = App.engine(ctx);
        lines.clear(); steps.clear(); current = null; done = false; ok = false; wrote = false; message = ""; phase = "Connecting...";
        BluetoothDevice dev = ScanService.devices.get(mac);
        if (dev == null) { finish(false, "This device has not been heard by the current scan. Start scanning and wait for it to appear."); return; }
        if (kind.equals("ring") && soundChar() == null) { finish(false, "Ringing isn't available for '" + this.label + "'. Tile, Chipolo and Samsung SmartTag expose no non-owner sound service."); return; }
        busy = true;
        final int id = ++run;
        try {
            gatt = dev.connectGatt(ctx.getApplicationContext(), false, callback, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) { busy = false; finish(false, "The Nearby devices permission is needed to connect."); return; }
        if (gatt == null) { busy = false; finish(false, "Android could not open a connection."); return; }
        handler.postDelayed(() -> { synchronized (ActiveTools.this) { if (id == run && busy) conclude(); } }, TIMEOUT_MS);
    }

    /** which characteristic rings this kind of tag (by the label the decoder gave it) */
    private UUID soundChar() {
        if (label.contains("AirTag")) return AIRTAG;
        if (label.contains("FindMy")) return FINDMY;
        if (label.contains("DULT")) return DULT;
        if (label.contains("Pebblebee")) return PEBBLEBEE;
        return null;
    }
    private byte[] soundValue() {
        if (label.contains("AirTag")) return new byte[]{(byte) 0xAF};
        if (label.contains("FindMy")) return new byte[]{0x01, 0x00, 0x03};
        if (label.contains("DULT")) return new byte[]{0x00, 0x03};
        return new byte[]{0x01};
    }

    private BluetoothGattCharacteristic find(UUID u) {
        if (gatt == null) return null;
        for (BluetoothGattService s : gatt.getServices()) { BluetoothGattCharacteristic c = s.getCharacteristic(u); if (c != null) return c; }
        return null;
    }

    private void plan() {
        if (kind.equals("ring")) {
            UUID u = soundChar();
            if (find(u) == null) { conclude(); return; }
            if (!u.equals(AIRTAG)) steps.add(new Step('N', u, null, "", 0));          // the others answer with an indication
            steps.add(new Step('W', u, soundValue(), "", 0));
            if (!u.equals(AIRTAG)) steps.add(new Step('P', null, null, "", 4000));
        } else {
            steps.add(new Step('R', u16("2a00"), null, "Name", 0));
            steps.add(new Step('R', u16("2a29"), null, "Manufacturer", 0));
            steps.add(new Step('R', u16("2a24"), null, "Model", 0));
            steps.add(new Step('R', u16("2a26"), null, "Firmware", 0));
            if (kind.equals("probe")) {                  // more of what a device gives without pairing (Celosia & Cunche 2019)
                String[][] more = {{"2a01", "Appearance"}, {"2a25", "Serial number"}, {"2a27", "Hardware"}, {"2a28", "Software"}, {"2a23", "System ID"}, {"2a50", "Product ID"}};
                for (String[] m : more) if (find(u16(m[0])) != null) steps.add(new Step('R', u16(m[0]), null, m[1], 0));
            }
            if (kind.equals("info") && find(DULT) != null) {                          // DULT non-owner accessory information
                steps.add(new Step('N', DULT, null, "", 0));
                for (int op : new int[]{0x05, 0x06, 0x0C}) { steps.add(new Step('W', DULT, new byte[]{(byte) op, 0x00}, "", 0)); steps.add(new Step('P', null, null, "", 1500)); }
            }
        }
        next();
    }

    @SuppressWarnings("deprecation")
    private void next() {
        current = steps.poll();
        if (current == null) { conclude(); return; }
        final int id = run;
        try {
            boolean started = false;
            BluetoothGattCharacteristic c = current.uuid == null ? null : find(current.uuid);
            if (current.type == 'P') { handler.postDelayed(() -> { synchronized (ActiveTools.this) { if (id == run && busy) next(); } }, current.waitMs); return; }
            if (c != null && current.type == 'R') { phase = "Reading " + current.name.toLowerCase() + "..."; started = gatt.readCharacteristic(c); }
            else if (c != null && current.type == 'W') { phase = "Sending..."; c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT); c.setValue(current.value); started = gatt.writeCharacteristic(c); }
            else if (c != null && current.type == 'N') {
                BluetoothGattDescriptor d = c.getDescriptor(CCCD);
                if (d != null) { gatt.setCharacteristicNotification(c, true); d.setValue(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE); started = gatt.writeDescriptor(d); }
            }
            if (!started) { if (current.type == 'R') lines.add(new String[]{current.name, "?"}); next(); }
        } catch (SecurityException e) { conclude(); }
    }

    /** every step done (or time ran out): work out the result, then hang up */
    private void conclude() {
        if (kind.equals("ring")) {
            if (wrote) finish(true, "Ring sent. If the tag is away from its owner it should be making a sound now. Silence means the owner is nearby, it is out of range, or its speaker does not work."
                + (label.contains("AirTag") ? "" : " This tag type is experimental: it has not been tried against a real one."));
            else finish(false, "Could not ring it. Tags accept this only while away from their owner; it may be near its owner, out of range, or not offer a sound service.");
        } else {
            if (gatt != null) {
                StringBuilder sv = new StringBuilder();
                for (BluetoothGattService s : gatt.getServices()) sv.append(sv.length() > 0 ? " " : "").append(shortUuid(s.getUuid()));
                if (sv.length() > 0) { lines.add(new String[]{"Offers", org.slipperypickle.core.Services.describe(sv.toString())}); lines.add(new String[]{"Service numbers", sv.toString()}); }
            }
            boolean any = false;
            for (String[] l : lines) if (!l[1].equals("?")) any = true;
            if (any && engine != null) {
                List<String[]> keep = new ArrayList<>(lines);
                String lay = layout();
                if (!lay.isEmpty()) keep.add(new String[]{"Layout", lay});
                engine.noteProbe(mac, keep);
            }
            if (any) finish(true, kind.equals("info") ? "A non-owner cannot read the serial number: the tag only gives it after its button is held, and then encrypted." : "");
            else finish(false, "Nothing could be read. The device refused the connection, went out of range, or (for a tag) is near its owner.");
        }
    }

    private void finish(boolean success, String msg) {
        ok = success; message = msg; done = true; busy = false; phase = ""; run++;
        if (gatt != null) { try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) { } gatt = null; }
    }

    /** every service and characteristic with its properties, in the device's own order */
    private String layout() {
        StringBuilder b = new StringBuilder();
        if (gatt != null) for (BluetoothGattService s : gatt.getServices()) {
            b.append(shortUuid(s.getUuid())).append(':');
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) b.append(shortUuid(c.getUuid())).append('/').append(Integer.toHexString(c.getProperties())).append(',');
            b.append(';');
        }
        return b.toString();
    }
    private static String hex(byte[] v) {
        StringBuilder s = new StringBuilder();
        if (v != null) for (byte x : v) s.append(String.format("%02x", x));
        return s.toString();
    }
    private static int le16(byte[] v, int at) { return (v[at] & 0xFF) | (v[at + 1] & 0xFF) << 8; }
    /** values that are numbers, not text */
    private static String decode(String name, byte[] v) {
        if (v == null) return "";
        if (name.equals("Appearance")) return v.length < 2 || le16(v, 0) == 0 ? "" : org.slipperypickle.core.Decoder.appearance(le16(v, 0));
        if (name.equals("System ID")) return hex(v);
        if (name.equals("Product ID")) return v.length < 7 ? hex(v)
            : (v[0] == 2 ? "USB" : "Bluetooth") + String.format(" vendor %04x, product %04x, version %04x", le16(v, 1), le16(v, 3), le16(v, 5));
        return ascii(v, 0);
    }

    private static String shortUuid(UUID u) {
        String s = u.toString();
        return s.endsWith("-0000-1000-8000-00805f9b34fb") && s.startsWith("0000") ? s.substring(4, 8) : s;
    }
    private static String ascii(byte[] v, int from) {
        StringBuilder s = new StringBuilder();
        if (v != null) for (int i = from; i < v.length; i++) if (v[i] >= 32 && v[i] < 127) s.append((char) v[i]);
        return s.toString();
    }

    private void onRead(BluetoothGattCharacteristic c, byte[] value, int status) {
        if (current == null || current.type != 'R') return;
        String v = status == BluetoothGatt.GATT_SUCCESS ? decode(current.name, value) : "";
        boolean extra = !current.name.matches("Name|Manufacturer|Model|Firmware");        // the extra reads are shown only when they say something
        if (!v.isEmpty() || !extra) lines.add(new String[]{current.name, v.isEmpty() ? "?" : v});
        next();
    }
    /** DULT answers: opcode (2 bytes, low byte first) then the value */
    private void onChanged(BluetoothGattCharacteristic c, byte[] v) {
        if (!kind.equals("info") || v == null || v.length < 3) return;
        int op = (v[1] & 0xFF) << 8 | (v[0] & 0xFF), b = v[2] & 0xFF;
        if (op == 0x0805) lines.add(new String[]{"Tag model", ascii(v, 2)});
        else if (op == 0x0806) lines.add(new String[]{"Accessory category", String.valueOf(b)});
        else if (op == 0x080C) lines.add(new String[]{"Battery", b < 4 ? new String[]{"Full", "Medium", "Low", "Critical"}[b] : String.valueOf(b)});
    }

    @SuppressWarnings("deprecation")
    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            synchronized (ActiveTools.this) {
                if (g != gatt || !busy) return;
                if (state == BluetoothProfile.STATE_CONNECTED) { phase = "Connected. Looking at its services..."; try { g.discoverServices(); } catch (SecurityException e) { conclude(); } }
                else if (state == BluetoothProfile.STATE_DISCONNECTED) conclude();
            }
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            synchronized (ActiveTools.this) { if (g == gatt && busy) plan(); }
        }
        // Android 13+ delivers the value as an argument; older versions leave it on the characteristic.
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value, int status) {
            synchronized (ActiveTools.this) { if (g == gatt && busy) onRead(c, value, status); }
        }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            synchronized (ActiveTools.this) { if (g == gatt && busy) onRead(c, c.getValue(), status); }
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            synchronized (ActiveTools.this) { if (g == gatt && busy) onChanged(c, value); }
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            synchronized (ActiveTools.this) { if (g == gatt && busy) onChanged(c, c.getValue()); }
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            synchronized (ActiveTools.this) {
                if (g != gatt || !busy || current == null || current.type != 'W') return;
                if (status == BluetoothGatt.GATT_SUCCESS && kind.equals("ring")) wrote = true;
                next();
            }
        }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            synchronized (ActiveTools.this) { if (g == gatt && busy && current != null && current.type == 'N') next(); }
        }
    };
}
