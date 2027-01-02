package org.slipperypickle.core;

import java.nio.charset.StandardCharsets;

/** Splits a raw BLE advertising payload into the same fields the Pineapple's Bluetooth database stores. */
public final class AdParser {
    private AdParser() {}

    public static final class Ad {
        public String name = "", mfr = "", svcd = "", svc16 = "";
        public int company = -1;
        public int flags = -1;                 // the Flags field, or -1 when the advert has none
    }

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    public static String hex(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        for (int i = off; i < off + len; i++) { sb.append(HEX[(b[i] >> 4) & 15]).append(HEX[b[i] & 15]); }
        return sb.toString();
    }
    public static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    public static Ad parse(byte[] b) {
        Ad ad = new Ad();
        if (b == null) return ad;
        StringBuilder svcd = new StringBuilder(), svc16 = new StringBuilder();
        boolean completeName = false;
        int i = 0;
        while (i < b.length) {
            int len = b[i] & 0xff;
            if (len == 0 || i + 1 + len > b.length) break;
            int type = b[i + 1] & 0xff, dataOff = i + 2, dataLen = len - 1;
            switch (type) {
                case 0x01: if (dataLen >= 1) ad.flags = b[dataOff] & 0xff; break;
                case 0xFF:                                   // manufacturer data: company id (LE) + payload
                    if (ad.mfr.isEmpty() && dataLen >= 2) {
                        ad.mfr = hex(b, dataOff, dataLen);
                        ad.company = (b[dataOff] & 0xff) | ((b[dataOff + 1] & 0xff) << 8);
                    }
                    break;
                case 0x16:                                   // service data, 16-bit UUID: keep the whole structure
                    svcd.append(hex(b, i, 1 + len));
                    break;
                case 0x02: case 0x03:                        // 16-bit service UUID lists (little-endian)
                    for (int j = dataOff; j + 1 < dataOff + dataLen; j += 2) {
                        if (svc16.length() > 0) svc16.append(',');
                        svc16.append(hex(b, j + 1, 1)).append(hex(b, j, 1));
                    }
                    break;
                case 0x08: case 0x09:                        // shortened / complete local name
                    if (!completeName) {
                        ad.name = new String(b, dataOff, dataLen, StandardCharsets.UTF_8)
                                .replaceAll("[\\p{Cntrl}|]", " ").trim();
                        completeName = (type == 0x09);
                    }
                    break;
                default: break;
            }
            i += 1 + len;
        }
        ad.svcd = svcd.toString();
        ad.svc16 = svc16.toString();
        return ad;
    }
}
