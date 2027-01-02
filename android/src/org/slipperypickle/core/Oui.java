package org.slipperypickle.core;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Maker lookup from the first three bytes of a hardware address (the IEEE-assigned prefix).
 * Only meaningful for a factory address: a rotating (private) address is made up by the device
 * and says nothing about who built it, so maker() returns "" for those. A label, never a match key.
 */
public final class Oui {
    private Oui() {}
    private static final Map<Integer, String> TABLE = new HashMap<>();

    /** lines of "AABBCC<TAB>Name"; '#' starts a comment */
    public static synchronized void load(InputStream in) throws java.io.IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                int t = line.indexOf('\t');
                if (t != 6 || line.charAt(0) == '#') continue;
                try { TABLE.put(Integer.parseInt(line.substring(0, 6), 16), line.substring(7)); } catch (NumberFormatException ignored) { }
            }
        }
    }
    public static synchronized void put(String prefix, String name) { TABLE.put(Integer.parseInt(prefix, 16), name); }
    public static synchronized int size() { return TABLE.size(); }

    /** a made-up (locally administered) address: second hex digit 2, 3, 6, 7, A, B, E or F */
    public static boolean madeUp(String mac) { return mac != null && mac.length() > 1 && "2367ABEFabef".indexOf(mac.charAt(1)) >= 0; }

    /** A registry name cut down to what reads well before "device" / "AP": no leading "The", two words at most. */
    static String tidy(String name) {
        String n = name.trim().replaceFirst("^(?i)the\\s+", "").replaceAll("[,;]+$", "");
        if (n.startsWith("ICANN")) return "";               // 00:00:5E is reserved for documentation, not a maker
        String[] w = n.split("\\s+");
        return w.length <= 2 ? n : (w[0] + " " + w[1]).replaceAll("[,;]+$", "");
    }

    /** the registry name for a bare six-digit prefix ("0017f2"), or "" */
    public static synchronized String prefix(String hex6) {
        try { String v = TABLE.get(Integer.parseInt(hex6, 16)); return v == null ? "" : tidy(v); } catch (NumberFormatException e) { return ""; }
    }

    /** the maker for a factory address, or "" when unknown or the address is made up */
    public static synchronized String maker(String mac) {
        if (mac == null || mac.length() < 8 || madeUp(mac)) return "";
        try {
            String v = TABLE.get(Integer.parseInt(mac.substring(0, 2) + mac.substring(3, 5) + mac.substring(6, 8), 16));
            return v == null ? "" : tidy(v);
        } catch (NumberFormatException e) { return ""; }
    }
}
