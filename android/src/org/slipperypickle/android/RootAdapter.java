package org.slipperypickle.android;

import android.content.Context;

import org.slipperypickle.core.Engine;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Wi-Fi listening on a ROOTED phone. Up to two radios can listen at once, one of each kind:
 *  - an external USB adapter. The phone's kernel must have its driver (for example mt76x2u for a
 *    MediaTek MT7612U, ath9k_htc for an Atheros AR9271), so it shows up as a second Wi-Fi
 *    interface. The phone's own Wi-Fi stays in normal use, so distance measurement still works.
 *  - the phone's own chip, where its Qualcomm driver offers monitor mode. Wi-Fi is off meanwhile.
 * With both listening, the external adapter follows the device whose screen is open and the
 * phone's own chip keeps hopping. Listening only; see RootCapture.
 */
final class RootAdapter {
    static final RootAdapter I = new RootAdapter();
    private RootAdapter() {}

    private final List<String[]> adapters = new ArrayList<>();       // name, driver, usb(1/0), product, built-in driver module that offers monitor mode ("" = none)
    private final java.util.Set<String> own = new java.util.HashSet<>();   // this phone's own addresses, read at scan time
    private boolean scanning, rooted, scanned;
    private String error = "";
    private final List<String[]> noDriver = new ArrayList<>();      // USB Wi-Fi adapters plugged in that the kernel has no driver for: product, driver needed, driver file found ("" = none)
    private String driverNote = "";                                 // what the last attempt to load a driver file said

    /** Where the app keeps driver files it has been told to use: readable by root only, and it
     *  survives a restart. A driver loaded into the kernel does not, so it is loaded again from here. */
    private static final String STORE = "/data/adb/slipperypickle";
    /** Where a driver file is looked for the first time, before it has been taken into the store. */
    private static final String[] DROP = {"/data/local/tmp", "/sdcard/Download"};
    private static String module(String driver) { String m = driver.split(" ")[0]; return m.matches("[A-Za-z0-9_]{1,40}") ? m : ""; }

    /** one listening radio */
    private static final class Session {
        Process proc; String iface, driver, status; boolean builtin; int focusCh; long focusSent;
    }
    private Session ext, own0;                                      // the external adapter, the phone's own chip

    /** USB Wi-Fi chips the app recognises when the kernel has no driver for them: id, driver, name */
    private static final String[][] KNOWN = {
        {"0e8d:7612", "mt76x2u", "MediaTek MT7612U (ALFA AWUS036ACM)"},
        {"0e8d:7610", "mt76x0u", "MediaTek MT7610U (ALFA AWUS036ACHM)"},
        {"0cf3:9271", "ath9k_htc", "Atheros AR9271 (ALFA AWUS036NHA)"},
        {"148f:3070", "rt2800usb", "Ralink RT3070 (ALFA AWUS036NH / NEH)"},
        {"0bda:8187", "rtl8187", "Realtek RTL8187 (ALFA AWUS036H)"},
        {"0bda:8812", "88XXau (not part of Linux)", "Realtek RTL8812AU (ALFA AWUS036ACH)"},
        {"0bda:8813", "88XXau (not part of Linux)", "Realtek RTL8814AU (ALFA AWUS1900)"},
        {"0bda:0811", "88XXau (not part of Linux)", "Realtek RTL8811AU (ALFA AWUS036ACS)"},
        {"0e8d:7961", "mt7921u (Linux 5.18 or newer)", "MediaTek MT7921AU (ALFA AWUS036AXML / AXM)"},
    };

    /**
     * Switch the cellular radio as root (Android lets no ordinary app do it). Android has no separate
     * switch for it, so "off" is airplane mode with Wi-Fi and Bluetooth switched straight back on if
     * they were on: only the cellular radio stays off, and scanning carries on. "On" ends airplane mode.
     * False when there is no root or it did not work.
     */
    static boolean cell(boolean on) {
        String r = su(on ? "cmd connectivity airplane-mode disable && echo switched"
            : "w=$(settings get global wifi_on); b=$(settings get global bluetooth_on); cmd connectivity airplane-mode enable && echo switched; sleep 2; "
              + "[ \"$w\" != 0 ] && svc wifi enable; [ \"$b\" != 0 ] && svc bluetooth enable; true");
        return r != null && r.contains("switched");
    }
    /** one shell command as root; null when root is refused or missing */
    private static String su(String script) {
        try {
            Process p = new ProcessBuilder("su", "-c", script).redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = r.readLine()) != null; ) out.append(line).append('\n');
            }
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroy(); return null; }
            return out.toString();
        } catch (Exception e) { return null; }
    }

    /** look for root and for Wi-Fi interfaces (in the background: the root prompt can take a while) */
    synchronized void scan() {
        if (scanning) return;
        scanning = true; error = "";
        new Thread(() -> {
            String id = su("id");
            boolean ok = id != null && id.contains("uid=0");
            List<String[]> found = new ArrayList<>();
            if (ok) {
                // After a restart the kernel has forgotten add-on drivers. Load again, from the store,
                // the driver of any recognised adapter that is plugged in and has none.
                String usb0 = su("for d in /sys/bus/usb/devices/*; do [ -f $d/idVendor ] || continue; n=0; for x in $d/*/net; do [ -d $x ] && n=1; done; echo \"$(cat $d/idVendor):$(cat $d/idProduct)|$n\"; done");
                java.util.Set<String> tried = new java.util.HashSet<>();
                if (usb0 != null) for (String line : usb0.split("\n")) {
                    String[] f = line.trim().split("\\|");
                    if (f.length == 2 && f[1].equals("0")) for (String[] k : KNOWN) {
                        String m = module(k[1]);
                        if (k[0].equals(f[0]) && !m.isEmpty() && tried.add(m)) {
                            String r = su("[ -d /sys/module/" + m + " ] && exit 0; [ -f " + STORE + "/" + m + ".ko ] || exit 0; insmod " + STORE + "/" + m + ".ko 2>&1 && echo LOADED; sleep 2");
                            if (r != null && !r.trim().isEmpty()) synchronized (RootAdapter.this) { driverNote = r.contains("LOADED") ? "Driver " + m + " loaded again from the app's store." : "The stored driver " + m + " did not load: " + r.trim() + " (a driver file fits one exact kernel; after a system update it has to be rebuilt)."; }
                        }
                    }
                }
                String list = su("for i in /sys/class/net/*; do [ -d $i/phy80211 ] || continue; d=$(readlink -f $i/device); u=0; case \"$d\" in *usb*) u=1;; esac;"
                    + " echo \"${i##*/}|$(basename \"$(readlink $i/device/driver)\")|$u|$(cat $d/../product 2>/dev/null)|$(cat $d/../idVendor 2>/dev/null):$(cat $d/../idProduct 2>/dev/null)\"; done");
                // Qualcomm's phone Wi-Fi driver switches to monitor mode through a "con_mode" setting
                String mod = su("for p in /sys/module/*/parameters/con_mode; do [ -e $p ] || continue; m=${p%/parameters/con_mode}; echo ${m##*/}; done; command -v iwpriv");
                String module = "";
                if (mod != null && mod.contains("iwpriv")) for (String m : mod.split("\n")) if (m.matches("[A-Za-z0-9_]{1,40}") && module.isEmpty()) module = m;
                if (list != null) for (String line : list.split("\n")) {
                    String[] f = line.split("\\|", -1);
                    if (f.length >= 4 && f[0].matches("[A-Za-z0-9_.-]{1,15}")) {
                        boolean builtin = !"1".equals(f[2]);
                        if (builtin && !f[0].equals("wlan0")) continue;          // p2p / aware companions of the built-in chip
                        String product = f[3].trim();            // chips often report a generic name ("802.11n NIC"); the id says what it is
                        if (f.length >= 5) for (String[] k : KNOWN) if (k[0].equals(f[4].trim())) product = k[2];
                        found.add(new String[]{f[0], f[1], f[2], product, builtin ? module : ""});
                    }
                }
            }
            // adapters that are plugged in but have no network interface: the kernel lacks their driver
            List<String[]> bare = new ArrayList<>();
            if (ok) {
                String usb = su("for d in /sys/bus/usb/devices/*; do [ -f $d/idVendor ] || continue; n=0; for x in $d/*/net; do [ -d $x ] && n=1; done;"
                    + " echo \"$(cat $d/idVendor):$(cat $d/idProduct)|$n\"; done");
                if (usb != null) for (String line : usb.split("\n")) {
                    String[] f = line.trim().split("\\|");
                    if (f.length == 2 && f[1].equals("0")) for (String[] k : KNOWN) if (k[0].equals(f[0])) {
                        String m = module(k[1]), file = "";
                        if (!m.isEmpty()) {
                            StringBuilder look = new StringBuilder("for f in " + STORE + "/" + m + ".ko");
                            for (String d : DROP) look.append(' ').append(d).append('/').append(m).append(".ko");
                            String r = su(look + "; do [ -f $f ] && echo $f && break; done");
                            if (r != null && r.trim().startsWith("/")) file = r.trim().split("\n")[0];
                        }
                        bare.add(new String[]{k[2], k[1], file});
                    }
                }
            }
            java.util.Set<String> mine = new java.util.HashSet<>();
            if (ok) {      // the phone's own radios must not show up as nearby devices
                String addrs = su("cat /sys/class/net/*/address 2>/dev/null");
                if (addrs != null) for (String a : addrs.split("\n")) if (a.trim().length() == 17) mine.add(a.trim().toUpperCase());
            }
            synchronized (RootAdapter.this) {
                own.clear(); own.addAll(mine);
                rooted = ok; scanned = true; scanning = false;
                adapters.clear(); adapters.addAll(found);
                noDriver.clear(); noDriver.addAll(bare);
                if (!ok) error = "Root was not granted. This feature needs a rooted phone (for example with Magisk or KernelSU) and permission for SlipperyPickle in the root manager.";
            }
        }).start();
    }

    /**
     * Load the driver file found for a plugged-in adapter: copy it into the store (root only), load
     * it into the kernel, then look for adapters again. Asked for by a tap; after that the stored
     * copy is loaded by scan() whenever the adapter is plugged in and the kernel has no driver for it.
     */
    void loadDriver() {
        final List<String[]> todo;
        synchronized (this) { if (scanning) return; todo = new ArrayList<>(noDriver); driverNote = ""; }
        new Thread(() -> {
            String note = "No driver file was found.";
            for (String[] a : todo) {
                String m = module(a[1]), file = a[2];
                if (m.isEmpty() || file.isEmpty() || !file.matches("[A-Za-z0-9_./-]{1,120}")) continue;
                String dest = STORE + "/" + m + ".ko";
                String r = su("mkdir -p " + STORE + " && chmod 700 " + STORE + (file.equals(dest) ? "" : " && cp " + file + " " + dest) + " && chown 0:0 " + dest + " && chmod 600 " + dest
                    + " && { [ -d /sys/module/" + m + " ] || insmod " + dest + "; } 2>&1 && echo LOADED; sleep 2");
                note = r == null ? "Root did not answer." : r.contains("LOADED") ? "Driver " + m + " loaded. It is kept in the app's store and loaded again after a restart."
                    : "The driver file did not load: " + r.trim() + " (a driver file fits one exact kernel).";
            }
            synchronized (this) { driverNote = note; }
            scan();
        }).start();
    }

    private Session of(String name) { return ext != null && ext.iface.equals(name) ? ext : own0 != null && own0.iface.equals(name) ? own0 : null; }

    synchronized String statusJson() {
        StringBuilder s = new StringBuilder("{\"scanning\":").append(scanning).append(",\"scanned\":").append(scanned).append(",\"rooted\":").append(rooted)
            .append(",\"running\":").append(ext != null || own0 != null).append(",\"error\":").append(Engine.q(error)).append(",\"adapters\":[");
        for (int i = 0; i < adapters.size(); i++) {
            String[] a = adapters.get(i);
            s.append(i > 0 ? "," : "").append("{\"name\":").append(Engine.q(a[0])).append(",\"driver\":").append(Engine.q(a[1]))
                .append(",\"usb\":").append("1".equals(a[2])).append(",\"product\":").append(Engine.q(a[3])).append(",\"builtin\":").append(!a[4].isEmpty())
                .append(",\"on\":").append(of(a[0]) != null).append("}");
        }
        s.append("],\"nodriver\":[");
        for (int i = 0; i < noDriver.size(); i++) s.append(i > 0 ? "," : "").append("{\"product\":").append(Engine.q(noDriver.get(i)[0])).append(",\"driver\":").append(Engine.q(noDriver.get(i)[1])).append(",\"file\":").append(Engine.q(noDriver.get(i)[2])).append("}");
        return s.append("],\"driverNote\":").append(Engine.q(driverNote)).append("}").toString();
    }

    /** what the app shows as the listening status, and whether the phone's own Wi-Fi is taken */
    private void publish(Engine engine) {
        String line = (ext != null ? ext.status : "") + (ext != null && own0 != null ? "  +  " : "") + (own0 != null ? own0.status : "");
        engine.captureOwn = own0 != null;
        engine.capture = line;
    }

    /** start listening on one of the radios found by scan(); one external and one built-in can run together */
    synchronized void start(Context ctx, Engine engine, String name) {
        String[] pick = null;
        for (String[] a : adapters) if (a[0].equals(name)) pick = a;
        if (pick == null) { error = "That adapter is no longer listed."; return; }
        boolean usb = "1".equals(pick[2]);
        if (!usb && pick[4].isEmpty()) { error = "This phone's own Wi-Fi does not offer a listen-only mode. Use an external USB adapter."; return; }
        if (of(name) != null) return;
        if (usb && ext != null) { error = "One external adapter at a time. Stop " + ext.iface + " first."; return; }
        if (!usb && own0 != null) return;
        String mode = usb ? "" : " qcom:" + pick[4];
        try {
            Process p = new ProcessBuilder("su").redirectErrorStream(true).start();
            OutputStream in = p.getOutputStream();
            in.write(("CLASSPATH=" + ctx.getPackageCodePath() + " exec app_process /system/bin org.slipperypickle.android.RootCapture run " + name + mode + "\n").getBytes());
            in.flush();                                    // kept open: closing it is the stop signal
            Session s = new Session();
            s.proc = p; s.iface = name; s.driver = pick[1]; s.builtin = !usb; s.status = "Starting on " + name + "...";
            if (usb) ext = s; else own0 = s;
            remember(ctx, name, true);
            error = "";
            publish(engine);
            new Thread(() -> read(s, engine)).start();
        } catch (Exception e) { error = "Could not start the capture: " + e.getMessage(); }
    }

    private void read(Session s, Engine engine) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(s.proc.getInputStream()))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] f = line.split("\t", -1);
                if (f.length > 1 && own.contains(f[1])) continue;
                try {
                    if (f[0].equals("P") && f.length >= 7) engine.observeWifiClient(f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]), f[6], f[5], "", f.length >= 8 ? f[7] : "");
                    else if (f[0].equals("D") && f.length >= 5) { engine.observeWifiClient(f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), -1, "", "", f[4]); if (f.length >= 6 && !f[5].isEmpty()) engine.noteJoin(f[1], f[4], f[5].equals("1")); }
                    else if (f[0].equals("A") && f.length >= 5) { engine.observeWifiClient(f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), -1, "", "", ""); engine.noteJoinAttempt(f[1], f[4]); }
                    else if (f[0].equals("B") && f.length >= 5) engine.observeWifi(f[1], f[4], Integer.parseInt(f[2]), Integer.parseInt(f[3]));
                    else if (f[0].equals("S") && f.length >= 2) synchronized (this) { s.status = (s.builtin ? "This phone's Wi-Fi" : s.iface + " (" + s.driver + ")") + " \u00b7 " + f[1]; publish(engine); }
                    else if (f[0].equals("E") && f.length >= 2) synchronized (this) { error = f[1]; }
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception ignored) { }
        synchronized (this) { if (ext == s) ext = null; if (own0 == s) own0 = null; publish(engine); }
    }

    private static void tune(Session s, int ch) {
        if (s == null) return;
        long now = System.currentTimeMillis();
        if (ch == s.focusCh && (ch == 0 || now - s.focusSent < 5000)) return;
        try { OutputStream in = s.proc.getOutputStream(); in.write(("C " + ch + "\n").getBytes()); in.flush(); s.focusCh = ch; s.focusSent = now; } catch (Exception ignored) { }
    }

    /** Stay on one Wi-Fi channel (given as MHz; 0 = hop again) while a device's screen is open. The
     *  helper drops the lock by itself after 15 s, so this is called again every few seconds. With
     *  two radios listening only the external one stays; the phone's own chip keeps hopping, so the
     *  rest of the list stays fresh. */
    synchronized void focus(int mhz) {
        int ch = mhz == 2484 ? 14 : mhz >= 2412 && mhz <= 2472 ? (mhz - 2407) / 5 : mhz >= 5180 && mhz <= 5885 ? (mhz - 5000) / 5 : 0;
        if (ext != null) { tune(ext, ch); tune(own0, 0); } else tune(own0, ch);
    }

    private static void end(Session s) {
        if (s == null) return;
        Process p = s.proc;
        try { p.getOutputStream().close(); } catch (Exception ignored) { }     // closing the helper's input makes it put the radio back to normal and exit
        new Thread(() -> { try { if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroy(); } catch (Exception ignored) { } }).start();   // the built-in chip takes several seconds to switch back
    }

    private final List<String> paused = new ArrayList<>();          // radios to start again when scanning resumes

    /** stop one radio */
    synchronized void stop(String name) { paused.remove(name); remember(null, name, false); end(of(name)); }
    /** stop both */
    synchronized void stop() { paused.clear(); remember(null, null, false); end(ext); end(own0); }

    // The radios the user chose are kept on the phone, so listening starts again with scanning even
    // after Android has ended the app or the app was updated. Stopping a radio by hand forgets it.
    private java.io.File choice;
    private java.util.Set<String> chosen(Context ctx) {
        if (ctx != null) choice = new java.io.File(ctx.getApplicationContext().getFilesDir(), "radios");
        java.util.Set<String> s = new java.util.LinkedHashSet<>();
        if (choice != null && choice.isFile()) try (BufferedReader r = new BufferedReader(new java.io.FileReader(choice))) {
            for (String l; (l = r.readLine()) != null; ) if (l.matches("[A-Za-z0-9_.-]{1,24}")) s.add(l);
        } catch (Exception ignored) { }
        return s;
    }
    private void remember(Context ctx, String name, boolean on) {
        java.util.Set<String> s = chosen(ctx);
        if (choice == null) return;
        if (name == null) s.clear(); else if (on) s.add(name); else s.remove(name);
        try (java.io.FileWriter w = new java.io.FileWriter(choice)) { for (String n : s) w.write(n + "\n"); } catch (Exception ignored) { }
    }
    /** scanning was paused: release the radios, but remember them */
    synchronized void pause() {
        paused.clear();
        if (ext != null) paused.add(ext.iface);
        if (own0 != null) paused.add(own0.iface);
        end(ext); end(own0);
    }
    /** scanning resumed: listen again on the radios that were in use (a stopping helper needs a moment to let go) */
    void resume(Context ctx, Engine engine) {
        final List<String> names;
        final boolean fresh;
        synchronized (this) {
            names = new ArrayList<>(paused); paused.clear();
            fresh = names.isEmpty();
            if (fresh) names.addAll(chosen(ctx));           // a new app process: the radios chosen last time
        }
        if (names.isEmpty()) return;
        new Thread(() -> {
            if (fresh) {                                    // nothing is known about the radios yet: look for them first
                scan();
                for (int i = 0; i < 60; i++) {
                    synchronized (this) { if (!scanning) break; }
                    try { Thread.sleep(500); } catch (InterruptedException e) { return; }
                }
                synchronized (this) { if (adapters.isEmpty()) return; }      // no root, or the adapter is not plugged in: keep the choice for next time
            }
            for (int i = 0; i < 30; i++) {
                synchronized (this) { if (ext == null && own0 == null) break; }
                try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            }
            if (!ScanService.running) return;
            for (String n : names) {
                boolean listed = false;
                synchronized (this) { for (String[] a : adapters) if (a[0].equals(n)) listed = true; }
                if (listed) start(ctx.getApplicationContext(), engine, n);
            }
            if (fresh) synchronized (this) { error = ""; }
        }).start();
    }
}
