package org.slipperypickle.core;

import java.util.List;

/** Where a device probably is, from its signal strength read at three or more places whose own
 *  positions are known. Signal falls with distance as  rssi = P0 - 10 n log10(d); the power at one
 *  metre (P0) is not known, so every candidate position is scored by how well one P0 explains all
 *  the readings. Listening only. Plain arithmetic, no Android. */
public final class Locate {
    private Locate() {}
    public static final class Spot {
        public double lat, lon, rssi; public float acc;
        public double x, y;                        // metres east / north of the first spot, filled in by solve()
        public Spot(double lat, double lon, float acc, double rssi) { this.lat = lat; this.lon = lon; this.acc = acc; this.rssi = rssi; }
    }
    public static final class Result {
        public boolean ok; public String why = "", note = "";
        public double x, y, lat, lon;              // the estimate: metres from the first spot, and as coordinates
        public double err;                         // metres: how far off it may reasonably be
        public double spread;                      // metres between the two spots furthest apart
    }
    public static double[] metres(double lat0, double lon0, double lat, double lon) {
        return new double[]{(lon - lon0) * Math.cos(Math.toRadians(lat0)) * 111320.0, (lat - lat0) * 110540.0};
    }
    private static double score(List<Spot> s, double px, double py, double n, double mu) {
        int k = s.size(); double sum = 0; double[] t = new double[k];
        for (int i = 0; i < k; i++) { double d = Math.max(1, Math.hypot(s.get(i).x - px, s.get(i).y - py)); t[i] = 10 * n * Math.log10(d); sum += s.get(i).rssi + t[i]; }
        // The power at one metre is unknown but not arbitrary: it is taken to lie around mu, give or take
        // 8 dB. Without this, a position far away with an absurdly strong transmitter fits just as well.
        final double w = 0.14;                                    // (3 dB reading noise / 8 dB spread of powers) squared
        double p0 = (sum + w * mu) / (k + w);
        double res = w * (p0 - mu) * (p0 - mu);
        for (int i = 0; i < k; i++) { double e = s.get(i).rssi - (p0 - t[i]); res += e * e; }
        return Math.sqrt(res / k);
    }
    public static Result solve(List<Spot> s) { return solve(s, false); }
    /** wifi: access points and Wi-Fi devices transmit more strongly than Bluetooth ones */
    public static Result solve(List<Spot> s, boolean wifi) {
        final double mu = wifi ? -40 : -55;
        Result r = new Result();
        int k = s.size();
        if (k < 3) { r.why = "Mark at least 3 spots (" + k + " so far)."; return r; }
        double acc = 0, lo = 0, hi = -200, cx = 0, cy = 0;
        for (Spot p : s) { double[] m = metres(s.get(0).lat, s.get(0).lon, p.lat, p.lon); p.x = m[0]; p.y = m[1]; acc += p.acc / k; lo = Math.min(lo, p.rssi); hi = Math.max(hi, p.rssi); cx += p.x / k; cy += p.y / k; }
        int a = 0, b = 1;
        for (int i = 0; i < k; i++) for (int j = i + 1; j < k; j++) { double d = Math.hypot(s.get(i).x - s.get(j).x, s.get(i).y - s.get(j).y); if (d > r.spread) { r.spread = d; a = i; b = j; } }
        if (r.spread < Math.max(8, 1.5 * acc)) { r.why = "The spots are too close together (" + Math.round(r.spread) + " m apart, position known to \u00b1" + Math.round(acc) + " m). Mark spots further apart."; return r; }
        double off = 0;                                           // how far the spots stray from a straight line
        for (Spot p : s) off = Math.max(off, Math.abs((s.get(b).x - s.get(a).x) * (s.get(a).y - p.y) - (s.get(a).x - p.x) * (s.get(b).y - s.get(a).y)) / r.spread);
        if (off < Math.max(3, 0.15 * r.spread)) r.note = "The spots are nearly in a line, so the device could equally be on the other side of that line. Add a spot off to one side.";
        else if (hi - lo < 4) r.note = "The signal barely changed between spots, so this is a weak estimate.";
        double[] ns = {2.7};                                      // how fast signal falls with distance: between open air (2) and indoors (3 to 4)
        double half = Math.min(300, Math.max(40, 2.5 * r.spread)), step = half / 60, best = Double.MAX_VALUE, bx = cx, by = cy, bn = ns[0];
        for (double n : ns) for (double x = cx - half; x <= cx + half; x += step) for (double y = cy - half; y <= cy + half; y += step) {
            double v = score(s, x, y, n, mu);
            if (v == v && v < best) { best = v; bx = x; by = y; bn = n; }
        }
        if (best == Double.MAX_VALUE) { r.why = "These readings do not fit any position. Clear and try again."; return r; }
        if (best > 4 && r.note.isEmpty()) r.note = "The readings do not agree on one position, so treat this as a rough direction only.";
        double fx = bx, fy = by;
        for (double x = bx - 2 * step; x <= bx + 2 * step; x += step / 8) for (double y = by - 2 * step; y <= by + 2 * step; y += step / 8) {
            double v = score(s, x, y, bn, mu);
            if (v == v && v < best) { best = v; fx = x; fy = y; }
        }
        // every position that explains the readings about as well (within ordinary signal noise) counts towards the error
        double lim = Math.max(3.0, best + 1.5), sq = 0; int cnt = 0;
        for (double x = cx - half; x <= cx + half; x += step) for (double y = cy - half; y <= cy + half; y += step) {
            double v = score(s, x, y, bn, mu);
            if (v == v && v <= lim) { sq += (x - fx) * (x - fx) + (y - fy) * (y - fy); cnt++; }
        }
        r.err = Math.sqrt((cnt > 0 ? sq / cnt : 0) + acc * acc);
        r.x = fx; r.y = fy;
        r.lat = s.get(0).lat + fy / 110540.0;
        r.lon = s.get(0).lon + fx / (Math.cos(Math.toRadians(s.get(0).lat)) * 111320.0);
        r.ok = true;
        return r;
    }
    public static String compass(double deg) {
        String[] c = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        return c[(int) Math.round(((deg % 360) + 360) % 360 / 45) % 8];
    }
}
