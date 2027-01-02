package org.slipperypickle.core;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The device-type signature of a Wi-Fi probe request, after Gentry and Pennarun, "Passive Taxonomy
 * of Wifi Clients using MLME Frame Contents" (arXiv:1608.01725): the tag numbers in the order sent,
 * vendor tags with their maker prefix and type, then a few capability values. It says what KIND of
 * device sent the frame (chipset, driver, board), not which individual one, and it does not depend
 * on the sender's address - so it still works when the address is a made-up one.
 *
 * The text follows the paper's "probe:" half, e.g.
 *   probe:0,1,45,127,107,221(001018,2),221(00904c,51),221(0050f2,8),htcap:0062,htagg:1a,htmcs:000000ff,extcap:00000004
 * Tag 255 (newer than the paper) is written with its extension number, "255(35)"; that part is ours.
 * The association-request half is not built: this tool does not read those frames.
 *
 * A label, never a match key: many devices of one model share a signature.
 */
public final class Signature {
    private Signature() {}

    static final class Builder {
        private final StringBuilder ids = new StringBuilder();
        private String htcap = "", htagg = "", htmcs = "", vhtcap = "", vhtrx = "", vhttx = "", extcap = "", wps = "";
        private static int u8(byte[] b, int i) { return b[i] & 0xFF; }
        private static long le32(byte[] b, int i) { return u8(b, i) | u8(b, i + 1) << 8 | u8(b, i + 2) << 16 | (long) u8(b, i + 3) << 24; }

        void tag(int tag, byte[] b, int at, int len) {
            if (ids.length() > 0) ids.append(',');
            ids.append(tag);
            if (tag == 221 && len >= 4) {
                ids.append(String.format(Locale.ROOT, "(%02x%02x%02x,%d)", u8(b, at), u8(b, at + 1), u8(b, at + 2), u8(b, at + 3)));
                // Wi-Fi Protected Setup carries a model name in attribute 0x1023
                if (u8(b, at) == 0x00 && u8(b, at + 1) == 0x50 && u8(b, at + 2) == 0xF2 && u8(b, at + 3) == 4)
                    for (int q = at + 4; q + 4 <= at + len; ) {
                        int type = u8(b, q) << 8 | u8(b, q + 1), l = u8(b, q + 2) << 8 | u8(b, q + 3);
                        if (q + 4 + l > at + len) break;
                        if (type == 0x1023) { StringBuilder w = new StringBuilder(); for (int i = 0; i < l && i < 32; i++) { char c = (char) u8(b, q + 4 + i); w.append(Character.isLetterOrDigit(c) && c < 128 ? c : '_'); } wps = w.toString(); }
                        q += 4 + l;
                    }
            } else if (tag == 255 && len >= 1) ids.append('(').append(u8(b, at)).append(')');
            else if (tag == 45 && len >= 7) {
                htcap = String.format(Locale.ROOT, "%04x", u8(b, at) | u8(b, at + 1) << 8);
                htagg = String.format(Locale.ROOT, "%02x", u8(b, at + 2));
                htmcs = String.format(Locale.ROOT, "%08x", le32(b, at + 3));
            } else if (tag == 191 && len >= 12) {
                vhtcap = String.format(Locale.ROOT, "%08x", le32(b, at));
                vhtrx = String.format(Locale.ROOT, "%08x", le32(b, at + 4));
                vhttx = String.format(Locale.ROOT, "%08x", le32(b, at + 8));
            } else if (tag == 127 && len >= 1) extcap = AdParser.hex(b, at, Math.min(len, 15)).toLowerCase(Locale.ROOT);
        }
        @Override public String toString() {
            if (ids.length() == 0) return "";
            StringBuilder s = new StringBuilder("probe:").append(ids);
            if (!htcap.isEmpty()) s.append(",htcap:").append(htcap).append(",htagg:").append(htagg).append(",htmcs:").append(htmcs);
            if (!vhtcap.isEmpty()) s.append(",vhtcap:").append(vhtcap).append(",vhtrxmcs:").append(vhtrx).append(",vhttxmcs:").append(vhttx);
            if (!extcap.isEmpty()) s.append(",extcap:").append(extcap);
            if (!wps.isEmpty()) s.append(",wps:").append(wps);
            return s.toString();
        }
    }

    /** Prefixes every device uses for standard features: they say nothing about who made it. */
    private static boolean generic(String oui) { return oui.equals("0050f2") || oui.equals("506f9a") || oui.equals("000fac"); }
    /** Makers of Wi-Fi chips, as opposed to makers of devices. */
    private static boolean chipMaker(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String w : new String[]{"broadcom", "epigram", "qualcomm", "atheros", "mediatek", "ralink", "realtek", "intel", "marvell", "cypress", "espressif", "texas", "nxp", "infineon"}) if (n.contains(w)) return true;
        return false;
    }
    /** A few prefixes seen in vendor tags, for when the full registry is not loaded (tests, first start). */
    private static String builtin(String oui) {
        switch (oui) {
            case "0017f2": return "Apple";
            case "0000f0": case "001632": return "Samsung";
            case "00e0fc": return "Huawei";
            case "001a11": return "Google";
            case "001018": return "Broadcom";
            case "00904c": return "Epigram (Broadcom)";
            case "8cfdf0": return "Qualcomm";
            case "00037f": case "001374": return "Qualcomm Atheros";
            case "000ce7": return "MediaTek";
            case "000c43": return "Ralink (MediaTek)";
            case "00e04c": return "Realtek";
            case "001735": return "Intel";
            default: return "";
        }
    }
    private static Set<String> vendors(String sig, boolean chips) {
        Set<String> out = new LinkedHashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("221\\(([0-9a-f]{6}),").matcher(sig == null ? "" : sig);
        while (m.find()) {
            String oui = m.group(1);
            if (generic(oui)) continue;
            String name = builtin(oui);
            if (name.isEmpty()) name = Oui.prefix(oui);
            if (!name.isEmpty() && chipMaker(name) == chips) out.add(name.replaceAll(" \\(.*", "").replace("Epigram", "Broadcom").replace("Ralink", "MediaTek"));
        }
        return out;
    }
    /** The device's maker when one of its vendor tags is the maker's own ("" when none is). */
    public static String maker(String sig) { Set<String> v = vendors(sig, false); return v.isEmpty() ? "" : v.iterator().next(); }
    /** The maker of its Wi-Fi chip, from the chip maker's vendor tags ("" when none). */
    public static String chip(String sig) { return String.join(" / ", vendors(sig, true)); }

    /** Signatures of phone generations, from Fenske et al., "Three Years Later" (PoPETs 2021), Table 2:
     *  tag order, then the HT and extended-capability values. Devices from 2020 or earlier only. */
    private static final String[][] MODELS = {
        {"iPhone 6 / 6s / SE (1st)", "0,1,50,3,45,127,107,221(0017f2,10),221(0050f2,8),221(001018,2)|0021|17|000000ff|0400088400000040"},
        {"iPhone 7 / 8 / X", "0,1,50,3,45,127,107|402d|17|000000ff|0000088400000040"},
        {"iPhone XS / XS Max", "0,1,50,3,45,127,221(0017f2,10),221(0050f2,8),221(001018,2)|402d|1b|000000ff|0000080400000040"},
        {"iPhone 11", "0,1,50,3,45,127,255,221(0017f2,10),221(0050f2,8),221(001018,2)|402d|1b|000000ff|0000080400000040"},
        {"Galaxy J2 Core / J3 / J4", "0,1,50,3,45,127,221(0050f2,8)|016f|17|000000ff|0000000000000040"},
        {"Galaxy Note 8 / Note 9 / S8 / S9", "0,1,50,3,45,127,221(00904c,4),221(0050f2,8),221(001018,2),221(00904c,92)|11ef|1b|0000ffff|0000088001400040"},
        {"Galaxy S10 / S10+", "0,1,50,3,45,127,255,255,221(00904c,4),221(0050f2,8),221(001018,2),221(506f9a,22)|002d|1b|0000ffff|00004880014000400021"},
    };
    private static String part(String sig, String key) {
        int at = sig.indexOf("," + key + ":");
        if (at < 0) return "";
        int end = sig.indexOf(',', at + 1);
        return sig.substring(at + key.length() + 2, end < 0 ? sig.length() : end);
    }
    /** the tag list alone, with tag 255 written without its extension number (as the paper does) */
    private static String tags(String sig) {
        String s = sig.startsWith("probe:") ? sig.substring(6) : sig;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(",[a-z]+:").matcher(s);
        if (m.find()) s = s.substring(0, m.start());
        return s.replaceAll("255\\(\\d+\\)", "255");
    }
    /** The phone generation whose published signature this one equals, or a coarser family; "" when none. */
    public static String model(String sig) {
        if (sig == null || sig.isEmpty()) return "";
        String t = tags(sig), key = t + "|" + part(sig, "htcap") + "|" + part(sig, "htagg") + "|" + part(sig, "htmcs") + "|" + part(sig, "extcap");
        for (String[] m : MODELS) if (m[1].equals(key)) return m[0];
        if (t.equals("0,1,3")) return "Tag pattern of Google phones";
        if (t.equals("0,1,50")) return "Tag pattern of older Android phones";
        return "";
    }
    /** What the shape of a private address says (Fenske et al. 2021, section 4.2). "" when nothing. */
    public static String addressHint(String mac, String sig) {
        if (mac == null || mac.length() < 8) return "";
        String m = mac.toUpperCase(Locale.ROOT);
        if (m.startsWith("DA:A1:19")) return "Android 6 to 9, not a Google phone (address prefix DA:A1:19)";
        if (m.startsWith("92:68:C3")) return "Nexus 6 (address prefix 92:68:C3)";
        if (m.startsWith("02:") && maker(sig).equals("Samsung")) return "Samsung phone on Android 8 or 9 (address begins 02)";
        return "";
    }

    /** "Wi-Fi 5, 2 streams": the newest generation the frame claims, and how many streams it can receive. */
    public static String generation(String sig) {
        if (sig == null || sig.isEmpty()) return "";
        String gen = sig.contains("255(108)") ? "Wi-Fi 7" : sig.contains("255(35)") ? "Wi-Fi 6" : sig.contains("vhtcap:") ? "Wi-Fi 5" : sig.contains("htcap:") ? "Wi-Fi 4" : "";
        int at = sig.indexOf("htmcs:"), streams = 0;
        if (at >= 0 && sig.length() >= at + 14) for (int i = 0; i < 4; i++) if (!sig.substring(at + 6 + i * 2, at + 8 + i * 2).equals("00")) streams++;
        return gen.isEmpty() ? "" : gen + (streams > 0 ? ", " + streams + " stream" + (streams > 1 ? "s" : "") : "");
    }
}
