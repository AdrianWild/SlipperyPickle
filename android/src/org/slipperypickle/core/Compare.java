package org.slipperypickle.core;

import java.util.ArrayList;
import java.util.TreeMap;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Identity correlation across snapshots - a port of the payload's Compare engine (union-find over
 * identity tokens that survive address rotation). Android cannot observe Wi-Fi clients, so the
 * probed-network / 802.11-fingerprint unions and the Wi-Fi<->Bluetooth pairing are not here.
 *
 * Record fields (the payload's snapshot format, plus the network name):
 *   SRC|MAC|RND|VENDOR|FP|PROBES|BLECO|BLENAME|MODEL|HOST|OS|RSSI|AP|FIRST|LAST|SSID
 */
public final class Compare {
    private Compare() {}

    public static final class Device {
        public String label = "", os = "", radio = "", mac = "", tracker = "";
        public String kind = "";          // second line: what it is, when the label is its own name
        public int seen, sessions = 1;
        public long dwell;
        public boolean ap, sep;
        public boolean tracked;           // has an identity that lasts (factory address, name, access point): only these can be "seen before"
        // the fingerprint of this device across the snapshots, for its screen in the report
        public final List<Integer> in = new ArrayList<>();             // the snapshots it was in, by number
        public final List<Integer> rssi = new ArrayList<>();           // its strongest signal in each of those
        public final List<String> macs = new ArrayList<>(), fps = new ArrayList<>(), asks = new ArrayList<>();
        public String why = "";           // how it was recognised from one snapshot to the next
        public final List<String[]> ids = new ArrayList<>();           // every identifier recorded for it: {what, values one per line}
    }
    public static final class Result {
        public int snapshots, known, separated, tagPeak;
        public final List<Device> trackers = new ArrayList<>(), recurring = new ArrayList<>();
        public final Set<String> tokens = new TreeSet<>();          // identity tokens of non-known devices
    }

    private static final class Root {
        final Set<Integer> snaps = new HashSet<>();
        final LinkedHashSet<String> macs = new LinkedHashSet<>(), tokens = new LinkedHashSet<>();
        String radio, model = "", bleco = "", blename = "", vendor = "", os = "", ssid = "", tracker = "", pnl = "";
        boolean ap, known; long first, last;
        final Map<Integer, Integer> best = new TreeMap<>();            // snapshot -> strongest signal
        final LinkedHashSet<String> fps = new LinkedHashSet<>(), asks = new LinkedHashSet<>();
        final LinkedHashSet<String> names = new LinkedHashSet<>(), hosts = new LinkedHashSet<>(), makers = new LinkedHashSet<>(),
            cos = new LinkedHashSet<>(), models = new LinkedHashSet<>(), oses = new LinkedHashSet<>(), nets = new LinkedHashSet<>();
    }

    private static void id(Device d, String what, Set<String> vals, int max) {
        if (vals.isEmpty()) return;
        StringBuilder sb = new StringBuilder(); int n = 0;
        for (String v : vals) { if (n == max) { sb.append("\n... and ").append(vals.size() - max).append(" more"); break; } sb.append(n++ > 0 ? "\n" : "").append(v); }
        d.ids.add(new String[]{what, sb.toString()});
    }
    private static String find(Map<String, String> parent, String x) {
        String r = x;
        while (!parent.get(r).equals(r)) r = parent.get(r);
        while (!parent.get(x).equals(r)) { String up = parent.get(x); parent.put(x, r); x = up; }
        return r;
    }
    private static void union(Map<String, String> parent, String a, String b) {
        parent.putIfAbsent(a, a); parent.putIfAbsent(b, b);
        String ra = find(parent, a), rb = find(parent, b);
        if (!ra.equals(rb)) parent.put(rb, ra);
    }
    static final int PNL_COMMON = 6, FP_COMMON = 4;
    private static void linkAll(Map<String, String> parent, Set<String> group) {
        String first = null;
        for (String a : group) { if (first == null) first = a; else union(parent, first, a); }
    }
    private static long num(String s) { try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0; } }
    private static String f(String[] r, int i) { return i < r.length ? r[i] : ""; }

    /**
     * @param snaps      snaps.get(i) = the records of snapshot i+1
     * @param known      known-device tokens (H:/B:/M:/R:)
     * @param histSess   token -> sessions seen before this one (already excludes this session)
     * @param threshold  report identities seen in at least this many snapshots
     */
    public static Result run(List<List<String>> snaps, Set<String> known, Map<String, Integer> histSess, int threshold) {
        Result res = new Result();
        res.snapshots = snaps.size();
        // Pass 1: a Bluetooth name carried by two different addresses AT THE SAME TIME in one snapshot
        // (sightings overlap by more than 10 s) belongs to several devices, so it is not an identity.
        Set<String> sharedName = new HashSet<>();
        for (int s = 0; s < snaps.size(); s++) {
            Map<String, List<String[]>> holders = new HashMap<>();
            int tags = 0;
            for (String line : snaps.get(s)) {
                String[] r = line.split("\\|", -1);
                if (Decoder.isTag(f(r, 8))) tags++;
                if (f(r, 6).isEmpty() || f(r, 7).isEmpty() || f(r, 1).isEmpty()) continue;
                String tok = "B:" + r[6] + ":" + r[7].toLowerCase();
                List<String[]> list = holders.computeIfAbsent(tok, k -> new ArrayList<>());
                long from = num(f(r, 13)), to = num(f(r, 14));
                for (String[] h : list) {
                    long hf = num(h[1]), ht = num(h[2]);
                    if (h[0].equals(r[1]) || from <= 0 || to <= 0 || hf <= 0) continue;
                    if (Math.min(to, ht) - Math.max(from, hf) > 10) sharedName.add(tok);
                }
                list.add(new String[]{r[1], String.valueOf(from), String.valueOf(to)});
            }
            if (tags > res.tagPeak) res.tagPeak = tags;     // most tags present in any one snapshot
        }
        // Pass 2: the identity graph.
        Map<String, String> parent = new HashMap<>();
        Map<String, List<Object[]>> byAnchor = new LinkedHashMap<>();
        Map<String, Set<String>> ssidAnchors = new LinkedHashMap<>(), fpAnchors = new LinkedHashMap<>(), anchorSsids = new HashMap<>();
        for (int s = 0; s < snaps.size(); s++) {
            for (String line : snaps.get(s)) {
                String[] r = line.split("\\|", -1);
                String src = f(r, 0), mac = f(r, 1);
                if (mac.isEmpty()) continue;
                List<String> t = new ArrayList<>();
                if (!f(r, 9).isEmpty() && !f(r, 9).equals("*")) t.add("H:" + r[9].toLowerCase());
                String nameTok = "B:" + f(r, 6) + ":" + f(r, 7).toLowerCase();
                if (!f(r, 6).isEmpty() && !f(r, 7).isEmpty() && !sharedName.contains(nameTok)) t.add(nameTok);
                // a factory address is an identity; so is an access point's address, whatever it looks like (it does not rotate)
                if (f(r, 2).equals("0") || f(r, 12).equals("1")) t.add("M:" + mac);
                String anchor = t.isEmpty() ? "W:" + src + ":" + mac : t.get(0);
                parent.putIfAbsent(anchor, anchor);
                for (int i = 1; i < t.size(); i++) union(parent, t.get(0), t.get(i));
                byAnchor.computeIfAbsent(anchor, k -> new ArrayList<>()).add(new Object[]{s + 1, r, t});
                // Wi-Fi devices (external adapter): the networks a device asks for and its fingerprint.
                // Neither is unique, so each only links identities when it is RARE - decided below.
                // the field holds the fingerprint and, from 0.10, a second more stable one after a "+"
                for (String fp : f(r, 4).split("\\+")) if (!fp.isEmpty()) fpAnchors.computeIfAbsent(fp, k -> new LinkedHashSet<>()).add(anchor);
                for (String ssid : f(r, 5).split(";")) if (!ssid.isEmpty()) { ssidAnchors.computeIfAbsent(ssid.toLowerCase(), k -> new LinkedHashSet<>()).add(anchor); anchorSsids.computeIfAbsent(anchor, k -> new HashSet<>()).add(ssid.toLowerCase()); }
            }
        }
        // Same thresholds as the payload: a network asked for by 2..6 identities, or a fingerprint
        // shared by 2..4, is taken as one device seen under several addresses. More than that is a
        // public network / a common phone model and links nothing.
        for (Set<String> group : ssidAnchors.values()) if (group.size() >= 2 && group.size() <= PNL_COMMON) linkAll(parent, group);
        for (Set<String> group : fpAnchors.values()) if (group.size() >= 2 && group.size() <= FP_COMMON) linkAll(parent, group);
        // Bravenec et al. 2022: however common the fingerprint, two identities with the SAME fingerprint
        // that ask for mostly the same networks (at least two shared, more than half of all) are one device.
        for (Set<String> group : fpAnchors.values()) {
            if (group.size() <= FP_COMMON || group.size() > 300) continue;
            List<String> g = new ArrayList<>(group);
            for (int i = 0; i < g.size(); i++) for (int j = i + 1; j < g.size(); j++) {
                Set<String> a = anchorSsids.get(g.get(i)), b = anchorSsids.get(g.get(j));
                if (a == null || b == null) continue;
                int both = 0; for (String x : a) if (b.contains(x)) both++;
                if (both >= 2 && both * 2 > a.size() + b.size() - both) union(parent, g.get(i), g.get(j));
            }
        }
        Map<String, Root> roots = new LinkedHashMap<>();
        for (Map.Entry<String, List<Object[]>> e : byAnchor.entrySet()) {
            Root root = roots.computeIfAbsent(find(parent, e.getKey()), k -> new Root());
            for (Object[] o : e.getValue()) {
                String[] r = (String[]) o[1];
                @SuppressWarnings("unchecked") List<String> toks = (List<String>) o[2];
                String radio = f(r, 0).matches(".*(BLE|BTC).*") ? "BLE" : "WIFI";
                root.snaps.add((Integer) o[0]);
                int sig = (int) num(f(r, 11));
                if (sig < 0) root.best.merge((Integer) o[0], sig, Math::max); else root.best.putIfAbsent((Integer) o[0], 0);
                for (String fp : f(r, 4).split("\\+")) if (!fp.isEmpty()) root.fps.add(fp);
                for (String a : f(r, 5).split(";")) if (!a.isEmpty()) root.asks.add(a);
                if (!f(r, 7).isEmpty()) root.names.add(r[7]);
                if (!f(r, 9).isEmpty() && !f(r, 9).equals("*")) root.hosts.add(r[9]);
                if (!f(r, 3).isEmpty() && !f(r, 3).equals("?")) root.makers.add(r[3]);
                if (!f(r, 6).isEmpty()) root.cos.add(r[6]);
                if (!f(r, 8).isEmpty()) root.models.add(r[8]);
                if (!f(r, 10).isEmpty() && !f(r, 10).equals("-") && !f(r, 10).equals("tag")) root.oses.add(r[10]);
                if (!f(r, 15).isEmpty()) root.nets.add(r[15]);
                root.radio = root.radio == null ? radio : (root.radio.equals(radio) ? radio : "MIX");
                root.macs.add(r[1]);
                root.tokens.addAll(toks);
                for (String tk : toks) if (known.contains(tk)) root.known = true;
                if (known.contains("R:" + r[1])) root.known = true;
                if (!f(r, 3).isEmpty() && !f(r, 3).equals("?")) root.vendor = r[3];
                if (!f(r, 6).isEmpty()) root.bleco = r[6];
                if (!f(r, 7).isEmpty()) root.blename = r[7];
                if (!f(r, 8).isEmpty()) root.model = r[8];
                if (!f(r, 10).isEmpty()) root.os = r[10];
                if (f(r, 12).equals("1")) root.ap = true;
                if (!f(r, 15).isEmpty()) root.ssid = r[15];
                if (!f(r, 5).isEmpty() && root.pnl.isEmpty()) root.pnl = r[5].split(";")[0];
                if (Decoder.isTag(f(r, 8)) && (root.tracker.isEmpty() || r[8].contains("separated"))) root.tracker = r[8];
                long fv = num(f(r, 13)), lv = num(f(r, 14));
                if (fv > 0 && (root.first == 0 || fv < root.first)) root.first = fv;
                if (lv > root.last) root.last = lv;
            }
        }
        for (Root root : roots.values()) {
            if (root.known) { res.known++; continue; }
            res.tokens.addAll(root.tokens);
            if (root.snaps.size() < threshold) continue;
            Device d = new Device();
            d.mac = root.macs.iterator().next();
            // The same wording as the live list: the thing's own name when it has one, otherwise its kind.
            String lbl, kind;
            if (!root.tracker.isEmpty()) {
                lbl = kind = Engine.tagKind(root.tracker);
                d.sep = root.tracker.contains("separated") || root.tracker.contains("persistent");
            } else if (root.ap) {
                kind = root.vendor.isEmpty() ? "Access point" : root.vendor + " AP";
                lbl = root.ssid.isEmpty() ? "(hidden network)" : root.ssid;
            } else if ("WIFI".equals(root.radio)) {
                lbl = kind = root.vendor.isEmpty() ? "Wi-Fi device" : root.vendor + " device";
                if (!root.pnl.isEmpty()) kind = "asks for " + root.pnl;
            } else {
                kind = root.bleco.isEmpty() ? "Bluetooth device" : root.bleco + " device";
                // a broadcast name first; without one the decoded type ("AirPods Pro") says more than the maker alone
                lbl = !root.blename.isEmpty() ? root.blename : (!root.model.isEmpty() && !root.model.equals(root.bleco)) ? root.model : kind;
            }
            d.label = lbl; d.kind = kind.equals(lbl) ? "" : kind; d.tracked = !root.tokens.isEmpty();
            d.os = root.os.isEmpty() ? "-" : root.os; d.radio = root.radio; d.ap = root.ap;
            d.seen = root.snaps.size(); d.tracker = root.tracker;
            d.dwell = (root.first > 0 && root.last > root.first) ? root.last - root.first : 0;
            int best = 0;
            for (String tk : root.tokens) { Integer h = histSess.get(tk); if (h != null && h > best) best = h; }
            d.sessions = best + 1;
            for (Map.Entry<Integer, Integer> b : root.best.entrySet()) { d.in.add(b.getKey()); d.rssi.add(b.getValue()); }
            d.macs.addAll(root.macs); d.fps.addAll(root.fps); d.asks.addAll(root.asks);
            boolean named = false; for (String tk : root.tokens) if (tk.startsWith("H:") || tk.startsWith("B:")) named = true;
            LinkedHashSet<String> f1 = new LinkedHashSet<>(), f2 = new LinkedHashSet<>();
            for (String fp : root.fps) (fp.startsWith("T") ? f2 : f1).add(fp);
            id(d, root.macs.size() > 1 ? "Addresses used" : "Address", root.macs, 12);
            id(d, "Name", root.names, 6); id(d, "Host name", root.hosts, 6);
            id(d, "Maker (from address)", root.makers, 4); id(d, "Bluetooth company", root.cos, 4);
            id(d, "Model / type", root.models, 4); id(d, "Likely OS", root.oses, 4);
            id(d, root.ap ? "Network name" : "On network", root.nets, 6);
            id(d, "Wi-Fi fingerprint", f1, 6); id(d, "Stable fingerprint", f2, 6);
            id(d, "Asks for networks", root.asks, 12);
            d.why = root.macs.size() == 1 ? "Same address each time"
                : named ? "Same name, under " + root.macs.size() + " addresses"
                : root.ap ? "Same access point, " + root.macs.size() + " addresses"
                : "Same fingerprint or asked-for networks, under " + root.macs.size() + " addresses";
            res.recurring.add(d);
            if (!root.tracker.isEmpty()) { res.trackers.add(d); if (root.tracker.contains("separated")) res.separated++; }
        }
        Collections.sort(res.recurring, (a, b) -> b.seen != a.seen ? b.seen - a.seen : a.label.compareTo(b.label));
        Collections.sort(res.trackers, (a, b) -> {
            boolean sa = a.tracker.contains("separated"), sb = b.tracker.contains("separated");
            if (sa != sb) return sa ? -1 : 1;
            return b.seen != a.seen ? b.seen - a.seen : a.mac.compareTo(b.mac);
        });
        return res;
    }
}
