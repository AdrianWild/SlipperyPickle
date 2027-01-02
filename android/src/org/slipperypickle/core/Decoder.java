package org.slipperypickle.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Byte rules for Bluetooth adverts - a line-for-line port of the payload's tracker / devtype / osfam
 * awk functions, so both tools classify a device the same way. All inputs are UPPERCASE hex:
 *   mfr   = manufacturer data incl. the 2-byte little-endian company id ("4C0012...")
 *   svcd  = the raw service-data advertising structures, concatenated (len, 0x16, uuid LE, data)
 *   svc16 = comma list of advertised 16-bit service UUIDs ("FE33,FD5A")
 */
public final class Decoder {
    private Decoder() {}
    private static final String HEX = "0123456789ABCDEF";
    public static final String TAG_RE = ".*(AirTag|FindMy-tag|SmartTag|Tile|Chipolo|Pebblebee|Google-FMDN|DULT-tag).*";

    /** one hex byte at character offset i -> 0..255, or -1 */
    static int hb(String s, int i) {
        if (s == null || i < 0 || i + 2 > s.length()) return -1;
        int a = HEX.indexOf(s.charAt(i)), b = HEX.indexOf(s.charAt(i + 1));
        return (a < 0 || b < 0) ? -1 : a * 16 + b;
    }

    /** data of the service-data structure for 16-bit UUID u ("FD5A"), or null if absent */
    /** Google Fast Pair: an accessory in pairing mode advertises its 3-byte model ID; at other times it
     *  sends changing account data instead (Fast Pair specification; Duttagupta et al., S&P 2026).
     *  Returns "" when the advert has no Fast Pair data, else what to show. Nothing in an advert says
     *  whether a unit's firmware is up to date. */
    public static String fastPair(String svcd) {
        String d = sdata(svcd == null ? "" : svcd, "FE2C");
        if (d == null) return "";
        return d.length() == 6 ? "In pairing mode \u00b7 model ID " + d.toUpperCase(java.util.Locale.ROOT) : "Not in pairing mode";
    }
    static String sdata(String svcd, String u) {
        int p = 0, n = svcd.length();
        while (p + 6 <= n) {
            int len = hb(svcd, p);
            if (len < 1) break;
            if (svcd.startsWith("16", p + 2) && len >= 3 && p + 8 <= n) {
                String uu = svcd.substring(p + 6, p + 8) + svcd.substring(p + 4, p + 6);
                if (uu.equals(u)) return svcd.substring(p + 8, Math.min(n, p + 8 + (len - 3) * 2));
            }
            p += 2 + len * 2;
        }
        return null;
    }

    /** One field of Apple's manufacturer data (a chain of type, length, data), as hex; null when absent. */
    public static String appleField(String mfr, int type) {
        if (mfr == null || !mfr.startsWith("4C00")) return null;
        for (int i = 4; i + 4 <= mfr.length(); ) {
            int ty = hb(mfr, i), len = hb(mfr, i + 2);
            if (ty < 0 || len < 0) return null;
            if (ty == 2 || ty == 0x12 && i == 4 && len * 2 > mfr.length() - i - 4) len = (mfr.length() - i - 4) / 2;      // these run to the end
            if (i + 4 + len * 2 > mfr.length()) return null;
            if (ty == type) return mfr.substring(i + 4, i + 4 + len * 2);
            i += 4 + len * 2;
        }
        return null;
    }
    /** iPhone-family or Mac, from the Flags field (Martin et al. 2019): phones, tablets and watches
     *  say "host and controller do both kinds of Bluetooth"; Macs say "low energy only". "" when unclear. */
    public static String appleKind(String mfr, int flags) {
        if (mfr == null || !mfr.startsWith("4C00")) return "";
        if (appleField(mfr, 0x0B) != null) return "Apple Watch";
        if (flags < 0) return "";
        boolean both = (flags & 0x18) == 0x18, leOnly = (flags & 0x04) != 0;
        return both && !leOnly ? "iPhone, iPad or Watch" : leOnly && (flags & 0x18) == 0 ? "Mac" : "";
    }
    /** What the "Nearby" field said the device was doing (codes from Martin et al. 2019, iOS 12). "" when absent or unknown. */
    public static String appleState(String mfr) {
        String d = appleField(mfr, 0x10);
        if (d == null || d.length() < 2) return "";
        int code = hb(d, 0) & 0x0F;
        String s = code == 3 || code == 10 ? "Screen locked" : code == 7 ? "Just woke or about to lock" : code == 11 ? "In use" : code == 14 ? "On a call" : "";
        if (s.isEmpty()) return "";
        int wifi = d.length() >= 4 ? hb(d, 2) : -1;
        return s + (wifi == 0x1C ? ", Wi-Fi on" : wifi == 0x18 ? ", Wi-Fi off" : "");
    }
    /** Microsoft's device beacon (Celosia & Cunche 2019): {kind, identifier}. The identifier (salt and
     *  hash, 23 bytes) stays the same for about an hour across address changes. null when not that beacon. */
    public static String[] microsoft(String mfr) {
        if (mfr == null || !mfr.startsWith("060001") || mfr.length() != 58) return null;
        int t = hb(mfr, 6) & 0x3F;
        String kind = t == 1 ? "Xbox One" : t == 9 ? "Windows computer" : t == 11 ? "Windows phone" : "Windows device";
        return new String[]{kind, mfr.substring(12)};
    }

    /** The Bluetooth "Appearance" number as a plain category (top ten bits), with the number itself. */
    public static String appearance(int v) {
        String[][] t = {{"1", "Phone"}, {"2", "Computer"}, {"3", "Watch"}, {"4", "Clock"}, {"5", "Display"}, {"6", "Remote control"}, {"7", "Eye glasses"},
            {"8", "Tag"}, {"9", "Keyring"}, {"10", "Media player"}, {"11", "Barcode scanner"}, {"12", "Thermometer"}, {"13", "Heart rate sensor"},
            {"14", "Blood pressure monitor"}, {"15", "Keyboard, mouse or similar"}, {"16", "Glucose meter"}, {"17", "Running or walking sensor"},
            {"18", "Cycling sensor"}, {"19", "Control device"}, {"20", "Network device"}, {"21", "Sensor"}, {"22", "Light fixture"}, {"23", "Fan"},
            {"24", "Heating or cooling"}, {"27", "Light source"}, {"33", "Audio sink"}, {"34", "Audio source"}, {"37", "Wearable audio"},
            {"49", "Pulse oximeter"}, {"50", "Weight scale"}, {"52", "Continuous glucose monitor"}, {"53", "Insulin pump"}, {"81", "Outdoor sports activity"}};
        String n = String.format("0x%04x", v);
        if (v == 0) return "Not set (" + n + ")";
        for (String[] r : t) if (Integer.parseInt(r[0]) == v >> 6) return r[1] + " (" + n + ")";
        return n;
    }

    static boolean has16(String svc16, String u) { return ("," + svc16 + ",").contains("," + u + ","); }

    public static boolean isTag(String model) { return model != null && model.matches(TAG_RE); }

    /** Location-tracker tags (AirGuard byte rules + the Apple/Google DULT draft). "" if not a tag. */
    public static String tracker(String mfr, String svcd, String svc16) {
        if (mfr.startsWith("4C0012") && mfr.length() >= 10) {           // Apple Find My (offline finding)
            int st = hb(mfr, 8);
            if (st < 0) return "";
            int dt = (st / 16) % 4;
            boolean sep = mfr.startsWith("19", 6);                      // payload length 0x19 = separated
            if (dt == 1) return "AirTag" + (sep ? " [separated]" : "");
            if (dt == 2) return "FindMy-tag" + (sep ? " [separated]" : "");
            return "";                                                  // 0 = iPhone/Mac, 3 = AirPods
        }
        String d = sdata(svcd, "FD5A");                                 // Samsung SmartTag
        if (d != null) { int b0 = hb(d, 0); if (b0 >= 0 && b0 / 8 == 2) return "SmartTag"; }
        d = sdata(svcd, "FEED");
        if (d != null && d.startsWith("0200")) return "Tile";
        if (has16(svc16, "FE33")) return "Chipolo";
        if (has16(svc16, "FA25") || sdata(svcd, "FA25") != null) return "Pebblebee";
        d = sdata(svcd, "FEAA");                                        // Google Find My Device network
        if (d != null && d.startsWith("40")) return "Google-FMDN";
        if (d != null && d.startsWith("41")) return "Google-FMDN [separated]";
        d = sdata(svcd, "FCB2");                                        // DULT: lowest bit 1 = near owner
        if (d != null) {
            int b0 = hb(d, 2);
            return "DULT-tag" + ((d.length() >= 4 && b0 >= 0 && b0 % 2 == 0) ? " [separated]" : "");
        }
        return "";
    }

    public static String devtype(String mfr, String svcd, String svc16) {
        String t = tracker(mfr, svcd, svc16);
        if (!t.isEmpty()) return t;
        if (mfr.startsWith("4C00")) {
            String ty = mfr.length() >= 6 ? mfr.substring(4, 6) : "";
            if (ty.equals("02")) return "AppleBeacon";
            if (ty.equals("05")) return "AirDrop";
            if (ty.equals("07")) {
                if (mfr.startsWith("1901", 6) && mfr.length() >= 14) {
                    String id = mfr.substring(10, 14);
                    if (id.equals("0F20")) return "AirPods 2";
                    if (id.equals("1320")) return "AirPods 3";
                    if (id.equals("0E20")) return "AirPods Pro";
                    if (id.equals("1420")) return "AirPods Pro 2";
                    if (id.equals("0A20")) return "AirPods Max";
                }
                return "AirPods";
            }
            if (ty.equals("09") || ty.equals("0A")) return "AirPlay";
            if (ty.equals("0C")) return "Handoff";
            if (ty.equals("0F")) return "NearbyAction";
            if (ty.equals("10")) return "iPhone/Nearby";
            if (ty.equals("12")) return "iDevice/FindMy";
            return "Apple";
        }
        if (mfr.startsWith("7500")) return "Samsung";
        if (mfr.startsWith("0600")) return "Microsoft";
        if (mfr.startsWith("027D") || mfr.startsWith("7D02")) return "Huawei";
        if (mfr.startsWith("8F03") || mfr.startsWith("038F")) return "Xiaomi";
        if (sdata(svcd, "FE95") != null || has16(svc16, "FE95")) return "Xiaomi/Mi";
        if (sdata(svcd, "FE2C") != null || has16(svc16, "FE2C")) return "FastPair";
        if (sdata(svcd, "FD6F") != null || has16(svc16, "FD6F")) return "ExposureNotif";
        if (sdata(svcd, "FEAA") != null) return "Eddystone";
        if (sdata(svcd, "FD69") != null || has16(svc16, "FD69")) return "Samsung-OfflineFind";
        if (sdata(svcd, "FD5A") != null || has16(svc16, "FD5A")) return "Samsung";
        return "";
    }

    private static boolean any(String s, String... words) { for (String w : words) if (s.contains(w)) return true; return false; }

    public static String osfam(String ven, String bleco, String model) {
        if (isTag(model)) return "tag";
        if (bleco.equals("Apple") || ven.contains("Apple") || any(model, "Apple", "AirP", "iPhone", "iDevice", "Handoff", "AirDrop", "AirPlay", "Nearby")) return "iOS/macOS";
        if (bleco.equals("Samsung") || ven.contains("Samsung") || model.contains("Samsung")) return "Android(Sam)";
        if (bleco.equals("Google") || ven.contains("Google") || model.contains("FastPair")) return "Android";
        if (bleco.equals("Huawei") || any(ven, "Huawei", "huawei", "HONOR") || model.contains("Huawei")) return "HarmonyOS";
        if (bleco.contains("Xiaomi") || any(ven, "Xiaomi", "Mijia", "Huami", "Amazfit") || model.contains("Xiaomi")) return "Android(Xia)";
        if (any(bleco, "OnePlus", "Oppo", "Vivo", "Realme", "Nubia", "ZTE", "Honor", "Meizu", "Lenovo", "Motorola", "Transsion")
                || any(ven, "OnePlus", "Oppo", "Vivo", "Realme", "Nubia", "ZTE", "Meizu", "Lenovo", "Motorola")) return "Android";
        if (any(bleco, "Nothing", "Nokia", "LG", "HTC", "TCL", "Alcatel", "Fairphone", "Asus", "BlackBerry", "Vertu", "Yota", "Gigaset")
                || any(ven, "Nothing", "Nokia", "Fairphone", "Alcatel", "BlackBerry", "Gigaset", "Vertu", "Yota", "Asustek", "HTC", "TCL")) return "Android";
        if (bleco.contains("Jolla") || ven.contains("Jolla")) return "Sailfish";
        return "";
    }

    private static final Map<Integer, String> COMPANY = new HashMap<>();
    static {
        Object[] c = {76, "Apple", 117, "Samsung", 224, "Google", 6, "Microsoft", 637, "Huawei", 343, "Xiaomi/Huami", 911, "Xiaomi",
            301, "Sony", 89, "Nordic", 1839, "OnePlus", 1946, "Oppo", 2103, "Vivo", 2212, "Realme", 2250, "Nubia", 2392, "ZTE",
            2502, "Honor", 3790, "Honor", 939, "Meizu", 709, "Lenovo", 1260, "Motorola", 8, "Motorola", 2370, "Transsion",
            3275, "Nothing", 3267, "HMD/Nokia", 1, "Nokia", 196, "LG", 749, "HTC", 3014, "TCL", 36, "Alcatel", 4298, "Fairphone",
            3649, "Asus", 60, "BlackBerry", 481, "Jolla", 86, "SonyEricsson", 162, "Vertu", 982, "Yota", 384, "Gigaset", 398, "Google"};
        for (int i = 0; i < c.length; i += 2) COMPANY.put((Integer) c[i], (String) c[i + 1]);
    }
    /** Bluetooth SIG company id -> vendor name ("" if not in the table). A label, never a match key. */
    public static String company(int id) { String s = COMPANY.get(id); return s == null ? "" : s; }
}
