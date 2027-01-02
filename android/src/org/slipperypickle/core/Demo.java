package org.slipperypickle.core;

import java.util.Random;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Made-up devices for trying the app with no radio (emulator, screenshots). They go through the
 * real advert parser and decoder. Addresses are from the range reserved for documentation
 * (00:00:5E:00:53:xx), so they can never be mistaken for a real device.
 */
public final class Demo {
    private Demo() {}
    private static Timer timer;
    /** one advertising structure: length byte + type + data */
    private static String ad(String type, String dataHex) { return String.format("%02X", dataHex.length() / 2 + 1) + type + dataHex; }
    private static String name(String s) { return ad("09", AdParser.hex(s.getBytes(java.nio.charset.StandardCharsets.UTF_8), 0, s.length())); }
    //                        address suffix, base dBm, advert, address type (0 public / 1 random), connectable
    private static final String[][] BLE = {
        {"A1", "-58", ad("FF", "4C001219100102030405060708090A0B0C0D0E0F10111213141516170000"), "1", "1"},  // AirTag, separated
        {"A2", "-71", ad("FF", "4C0012021000"), "1", "0"},                          // AirTag near its owner
        {"B1", "-66", ad("16", "5AFD1300"), "1", "1"},                              // Samsung SmartTag
        {"B2", "-80", ad("16", "EDFE0200AABB"), "1", "0"},                          // Tile
        {"C1", "-49", ad("01", "1A") + ad("FF", "4C0010050B1C6F3A2B"), "1", "0"},     // iPhone (Nearby: in use, Wi-Fi on)
        {"C2", "-62", ad("FF", "4C000719010E2055AA8F0100"), "1", "0"},              // AirPods Pro
        {"C3", "-74", ad("FF", "7500420401"), "1", "0"},                            // Samsung phone
        {"C4", "-77", ad("16", "2CFE001122"), "1", "0"},                            // Fast Pair accessory
        {"D1", "-55", ad("FF", "2D010203") + name("Patio Speaker"), "0", "1"},      // Sony, public address
        {"D2", "-83", ad("FF", "060001092002" + "A1B2C3D4E5F60718293A4B5C6D7E8F9012345678ABCDEF"), "0", "0"},   // Windows computer beacon
        {"D3", "-88", ad("16", "B2FC0101"), "1", "1"},                              // DULT-standard tag near its owner
    };
    private static final String[][] WIFI = {
        {"E1", "-52", "Harbour-Cafe-Guest", "2437"}, {"E2", "-64", "Northwind-5G", "5180"}, {"E3", "-79", "", "5745"},
    };

    public static synchronized void start(final Engine e) {
        stop();
        e.demo = true;
        final Random rnd = new Random(7);
        timer = new Timer("sp-demo", true);
        timer.schedule(new TimerTask() { @Override public void run() {
            double t = System.currentTimeMillis() / 1000.0;
            for (String[] d : BLE) {
                if (rnd.nextInt(4) == 0) continue;                                 // adverts are not heard every second
                int rssi = Integer.parseInt(d[1]) + (int) Math.round(7 * Math.sin(t / 9 + d[0].hashCode())) + rnd.nextInt(5) - 2;
                e.observeBle("00:00:5E:00:53:" + d[0], rssi, AdParser.unhex(d[2]), Integer.parseInt(d[3]), d[4].equals("1"));
            }
            if (((long) t) % 5 == 0) for (String[] w : WIFI)
                e.observeWifi("00:00:5E:00:53:" + w[0], w[2], Integer.parseInt(w[1]) + rnd.nextInt(7) - 3, Integer.parseInt(w[3]));
            // two Wi-Fi devices, as an external adapter on a rooted phone would report them
            if (((long) t) % 3 == 0) {
                e.observeWifiClient("00:00:5E:00:53:F1", -63 + rnd.nextInt(5), 2437, (int) (t % 4096), "Lakeside-Guest", "F0A1B2C3D4E5F+T7C3E19A5B2D4", "",
                    "probe:0,1,50,3,45,127,221(0050f2,8),htcap:016f,htagg:17,htmcs:000000ff,extcap:0000000000000040");
                e.observeWifiClient("00:00:5E:00:53:F1", -63 + rnd.nextInt(5), 2437, -1, "Northwind-5G", "", "");
                e.observeWifiClient("00:00:5E:00:53:F2", -74 + rnd.nextInt(5), 2412, -1, "", "", "00:00:5E:00:53:E1");
                e.noteJoin("00:00:5E:00:53:F2", "00:00:5E:00:53:E1", true);
            }
        } }, 0, 1000);
    }
    public static synchronized void stop() { if (timer != null) { timer.cancel(); timer = null; } }
}
