package org.slipperypickle.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Reads one captured Wi-Fi frame (radiotap header + 802.11), as a monitor-mode adapter delivers it.
 * Receive-side only. Used by the rooted external-adapter mode; plain Java so it is tested on a desktop.
 *
 * What is taken from a frame is what the Pineapple payload uses:
 *   probe request  -> the sending device, the network it asks for, its sequence number and its
 *                     information-element fingerprint (same rule as the payload's capture script)
 *   beacon / probe response -> an access point and its network name
 *   data frame to an access point -> a device and the access point it is using
 */
public final class Wifi80211 {
    private Wifi80211() {}

    public static final class Frame {
        public char kind;                 // 'P' probe request, 'B' beacon / probe response, 'D' data to an access point, 'A' a request to join one
        public int enc = -1;              // data frames: 1 encrypted, 0 not encrypted, -1 an empty frame that says neither
        public String mac = "", bssid = "", ssid = "", fp = "", fpText = "";
        public String sig = "";           // probe requests: the device-type signature (see Signature)
        /** Probe requests: a second fingerprint from the parts that stay the same for one device
         *  (Robyns et al. 2017, Table 1): the rate, HT, VHT and extended-capability tags whole, and of
         *  each vendor tag and extension tag only which one it is - not their contents, and not the
         *  order of tags, both of which change from frame to frame. Starts with "T". */
        public String fp2 = "";
        public int rssi, freq, seq = -1;
    }

    private static int u8(byte[] b, int i) { return b[i] & 0xFF; }
    private static int u16(byte[] b, int i) { return u8(b, i) | u8(b, i + 1) << 8; }
    private static int align(int p, int a) { return (p + a - 1) / a * a; }
    private static String mac(byte[] b, int i) {
        StringBuilder s = new StringBuilder(17);
        for (int k = 0; k < 6; k++) { if (k > 0) s.append(':'); s.append(String.format("%02X", b[i + k])); }
        return s.toString();
    }
    private static String text(byte[] b, int from, int len) {
        String s = new String(b, from, Math.min(len, 32), StandardCharsets.UTF_8);
        return s.replaceAll("[\\p{Cntrl}|;\\uFFFD]", " ").trim();
    }

    /** @return the frame, or null when it is damaged or of no interest */
    public static Frame parse(byte[] b, int n) {
        if (b == null || n < 8 || n > b.length || b[0] != 0) return null;
        int rtl = u16(b, 2);
        if (rtl < 8 || rtl + 24 > n) return null;
        // radiotap: only the leading fields are needed (flags, channel, signal)
        long present = u16(b, 4) | (long) u16(b, 6) << 16;
        int p = 8;
        for (long w = present; (w & 0x80000000L) != 0; p += 4) { if (p + 4 > rtl) return null; w = u16(b, p) | (long) u16(b, p + 2) << 16; }
        int flags = 0, freq = 0, rssi = 0;
        if ((present & 1) != 0) { p = align(p, 8) + 8; }
        if ((present & 2) != 0) { if (p >= rtl) return null; flags = u8(b, p); p += 1; }
        if ((present & 4) != 0) p += 1;
        if ((present & 8) != 0) { p = align(p, 2); if (p + 4 > rtl) return null; freq = u16(b, p); p += 4; }
        if ((present & 16) != 0) p = align(p, 2) + 2;
        if ((present & 32) != 0) { if (p >= rtl) return null; rssi = b[p]; }
        if ((flags & 0x40) != 0) return null;                 // failed its checksum
        if ((flags & 0x10) != 0) n -= 4;                      // checksum still attached
        if (rtl + 24 > n) return null;

        int fc0 = u8(b, rtl), fc1 = u8(b, rtl + 1);
        if ((fc0 & 3) != 0) return null;
        int type = fc0 >> 2 & 3, sub = fc0 >> 4;
        Frame f = new Frame();
        f.rssi = rssi; f.freq = freq;
        if (type == 0 && (sub == 4 || sub == 5 || sub == 8)) {
            if ((u8(b, rtl + 10) & 1) != 0) return null;      // a group address cannot be a sender
            int body = rtl + 24 + ((fc1 & 0x80) != 0 ? 4 : 0);
            if (sub == 4) {
                f.kind = 'P';
                f.mac = mac(b, rtl + 10);
                f.seq = u16(b, rtl + 22) >> 4;
            } else {
                f.kind = 'B';
                f.bssid = mac(b, rtl + 16);
                body += 12;                                   // timestamp, interval, capabilities
            }
            StringBuilder order = new StringBuilder(), caps = new StringBuilder();
            java.util.TreeSet<String> stable = new java.util.TreeSet<>();
            Signature.Builder sg = sub == 4 ? new Signature.Builder() : null;
            for (int q = body; q + 2 <= n; ) {
                int tag = u8(b, q), len = u8(b, q + 1);
                if (q + 2 + len > n) break;
                if (tag == 0 && f.ssid.isEmpty()) f.ssid = text(b, q + 2, len);
                if (tag == 3 && len == 1 && f.freq == 0) { int ch = u8(b, q + 2); f.freq = ch == 14 ? 2484 : ch >= 1 && ch <= 13 ? 2407 + 5 * ch : 0; }
                if (tag != 0) order.append(tag).append(',');
                if (sg != null) sg.tag(tag, b, q + 2, len);
                if (tag == 1 || tag == 45 || tag == 50 || tag == 127 || tag == 191 || tag == 255 || tag == 221)
                    caps.append(tag).append(':').append(AdParser.hex(b, q + 2, len).toLowerCase()).append(';');
                if (tag == 1 || tag == 45 || tag == 50 || tag == 127 || tag == 191) stable.add(tag + ":" + AdParser.hex(b, q + 2, len));
                else if (tag == 221 && len >= 4) stable.add("221:" + AdParser.hex(b, q + 2, 4));
                else if (tag == 255 && len >= 1) stable.add("255:" + u8(b, q + 2));
                q += 2 + len;
            }
            if (sub == 4 && order.length() > 0) { f.fpText = "O:" + order + "#" + caps; f.fp = shortHash(f.fpText); }
            if (sg != null) f.sig = sg.toString();
            if (sub == 4 && !stable.isEmpty()) f.fp2 = shortHash("S:" + String.join(";", stable)).replaceFirst("^F", "T");
            return f;
        }
        if (type == 2 && (fc1 & 3) == 1) {                    // a device sending to its access point
            if ((u8(b, rtl + 10) & 1) != 0) return null;
            f.kind = 'D';
            f.bssid = mac(b, rtl + 4);
            f.mac = mac(b, rtl + 10);
            if ((sub & 4) == 0) f.enc = (fc1 & 0x40) != 0 ? 1 : 0;      // frames with a body: the Protected bit says whether it is encrypted
            return f;
        }
        if (type == 0 && sub == 11 && (fc1 & 3) == 0) {       // authentication: the first step of joining a network
            String to = mac(b, rtl + 4), from = mac(b, rtl + 10), net = mac(b, rtl + 16);
            if ((u8(b, rtl + 10) & 1) != 0 || !to.equals(net) || from.equals(net)) return null;      // only the device's request, not the answer
            f.kind = 'A';
            f.mac = from; f.bssid = net;
            return f;
        }
        return null;
    }

    /** the fingerprint text is long; snapshots keep a short hash of it (equality is all that is used) */
    static String shortHash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            return "F" + AdParser.hex(d, 0, 6);
        } catch (Exception e) { return "F" + Integer.toHexString(s.hashCode()); }
    }
}
