package org.slipperypickle.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Plain names for the Bluetooth LE services a device lists when it is probed.
 *  Four-digit identifiers are from the Bluetooth SIG's assigned numbers: 18xx are standard
 *  services, fxxx belong to one company. Long identifiers are the maker's own and have no public name. */
public final class Services {
    private Services() {}
    private static final String[][] T = {
        {"1800", "Name and appearance"}, {"1801", "Service list changes"}, {"1802", "Alert on demand (can be made to beep)"},
        {"1803", "Link-loss alert"}, {"1804", "Transmit power"}, {"1805", "Current time"}, {"1808", "Glucose meter"},
        {"1809", "Thermometer"}, {"180a", "Device information"}, {"180d", "Heart rate"}, {"180e", "Phone alert status"},
        {"180f", "Battery level"}, {"1810", "Blood pressure"}, {"1811", "Alert notification"}, {"1812", "Keyboard, mouse or remote (HID)"},
        {"1813", "Scan parameters"}, {"1814", "Running speed"}, {"1815", "Automation inputs and outputs"}, {"1816", "Cycling speed"},
        {"1818", "Cycling power"}, {"1819", "Location and navigation"}, {"181a", "Environment sensor"}, {"181b", "Body composition"},
        {"181c", "User data"}, {"181d", "Weight scale"}, {"181e", "Bond management"}, {"181f", "Continuous glucose monitor"},
        {"1820", "Internet protocol support"}, {"1821", "Indoor positioning"}, {"1822", "Pulse oximeter"}, {"1823", "HTTP proxy"},
        {"1824", "Transport discovery"}, {"1825", "Object transfer"}, {"1826", "Fitness machine"}, {"1827", "Mesh provisioning"},
        {"1828", "Mesh proxy"}, {"1829", "Reconnection settings"}, {"183a", "Insulin delivery"}, {"183b", "Binary sensor"},
        {"183e", "Physical activity monitor"}, {"1843", "Audio input control"}, {"1844", "Volume control"}, {"1845", "Volume offset"},
        {"1846", "Coordinated set (earbud pair)"}, {"1848", "Media control"}, {"1849", "Media control"}, {"184b", "Phone call control"},
        {"184c", "Phone call control"}, {"184d", "Microphone control"}, {"184e", "LE Audio streams"}, {"184f", "Broadcast audio scan"},
        {"1850", "LE Audio capabilities"}, {"1851", "Broadcast audio"}, {"1852", "Broadcast audio"}, {"1853", "LE Audio"},
        {"1854", "Hearing aid"}, {"1855", "Telephony and media audio"}, {"1856", "Public broadcast audio"}, {"1858", "Gaming audio"},
        // Bluetooth Classic profiles (read with "Read services")
        {"1101", "Serial port"}, {"1105", "File push"}, {"1106", "File transfer"}, {"1108", "Headset"}, {"1112", "Headset"}, {"110a", "Audio source"}, {"110b", "Audio sink"}, {"110c", "Remote control"}, {"110e", "Remote control"}, {"1115", "Network sharing"}, {"1116", "Network sharing"}, {"111e", "Hands-free"}, {"111f", "Hands-free gateway"}, {"1124", "Keyboard / mouse"}, {"112f", "Phone book server"}, {"1132", "Message server"}, {"1200", "Device ID"},
        // company identifiers
        {"fe2c", "Google Fast Pair"}, {"fd6f", "Exposure notification"}, {"feaa", "Google Eddystone beacon"}, {"feaf", "Nest"},
        {"fe9f", "Google"}, {"fea0", "Google"}, {"fe26", "Google"}, {"fef3", "Google"}, {"fe50", "Google"},
        {"fd44", "Apple"}, {"fe13", "Apple"}, {"fe8a", "Apple"}, {"fe8b", "Apple"}, {"fecb", "Apple"}, {"fecc", "Apple"}, {"fecd", "Apple"},
        {"fece", "Apple"}, {"fecf", "Apple"}, {"fed0", "Apple"}, {"fed1", "Apple"}, {"fed2", "Apple"}, {"fed3", "Apple"}, {"fed4", "Apple"},
        {"fd5a", "Samsung SmartTag"}, {"fd59", "Samsung"}, {"feed", "Tile"}, {"feec", "Tile"}, {"fcb2", "Find My Device network tag"},
        {"fe95", "Xiaomi"}, {"fee0", "Huami (Mi Band / Amazfit)"}, {"fee7", "Tencent"}, {"fe9a", "Estimote beacon"}, {"fe03", "Amazon"},
        {"fe59", "Nordic firmware update"}, {"fe07", "Sonos"}, {"fe61", "Logitech"}, {"fe0f", "Philips Hue"}, {"fe78", "HP"},
        {"fe21", "Bose"}, {"febe", "Bose"}, {"fdd2", "Bose"},
    };
    /** "" when the identifier has no known name. */
    public static String name(String id) {
        if (id == null) return "";
        String k = id.toLowerCase(Locale.ROOT);
        for (String[] t : T) if (t[0].equals(k)) return t[1];
        return "";
    }
    /** A readable list for a space-separated set of identifiers, e.g.
     *  "Device information, Battery level, Nest (feaf), 1 unnamed (fd12), 2 of the maker's own". "" when empty. */
    public static String describe(String ids) {
        if (ids == null || ids.trim().isEmpty()) return "";
        List<String> out = new ArrayList<>(), unnamed = new ArrayList<>();
        int own = 0;
        for (String id : ids.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            if (id.equals("1800") || id.equals("1801")) continue;      // every device has these two; they say nothing
            if (id.length() != 4) { own++; continue; }
            String n = name(id);
            if (n.isEmpty()) unnamed.add(id);
            else { String s = id.startsWith("f") ? n + " (" + id + ")" : n; if (!out.contains(s)) out.add(s); }
        }
        if (!unnamed.isEmpty()) out.add(unnamed.size() + " unnamed (" + String.join(" ", unnamed) + ")");
        if (own > 0) out.add(own + " of the maker's own");
        return out.isEmpty() ? "Only the two every device has" : String.join(", ", out);
    }
}
