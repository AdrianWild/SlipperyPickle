package org.slipperypickle.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.TreeMap;

/**
 * The detection core: live device list, tag alerts, snapshots, Compare, known devices and
 * cross-session history. Plain Java with no Android classes, so it runs (and is tested) on a desktop
 * JVM. The Android layer only feeds it adverts / Wi-Fi scan results and shows what it returns as JSON.
 */
public final class Engine {
    public static final String VERSION = "0.14.1";
    public static final String[] LABELS = {"Home", "Work", "Car", "Transit", "Shop", "Outdoors"};

    public interface Listener { void onTagAlert(String mac, String type, int rssi); }
    public interface Clock { long now(); }

    // ---- settings (same names and defaults as the payload's config block) ----
    public int stale = 120;             // seconds a device stays on the live list
    public int matchThreshold = 2;      // report identities seen in >= N snapshots
    public int knownMacDays = 14;       // a learned raw address is forgotten after this many days
    public int tagHoldMins = 20;        // a rotating-address tag that keeps one address this long = [persistent]
    public int histDays = 14;           // cross-session history expiry
    public volatile boolean hideKnown = true;
    /** Save where the phone was with each snapshot. Off unless the user switches it on. */
    public volatile boolean saveLoc = false;
    /** Gives the phone's position (latitude, longitude, accuracy in metres), or null when there is none. */
    public interface Where { double[] here(); }
    public volatile Where where;
    /** "See-through screen": how much of the screen behind the app shows through, 0 to 85 percent. Kept across restarts. */
    public volatile int see;
    public volatile Clock clock = () -> System.currentTimeMillis() / 1000;
    public volatile Listener listener;
    public volatile boolean scanning, demo;
    public volatile boolean captureOwn;         // the phone's own Wi-Fi chip is one of the listening radios (so no distance measurement)
    public volatile String capture = "";        // external adapter status line ("" = not capturing); set by the Android layer
    public volatile boolean rangeOn;            // option under Active mode: Wi-Fi distance (RTT) readout. Off whenever Active mode is off.
    public volatile boolean active;             // Active mode (Ring / Read info / Probe allowed). Off at every launch.
    public volatile String statusNote = "";     // set by the Android layer: "Bluetooth is off", ...
    public volatile String classicNote = "";    // set by the Android layer while a Bluetooth Classic search runs ("" = not running)

    static final class Obs {
        String mac, src, company = "", name = "", mfr = "", svcd = "", svc16 = "", tag = "", model = "", os = "", ssid = "";
        int rssi, best, freq, addrType = -1;    // addrType: 0 public, 1 random, -1 unknown
        boolean connectable;
        long first, last;
        // Wi-Fi devices heard through an external monitor-mode adapter (rooted phones)
        boolean client;
        final java.util.LinkedHashSet<String> probes = new java.util.LinkedHashSet<>();
        String fp = "", apMac = "";
        int seq = -1;
        String sig = "", wmaker = "";           // probe-request signature, and the maker named by its vendor tags
        // read from the device itself by an active tool (Probe / Read services), kept for as long as the device stays on the list
        String rdMaker = "", rdModel = "", rdFw = "", svcs = "", svcFp = "";
        String cls = "";                        // Bluetooth Classic: the class of device it announces
        String layFp = "", rdSerial = "", rdHw = "", rdSw = "", rdSysId = "", rdPnp = "", rdLooks = "";
        // Bluetooth LE timing, for joining one device's successive private addresses (see link())
        long firstMs, lastMs;
        final short[] gaps = new short[250];    // gaps between adverts, 10 ms per bin
        int gapN;
        boolean linkTried, adName, adSvcd, notItem;
        int flags = -1;                         // Bluetooth LE Flags field
        String msId = "";                       // Microsoft beacon identifier (same across address changes for about an hour)
        int enc = -1;                           // Wi-Fi device: 1 sends encrypted data to its access point, 0 plain data
        String triedAp = "";                    // Wi-Fi device: the access point it asked to join
        String prev = "", next = "", adType = "", linkBy = "timing; an estimate";
        int chain;                              // how many earlier addresses were joined to this one
        long chainFirst;
        /** The steady part of its advertising interval in ms (the fullest 10 ms bin), or 0 when too few gaps were seen. */
        int interval() {
            if (gapN < 6) return 0;
            int best = 0;
            for (int i = 1; i < gaps.length; i++) if (gaps[i] > gaps[best]) best = i;
            return best * 10 + 5;
        }
        // the last few signal readings: one reading jumps by several dB, their median is steadier
        final int[] recent = new int[7];
        int recentN;
        void heard(int rssi) { recent[recentN++ % recent.length] = rssi; }
        int smooth() {
            int n = Math.min(recentN, recent.length);
            if (n == 0) return rssi;
            int[] c = java.util.Arrays.copyOf(recent, n);
            java.util.Arrays.sort(c);
            return c[n / 2];
        }
    }

    /** A deliberately coarse reading of signal strength. Walls, bodies and the device's own power
     *  move it by more than a few metres' worth, so it is a band, never a distance. */
    static String closeness(int rssi, boolean wifi) {
        int shift = wifi ? 0 : -5;              // Bluetooth devices transmit more quietly than Wi-Fi ones
        return rssi >= -50 + shift ? "very close" : rssi >= -65 + shift ? "same room" : rssi >= -80 + shift ? "nearby" : "far or behind walls";
    }

    /** The Wi-Fi frequency (MHz) to stay on while one device is being walked toward, or 0. A device
     *  using an access point transmits on that access point's channel. */
    /** For Locate: {steadied signal in dBm, seconds since last heard, 1 if Wi-Fi}; null when not in the list.
     *  Follows a Bluetooth device to its current address if it has changed since. */
    public synchronized int[] signal(String mac) {
        Obs o = live.get(mac == null ? "" : mac.toUpperCase(Locale.ROOT));
        for (int i = 0; o != null && !o.next.isEmpty() && live.get(o.next) != null && i < 50; i++) o = live.get(o.next);
        return o == null ? null : new int[]{o.smooth(), (int) (clock.now() - o.last), o.src.equals("WIFI") ? 1 : 0};
    }
    public synchronized int focusFreq(String mac) {
        Obs o = live.get(mac == null ? "" : mac.toUpperCase(Locale.ROOT));
        if (o == null || !o.src.equals("WIFI")) return 0;
        Obs ap = o.client && !o.apMac.isEmpty() ? live.get(o.apMac) : null;
        return ap != null && ap.freq > 0 ? ap.freq : o.freq;
    }

    private final File base, knownFile, histFile, stateFile;
    private File sessionDir;
    private final Map<String, Obs> live = new HashMap<>();
    private final Map<String, Long> tagFirst = new HashMap<>();
    private final Set<String> alerted = new HashSet<>();
    private final List<String[]> alerts = new ArrayList<>();        // mac, type, rssi
    private final Map<String, Long> known = new TreeMap<>();         // token -> learned epoch (0 = never expires)
    private final List<String[]> snapList = new ArrayList<>();       // n, HH:MM, label, count
    private int autoMins;
    private Timer autoTimer;
    private String lastReport = "";

    public Engine(File baseDir) {
        base = baseDir;
        base.mkdirs();
        knownFile = new File(base, "known.txt");
        histFile = new File(base, "history.txt");
        stateFile = new File(base, "state.txt");
        for (String line : readLines(knownFile)) {
            String[] p = line.split("\t");
            if (!p[0].isEmpty()) known.put(p[0], p.length > 1 ? num(p[1]) : 0L);
        }
    }

    // ------------------------------------------------------------------ state kept across restarts
    /** a reading no radio can really produce (Bluetooth uses 127 for "not available"; some USB adapters glitch above 0) */
    private static boolean badRssi(int rssi) { return rssi > 0 || rssi <= -127; }

    private void saveState() {
        List<String> out = new ArrayList<>();
        if (sessionDir != null) out.add("session=" + sessionDir.getName());
        out.add("auto=" + autoMins);
        out.add("hide=" + (hideKnown ? 1 : 0));
        out.add("see=" + see);
        out.add("loc=" + (saveLoc ? 1 : 0));
        writeLines(stateFile, out);
    }
    public synchronized void setHideKnown(boolean on) { hideKnown = on; saveState(); }
    public synchronized void setSaveLoc(boolean on) { saveLoc = on; saveState(); }
    public synchronized void setSee(int percent) { see = Math.max(0, Math.min(85, percent)); saveState(); }

    /**
     * Pick up where the app left off after Android (or a restart) ended it: the settings, and the
     * session if its last snapshot is younger than maxAgeSecs. Without this call an Engine always
     * starts a new session, as relaunching the payload does.
     */
    public synchronized void resume(long maxAgeSecs) {
        String sess = "";
        for (String line : readLines(stateFile)) {
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String k = line.substring(0, eq), v = line.substring(eq + 1).trim();
            if (k.equals("session")) sess = v;
            else if (k.equals("auto")) autoMins = (int) Math.max(0, num(v));
            else if (k.equals("hide")) hideKnown = !v.equals("0");
            else if (k.equals("see")) see = (int) Math.max(0, Math.min(85, num(v)));
            else if (k.equals("loc")) saveLoc = v.equals("1");
        }
        if (sess.matches("session_[0-9]{8}-[0-9]{6}")) {
            File dir = new File(base, sess), lab = new File(dir, "labels.txt");
            if (lab.isFile() && clock.now() - lab.lastModified() / 1000 <= maxAgeSecs) {
                snapList.clear();
                for (String line : readLines(lab)) {
                    String[] p = line.split("\\|", -1);
                    if (p.length >= 4 && new File(dir, String.format(Locale.ROOT, "snap_%02d.raw", num(p[0]))).isFile()) snapList.add(new String[]{p[0], p[1], p[2], p[3], p.length >= 5 && p[4].matches("-?[0-9.]+,-?[0-9.]+,[0-9.]+") ? p[4] : ""});
                }
                if (!snapList.isEmpty()) sessionDir = dir;
            }
        }
        startAuto();
    }

    /** saved sessions other than the current one */
    private List<File> otherSessions() {
        List<File> out = new ArrayList<>();
        File[] all = base.listFiles();
        if (all != null) for (File f : all) if (f.isDirectory() && f.getName().startsWith("session_") && !f.equals(sessionDir)) out.add(f);
        return out;
    }

    // ------------------------------------------------------------------ feeding
    public void observeBle(String mac, int rssi, byte[] raw, int addrType, boolean connectable) {
        observeBle(mac, rssi, raw, addrType, connectable, clock.now() * 1000);
    }
    /** As above, with the time the advert was received in milliseconds (any steady clock: only differences are used). */
    public void observeBle(String mac, int rssi, byte[] raw, int addrType, boolean connectable, long ms) {
        String alertType = null;
        if (badRssi(rssi)) return;
        synchronized (this) {
            long now = clock.now();
            mac = mac.toUpperCase(Locale.ROOT);
            AdParser.Ad ad = AdParser.parse(raw);
            Obs o = live.get(mac);
            if (o == null) { o = new Obs(); o.mac = mac; o.src = "BLE"; o.first = now; o.best = rssi; o.firstMs = ms; o.chainFirst = now; live.put(mac, o); }
            else if (o.lastMs > 0) {
                long gap = ms - o.lastMs;
                if (gap > 0 && gap < o.gaps.length * 10L) { if (o.gaps[(int) (gap / 10)] < Short.MAX_VALUE) o.gaps[(int) (gap / 10)]++; o.gapN++; }
            }
            if (!o.next.isEmpty()) unlink(o);          // heard again after being taken for an address that had ended
            o.lastMs = ms;
            if (o.firstMs == 0) o.firstMs = ms;
            if (!ad.mfr.isEmpty() && ad.mfr.length() >= 6) o.adType = ad.mfr.substring(0, 6);
            o.adName |= !ad.name.isEmpty(); o.adSvcd |= !ad.svcd.isEmpty();
            if (ad.flags >= 0) o.flags = ad.flags;
            String[] msb = Decoder.microsoft(ad.mfr);
            if (msb != null) o.msId = msb[1];
            o.last = now; o.rssi = rssi; o.heard(rssi); if (rssi > o.best) o.best = rssi;
            if (addrType >= 0) o.addrType = addrType;
            o.connectable = connectable;
            if (!ad.mfr.isEmpty()) { o.mfr = ad.mfr; o.company = Decoder.company(ad.company); }
            if (!ad.svcd.isEmpty()) o.svcd = ad.svcd;
            if (!ad.svc16.isEmpty()) o.svc16 = ad.svc16;
            if (!ad.name.isEmpty()) o.name = ad.name;
            if (!o.linkTried && ms - o.firstMs >= LINK_WAIT_MS) { o.linkTried = true; link(o); }
            String tg = Decoder.tracker(o.mfr, o.svcd, o.svc16);
            // A genuine Find My item advertises from a static random address (top two bits 11). The same
            // advert from a public or a rotating private address comes from an ordinary computer or phone.
            boolean findMy = o.mfr.startsWith("4C001219");
            o.notItem = findMy && !staticRandom(o) && !demo;      // the demo list uses documentation addresses throughout
            if (o.notItem && tg.isEmpty()) tg = "FindMy-tag [separated]";        // status 0 is what such senders use to stay quiet
            if (o.notItem) tg += " [not-item]";
            if (!tg.isEmpty()) {
                Long tf = tagFirst.get(mac);
                if (tf == null) { tf = now; tagFirst.put(mac, now); }
                // a rotating-address tag still on the address we first saw tagHoldMins ago behaves as separated
                if (tagHoldMins > 0 && !tg.contains("separated") && tg.matches("^(AirTag|FindMy-tag|DULT-tag|Google-FMDN).*")
                        && now - tf >= tagHoldMins * 60L) tg += " [persistent]";
            }
            o.tag = tg;
            o.model = tg.isEmpty() ? Decoder.devtype(o.mfr, o.svcd, o.svc16) : tg;
            o.os = Decoder.osfam("", o.company, o.model);
            String ak = Decoder.appleKind(o.mfr, o.flags);          // phone-family or Mac, when the advert says
            if (o.os.equals("iOS/macOS") && !ak.isEmpty()) o.os = ak.equals("Mac") ? "macOS" : ak.equals("Apple Watch") ? "watchOS" : "iOS";
            if ((tg.contains("separated") || tg.contains("persistent")) && !alerted.contains(mac) && !isKnown(o)) {
                alerted.add(mac);
                alerts.add(new String[]{mac, tg, String.valueOf(rssi)});
                alertType = tg;
            }
        }
        Listener l = listener;
        if (alertType != null && l != null) l.onTagAlert(mac, alertType, rssi);
    }

    /** 3 = static random, 1 = resolvable private, 0 = non-resolvable private, -1 = public or cannot tell. */
    private static int addrClass(Obs o) {
        if (o.addrType == 0 || !o.src.equals("BLE")) return -1;
        if (o.addrType < 0 && !Oui.maker(o.mac).isEmpty()) return -1;      // phone does not say, and the prefix is a maker's: a factory address
        int top = Integer.parseInt(o.mac.substring(0, 2), 16) >> 6;
        return top == 2 ? -1 : top;
    }
    private static boolean staticRandom(Obs o) { return o.addrType != 0 && Integer.parseInt(o.mac.substring(0, 2), 16) >> 6 == 3; }

    static final long LINK_WAIT_MS = 15_000;
    /**
     * Join a new private address to the one its device used before (Jouans et al. 2021): the old
     * address fell silent at most ten advertising intervals before the new one appeared and has not
     * been heard since. Both must advertise the same kind of thing; when several old addresses
     * fit, the one with the nearest advertising interval wins, and a tie joins nothing. Old
     * addresses in view for under a minute are left out (something passing by). The signal-strength
     * check is ours. This is an estimate: it is wrong more often the more devices are around.
     */
    private void link(Obs b) {
        int cls = addrClass(b);
        if (cls != 0 && cls != 1) return;
        if (!b.msId.isEmpty()) for (Obs a : live.values())            // a Microsoft beacon carries its own identifier: no guessing needed
            if (a != b && a.next.isEmpty() && a.msId.equals(b.msId) && a.lastMs > 0 && a.lastMs < b.firstMs) {
                a.next = b.mac; b.prev = a.mac; b.chain = a.chain + 1; b.chainFirst = a.chainFirst; b.linkBy = "same Microsoft identifier"; return;
            }
        Obs best = null; long bestCost = Long.MAX_VALUE, second = Long.MAX_VALUE;
        for (Obs a : live.values()) {
            if (a == b || !a.next.isEmpty() || addrClass(a) != cls || a.lastMs == 0 || a.lastMs >= b.firstMs) continue;
            if (a.last - a.chainFirst < 60) continue;
            int ti = a.interval();
            long window = ti == 0 ? 4000 : Math.max(2000, Math.min(15_000, 10L * ti));
            if (b.firstMs - a.lastMs > window) continue;
            if (!a.company.equals(b.company) || !a.adType.equals(b.adType) || a.connectable != b.connectable
                    || a.adName != b.adName || a.adSvcd != b.adSvcd || !a.svc16.equals(b.svc16)) continue;
            if (a.adName && !a.name.equals(b.name)) continue;
            if (Math.abs(a.smooth() - b.smooth()) > 20) continue;
            long cost = ti > 0 && b.interval() > 0 ? Math.abs(ti - b.interval()) : 1000 + (b.firstMs - a.lastMs) / 100;
            if (cost < bestCost) { second = bestCost; bestCost = cost; best = a; } else if (cost < second) second = cost;
        }
        if (best == null || second - bestCost < 10) return;
        best.next = b.mac; b.prev = best.mac; b.chain = best.chain + 1; b.chainFirst = best.chainFirst;
    }
    private void unlink(Obs a) {
        Obs b = live.get(a.next);
        a.next = "";
        if (b != null && b.prev.equals(a.mac)) { b.prev = ""; b.chain = 0; b.chainFirst = b.first; }
    }
    /** the earlier addresses joined to this one, newest first */
    private List<String> earlier(Obs o) {
        List<String> out = new ArrayList<>();
        for (Obs p = live.get(o.prev); p != null && out.size() < 12; p = live.get(p.prev)) out.add(p.mac);
        return out;
    }

    private final java.util.Map<String, String> ranging = new java.util.HashMap<>();
    /** The Android layer reports an access point that answers distance requests, e.g. "802.11mc, 80 MHz". */
    public synchronized void markRanging(String bssid, String what) { if (bssid != null) ranging.put(bssid.toUpperCase(Locale.ROOT), what); }

    public synchronized void observeWifi(String bssid, String ssid, int rssi, int freq) {
        if (bssid == null || bssid.isEmpty() || badRssi(rssi)) return;
        long now = clock.now();
        String mac = bssid.toUpperCase(Locale.ROOT);
        Obs o = live.get(mac);
        if (o == null) { o = new Obs(); o.mac = mac; o.src = "WIFI"; o.first = now; o.best = rssi; live.put(mac, o); }
        o.last = now; o.rssi = rssi; o.heard(rssi); if (rssi > o.best) o.best = rssi;
        o.freq = freq;
        o.ssid = ssid == null ? "" : ssid.replaceAll("^\"|\"$", "").replaceAll("[\\p{Cntrl}|]", " ").trim();
    }

    /**
     * A Wi-Fi device (not an access point) heard by an external monitor-mode adapter: a probe request
     * (ssid = the network it asked for, fp = its fingerprint, seq = its frame counter) or a data frame
     * to its access point (apBssid). Empty / -1 arguments leave what is already known untouched.
     */
    public synchronized void observeWifiClient(String addr, int rssi, int freq, int seq, String ssid, String fp, String apBssid) {
        if (addr == null || addr.isEmpty() || badRssi(rssi)) return;
        long now = clock.now();
        String mac = addr.toUpperCase(Locale.ROOT);
        Obs o = live.get(mac);
        if (o != null && !o.client && o.src.equals("WIFI")) return;      // already known as an access point
        if (o == null) { o = new Obs(); o.mac = mac; o.src = "WIFI"; o.client = true; o.first = now; o.best = rssi; live.put(mac, o); }
        o.last = now; o.rssi = rssi; o.heard(rssi); if (rssi > o.best) o.best = rssi;
        if (freq > 0) o.freq = freq;
        if (seq >= 0) o.seq = seq;
        if (fp != null && !fp.isEmpty()) o.fp = fp;
        if (ssid != null && !ssid.trim().isEmpty() && o.probes.size() < 24) o.probes.add(ssid.replaceAll("[\\p{Cntrl}|;]", " ").trim());
        if (apBssid != null && !apBssid.isEmpty()) o.apMac = apBssid.toUpperCase(Locale.ROOT);
    }
    /** As above, with the probe request's device-type signature (see Signature). */
    public synchronized void observeWifiClient(String addr, int rssi, int freq, int seq, String ssid, String fp, String apBssid, String sig) {
        observeWifiClient(addr, rssi, freq, seq, ssid, fp, apBssid);
        Obs o = addr == null ? null : live.get(addr.toUpperCase(Locale.ROOT));
        if (o == null || !o.client || sig == null || sig.isEmpty()) return;
        o.sig = sig;
        o.wmaker = Signature.maker(sig);
        if (o.wmaker.isEmpty()) { String md = Signature.model(sig); o.wmaker = md.startsWith("iPhone") ? "Apple" : md.startsWith("Galaxy") ? "Samsung" : md.endsWith("Google phones") ? "Google" : ""; }
        if (!o.wmaker.isEmpty()) o.os = Decoder.osfam(o.wmaker, "", "");
    }

    /**
     * A device found by a Bluetooth Classic search (Active mode: the search transmits). Classic
     * devices answer with their factory address, a name and a class of device.
     */
    public synchronized void observeClassic(String addr, int rssi, String name, String cls) {
        if (addr == null || addr.isEmpty()) return;
        long now = clock.now();
        String mac = addr.toUpperCase(Locale.ROOT);
        Obs o = live.get(mac);
        if (o != null && !o.src.equals("BTC")) {          // already heard over Bluetooth LE under the same address: add what Classic knows
            if (cls != null && !cls.isEmpty()) o.cls = cls;
            if (o.name.isEmpty() && name != null) o.name = name.replaceAll("[\\p{Cntrl}|]", " ").trim();
            return;
        }
        if (badRssi(rssi)) rssi = o != null ? o.rssi : -100;      // some phones report no signal for a Classic result
        if (o == null) { o = new Obs(); o.mac = mac; o.src = "BTC"; o.first = now; o.best = rssi; o.addrType = 0; o.connectable = true; live.put(mac, o); }
        o.last = now; o.rssi = rssi; o.heard(rssi); if (rssi > o.best) o.best = rssi;
        if (name != null && !name.trim().isEmpty()) o.name = name.replaceAll("[\\p{Cntrl}|]", " ").trim();
        if (cls != null && !cls.isEmpty()) { o.cls = cls; o.model = cls; }
        o.os = Decoder.osfam(Oui.maker(mac), "", "");
    }

    /**
     * What an active tool read from one device: lines of {name, value} as shown on its result
     * screen ("Manufacturer", "Model", "Firmware", "Services"). Kept on the device while it stays on
     * the list, and appended to probes.txt
     * (time|address|maker|model|firmware|services|service fingerprint|layout fingerprint|serial|hardware|software|system id|product id|appearance).
     * "Layout" is every service and characteristic with its properties, in the device's own order
     * (Celosia & Cunche 2019): it tells device types apart better than the service list does.
     */
    public synchronized void noteProbe(String addr, List<String[]> lines) {
        Obs o = addr == null ? null : live.get(addr.toUpperCase(Locale.ROOT));
        if (o == null || lines == null) return;
        boolean any = false;
        for (String[] l : lines) {
            if (l.length < 2 || l[1].isEmpty() || l[1].equals("?")) continue;
            String v = l[1].replaceAll("[\\p{Cntrl}|]", " ").trim();
            if (l[0].equals("Manufacturer")) { o.rdMaker = v; any = true; }
            else if (l[0].equals("Model")) { o.rdModel = v; any = true; }
            else if (l[0].equals("Firmware")) { o.rdFw = v; any = true; }
            else if (l[0].equals("Serial number")) { o.rdSerial = v; any = true; }
            else if (l[0].equals("Hardware")) { o.rdHw = v; any = true; }
            else if (l[0].equals("Software")) { o.rdSw = v; any = true; }
            else if (l[0].equals("System ID")) { o.rdSysId = v; any = true; }
            else if (l[0].equals("Product ID")) { o.rdPnp = v; any = true; }
            else if (l[0].equals("Appearance")) { o.rdLooks = v; any = true; }
            else if (l[0].equals("Layout")) { o.layFp = Wifi80211.shortHash(v.toLowerCase(Locale.ROOT)).replaceFirst("^F", "L"); any = true; }
            else if (l[0].equals("Services") || l[0].equals("Service numbers")) {
                List<String> u = new ArrayList<>(java.util.Arrays.asList(v.toLowerCase(Locale.ROOT).split("\\s+")));
                Collections.sort(u);
                o.svcs = String.join(" ", u);
                o.svcFp = Wifi80211.shortHash(o.svcs).replaceFirst("^F", "S");
                any = true;
            }
        }
        if (!any) return;
        if (o.os.isEmpty() && !o.rdMaker.isEmpty()) o.os = Decoder.osfam(o.rdMaker, "", o.rdModel);
        List<String> file = readLines(new File(base, "probes.txt"));
        file.add(clock.now() + "|" + o.mac + "|" + o.rdMaker + "|" + o.rdModel + "|" + o.rdFw + "|" + o.svcs + "|" + o.svcFp
            + "|" + o.layFp + "|" + o.rdSerial + "|" + o.rdHw + "|" + o.rdSw + "|" + o.rdSysId + "|" + o.rdPnp + "|" + o.rdLooks);
        writeLines(new File(base, "probes.txt"), file);
    }
    /** A Wi-Fi device was heard sending data to an access point: encrypted data means it holds the network's key. */
    public synchronized void noteJoin(String addr, String bssid, boolean encrypted) {
        Obs o = addr == null ? null : live.get(addr.toUpperCase(Locale.ROOT));
        if (o == null || !o.client) return;
        if (encrypted) o.enc = 1; else if (o.enc < 0) o.enc = 0;
    }
    /** A Wi-Fi device was heard asking to join an access point (the first step; it may or may not get in). */
    public synchronized void noteJoinAttempt(String addr, String bssid) {
        Obs o = addr == null ? null : live.get(addr.toUpperCase(Locale.ROOT));
        if (o != null && o.client && bssid != null) o.triedAp = bssid.toUpperCase(Locale.ROOT);
    }
    private static boolean rotating(String mac) { return "2367ABEF".indexOf(mac.charAt(1)) >= 0; }
    private String networkOf(String bssid) { Obs ap = live.get(bssid); return ap == null || ap.client ? "" : ap.ssid; }

    // ------------------------------------------------------------------ live view
    private boolean isKnown(Obs o) {
        if (known.containsKey("R:" + o.mac) || known.containsKey("M:" + o.mac)) return true;
        return !o.company.isEmpty() && !o.name.isEmpty() && known.containsKey("B:" + o.company + ":" + o.name.toLowerCase(Locale.ROOT));
    }
    private List<Obs> inView() {
        long cut = clock.now() - stale;
        List<Obs> out = new ArrayList<>();
        // a Classic search hears each device once, so its results stay for ten minutes, not two
        for (Obs o : live.values()) if (o.next.isEmpty() && o.last >= (o.src.equals("BTC") ? cut - Math.max(0, 600 - stale) : cut)) out.add(o);
        Collections.sort(out, (a, b) -> b.rssi != a.rssi ? b.rssi - a.rssi : a.mac.compareTo(b.mac));
        return out;
    }
    private static String flag(Obs o) { return !o.tag.isEmpty() ? "T" : o.src.equals("WIFI") ? "W" : "B"; }
    /** The plain name of a tag type (the decoder's short codes are kept in files and for matching). */
    static String tagKind(String tag) {
        String t = tag.replaceAll(" \\[.*", "");
        switch (t) {                                // maker first, so the name means something to anyone
            case "AirTag": return "Apple AirTag";
            case "SmartTag": return "Samsung SmartTag";
            case "FindMy-tag": return "Find My tag (Apple network)";      // made by others, found through Apple's network
            case "Google-FMDN": return "Google Find My Device tag";
            case "Tile": return "Tile tag";
            case "Chipolo": return "Chipolo tag";
            case "Pebblebee": return "Pebblebee tag";
            case "DULT-tag": return "Tracker tag";
            default: return t;
        }
    }
    /** What kind of thing a row is, in one vocabulary for every row. The badge already says
     *  tag / Bluetooth / Wi-Fi, so this never repeats that. A maker is named from a factory
     *  address; a made-up address names none, so there the maker comes from the device's own
     *  vendor tags in its probe request, when it sends any. */
    private String kind(Obs o) {
        if (o.notItem) return "Find My broadcast";
        if (!o.tag.isEmpty()) return tagKind(o.tag);
        if (o.client) { String m = Oui.maker(o.mac); if (m.isEmpty()) m = o.wmaker; return m.isEmpty() ? "Wi-Fi device" : m + " device"; }
        if (o.src.equals("BTC")) { String m = Oui.maker(o.mac); return m.isEmpty() ? "Bluetooth device" : m + " device"; }
        if (o.src.equals("WIFI")) { String m = Oui.maker(o.mac); return m.isEmpty() ? "Access point" : m + " AP"; }
        return o.company.isEmpty() ? "Bluetooth device" : o.company + " device";
    }
    /** A row's title: the thing's own name when it has one, otherwise its kind. */
    private String label(Obs o) {
        if (!o.tag.isEmpty() || o.client) return kind(o);
        if (o.src.equals("WIFI")) return o.ssid.isEmpty() ? "(hidden network)" : o.ssid;
        if (!o.name.isEmpty()) return o.name;
        if (!o.rdModel.isEmpty()) return o.rdModel;          // read from the device itself: says more than a decoded type
        if (!o.model.isEmpty() && !o.model.equals(o.company)) return o.model;
        return kind(o);
    }
    private static String band(int freq) { return freq >= 5925 ? "6 GHz" : freq >= 5000 ? "5 GHz" : freq > 0 ? "2.4 GHz" : ""; }
    /** A row's second line, after the address: the kind (unless the title already is the kind),
     *  then whatever else is known. Always the same order, so rows read alike. */
    private String sub(Obs o) {
        List<String> p = new ArrayList<>();
        String k = kind(o);
        if (!k.equals(label(o))) p.add(k);
        if (!o.tag.isEmpty()) {
            if (o.notItem) p.add("not a tag: a computer or phone");
            else if (o.tag.contains("separated")) p.add("Separated");
            else if (o.tag.contains("persistent")) p.add("address unchanged");
        } else if (o.client) {
            if (rotating(o.mac)) p.add("private addr");
            String net = o.apMac.isEmpty() ? "" : networkOf(o.apMac);
            if (!net.isEmpty()) p.add("on AP " + net);
            else if (o.apMac.isEmpty() && !o.triedAp.isEmpty() && !networkOf(o.triedAp).isEmpty()) p.add("asked to join " + networkOf(o.triedAp));
            if (!o.probes.isEmpty()) p.add("asks for " + String.join(", ", o.probes));
        } else if (o.src.equals("WIFI")) {
            if (!band(o.freq).isEmpty()) p.add(band(o.freq));
        } else {
            if (o.src.equals("BTC")) p.add("Classic");
            if (!o.model.isEmpty() && !o.model.equals(o.company) && !o.model.equals(label(o))) p.add(o.model);
        }
        return String.join(" \u00b7 ", p);
    }

    /** Everything the screen needs, as one JSON object. Polled about once a second. */
    public synchronized String stateJson() {
        long now = clock.now();
        StringBuilder rows = new StringBuilder();
        int dev = 0, bt = 0, wifi = 0, tags = 0, hidden = 0;
        for (Obs o : inView()) {
            if (hideKnown && isKnown(o)) { hidden++; continue; }
            dev++;
            String fl = flag(o);
            if (fl.equals("T")) tags++; else if (fl.equals("W")) wifi++; else bt++;
            if (rows.length() > 0) rows.append(',');
            rows.append("{\"mac\":").append(q(o.mac)).append(",\"flag\":").append(q(fl)).append(",\"label\":").append(q(label(o)))
                .append(",\"sub\":").append(q(sub(o))).append(",\"rssi\":").append(o.rssi)
                .append(",\"sep\":").append(o.tag.contains("separated") || o.tag.contains("persistent"))
                .append(",\"ap\":").append(o.src.equals("WIFI") && !o.client)
                .append(",\"age\":").append(now - o.last).append('}');
        }
        StringBuilder al = new StringBuilder();
        for (String[] a : alerts) {
            Obs o = live.get(a[0]);
            if (o == null || o.last < now - stale || isKnown(o)) continue;       // only tags still in view
            if (al.length() > 0) al.append(',');
            al.append("{\"mac\":").append(q(a[0])).append(",\"type\":").append(q(tagKind(o.tag.isEmpty() ? a[1] : o.tag))).append(",\"rssi\":").append(o.rssi).append('}');
        }
        StringBuilder sn = new StringBuilder();
        for (String[] s : snapList) {
            if (sn.length() > 0) sn.append(',');
            sn.append("{\"n\":").append(s[0]).append(",\"time\":").append(q(s[1])).append(",\"label\":").append(q(s[2])).append(",\"count\":").append(s[3]).append(",\"loc\":").append(s[4].isEmpty() ? "null" : "[" + s[4] + "]").append('}');
        }
        StringBuilder lb = new StringBuilder();
        for (String l : LABELS) lb.append(lb.length() > 0 ? "," : "").append(q(l));
        return "{\"version\":" + q(VERSION) + ",\"scanning\":" + scanning + ",\"demo\":" + demo + ",\"capture\":" + q(capture) + ",\"captureOwn\":" + captureOwn + ",\"active\":" + active + ",\"range\":" + (active && rangeOn) + ",\"note\":" + q(statusNote) + ",\"classic\":" + q(classicNote)
            + ",\"stats\":{\"dev\":" + dev + ",\"bt\":" + bt + ",\"wifi\":" + wifi + ",\"tags\":" + tags + ",\"known\":" + hidden + "}"
            + ",\"hideKnown\":" + hideKnown + ",\"saveLoc\":" + saveLoc + ",\"see\":" + see + ",\"auto\":" + autoMins + ",\"knownCount\":" + known.size() + ",\"oldSessions\":" + otherSessions().size()
            + ",\"threshold\":" + matchThreshold + ",\"labels\":[" + lb + "]"
            + ",\"rows\":[" + rows + "],\"alerts\":[" + al + "],\"snaps\":[" + sn + "]}";
    }

    /** Identifiers of one device, for its details screen. */
    public synchronized String detailJson(String mac) {
        Obs o = live.get(mac == null ? "" : mac.toUpperCase(Locale.ROOT));
        if (o == null) return "{\"gone\":true}";
        long now = clock.now();
        List<String[]> l = new ArrayList<>();
        l.add(new String[]{"Address", o.mac});
        boolean factory = o.src.equals("WIFI") ? !rotating(o.mac) : o.addrType == 0;
        if (factory && !Oui.maker(o.mac).isEmpty()) l.add(new String[]{"Maker (from address)", Oui.maker(o.mac)});
        else if (o.client && rotating(o.mac)) l.add(new String[]{"Maker (from address)", "Not available: a rotating address is made up by the device"});
        l.add(new String[]{"Seen via", o.client ? "Wi-Fi (device, external adapter)" : o.src.equals("WIFI") ? "Wi-Fi (access point)" : o.src.equals("BTC") ? "Bluetooth Classic (search)" : "Bluetooth LE"});
        if (o.client) {
            l.add(new String[]{"Address type", rotating(o.mac) ? "Private (not factory-assigned; usually rotates)" : "Factory-assigned (stable)"});
            if (!o.probes.isEmpty()) l.add(new String[]{"Asks for networks", String.join(", ", o.probes)});
            if (!o.apMac.isEmpty()) l.add(new String[]{"Using access point", (networkOf(o.apMac) + " " + o.apMac).trim()});
            if (!o.apMac.isEmpty() && o.enc == 1) l.add(new String[]{"Network access", "Has the password: it sends encrypted data"});
            else if (!o.apMac.isEmpty() && o.enc == 0) l.add(new String[]{"Network access", "Sends unencrypted data (an open network)"});
            else if (o.apMac.isEmpty() && !o.triedAp.isEmpty()) l.add(new String[]{"Network access", "Asked to join " + (networkOf(o.triedAp) + " " + o.triedAp).trim() + "; not seen using it"});
            if (!Signature.model(o.sig).isEmpty()) l.add(new String[]{"Signature matches", Signature.model(o.sig) + " (published list, to 2020)"});
            if (rotating(o.mac) && !Signature.addressHint(o.mac, o.sig).isEmpty()) l.add(new String[]{"Address pattern", Signature.addressHint(o.mac, o.sig)});
            if (!o.fp.isEmpty()) l.add(new String[]{"Fingerprint", o.fp.split("\\+")[0]});
            if (o.fp.contains("+")) l.add(new String[]{"Stable fingerprint", o.fp.substring(o.fp.indexOf('+') + 1)});
            if (!o.wmaker.isEmpty()) l.add(new String[]{"Maker (from its probe)", o.wmaker});
            if (!Signature.chip(o.sig).isEmpty()) l.add(new String[]{"Wi-Fi chip", Signature.chip(o.sig)});
            if (!Signature.generation(o.sig).isEmpty()) l.add(new String[]{"Wi-Fi capability", Signature.generation(o.sig)});
            if (!o.sig.isEmpty()) l.add(new String[]{"Type signature", o.sig});
            if (o.seq >= 0) l.add(new String[]{"Frame counter", String.valueOf(o.seq)});
            // a device using an access point is on that access point's channel; the radio's own
            // channel at the moment it heard a frame can be a neighbouring one
            int fq = focusFreq(o.mac);
            if (fq > 0) l.add(new String[]{"Band", band(fq) + " (" + fq + " MHz)"});
        }
        String type = o.notItem ? "Find My broadcast" : !o.tag.isEmpty() ? tagKind(o.tag) : o.model, bt = (o.company + " " + o.name).trim();
        if (!type.isEmpty()) l.add(new String[]{"Type", type});
        if (o.notItem) l.add(new String[]{"Sender", "Probably a computer or phone, not a tag. A real Find My item uses a static random address; this one uses a "
            + (o.addrType == 0 ? "public" : "public or rotating") + " address. Apple devices may still report its location."});
        else if (o.tag.contains("separated")) l.add(new String[]{"Status", "Reports it is away from its owner"});
        if (o.tag.contains("persistent")) l.add(new String[]{"Status", "Address unchanged for " + tagHoldMins + "+ min - behaves like a tag away from its owner"});
        if (!bt.isEmpty() && !bt.equals(type)) l.add(new String[]{"Bluetooth", bt});
        if (!o.os.isEmpty() && !o.os.equals("tag")) l.add(new String[]{"Likely OS", o.os});
        if (!o.cls.isEmpty() && !o.cls.equals(type)) l.add(new String[]{"Class of device", o.cls});
        if (o.src.equals("BLE") && o.tag.isEmpty()) {
            String ak = Decoder.appleKind(o.mfr, o.flags), as = Decoder.appleState(o.mfr);
            if (!ak.isEmpty()) l.add(new String[]{"Apple device kind", ak});
            String fpair = Decoder.fastPair(o.svcd);
            if (!fpair.isEmpty()) l.add(new String[]{"Fast Pair", fpair});
            if (!as.isEmpty()) l.add(new String[]{"State (2019 rule, may be out of date)", as});
            String[] ms = Decoder.microsoft(o.mfr);
            if (ms != null) l.add(new String[]{"Microsoft device kind", ms[0]});
        }
        if (!o.rdMaker.isEmpty()) l.add(new String[]{"Maker (read from device)", o.rdMaker});
        if (!o.rdModel.isEmpty()) l.add(new String[]{"Model (read from device)", o.rdModel});
        if (!o.rdFw.isEmpty()) l.add(new String[]{"Firmware (read from device)", o.rdFw});
        if (!o.svcs.isEmpty()) { l.add(new String[]{"Offers (read from device)", Services.describe(o.svcs)}); l.add(new String[]{"Service numbers", o.svcs}); }
        if (!o.rdSerial.isEmpty()) l.add(new String[]{"Serial number (read from device)", o.rdSerial});
        if (!o.rdHw.isEmpty()) l.add(new String[]{"Hardware (read from device)", o.rdHw});
        if (!o.rdSw.isEmpty()) l.add(new String[]{"Software (read from device)", o.rdSw});
        if (!o.rdSysId.isEmpty()) l.add(new String[]{"System ID (read from device)", o.rdSysId});
        if (!o.rdPnp.isEmpty()) l.add(new String[]{"Product ID (read from device)", o.rdPnp});
        if (!o.rdLooks.isEmpty()) l.add(new String[]{"Appearance (read from device)", o.rdLooks});
        if (!o.svcFp.isEmpty()) l.add(new String[]{"Service fingerprint", o.svcFp});
        if (!o.layFp.isEmpty()) l.add(new String[]{"Layout fingerprint", o.layFp});
        if (!o.svcFp.isEmpty() || !o.layFp.isEmpty()) l.add(new String[]{"What a fingerprint tells",
            !o.rdSerial.isEmpty() || !o.rdSysId.isEmpty() ? "With the serial number or system ID: this one device"
            : o.src.equals("BTC") || o.addrType == 0 || staticRandom(o) ? "Usually this one device (stable address)"
            : "The type of device only: many devices of one model share it"});
        if (o.src.equals("BTC")) {
            l.add(new String[]{"Address type", "Factory-assigned (stable)"});
        } else if (o.src.equals("BLE")) {
            int ac = addrClass(o);
            l.add(new String[]{"Address type", o.addrType == 0 ? "Public (stable)"
                : o.addrType == 1 ? (ac == 3 ? "Random, static (usually stays the same)" : ac == 1 ? "Private, resolvable (rotates)" : ac == 0 ? "Private, non-resolvable (rotates)" : "Random (rotates)")
                : "Not reported by this phone"});
            if (o.chain > 0) l.add(new String[]{"Earlier addresses", String.join(", ", earlier(o)) + " (joined by " + o.linkBy + ")"});
            if (o.interval() > 0) l.add(new String[]{"Advertising interval", "about " + o.interval() + " ms"});
            l.add(new String[]{"Connectable", o.connectable ? "Yes" : "No"});
            if (o.mfr.startsWith("4C00071901") && o.mfr.length() >= 20)      // AirPods-family battery nibbles
                l.add(new String[]{"Battery", "buds ~" + level(o.mfr.charAt(16)) + " / ~" + level(o.mfr.charAt(17)) + ", case ~" + level(o.mfr.charAt(19)) + " (approx.)"});
        } else if (!o.client) {
            l.add(new String[]{"Network", o.ssid.isEmpty() ? "(hidden)" : o.ssid});
            if (o.freq > 0) l.add(new String[]{"Band", band(o.freq) + " (" + o.freq + " MHz)"});
            // Always shown on an access point so the distance feature is not mistaken for broken:
            // it needs an access point that answers 802.11mc/az timing requests, which most do not,
            // and it needs the phone's Wi-Fi in its normal mode (so not while the phone's own chip is
            // the listening radio; an external adapter leaves it free).
            l.add(new String[]{"Distance measurement",
                ranging.containsKey(o.mac) ? "Offered (" + ranging.get(o.mac) + ")"
                : captureOwn ? "Unavailable while this phone's own Wi-Fi is listening"
                : "Not offered by this access point"});
        }
        l.add(new String[]{"In view for", span(o.last - (o.chain > 0 ? o.chainFirst : o.first))});
        if (isKnown(o)) l.add(new String[]{"Known", "Yes - hidden from the list and from Compare"});
        StringBuilder sb = new StringBuilder();
        for (String[] kv : l) sb.append(sb.length() > 0 ? "," : "").append('[').append(q(kv[0])).append(',').append(q(kv[1])).append(']');
        return "{\"mac\":" + q(o.mac) + ",\"flag\":" + q(flag(o)) + ",\"label\":" + q(label(o)) + ",\"rssi\":" + o.rssi
            + ",\"smooth\":" + o.smooth() + ",\"near\":" + q(closeness(o.smooth(), o.src.equals("WIFI"))) + ",\"age\":" + (now - o.last) + ",\"known\":" + isKnown(o) + ",\"client\":" + o.client + ",\"classic\":" + o.src.equals("BTC") + ",\"rtt\":" + ranging.containsKey(o.mac) + ",\"lines\":[" + sb + "]}";
    }
    private static String level(char digit) { int v = "0123456789ABCDEF".indexOf(digit); return (v >= 0 && v <= 10) ? v * 10 + "%" : "?"; }
    private static String span(long s) { return s < 60 ? "<1 min" : (s / 60) + " min"; }

    // ------------------------------------------------------------------ snapshots
    private File session() {
        if (sessionDir == null) {
            sessionDir = new File(base, "session_" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date(clock.now() * 1000)));
            sessionDir.mkdirs();
            saveState();
        }
        return sessionDir;
    }
    private static String record(Obs o) {
        boolean wifi = o.src.equals("WIFI");
        String rnd = wifi ? ("2367ABEF".indexOf(o.mac.charAt(1)) >= 0 ? "1" : "0") : (o.addrType == 0 ? "0" : "1");
        return o.src + "|" + o.mac + "|" + rnd + "|" + ("0".equals(rnd) ? Oui.maker(o.mac).replace('|', ' ') : o.wmaker) + "|" + o.fp + "|" + String.join(";", o.probes) + "|" + o.company + "|" + o.name + "|" + o.model + "||" + o.os + "|" + o.best
            + "|" + (wifi && !o.client ? "1" : "0") + "|" + (o.chain > 0 ? o.chainFirst : o.first) + "|" + o.last + "|" + o.ssid;
    }

    /** Save everything in view as a snapshot, then clear the live list. Returns {"n":..,"count":..}. */
    public synchronized String snapshot(String label, boolean auto) {
        int n = snapList.size() + 1;
        List<String> lines = new ArrayList<>();
        for (Obs o : inView()) lines.add(record(o));
        writeLines(new File(session(), String.format(Locale.ROOT, "snap_%02d.raw", n)), lines);
        String lbl = auto ? "auto" : (label == null ? "" : label.replaceAll("[|\\p{Cntrl}]", " ").trim());
        String time = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(clock.now() * 1000));
        String at = "";                                  // "lat,lon,accuracy", only when the setting is on and there is a fresh position
        Where w = where;
        if (saveLoc && w != null) { double[] h = w.here(); if (h != null && h.length >= 3) at = String.format(Locale.ROOT, "%.6f,%.6f,%.0f", h[0], h[1], h[2]); }
        snapList.add(new String[]{String.valueOf(n), time, lbl, String.valueOf(lines.size()), at});
        List<String> lab = new ArrayList<>();
        for (String[] s : snapList) lab.add(s[0] + "|" + s[1] + "|" + s[2] + "|" + s[3] + (s[4].isEmpty() ? "" : "|" + s[4]));   // unchanged format when no position was saved
        writeLines(new File(session(), "labels.txt"), lab);
        if (!auto) { pruneKnown(); startAuto(); }     // a manual snapshot restarts the auto-snapshot timer
        live.clear();
        return "{\"n\":" + n + ",\"count\":" + lines.size() + "}";
    }

    public synchronized void setAuto(int mins) { autoMins = Math.max(0, mins); startAuto(); saveState(); }
    private void startAuto() {
        if (autoTimer != null) { autoTimer.cancel(); autoTimer = null; }
        if (autoMins <= 0) return;
        autoTimer = new Timer("sp-auto", true);
        long ms = autoMins * 60_000L;
        autoTimer.schedule(new TimerTask() { @Override public void run() {
            synchronized (Engine.this) { if (!inView().isEmpty()) snapshot("auto", true); }
        } }, ms, ms);
    }

    /** Start over, as relaunching the payload does: new session folder, empty live list. Known list and history stay. */
    public synchronized void newSession() { sessionDir = null; snapList.clear(); lastReport = ""; alerted.clear(); alerts.clear(); live.clear(); tagFirst.clear(); saveState(); }

    // ------------------------------------------------------------------ compare
    public synchronized String compareJson() {
        if (snapList.size() < 2) return "{\"ok\":false,\"error\":" + q("Need at least 2 snapshots (have " + snapList.size() + ").") + "}";
        long now = clock.now();
        List<List<String>> snaps = new ArrayList<>();
        for (int i = 1; i <= snapList.size(); i++) snaps.add(readLines(new File(session(), String.format(Locale.ROOT, "snap_%02d.raw", i))));
        // history: token -> first, last, sessions. A token is counted once per session.
        Map<String, long[]> hist = new TreeMap<>();
        for (String line : readLines(histFile)) {
            String[] p = line.split("\t");
            if (p.length >= 4 && !p[0].isEmpty()) hist.put(p[0], new long[]{num(p[1]), num(p[2]), num(p[3])});
        }
        File countedFile = new File(session(), "history_counted.txt");
        Set<String> counted = new HashSet<>(readLines(countedFile));
        Map<String, Integer> before = new HashMap<>();
        for (Map.Entry<String, long[]> e : hist.entrySet()) {
            long s = e.getValue()[2];
            if (counted.contains(e.getKey()) && s > 0) s--;
            before.put(e.getKey(), (int) s);
        }
        Compare.Result r = Compare.run(snaps, known.keySet(), before, matchThreshold);

        for (String tok : r.tokens) {
            long[] h = hist.get(tok);
            if (h == null) hist.put(tok, new long[]{now, now, 1});
            else { h[1] = now; if (!counted.contains(tok)) h[2]++; }
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, long[]> e : hist.entrySet())
            if (e.getValue()[1] >= now - histDays * 86400L) out.add(e.getKey() + "\t" + e.getValue()[0] + "\t" + e.getValue()[1] + "\t" + e.getValue()[2]);
        writeLines(histFile, out);
        counted.addAll(r.tokens);
        List<String> c = new ArrayList<>(counted); Collections.sort(c);
        writeLines(countedFile, c);

        // text report + CSV, written next to the snapshots
        StringBuilder t = new StringBuilder();
        t.append("=== SlipperyPickle (Android) identity correlation ===\n");
        t.append("Date      : ").append(new Date(now * 1000)).append('\n');
        t.append("Snapshots : ").append(r.snapshots).append("   Threshold: ").append(matchThreshold).append('\n');
        for (String[] s : snapList) t.append(String.format(Locale.ROOT, "   #%s  %s  %-9s %s devices%n", s[0], s[1], s[2].isEmpty() ? "-" : s[2], s[3]));
        if (r.known > 0) t.append("Known devices hidden: ").append(r.known).append('\n');
        t.append("\n-- Tracker tags seen in >= ").append(matchThreshold).append(" snapshots --\n");
        if (r.trackers.isEmpty()) t.append("(none)\n");
        else {
            t.append(r.trackers.size()).append(" tag addresses recurred. Tags change address (~every 15 min near their owner),\n")
             .append("so one tag shows up as several addresses: at most ").append(r.tagPeak).append(" tag(s) were in view at once.\n");
            for (Compare.Device d : r.trackers) t.append(String.format(Locale.ROOT, "%-7s %-28s %s%n", d.seen + "/" + r.snapshots, d.label + (d.sep ? " (separated)" : ""), d.mac));
        }
        t.append("\n-- Recurring identities (>= ").append(matchThreshold).append(" snapshots) --\n");
        t.append(String.format(Locale.ROOT, "%-6s %-24s %-12s %-4s %-6s %-4s %s%n", "SEEN", "IDENTITY", "OS", "RAD", "DWELL", "HIST", "ADDRESS"));
        StringBuilder csv = new StringBuilder("kind,seen,snapshots,label,os,radio,mac,dwell_s,sessions\n");
        for (Compare.Device d : r.trackers) csv.append("tracker,").append(d.seen).append(',').append(r.snapshots).append(',').append(csvq(d.label + (d.sep ? " (separated)" : ""))).append(",,BLE,").append(d.mac).append(',').append(d.dwell).append(",\n");
        for (Compare.Device d : r.recurring) {
            if (!d.tracker.isEmpty()) continue;            // tags have their own section above
            String lab = d.label.length() > 24 ? d.label.substring(0, 24) : d.label;
            t.append(String.format(Locale.ROOT, "%-6s %-24s %-12s %-4s %-6s %-4s %s%n", d.seen + "/" + r.snapshots, lab, d.os, d.radio,
                d.dwell < 60 ? "<1m" : (d.dwell / 60) + "m", !d.tracked ? "-" : d.sessions > 1 ? "x" + d.sessions : "new", d.mac));
            csv.append("recurring,").append(d.seen).append(',').append(r.snapshots).append(',').append(csvq(d.label)).append(',').append(csvq(d.os)).append(',')
               .append(d.radio).append(',').append(d.mac).append(',').append(d.dwell).append(',').append(d.tracked ? String.valueOf(d.sessions) : "").append('\n');
        }
        String stamp = new SimpleDateFormat("HHmmss", Locale.ROOT).format(new Date(now * 1000));
        lastReport = t.toString();
        writeLines(new File(session(), "identities_" + stamp + ".txt"), Collections.singletonList(lastReport));
        writeLines(new File(session(), "identities_" + stamp + ".csv"), Collections.singletonList(csv.toString()));

        StringBuilder tj = new StringBuilder(), fj = new StringBuilder();
        for (Compare.Device d : r.trackers) tj.append(tj.length() > 0 ? "," : "").append(devJson(d, r.snapshots));
        for (Compare.Device d : r.recurring) if (d.tracker.isEmpty()) fj.append(fj.length() > 0 ? "," : "").append(devJson(d, r.snapshots));
        return "{\"ok\":true,\"snapshots\":" + r.snapshots + ",\"known\":" + r.known + ",\"separated\":" + r.separated
            + ",\"tagPeak\":" + r.tagPeak + ",\"trackers\":[" + tj + "],\"recurring\":[" + fj + "],\"text\":" + q(lastReport) + "}";
    }
    private static String devJson(Compare.Device d, int ns) {
        return "{\"seen\":" + d.seen + ",\"of\":" + ns + ",\"label\":" + q(d.label) + ",\"os\":" + q(d.os) + ",\"radio\":" + q(d.radio)
            + ",\"mac\":" + q(d.mac) + ",\"dwell\":" + d.dwell + ",\"sessions\":" + d.sessions + ",\"ap\":" + d.ap
            + ",\"tracker\":" + q(d.tracker) + ",\"kind\":" + q(d.kind) + ",\"sep\":" + d.sep + ",\"tracked\":" + d.tracked
            + ",\"in\":" + d.in + ",\"rssi\":" + d.rssi + ",\"macs\":" + qs(d.macs, 12) + ",\"fps\":" + qs(d.fps, 6) + ",\"asks\":" + qs(d.asks, 8)
            + ",\"nmacs\":" + d.macs.size() + ",\"why\":" + q(d.why) + ",\"ids\":" + idsJson(d) + "}";
    }
    private static String idsJson(Compare.Device d) {
        StringBuilder sb = new StringBuilder("[");
        for (String[] p : d.ids) sb.append(sb.length() > 1 ? "," : "").append('[').append(q(p[0])).append(',').append(q(p[1])).append(']');
        return sb.append("]").toString();
    }
    private static String qs(List<String> l, int max) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < l.size() && i < max; i++) sb.append(i > 0 ? "," : "").append(q(l.get(i)));
        return sb.append("]").toString();
    }
    public synchronized String lastReport() { return lastReport; }

    // ------------------------------------------------------------------ known devices
    private void saveKnown() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Long> e : known.entrySet()) out.add(e.getValue() > 0 ? e.getKey() + "\t" + e.getValue() : e.getKey());
        writeLines(knownFile, out);
    }
    private void pruneKnown() {
        long now = clock.now();
        List<String> drop = new ArrayList<>();
        for (Map.Entry<String, Long> e : known.entrySet()) {
            if (!e.getKey().startsWith("R:")) continue;
            Obs o = live.get(e.getKey().substring(2));
            if (o != null && o.last >= now - stale) e.setValue(now);          // still being seen = still in use
            else if (knownMacDays > 0 && e.getValue() < now - knownMacDays * 86400L) drop.add(e.getKey());
        }
        for (String k : drop) known.remove(k);
        saveKnown();
    }
    private void learn(Obs o, Map<String, Integer> holders, long now) {
        String b = "B:" + o.company + ":" + o.name.toLowerCase(Locale.ROOT);
        // a name is only an identity if no OTHER device in view carries the same one
        if (!o.company.isEmpty() && !o.name.isEmpty() && holders.getOrDefault(b, 0) <= 1) known.put(b, 0L);
        if (record(o).split("\\|", -1)[2].equals("0") || (o.src.equals("WIFI") && !o.client)) known.put("M:" + o.mac, 0L);
        known.put("R:" + o.mac, now);
    }
    private Map<String, Integer> nameHolders(List<Obs> view) {
        Map<String, Integer> h = new HashMap<>();
        for (Obs o : view) if (!o.company.isEmpty() && !o.name.isEmpty()) h.merge("B:" + o.company + ":" + o.name.toLowerCase(Locale.ROOT), 1, Integer::sum);
        return h;
    }
    /** Add everything in view except tracker tags to the known list. */
    public synchronized String learnKnown() {
        int before = known.size(), learned = 0, tags = 0;
        long now = clock.now();
        List<Obs> view = inView();
        Map<String, Integer> holders = nameHolders(view);
        for (Obs o : view) {
            if (!o.tag.isEmpty()) { tags++; continue; }        // a tag is only ever hidden deliberately
            learn(o, holders, now); learned++;
        }
        pruneKnown();
        return "{\"learned\":" + learned + ",\"tagsSkipped\":" + tags + ",\"before\":" + before + ",\"after\":" + known.size() + "}";
    }
    public synchronized void markKnown(String mac) {
        Obs o = live.get(mac.toUpperCase(Locale.ROOT));
        if (o == null) return;
        learn(o, nameHolders(inView()), clock.now());
        pruneKnown();
    }
    public synchronized void clear(String which) {
        if ("known".equals(which)) { known.clear(); knownFile.delete(); }
        if ("history".equals(which)) { histFile.delete(); new File(base, "probes.txt").delete(); }
        if ("sessions".equals(which)) for (File d : otherSessions()) { File[] fs = d.listFiles(); if (fs != null) for (File f : fs) f.delete(); d.delete(); }
    }

    // ------------------------------------------------------------------ helpers
    private static long num(String s) { try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0; } }
    private static List<String> readLines(File f) {
        try { return f.isFile() ? Files.readAllLines(f.toPath(), StandardCharsets.UTF_8) : new ArrayList<>(); }
        catch (IOException e) { return new ArrayList<>(); }
    }
    private static void writeLines(File f, List<String> lines) {
        try { Files.write(f.toPath(), lines, StandardCharsets.UTF_8); } catch (IOException ignored) { }
    }
    private static String csvq(String s) { return "\"" + s.replace("\"", "\"\"") + "\""; }
    /** JSON string literal */
    public static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '"' || ch == '\\') sb.append('\\').append(ch);
            else if (ch == '\n') sb.append("\\n");
            else if (ch < 0x20 || ch == 0x2028 || ch == 0x2029) sb.append(String.format("\\u%04x", (int) ch));
            else sb.append(ch);
        }
        return sb.append('"').toString();
    }
}
