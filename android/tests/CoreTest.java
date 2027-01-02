import org.slipperypickle.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Desktop tests for the detection core. Run via tests/run_tests.sh. */
public class CoreTest {
    static int pass, fail;
    static void ok(String what, Object got, Object want) {
        if (String.valueOf(got).equals(String.valueOf(want))) pass++;
        else { fail++; System.out.println("FAIL: " + what + "\n   expected [" + want + "]\n   got      [" + got + "]"); }
    }
    static void has(String what, String hay, String needle) { ok(what + " (contains " + needle + ")", hay.contains(needle), true); }
    static void lacks(String what, String hay, String needle) { ok(what + " (lacks " + needle + ")", hay.contains(needle), false); }
    static String ad(String type, String hex) { return String.format("%02X", hex.length() / 2 + 1) + type + hex; }
    static byte[] b(String hex) { return AdParser.unhex(hex); }
    static String name(String s) { return ad("09", AdParser.hex(s.getBytes(), 0, s.length())); }
    static File tmp() throws IOException { return Files.createTempDirectory("sptest").toFile(); }
    static final String AIRTAG_SEP = ad("FF", "4C001219100102030405060708090A0B0C0D0E0F10111213141516170000");
    static final String AIRTAG_NEAR = ad("FF", "4C0012021000");
    static final String SMARTTAG = ad("16", "5AFD1300");

    public static void main(String[] a) throws Exception {
        if (a.length == 2 && a[0].equals("decode")) {          // differential mode: same output format as reference.awk
            for (String line : Files.readAllLines(Paths.get(a[1]))) {
                String[] f = line.split("\t", -1);
                System.out.println(Decoder.tracker(f[0], f[1], f[2]) + "|" + Decoder.devtype(f[0], f[1], f[2]));
            }
            return;
        }
        if (a.length == 2 && a[0].equals("fp")) {              // differential mode: same output as reference_fp.awk
            for (String line : Files.readAllLines(Paths.get(a[1]))) {
                byte[] raw = b(line.trim());
                Wifi80211.Frame f = Wifi80211.parse(raw, raw.length);
                if (f != null && f.kind == 'P' && !f.fpText.isEmpty()) System.out.println(f.mac.replace(":", "") + "|" + f.fpText);
            }
            return;
        }
        long[] now = {1_800_000_000L};

        List<String> wjson = new ArrayList<>();
        // ---- Wi-Fi frames (rooted external-adapter mode)
        String RT = "00000f002e000000" + "00" + "02" + "8509a000" + "c4";                 // radiotap: flags, rate, 2437 MHz, -60 dBm
        String probe = RT + "40000000" + "ffffffffffff" + "0a1122334455" + "ffffffffffff" + "d004"
            + "00" + "08" + "436166657c4e6574" + "01" + "04" + "02040b16" + "2d" + "02" + "ac01";
        Wifi80211.Frame pf = Wifi80211.parse(b(probe), probe.length() / 2);
        ok("probe request kind", pf.kind, 'P'); ok("probe sender", pf.mac, "0A:11:22:33:44:55");
        ok("probe network name, cleaned", pf.ssid, "Cafe Net"); ok("signal from radiotap", pf.rssi, -60); ok("channel from radiotap", pf.freq, 2437);
        ok("frame counter", pf.seq, 77); ok("fingerprint text", pf.fpText, "O:1,45,#1:02040b16;45:ac01;");
        ok("fingerprint hash is short and stable", pf.fp, Wifi80211.parse(b(probe), probe.length() / 2).fp);
        String beacon = "0000080000000000" + "80000000" + "ffffffffffff" + "001122334455" + "001122334455" + "1000"
            + "0000000000000000" + "6400" + "1104" + "00" + "05" + "486f6d6521" + "03" + "01" + "06";
        Wifi80211.Frame bf = Wifi80211.parse(b(beacon), beacon.length() / 2);
        ok("beacon", bf.kind + " " + bf.bssid + " " + bf.ssid + " " + bf.freq, "B 00:11:22:33:44:55 Home! 2437");
        String data = "0000080000000000" + "0801" + "0000" + "001122334455" + "0a1122334455" + "ffffffffffff" + "2000" + "aabb";
        Wifi80211.Frame df = Wifi80211.parse(b(data), data.length() / 2);
        ok("data frame to an access point", df.kind + " " + df.mac + " " + df.bssid, "D 0A:11:22:33:44:55 00:11:22:33:44:55");
        ok("from the access point is ignored", Wifi80211.parse(b(data.replace("0801", "0802")), data.length() / 2), null);
        ok("bad checksum dropped", Wifi80211.parse(b(probe.replace("2e000000" + "00", "2e000000" + "40")), probe.length() / 2), null);
        ok("truncated frame", Wifi80211.parse(b(probe.substring(0, 60)), 30), null);
        ok("not radiotap", Wifi80211.parse(b("ff" + probe.substring(2)), probe.length() / 2), null);
        ok("garbage does not throw", Wifi80211.parse(new byte[64], 64), null);
        for (int cut = 0; cut <= probe.length() / 2; cut++) Wifi80211.parse(b(probe), cut);       // every truncation is safe
        pass++;

        // Wi-Fi devices in the live list and in Compare (linked by a rare network they ask for)
        File wbase = tmp();
        Engine w = new Engine(wbase); w.clock = () -> now[0];
        for (int s = 1; s <= 3; s++) {
            w.observeWifi("00:11:22:33:44:55", "Home", -50, 2437);
            w.observeWifiClient("0A:00:00:00:00:0" + s, -60, 2437, 100 + s, "Grandma|Wifi", "Fabc", "");      // rotates each snapshot
            w.observeWifiClient("0A:00:00:00:00:0" + s, -60, 2437, -1, "Airport-Free", "", "");
            for (int k = 1; k <= 8; k++) w.observeWifiClient("0E:00:00:00:0" + s + ":0" + k, -70, 2412, -1, "Airport-Free", "Fcommon", "");   // 8 strangers per snapshot
            w.observeWifiClient("00:AA:00:00:00:01", -65, 2437, -1, "", "", "00:11:22:33:44:55");             // fixed address, uses the AP
            w.observeWifiClient("00:11:22:33:44:55", -40, 2437, -1, "x", "", "");                            // an AP is never turned into a device
            if (s == 1) {
                String ws = w.stateJson(); wjson.add(ws); wjson.add(w.detailJson("0A:00:00:00:00:01")); wjson.add(w.detailJson("00:AA:00:00:00:01"));
                has("wifi device row", ws, "\"mac\":\"0A:00:00:00:00:01\",\"flag\":\"W\",\"label\":\"Wi-Fi device\",\"sub\":\"private addr \u00b7 asks for Grandma Wifi, Airport-Free\"");
                has("access point stays an access point", ws, "\"label\":\"Home\"");
                has("device detail", w.detailJson("0A:00:00:00:00:01"), "Private (not factory-assigned; usually rotates)"); has("device detail", w.detailJson("0A:00:00:00:00:01"), "[\"Frame counter\",\"101\"]");
                has("device on an access point", w.detailJson("00:AA:00:00:00:01"), "[\"Using access point\",\"Home 00:11:22:33:44:55\"]");
                has("access point shows distance line, honestly", w.detailJson("00:11:22:33:44:55"), "[\"Distance measurement\",\"Not offered by this access point\"]");
                lacks("a Wi-Fi device never gets a distance line", w.detailJson("0A:00:00:00:00:01"), "Distance measurement");
                has("access point detail is flagged not-a-client", w.detailJson("00:11:22:33:44:55"), "\"client\":false");
                for (int r : new int[]{-60, -61, -40, -62, -60}) w.observeWifiClient("0A:00:00:00:00:01", r, 2462, -1, "", "", "");   // one stray strong reading
                has("signal is steadied by the median", w.detailJson("0A:00:00:00:00:01"), "\"smooth\":-60,\"near\":\"same room\"");
                w.observeWifiClient("0A:00:00:00:00:01", -60, 2437, -1, "", "", "");
                ok("a probing device is followed on the channel it was last heard on", w.focusFreq("0A:00:00:00:00:01"), 2437);
                ok("a device using an access point is followed on the access point's channel", w.focusFreq("00:AA:00:00:00:01"), 2437);
                ok("nothing to follow for an unknown address", w.focusFreq("FF:00:00:00:00:00"), 0);
                Oui.put("3C22FB", "Apple");
                w.observeWifiClient("3C:22:FB:00:00:01", -50, 2437, -1, "", "", "");
                has("a factory address is named by its maker", w.detailJson("3C:22:FB:00:00:01"), "\"label\":\"Apple device\"");
                has("and the maker is on its detail screen", w.detailJson("3C:22:FB:00:00:01"), "[\"Maker (from address)\",\"Apple\"]");
                w.observeWifiClient("3E:22:FB:00:00:02", -50, 2437, -1, "", "", "00:11:22:33:44:55");
                has("a rotating address is never given a maker, but its network", w.stateJson(), "\"mac\":\"3E:22:FB:00:00:02\",\"flag\":\"W\",\"label\":\"Wi-Fi device\",\"sub\":\"private addr \u00b7 on AP Home\"");
                has("a maker-named row does not repeat its kind", w.stateJson(), "\"mac\":\"3C:22:FB:00:00:01\",\"flag\":\"W\",\"label\":\"Apple device\",\"sub\":\"\"");
                has("an access point row: its name, then kind and band", w.stateJson(), "\"label\":\"Home\",\"sub\":\"Access point \u00b7 2.4 GHz\"");
                w.observeWifiClient("3E:22:FB:00:00:03", -50, 2437, -1, "", "", "");
                has("a rotating address with nothing else known", w.stateJson(), "\"mac\":\"3E:22:FB:00:00:03\",\"flag\":\"W\",\"label\":\"Wi-Fi device\",\"sub\":\"private addr\"");
                ok("maker lookup refuses made-up addresses", Oui.maker("3E:22:FB:00:00:03"), "");
                w.observeWifi("3C:22:FB:00:00:09", "Lobby", -60, 5180);
                has("an access point with a factory address names its maker", w.stateJson(), "\"label\":\"Lobby\",\"sub\":\"Apple AP \u00b7 5 GHz\"");
                w.capture = "wlan1 \u00b7 listening";
                has("an external adapter leaves distance measurement alone", w.detailJson("00:11:22:33:44:55"), "[\"Distance measurement\",\"Not offered by this access point\"]");
                w.captureOwn = true;
                has("distance line explains the conflict with the phone's own chip", w.detailJson("00:11:22:33:44:55"), "[\"Distance measurement\",\"Unavailable while this phone's own Wi-Fi is listening\"]");
                has("state says the phone's own Wi-Fi is taken", w.stateJson(), "\"captureOwn\":true");
                w.capture = ""; w.captureOwn = false;
            }
            now[0] += 20; w.snapshot("", false); now[0] += 300;
        }
        String wrec = Files.readAllLines(new File(wbase.listFiles(f -> f.getName().startsWith("session_"))[0], "snap_01.raw").toPath()).toString();
        has("record keeps fingerprint + asked-for networks", wrec, "WIFI|0A:00:00:00:00:01|1||Fabc|Grandma Wifi;Airport-Free|");
        has("fixed-address device recorded as stable, not an access point", wrec, "WIFI|00:AA:00:00:00:01|0||||||||");
        String wc = w.compareJson(); wjson.add(wc);
        has("rotating device linked by the rare network it asks for", wc, "\"seen\":3,\"of\":3,\"label\":\"Wi-Fi device\""); has("the linked device says what it asks for", wc, "\"kind\":\"asks for Grandma Wifi\"");
        has("fixed-address device recurs", wc, "\"label\":\"Wi-Fi device\",\"os\":\"-\",\"radio\":\"WIFI\",\"mac\":\"00:AA:00:00:00:01\"");
        lacks("a network everyone asks for links nothing", wc, "0E:00:00:00");
        lacks("a common fingerprint links nothing", wc, "\"kind\":\"asks for Airport-Free\"");   // the linked device now also lists what it asks for

        // ---- advert parser
        AdParser.Ad p = AdParser.parse(b("020106" + ad("FF", "2D01AABB") + ad("03", "33FE5AFD") + ad("16", "5AFD1300") + name("Desk|Lamp")));
        ok("mfr keeps company id + payload", p.mfr, "2D01AABB");
        ok("company id little-endian", p.company, 301);
        ok("16-bit service UUIDs", p.svc16, "FE33,FD5A");
        ok("service data keeps the whole structure", p.svcd, "05165AFD1300");
        ok("name: separator characters removed", p.name, "Desk Lamp");
        ok("truncated advert does not throw", AdParser.parse(b("05FF4C00")).mfr, "");
        ok("empty advert", AdParser.parse(new byte[0]).name, "");

        // ---- live list, tags, alerts
        Engine e = new Engine(tmp()); e.clock = () -> now[0];
        List<String> fired = new ArrayList<>();
        e.listener = (mac, type, rssi) -> fired.add(mac + " " + type);
        e.observeBle("ea:00:00:00:00:01", -60, b(AIRTAG_SEP), 1, true);
        e.observeBle("EA:00:00:00:00:01", -55, b(AIRTAG_SEP), 1, true);
        e.observeBle("EA:00:00:00:00:02", -70, b(AIRTAG_NEAR), 1, false);
        e.observeBle("EA:00:00:00:00:03", -65, b(ad("FF", "4C0010050B1C6F3A2B")), 1, false);
        e.observeBle("AA:00:00:00:00:04", -50, b(ad("FF", "2D010203") + name("Patio Speaker")), 0, true);
        e.observeWifi("02:11:22:33:44:55", "\"Cafe|Guest\"", -48, 5180);
        ok("separated tag alerts once", fired.toString(), "[EA:00:00:00:00:01 AirTag [separated]]");
        String st = e.stateJson();
        has("state", st, "\"dev\":5"); has("state", st, "\"tags\":2"); has("state", st, "\"wifi\":1"); has("state", st, "\"bt\":2");
        has("tag row flagged T", st, "\"mac\":\"EA:00:00:00:00:01\",\"flag\":\"T\",\"label\":\"Apple AirTag\",\"sub\":\"Separated\"");
        has("wifi label is the network name, cleaned", st, "\"label\":\"Cafe Guest\"");
        ok("strongest first", st.indexOf("02:11:22:33:44:55") < st.indexOf("AA:00:00:00:00:04"), true);
        has("iPhone decoded", st, "iPhone/Nearby");
        has("details", e.detailJson("AA:00:00:00:00:04"), "Public (stable)");
        has("details of a gone device", e.detailJson("FF:FF:FF:FF:FF:FF"), "\"gone\":true");
        List<String> json = new ArrayList<>(Arrays.asList(st, e.detailJson("EA:00:00:00:00:01"), e.detailJson("02:11:22:33:44:55")));
        json.addAll(wjson);

        // ---- persistent-address rule
        now[0] += 21 * 60;
        e.observeBle("EA:00:00:00:00:02", -70, b(AIRTAG_NEAR), 1, false);
        has("near-owner tag on one address 20+ min -> persistent", e.stateJson(), "\"label\":\"Apple AirTag\",\"sub\":\"address unchanged\"");
        ok("persistent tag alerts too", fired.size(), 2);
        e.observeBle("EA:00:00:00:00:09", -70, b(SMARTTAG), 1, false);
        now[0] += 30 * 60;
        e.observeBle("EA:00:00:00:00:09", -70, b(SMARTTAG), 1, false);
        lacks("SmartTag is outside the persistent rule", e.stateJson().replace("AirTag [persistent]", ""), "persistent");
        ok("stale devices dropped from view", e.stateJson().contains("AA:00:00:00:00:04"), false);

        // ---- known devices
        Engine k = new Engine(tmp()); k.clock = () -> now[0];
        k.observeBle("BB:00:00:00:00:01", -50, b(ad("FF", "2D010203") + name("Patio Speaker")), 0, true);
        k.observeBle("BB:00:00:00:00:02", -52, b(ad("FF", "7500420401") + name("TV")), 1, true);
        k.observeBle("BB:00:00:00:00:03", -53, b(ad("FF", "7500420401") + name("TV")), 1, true);
        k.observeBle("BB:00:00:00:00:04", -54, b(AIRTAG_SEP), 1, true);
        String lk = k.learnKnown();
        has("learn skips tags", lk, "\"learned\":3,\"tagsSkipped\":1");
        String ks = k.stateJson();
        has("known devices hidden, tag still shown", ks, "\"dev\":1"); has("known count in header", ks, "\"known\":3");
        String kf = new String(Files.readAllBytes(findFile(k, "known.txt")));
        has("unique name stored", kf, "B:Sony:patio speaker"); has("public address stored", kf, "M:BB:00:00:00:00:01");
        lacks("a name two devices share is not stored", kf, "B:Samsung:tv"); lacks("tag never bulk-learned", kf, "BB:00:00:00:00:04");
        k.observeBle("BB:00:00:00:00:77", -50, b(ad("FF", "2D010203") + name("Patio Speaker")), 1, true);
        ok("same name on a new address stays hidden", k.stateJson().contains("BB:00:00:00:00:77"), false);
        k.markKnown("BB:00:00:00:00:04");
        has("mark as known hides one tag", k.stateJson(), "\"dev\":0");
        k.hideKnown = false; has("hideKnown off shows everything", k.stateJson(), "\"dev\":5"); k.hideKnown = true;
        now[0] += 15L * 86400; k.observeBle("BB:00:00:00:00:02", -52, b(ad("FF", "7500420401") + name("TV")), 1, true);
        k.snapshot("", false);                                   // manual snapshot prunes the list
        kf = new String(Files.readAllBytes(findFile(k, "known.txt")));
        lacks("raw address forgotten after knownMacDays", kf, "R:BB:00:00:00:00:03");
        has("raw address still in view is kept", kf, "R:BB:00:00:00:00:02"); has("stable entries never expire", kf, "M:BB:00:00:00:00:01");
        k.clear("known"); ok("clear known list", k.stateJson().contains("\"knownCount\":0"), true);

        // ---- snapshots + compare
        File base = tmp();
        Engine c = new Engine(base); c.clock = () -> now[0];
        has("compare needs two snapshots", c.compareJson(), "Need at least 2 snapshots (have 0)");
        String speaker = ad("FF", "2D010203") + name("Patio Speaker"), tv = ad("FF", "7500420401") + name("TV");
        for (int s = 1; s <= 3; s++) {
            c.observeBle("CC:00:00:00:00:0" + s, -50, b(speaker), 1, true);          // one device, new address each snapshot
            c.observeBle("CC:00:00:00:01:01", -60, b(tv), 1, true);                  // two TVs with the same name, both present
            c.observeBle("CC:00:00:00:01:02", -61, b(tv), 1, true);
            c.observeBle("CC:00:00:00:02:0" + s, -70, b(SMARTTAG), 1, true);         // a tag that rotates every snapshot
            c.observeBle("CC:00:00:00:02:AA", -72, b(SMARTTAG), 1, true);            // a tag that keeps its address
            c.observeBle("CC:00:00:00:03:01", -40, b(AIRTAG_SEP), 1, true);
            c.observeBle("CC:00:00:00:04:0" + s, -80, b(ad("FF", "4C0010050B1C")), 1, false);   // anonymous rotating phone
            c.observeWifi("00:11:22:33:44:55", "Northwind", -55, 2437);
            now[0] += 30;
            c.observeBle("CC:00:00:00:01:01", -60, b(tv), 1, true); c.observeBle("CC:00:00:00:01:02", -61, b(tv), 1, true);
            String sj = c.snapshot(s == 1 ? "Home" : "", s == 3);
            ok("snapshot " + s + " count", sj, "{\"n\":" + s + ",\"count\":8}");
            ok("list cleared after snapshot", c.stateJson().contains("\"dev\":0"), true);
            now[0] += 600;
        }
        File sess = base.listFiles(f -> f.getName().startsWith("session_"))[0];
        List<String> snap1 = Files.readAllLines(new File(sess, "snap_01.raw").toPath());
        ok("record has the payload's 15 fields + network name", snap1.get(0).split("\\|", -1).length, 16);
        ok("labels file", Files.readAllLines(new File(sess, "labels.txt").toPath()).toString(), "[1|" + snap1Time(c) + "|Home|8, 2|" + snapTime(c, 1) + "||8, 3|" + snapTime(c, 2) + "|auto|8]");
        String cj = c.compareJson(); json.add(cj); json.add(c.stateJson());
        has("compare ok", cj, "\"ok\":true,\"snapshots\":3");
        has("rotating device linked by its name", cj, "\"seen\":3,\"of\":3,\"label\":\"Patio Speaker\"");
        has("the two same-name TVs stay two devices", cj, "\"label\":\"TV\",\"os\":\"Android(Sam)\",\"radio\":\"BLE\",\"mac\":\"CC:00:00:00:01:01\"");
        has("the two same-name TVs stay two devices", cj, "\"mac\":\"CC:00:00:00:01:02\"");
        has("access point labelled by network", cj, "\"label\":\"Northwind\""); has("access point kind on the second line", cj, "\"kind\":\"Access point\"");
        has("separated tag first", cj, "\"trackers\":[{\"seen\":3,\"of\":3,\"label\":\"Apple AirTag\""); has("separated flag in the report", cj, "\"tracker\":\"AirTag [separated]\",\"kind\":\"\",\"sep\":true");
        ok("tags are not repeated under recurring identities", c.lastReport().split("Recurring identities")[1].contains("AirTag"), false);
        has("a rotating address cannot be followed across sessions", cj, "\"mac\":\"CC:00:00:00:01:01\",\"dwell\":1290,\"sessions\":1,\"ap\":false,\"tracker\":\"\",\"kind\":\"Samsung device\",\"sep\":false,\"tracked\":false");
        has("tag peak = most tags in one snapshot", cj, "\"tagPeak\":3"); has("separated count", cj, "\"separated\":1");
        lacks("rotating anonymous phone is not reported", cj, "CC:00:00:00:04");
        lacks("a tag address seen once is not recurring", cj, "CC:00:00:00:02:01");
        has("report text", cj, "2 tag addresses recurred"); has("report text", cj, "at most 3 tag(s) were in view at once");
        ok("report + csv written", sess.listFiles(f -> f.getName().startsWith("identities_")).length, 2);
        has("first session = new", cj, "\"mac\":\"CC:00:00:00:01:01\",\"dwell\":1290,\"sessions\":1");
        c.compareJson(); now[0] += 5;
        has("history counted once per session", c.compareJson(), "\"mac\":\"CC:00:00:00:01:01\",\"dwell\":1290,\"sessions\":1");
        Engine c2 = new Engine(base); c2.clock = () -> now[0];
        for (int s = 0; s < 2; s++) { c2.observeBle("CC:00:00:00:00:0" + (7 + s), -50, b(speaker), 1, true); now[0] += 5; c2.snapshot("", false); now[0] += 1; }
        has("second session sees the history", c2.compareJson(), "\"label\":\"Patio Speaker\",\"os\":\"-\",\"radio\":\"BLE\",\"mac\":\"CC:00:00:00:00:07\",\"dwell\":6,\"sessions\":2");
        // ---- a restart picks the session and settings up again; a plain new Engine does not
        c2.setAuto(30); c2.setHideKnown(false);
        Engine c3 = new Engine(base); c3.clock = () -> now[0];
        ok("no resume unless asked", c3.stateJson().contains("\"snaps\":[]"), true);
        c3.resume(3_000_000);      // the test clock runs ahead of the files' real timestamps
        has("resume restores the snapshots", c3.stateJson(), "\"snaps\":[{\"n\":1,"); has("resume restores the timer", c3.stateJson(), "\"auto\":30"); has("resume restores the hide switch", c3.stateJson(), "\"hideKnown\":false");
        has("a resumed session can be compared", c3.compareJson(), "\"ok\":true,\"snapshots\":2");
        has("earlier sessions are counted", c3.stateJson(), "\"oldSessions\":1");
        c3.clear("sessions"); has("earlier sessions can be deleted", c3.stateJson(), "\"oldSessions\":0"); has("the current session stays", c3.compareJson(), "\"ok\":true");
        c3.setAuto(0);
        Engine c4 = new Engine(base); c4.clock = () -> now[0] + 10_000_000; c4.resume(3_000_000);
        ok("an old session is not resumed", c4.stateJson().contains("\"snaps\":[]"), true);
        // ---- readings no radio can produce are dropped; an access point's address is an identity even if it looks made up
        Engine g = new Engine(tmp()); g.clock = () -> now[0];
        g.observeWifi("42:0F:C1:00:00:01", "Mesh", 10, 2412); g.observeBle("CC:00:00:00:09:01", -128, b(speaker), 1, true); g.observeWifiClient("00:AA:00:00:00:09", 6, 2412, -1, "", "", "");
        has("impossible readings are dropped", g.stateJson(), "\"dev\":0");
        for (int s = 0; s < 2; s++) { g.observeWifi("42:0F:C1:00:00:01", "Mesh", -50, 2412); now[0] += 5; g.snapshot("", false); }
        has("access point with a made-up-looking address is tracked", g.compareJson(), "\"label\":\"Mesh\",\"os\":\"-\",\"radio\":\"WIFI\",\"mac\":\"42:0F:C1:00:00:01\",\"dwell\":5,\"sessions\":1,\"ap\":true,\"tracker\":\"\",\"kind\":\"Access point\",\"sep\":false,\"tracked\":true");
        c2.clear("history"); c2.newSession();
        ok("new session starts empty", c2.stateJson().contains("\"snaps\":[]"), true);

        // ---- demo feed goes through the real decoder
        Engine d = new Engine(tmp()); Demo.start(d); Thread.sleep(6500); Demo.stop();
        String ds = d.stateJson(); json.add(ds);
        for (String want : new String[]{"\"sub\":\"Separated\"", "\"Apple AirTag\"", "Samsung SmartTag", "Tile tag", "iPhone/Nearby", "AirPods Pro", "Patio Speaker", "FastPair", "Tracker tag", "Harbour-Cafe-Guest", "Wi-Fi device", "asks for Lakeside-Guest, Northwind-5G", "\"demo\":true"}) has("demo", ds, want);
        lacks("demo addresses are the documentation range only", ds.replace("00:00:5E:00:53:", ""), "\"mac\":\"0");

        Files.write(Paths.get(a.length > 0 ? a[0] : "json_samples.txt"), json);
        {   // ---- device-type signature (Gentry & Pennarun), maker from vendor tags, Classic devices, kept probe results
            String rt = "00000f002e000000" + "00" + "02" + "8509a000" + "c4";
            String ht = "2d1a" + "6200" + "1a" + "ff" + "00".repeat(15) + "00".repeat(7);
            String body = "0000" + "010402040b16" + ht + "7f0400000004" + "6b010f" + "dd06001018020000" + "dd0500904c3300" + "dd050050f20800";
            String fr = rt + "40000000" + "ffffffffffff" + "0a1122334455" + "ffffffffffff" + "1000" + body;
            Wifi80211.Frame sf = Wifi80211.parse(b(fr), fr.length() / 2);
            String want = "probe:0,1,45,127,107,221(001018,2),221(00904c,51),221(0050f2,8),htcap:0062,htagg:1a,htmcs:000000ff,extcap:00000004";
            ok("signature equals the paper's iPhone 5 example", sf.sig, want);
            ok("old fingerprint unchanged by the new signature", sf.fp.matches("F[0-9A-F]{12}"), true);
            ok("chip maker from vendor tags", Signature.chip(sf.sig), "Broadcom");
            ok("no device maker when only chip and generic tags", Signature.maker(sf.sig), "");
            ok("generation and streams", Signature.generation(sf.sig), "Wi-Fi 4, 1 stream");
            String apple = want.replace("221(0050f2,8)", "221(0050f2,8),221(0017f2,10)");
            ok("device maker from its own vendor tag", Signature.maker(apple), "Apple");
            ok("Wi-Fi 6 from the extension tag", Signature.generation("probe:0,1,45,191,255(35),htcap:01ef,htagg:1b,htmcs:0000ffff,vhtcap:0f815832,vhtrxmcs:0000fffa,vhttxmcs:0000fffa"), "Wi-Fi 6, 2 streams");
            String wpsFr = rt + "40000000" + "ffffffffffff" + "0a1122334456" + "ffffffffffff" + "1000" + "0000" + "dd0f0050f204" + "10230007" + "4e657875732037";
            ok("model name from a setup tag", Wifi80211.parse(b(wpsFr), wpsFr.length() / 2).sig, "probe:0,221(0050f2,4),wps:Nexus_7");

            File dir = tmp();
            Engine ng = new Engine(dir);
            ng.clock = () -> now[0];
            ng.observeWifiClient("0A:11:22:33:44:55", -60, 2437, 5, "", "Fabc", "", apple);
            String st2 = ng.stateJson(), dt2 = ng.detailJson("0A:11:22:33:44:55");
            has("made-up address gets its maker from the probe", st2, "Apple device"); has("still marked private", st2, "private addr");
            has("detail names the source of the maker", dt2, "Maker (from its probe)"); has("detail shows the chip", dt2, "Broadcom"); has("detail shows the signature", dt2, "221(0017f2,10)");
            ng.observeWifiClient("0A:11:22:33:44:66", -60, 2437, 5, "", "Fabd", "", want);
            has("no maker tag: plain Wi-Fi device", ng.stateJson(), "\"label\":\"Wi-Fi device\"");
            ng.observeWifiClient("0A:11:22:33:44:77", -60, 2437, 5, "", "Fabe", "");
            lacks("old seven-argument feed still works", ng.detailJson("0A:11:22:33:44:77"), "Type signature");

            ng.observeClassic("00:AA:BB:00:00:09", -70, "Kitchen Speaker", "Speaker");
            st2 = ng.stateJson(); dt2 = ng.detailJson("00:AA:BB:00:00:09");
            has("Classic device listed by name", st2, "Kitchen Speaker"); has("marked Classic", st2, "Classic");
            has("Classic detail", dt2, "Bluetooth Classic (search)"); has("Classic flag for the screen", dt2, "\"classic\":true"); lacks("Classic is not an access point", dt2, "Distance measurement");
            ng.observeClassic("00:AA:BB:00:00:0A", 127, null, "");
            has("Classic result without a signal reading is kept", ng.stateJson(), "00:AA:BB:00:00:0A");

            ng.observeBle("C1:00:00:00:00:01", -55, b(ad("FF", "4C0010050B1C6F3A2B")), 1, true);
            ng.noteProbe("C1:00:00:00:00:01", Arrays.asList(new String[]{"Name", "?"}, new String[]{"Manufacturer", "Apple Inc."}, new String[]{"Model", "iPhone14,2"}, new String[]{"Services", "1805 180a 180f"}));
            dt2 = ng.detailJson("C1:00:00:00:00:01");
            has("read model kept on the device", dt2, "Model (read from device)"); has("read model becomes the title", dt2, "\"label\":\"iPhone14,2\"");
            has("service fingerprint", dt2, "Service fingerprint");
            String pl = String.join("\n", Files.readAllLines(new File(dir, "probes.txt").toPath()));
            has("probe written to the side file", pl, "|C1:00:00:00:00:01|Apple Inc.|iPhone14,2||1805 180a 180f|S");
            ng.noteProbe("C1:00:00:00:00:01", Arrays.asList(new String[]{"Name", "?"}, new String[]{"Model", "?"}));
            ok("an empty read writes nothing", Files.readAllLines(new File(dir, "probes.txt").toPath()).size(), 1);
            ng.noteProbe("00:AA:BB:00:00:09", Arrays.asList(new String[]{"Services", "110b 110e 111e"}, new String[]{"Offers", "Audio sink"}));
            has("Classic services kept", ng.detailJson("00:AA:BB:00:00:09"), "110b 110e 111e");

            now[0] += 300;
            st2 = ng.stateJson();
            has("Classic result stays ten minutes", st2, "Kitchen Speaker"); lacks("others leave after two", st2, "0A:11:22:33:44:55");
            ng.observeWifiClient("0A:11:22:33:44:55", -60, 2437, 5, "", "Fabc", "", apple);
            ng.snapshot("Home", false);
            List<String> snap = Files.readAllLines(new File(dir.listFiles((dd, nn) -> nn.startsWith("session_"))[0], "snap_01.raw").toPath());
            String all = String.join("\n", snap);
            has("snapshot: maker and OS of a made-up-address device", all, "WIFI|0A:11:22:33:44:55|1|Apple|Fabc|||||" + "|iOS/macOS|");
            has("snapshot: Classic record", all, "BTC|00:AA:BB:00:00:09|0|");
            for (String line : snap) ok("snapshot record still has 16 fields", line.split("\\|", -1).length, 16);
            now[0] += 700;
            lacks("Classic result gone after ten minutes", ng.stateJson(), "Kitchen Speaker");
            ng.clear("history");
            ok("clearing history removes the probe file", new File(dir, "probes.txt").exists(), false);
            now[0] -= 1000;
        }
        {   // ---- 0.9: Find My sender check, joining private addresses, fuller probe read
            long[] t = {2_000_000_000L};
            File fd = tmp(); Engine f = new Engine(fd); f.clock = () -> t[0];
            String lost = AIRTAG_SEP, quiet = ad("FF", "4C001219000102030405060708090A0B0C0D0E0F10111213141516170000");
            f.observeBle("EA:11:00:00:00:01", -60, b(lost), 1, true);          // static random: a real item
            f.observeBle("00:1A:7D:00:00:02", -60, b(lost), 0, true);          // public address: a computer
            f.observeBle("5A:11:00:00:00:03", -60, b(quiet), 1, true);         // rotating address, status 0
            f.observeBle("5A:11:00:00:00:04", -60, b(quiet), -1, true);        // phone does not report the type
            f.observeBle("EA:11:00:00:00:05", -60, b(quiet), -1, true);        // an iPhone or Mac: left alone
            String fs = f.stateJson();
            has("real item keeps its name", fs, "\"label\":\"Apple AirTag\"");
            ok("three senders are not items", fs.split("Find My broadcast", -1).length - 1, 3);
            has("row says so", fs, "not a tag: a computer or phone");
            has("detail explains", f.detailJson("00:1A:7D:00:00:02"), "Probably a computer or phone, not a tag");
            lacks("real item has no such line", f.detailJson("EA:11:00:00:00:01"), "Probably a computer");
            lacks("iPhone-style advert from a static address is no tag", f.detailJson("EA:11:00:00:00:05"), "Find My broadcast");
            f.snapshot("", false);
            has("snapshot marks it", String.join("\n", Files.readAllLines(new File(fd.listFiles((dd, nn) -> nn.startsWith("session_"))[0], "snap_01.raw").toPath())), "[not-item]");

            Engine j = new Engine(tmp()); j.clock = () -> t[0];
            String near = ad("FF", "4C0010050B1C6F3A2B"), other = ad("FF", "0600010920020000");
            long ms = 1_000_000;
            // device 1 advertises every 100 ms on address A for 90 s, then on address B
            for (int i = 0; i < 900; i++) { t[0] = 2_000_000_000L + i / 10; j.observeBle("4A:00:00:00:00:A1", -60, b(near), 1, true, ms + i * 100L + (i % 7)); }
            // a bystander of another maker stops at the same moment; a second Apple device keeps going
            for (int i = 0; i < 900; i++) j.observeBle("4B:00:00:00:00:C1", -62, b(other), 1, true, ms + i * 100L);
            for (int i = 0; i < 1200; i++) j.observeBle("4C:00:00:00:00:D1", -61, b(near), 1, true, ms + i * 100L);
            long sw = ms + 90_000 + 900;
            for (int i = 0; i < 200; i++) { t[0] = 2_000_000_091L + i / 10; j.observeBle("6A:00:00:00:00:B1", -58, b(near), 1, true, sw + i * 100L + (i % 5)); }
            String jd = j.detailJson("6A:00:00:00:00:B1");
            has("new address joined to the old one", jd, "4A:00:00:00:00:A1 (joined by timing; an estimate)");
            has("interval measured", jd, "Advertising interval\",\"about 10");
            has("time in view covers both addresses", jd, "\"In view for\",\"1 min\"");
            lacks("old address leaves the list", j.stateJson(), "4A:00:00:00:00:A1");
            lacks("a device still heard is not joined", j.detailJson("4C:00:00:00:00:D1"), "Earlier addresses");
            has("address class named", jd, "Private, resolvable (rotates)");
            // heard again on the old address: the join is undone
            j.observeBle("4A:00:00:00:00:A1", -60, b(near), 1, true, sw + 30_000);
            lacks("join undone when the old address returns", j.detailJson("6A:00:00:00:00:B1"), "Earlier addresses");
            // two equal candidates: nothing is joined
            Engine j2 = new Engine(tmp()); j2.clock = () -> t[0];
            for (int i = 0; i < 700; i++) { t[0] = 2_000_001_000L + i / 10; j2.observeBle("4A:00:00:00:00:01", -60, b(near), 1, true, ms + i * 100L); j2.observeBle("4A:00:00:00:00:02", -60, b(near), 1, true, ms + i * 100L); }
            for (int i = 0; i < 200; i++) j2.observeBle("6A:00:00:00:00:03", -60, b(near), 1, true, ms + 70_500 + i * 100L);
            lacks("a tie joins nothing", j2.detailJson("6A:00:00:00:00:03"), "Earlier addresses");
            // static random and public addresses are never joined
            Engine j3 = new Engine(tmp()); j3.clock = () -> t[0];
            for (int i = 0; i < 700; i++) { t[0] = 2_000_002_000L + i / 10; j3.observeBle("CA:00:00:00:00:01", -60, b(near), 1, true, ms + i * 100L); }
            for (int i = 0; i < 200; i++) j3.observeBle("CB:00:00:00:00:02", -60, b(near), 1, true, ms + 70_500 + i * 100L);
            lacks("static addresses are left alone", j3.detailJson("CB:00:00:00:00:02"), "Earlier addresses");
            has("static address named", j3.detailJson("CB:00:00:00:00:02"), "Random, static");

            File pd = tmp(); Engine pr = new Engine(pd); pr.clock = () -> t[0];
            pr.observeBle("5A:22:00:00:00:01", -60, b(near), 1, true);
            pr.observeBle("00:1A:7D:00:00:09", -60, b(other), 0, true);
            List<String[]> rd = Arrays.asList(new String[]{"Model", "X1"}, new String[]{"Appearance", Decoder.appearance(0x00C1)}, new String[]{"Product ID", "Bluetooth vendor 004c, product 0001, version 0100"},
                new String[]{"Services", "1800 180a"}, new String[]{"Layout", "1800:2a00/2,2a01/2,;180a:2a29/2,2a24/2,;"});
            pr.noteProbe("5A:22:00:00:00:01", rd);
            String pdj = pr.detailJson("5A:22:00:00:00:01");
            has("layout fingerprint kept", pdj, "Layout fingerprint\",\"L");
            has("appearance decoded", pdj, "Watch (0x00c1)");
            has("private address: type only", pdj, "The type of device only");
            List<String[]> rd2 = new ArrayList<>(rd); rd2.add(new String[]{"Serial number", "SN123"});
            pr.noteProbe("00:1A:7D:00:00:09", rd);
            has("stable address: one device", pr.detailJson("00:1A:7D:00:00:09"), "Usually this one device");
            pr.noteProbe("00:1A:7D:00:00:09", rd2);
            has("serial number: one device", pr.detailJson("00:1A:7D:00:00:09"), "With the serial number");
            List<String> pfl = Files.readAllLines(new File(pd, "probes.txt").toPath());
            ok("probe file has 14 fields", pfl.get(2).split("\\|", -1).length, 14);
            has("probe file keeps the serial", pfl.get(2), "|SN123|");
            ok("layout order matters", pr.detailJson("5A:22:00:00:00:01").equals(""), false);
            ok("appearance: unknown number stays a number", Decoder.appearance(0xFFC0), "0xffc0");
        }
        {   // ---- Wi-Fi hints, join status, Apple / Microsoft refinements, stricter merge, Wi-Fi sub-filter flag
            long[] t = {2_000_100_000L};
            String ip11 = "probe:0,1,50,3,45,127,255(35),221(0017f2,10),221(0050f2,8),221(001018,2),htcap:402d,htagg:1b,htmcs:000000ff,extcap:0000080400000040";
            ok("signature table: iPhone 11", Signature.model(ip11), "iPhone 11");
            ok("signature table: iPhone 7 family (no vendor tags)", Signature.model("probe:0,1,50,3,45,127,107,htcap:402d,htagg:17,htmcs:000000ff,extcap:0000088400000040"), "iPhone 7 / 8 / X");
            ok("signature table: VHT fields do not disturb the match", Signature.model("probe:0,1,50,3,45,127,221(0050f2,8),htcap:016f,htagg:17,htmcs:000000ff,vhtcap:00000000,vhtrxmcs:0000fffe,vhttxmcs:0000fffe,extcap:0000000000000040"), "Galaxy J2 Core / J3 / J4");
            ok("signature table: unknown stays empty", Signature.model("probe:0,1,45,htcap:0000,htagg:00,htmcs:000000ff"), "");
            ok("tag pattern: Google", Signature.model("probe:0,1,3"), "Tag pattern of Google phones");
            has("address pattern: DA:A1:19", Signature.addressHint("DA:A1:19:01:02:03", ""), "Android 6 to 9");
            ok("address pattern: 02 needs a Samsung signature", Signature.addressHint("02:11:22:33:44:55", ip11), "");
            has("address pattern: 02 with Samsung", Signature.addressHint("02:11:22:33:44:55", "probe:0,1,221(0000f0,3)"), "Samsung");
            Engine wq = new Engine(tmp()); wq.clock = () -> t[0];
            wq.observeWifi("10:00:00:00:00:AA", "HomeNet", -50, 2412);
            wq.observeWifiClient("7A:00:00:00:00:01", -60, 2412, 5, "", "Fabc", "", "probe:0,1,50,3,45,127,107,htcap:402d,htagg:17,htmcs:000000ff,extcap:0000088400000040");
            has("maker from the signature table when no vendor tag", wq.stateJson(), "\"label\":\"Apple device\"");
            has("detail names the match", wq.detailJson("7A:00:00:00:00:01"), "iPhone 7 / 8 / X (published list, to 2020)");
            wq.observeWifiClient("7A:00:00:00:00:01", -60, 2412, -1, "", "", "");
            wq.noteJoinAttempt("7A:00:00:00:00:01", "10:00:00:00:00:AA");
            has("asked to join shown on the row", wq.stateJson(), "asked to join HomeNet");
            has("asked to join in detail", wq.detailJson("7A:00:00:00:00:01"), "Asked to join HomeNet 10:00:00:00:00:AA; not seen using it");
            wq.observeWifiClient("7A:00:00:00:00:01", -60, 2412, -1, "", "", "10:00:00:00:00:AA");
            wq.noteJoin("7A:00:00:00:00:01", "10:00:00:00:00:AA", false);
            has("plain data", wq.detailJson("7A:00:00:00:00:01"), "Sends unencrypted data");
            wq.noteJoin("7A:00:00:00:00:01", "10:00:00:00:00:AA", true);
            wq.noteJoin("7A:00:00:00:00:01", "10:00:00:00:00:AA", false);
            has("encrypted data sticks", wq.detailJson("7A:00:00:00:00:01"), "Has the password");
            lacks("no longer only asking", wq.stateJson(), "asked to join");
            has("rows say which Wi-Fi rows are access points", wq.stateJson(), "\"ap\":true");
            has("and which are not", wq.stateJson(), "\"ap\":false");
            // frames: an authentication request and data frames
            byte[] hdr = AdParser.unhex("00000800" + "00000000");
            java.util.function.Function<String, Wifi80211.Frame> fr = hex -> { byte[] x = AdParser.unhex("0000080000000000" + hex); return Wifi80211.parse(x, x.length); };
            String AP = "100000000 0AA".replace(" ", ""), ST = "7A0000000001";
            Wifi80211.Frame a1 = fr.apply("B0000000" + AP + ST + AP + "0000" + "000001000000");
            ok("authentication request read", a1 != null && a1.kind == 'A' && a1.mac.equals("7A:00:00:00:00:01") && a1.bssid.equals("10:00:00:00:00:AA"), true);
            ok("the access point's answer is ignored", fr.apply("B0000000" + ST + AP + AP + "0000" + "000002000000"), null);
            Wifi80211.Frame d1 = fr.apply("08410000" + AP + ST + AP + "0000" + "AABBCCDD");
            ok("encrypted data frame", d1 != null && d1.kind == 'D' && d1.enc == 1, true);
            Wifi80211.Frame d2 = fr.apply("08010000" + AP + ST + AP + "0000" + "AABBCCDD");
            ok("plain data frame", d2 != null && d2.enc == 0, true);
            Wifi80211.Frame d3 = fr.apply("48010000" + AP + ST + AP + "0000");
            ok("empty frame says neither", d3 != null && d3.enc == -1, true);
            // Apple and Microsoft
            ok("Apple field walk", Decoder.appleField("4C0010050B1C6F3A2B", 0x10), "0B1C6F3A2B");
            ok("Apple field after another", Decoder.appleField("4C000C0E00112233445566778899AABBCCDD10050B1C6F3A2B", 0x10), "0B1C6F3A2B");
            ok("Apple state", Decoder.appleState("4C0010050B1C6F3A2B"), "In use, Wi-Fi on");
            ok("Apple state locked, Wi-Fi off", Decoder.appleState("4C0010050318AABBCC"), "Screen locked, Wi-Fi off");
            ok("Apple kind: phone family", Decoder.appleKind("4C0010050B1C6F3A2B", 0x1A), "iPhone, iPad or Watch");
            ok("Apple kind: Mac", Decoder.appleKind("4C0010050B1C6F3A2B", 0x06), "Mac");
            ok("Apple kind: no flags", Decoder.appleKind("4C0010050B1C6F3A2B", -1), "");
            ok("Apple kind: watch field", Decoder.appleKind("4C000B0101", -1), "Apple Watch");
            ok("flags parsed", AdParser.parse(b("02011A" + ad("FF", "4C0010050B1C6F3A2B"))).flags, 0x1A);
            Engine aq = new Engine(tmp()); aq.clock = () -> t[0];
            aq.observeBle("5A:33:00:00:00:01", -60, b("02011A" + ad("FF", "4C0010050B1C6F3A2B")), 1, true);
            aq.observeBle("5A:33:00:00:00:02", -60, b("020106" + ad("FF", "4C0010050B1C6F3A2B")), 1, true);
            aq.observeBle("5A:33:00:00:00:03", -60, b(ad("FF", "4C0010050B1C6F3A2B")), 1, true);
            has("phone family named", aq.detailJson("5A:33:00:00:00:01"), "\"Likely OS\",\"iOS\"");
            has("Mac named", aq.detailJson("5A:33:00:00:00:02"), "\"Likely OS\",\"macOS\"");
            has("no flags: unchanged", aq.detailJson("5A:33:00:00:00:03"), "\"Likely OS\",\"iOS/macOS\"");
            has("state line", aq.detailJson("5A:33:00:00:00:01"), "In use, Wi-Fi on");
            String id1 = "AABBCCDD" + "00112233445566778899AABBCCDDEEFF001122", msA = ad("FF", "06000109" + "2002" + id1), msB = ad("FF", "06000109" + "2002" + "11BBCCDD" + "FF112233445566778899AABBCCDDEEFF001122");
            ok("Microsoft beacon read", Decoder.microsoft("06000109" + "2002" + id1)[0], "Windows computer");
            ok("not a Microsoft beacon", Decoder.microsoft("0600030080"), null);
            Engine m = new Engine(tmp()); m.clock = () -> t[0];
            long ms = 5_000_000;
            for (int i = 0; i < 50; i++) { m.observeBle("1A:44:00:00:00:01", -60, b(msA), 1, false, ms + i * 1000L); m.observeBle("1B:44:00:00:00:09", -60, b(msB), 1, false, ms + i * 1000L); }
            // the new address appears 40 s after the old one stopped: far outside the timing window, joined by identifier
            for (int i = 0; i < 20; i++) m.observeBle("2A:44:00:00:00:02", -60, b(msA), 1, false, ms + 90_000 + i * 1000L);
            has("Microsoft device joined by its identifier", m.detailJson("2A:44:00:00:00:02"), "1A:44:00:00:00:01 (joined by same Microsoft identifier)");
            has("Microsoft kind shown", m.detailJson("2A:44:00:00:00:02"), "Windows computer");
            // Compare: a common fingerprint links only identities asking for mostly the same networks
            List<String> s1 = new ArrayList<>(), s2 = new ArrayList<>();
            String rec = "WIFI|%s|1||Fcommon|%s|||||" + "|-60|0|100|200|";
            for (int i = 0; i < 6; i++) s1.add(String.format(rec, "7A:55:00:00:00:0" + i, "pub" + i + ";cafe" + i + ";x" + i + ";y" + i + ";z" + i + ";q" + i + ";r" + i));
            s1.add(String.format(rec, "7A:55:00:00:00:A1", "alpha;beta;gamma"));
            s2.add(String.format(rec, "7A:55:00:00:00:A2", "alpha;beta;delta;gamma"));
            s2.add(String.format(rec, "7A:55:00:00:00:A3", "alpha;omega;psi;chi"));
            Compare.Result cr = Compare.run(Arrays.asList(s1, s2), new HashSet<>(), new HashMap<>(), 2);
            ok("same fingerprint and mostly the same networks: one device across snapshots", cr.recurring.size(), 1);
        }
        {   // ---- stable fingerprint (Robyns et al. 2017)
            java.util.function.Function<String, Wifi80211.Frame> pr = ies -> { byte[] x = AdParser.unhex("0000080000000000" + "40000000" + "FFFFFFFFFFFF" + "7A0000000009" + "FFFFFFFFFFFF" + "1000" + ies); return Wifi80211.parse(x, x.length); };
            String rates = "010402040B16", ht = "2D1A" + "2D40" + "1B" + "FF00000000000000000000000000000000000000000000", ven1 = "DD080017F20A00010400", ven2 = "DD080017F20A00FF9999";
            Wifi80211.Frame p1 = pr.apply("0000" + rates + ht + ven1), p2 = pr.apply("0000" + rates + ven2 + ht), p3 = pr.apply("0000" + rates + ht), p4 = pr.apply("000548656C6C6F" + rates + ht + ven1);
            ok("frames parse", p1 != null && p2 != null && p3 != null && p4 != null, true);
            ok("stable fingerprint starts with T", p1.fp2.startsWith("T"), true);
            ok("first fingerprint differs when vendor bytes and tag order change", p1.fp.equals(p2.fp), false);
            ok("stable fingerprint does not", p1.fp2, p2.fp2);
            ok("a missing vendor tag is a different device type", p1.fp2.equals(p3.fp2), false);
            ok("the asked-for network does not change it", p1.fp2, p4.fp2);
            long[] t = {2_000_200_000L};
            Engine sf = new Engine(tmp()); sf.clock = () -> t[0];
            sf.observeWifiClient("7A:00:00:00:00:09", -60, 2412, 1, "", p1.fp + "+" + p1.fp2, "");
            String sd = sf.detailJson("7A:00:00:00:00:09");
            has("detail shows the first fingerprint alone", sd, "\"Fingerprint\",\"" + p1.fp + "\"");
            has("detail shows the stable one", sd, "\"Stable fingerprint\",\"" + p1.fp2 + "\"");
            // Compare: two private addresses whose first fingerprints differ are joined by the stable one; old records still work
            String rec = "WIFI|%s|1||%s||||||" + "|-60|0|100|200|";
            List<String> cs1 = Arrays.asList(String.format(rec, "7A:66:00:00:00:01", "Faaa+Tsame"), String.format(rec, "7A:66:00:00:00:07", "Fold1"));
            List<String> cs2 = Arrays.asList(String.format(rec, "7A:66:00:00:00:02", "Fbbb+Tsame"), String.format(rec, "7A:66:00:00:00:08", "Fold1"));
            Compare.Result cr = Compare.run(Arrays.asList(cs1, cs2), new HashSet<>(), new HashMap<>(), 2);
            ok("joined by the stable fingerprint, and records without one still join", cr.recurring.size(), 2);
            List<String> many1 = new ArrayList<>(), many2 = new ArrayList<>();
            for (int i = 0; i < 6; i++) { many1.add(String.format(rec, "7A:77:00:00:00:0" + i, "Fx" + i + "+Tcommon")); many2.add(String.format(rec, "7A:78:00:00:00:0" + i, "Fy" + i + "+Tcommon")); }
            ok("a stable fingerprint shared by many joins nothing", Compare.run(Arrays.asList(many1, many2), new HashSet<>(), new HashMap<>(), 2).recurring.size(), 0);
        }
        {   // ---- see-through setting is kept
            File sd = tmp(); Engine se = new Engine(sd); se.setSee(50);
            has("see-through in state", se.stateJson(), "\"see\":50");
            se.setSee(500); has("see-through capped", se.stateJson(), "\"see\":85");
            Engine se2 = new Engine(sd); se2.resume(1000); has("see-through kept across a restart", se2.stateJson(), "\"see\":85");
        }
        {   // ---- plain names for probed services
            ok("services: named", Services.describe("1800 1801 180a 180f feaf"), "Device information, Battery level, Nest (feaf)");
            ok("services: unnamed and maker's own", Services.describe("1800 fd12 0000fe00-1234-5678-9abc-def012345678 180F"), "Battery level, 1 unnamed (fd12), 1 of the maker's own");
            ok("services: nothing beyond the basics", Services.describe("1800 1801"), "Only the two every device has");
            ok("services: empty", Services.describe(""), "");
            ok("services: Classic profiles are named too", Services.describe("111e 111f").contains("Hands-free gateway"), true);
        }
        {   // ---- Locate: position from signal at several spots
            double lat0 = 45.0, lon0 = -75.0, dx = 20, dy = 15;       // the device is 20 m east and 15 m north of the first spot
            java.util.function.BiFunction<Double, Double, Locate.Spot> at = (x, y) -> new Locate.Spot(lat0 + y / 110540.0, lon0 + x / (Math.cos(Math.toRadians(lat0)) * 111320.0), 3f,
                -50 - 27 * Math.log10(Math.max(1, Math.hypot(x - dx, y - dy))));
            List<Locate.Spot> sp = new ArrayList<>(Arrays.asList(at.apply(0.0, 0.0), at.apply(40.0, 0.0)));
            ok("locate: two spots are not enough", Locate.solve(sp).ok, false);
            sp.add(at.apply(10.0, 40.0));
            Locate.Result lr = Locate.solve(sp);
            ok("locate: three spots give an estimate", lr.ok, true);
            ok("locate: within 3 m of the truth", Math.hypot(lr.x - dx, lr.y - dy) < 3, true);
            ok("locate: the error range is stated and sane", lr.err >= 3 && lr.err < 40, true);
            sp.add(at.apply(45.0, 35.0)); sp.add(at.apply(-5.0, 30.0));
            lr = Locate.solve(sp);
            ok("locate: five spots, still within 3 m", lr.ok && Math.hypot(lr.x - dx, lr.y - dy) < 3, true);
            List<Locate.Spot> near = Arrays.asList(at.apply(0.0, 0.0), at.apply(2.0, 0.0), at.apply(1.0, 2.0));
            ok("locate: spots too close together are refused", Locate.solve(near).ok, false);
            List<Locate.Spot> line = Arrays.asList(at.apply(0.0, 0.0), at.apply(20.0, 0.0), at.apply(40.0, 0.0));
            has("locate: spots in a line are flagged", Locate.solve(line).note, "in a line");
            // a high-gain adapter next to an access point reads around -15 dBm: still an estimate, not "does not fit"
            java.util.function.BiFunction<Double, Double, Locate.Spot> loud = (x, y) -> new Locate.Spot(lat0 + y / 110540.0, lon0 + x / (Math.cos(Math.toRadians(lat0)) * 111320.0), 4f, -14);
            ok("locate: very strong readings still give an estimate", Locate.solve(Arrays.asList(loud.apply(0.0, 0.0), loud.apply(40.0, 0.0), loud.apply(15.0, 35.0)), true).ok, true);
            ok("locate: compass", Locate.compass(50), "north-east");
            Engine le = new Engine(tmp()); le.observeWifi("00:11:22:33:44:55", "Net", -61, 2412);
            ok("engine gives Locate the signal", le.signal("00:11:22:33:44:55")[0], -61);
            ok("engine: unknown device", le.signal("00:11:22:33:44:56") == null, true);
        }
        {   // ---- Fast Pair: pairing mode or not
            ok("fast pair: model ID means pairing mode", Decoder.fastPair("0616" + "2CFE" + "A1B2C3"), "In pairing mode \u00b7 model ID A1B2C3");
            ok("fast pair: account data means not in pairing mode", Decoder.fastPair("0B16" + "2CFE" + "0040" + "11223344" + "1155"), "Not in pairing mode");
            ok("fast pair: empty account list", Decoder.fastPair("0516" + "2CFE" + "0000"), "Not in pairing mode");
            ok("fast pair: other service data", Decoder.fastPair("0516" + "5AFD" + "1300"), "");
            Engine fe = new Engine(tmp());
            fe.observeBle("5A:00:00:00:00:21", -60, AdParser.unhex("0616" + "2CFE" + "A1B2C3"), 1, true);
            has("fast pair line on the device screen", fe.detailJson("5A:00:00:00:00:21"), "\"Fast Pair\",\"In pairing mode");
        }
        {   // ---- report: each device carries its fingerprint across the snapshots
            String rec = "WIFI|%s|1||%s|%s||||||%s|0|100|200|";
            List<String> r1 = Arrays.asList(String.format(rec, "7A:99:00:00:00:01", "Fabc+Tone", "HomeNet;Cafe", "-60"), "BLE|00:11:22:33:44:01|0|Acme|||76|Speaker|Audio||-|-70|0|100|200|");
            List<String> r2 = Arrays.asList("BLE|00:11:22:33:44:01|0|Acme|||76|Speaker|Audio||-|-64|0|300|400|");
            List<String> r3 = Arrays.asList(String.format(rec, "7A:99:00:00:00:02", "Fabd+Tone", "HomeNet;Cafe", "-55"), "BLE|00:11:22:33:44:01|0|Acme|||76|Speaker|Audio||-|-66|0|500|600|");
            Compare.Result rr = Compare.run(Arrays.asList(r1, r2, r3), new HashSet<>(), new HashMap<>(), 2);
            Compare.Device sp = null, wd = null;
            for (Compare.Device rd : rr.recurring) { if (rd.radio.equals("BLE")) sp = rd; else wd = rd; }
            ok("report: both devices recognised", sp != null && wd != null, true);
            ok("report: snapshots the speaker was in", sp.in.toString(), "[1, 2, 3]");
            ok("report: its signal in each", sp.rssi.toString(), "[-70, -64, -66]");
            ok("report: recognised by its address", sp.why, "Same address each time");
            ok("report: the Wi-Fi device skipped snapshot 2", wd.in.toString(), "[1, 3]");
            ok("report: both of its addresses are listed", wd.macs.size(), 2);
            has("report: and how they were tied together", wd.why, "under 2 addresses");
            ok("report: fingerprints and asked-for networks kept", wd.fps.contains("Tone") && wd.asks.contains("HomeNet"), true);
            StringBuilder idw = new StringBuilder(), ids2 = new StringBuilder();
            for (String[] ip : wd.ids) idw.append(ip[0]).append("=").append(ip[1].replace("\n", ",")).append("; ");
            for (String[] ip : sp.ids) ids2.append(ip[0]).append("=").append(ip[1].replace("\n", ",")).append("; ");
            has("report: identifiers list both addresses", idw.toString(), "Addresses used=7A:99:00:00:00:01,7A:99:00:00:00:02; ");
            has("report: both first fingerprints, one stable", idw.toString(), "Wi-Fi fingerprint=Fabc,Fabd; Stable fingerprint=Tone; Asks for networks=HomeNet,Cafe; ");
            has("report: a Bluetooth device's name, maker and model", ids2.toString(), "Address=00:11:22:33:44:01; Name=Speaker; Maker (from address)=Acme; Bluetooth company=76; Model / type=Audio; ");
        }
        {   // ---- a snapshot keeps where it was taken, only when the setting is on
            File lb = tmp();
            Engine le = new Engine(lb);
            le.where = () -> new double[]{45.000001, -75.5, 6.4};
            le.snapshot("first", false);
            has("no position saved while the setting is off", le.stateJson(), "\"label\":\"first\",\"count\":0,\"loc\":null");
            le.setSaveLoc(true); le.snapshot("second", false);
            has("position saved with the snapshot", le.stateJson(), "\"label\":\"second\",\"count\":0,\"loc\":[45.000001,-75.500000,6]");
            le.where = () -> null; le.snapshot("third", false);
            has("no fresh position, nothing saved", le.stateJson(), "\"label\":\"third\",\"count\":0,\"loc\":null");
            Engine le2 = new Engine(lb); le2.resume(3600);
            has("position survives a restart", le2.stateJson(), "\"loc\":[45.000001,-75.500000,6]");
            has("the setting survives a restart", le2.stateJson(), "\"saveLoc\":true");
        }
        System.out.println("RESULT: PASS=" + pass + " FAIL=" + fail);
        System.exit(fail == 0 ? 0 : 1);
    }
    static Path findFile(Engine e, String n) throws Exception { java.lang.reflect.Field f = Engine.class.getDeclaredField("base"); f.setAccessible(true); return new File((File) f.get(e), n).toPath(); }
    static String snapTime(Engine e, int i) { String s = e.stateJson(); int at = -1; for (int k = 0; k <= i; k++) at = s.indexOf("\"time\":\"", at + 1); return s.substring(at + 8, at + 13); }
    static String snap1Time(Engine e) { return snapTime(e, 0); }
}
