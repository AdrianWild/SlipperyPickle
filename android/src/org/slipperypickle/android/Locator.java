package org.slipperypickle.android;

import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.slipperypickle.core.Engine;
import org.slipperypickle.core.Locate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** "Locate": the user marks three or more spots; at each, the phone's own position (GPS) and the
 *  device's averaged signal are noted, and Locate.solve() estimates where the device is. Listening
 *  only. The positions are held in memory and dropped when the screen is closed. */
final class Locator implements LocationListener {
    static final Locator I = new Locator();
    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Locate.Spot> spots = new ArrayList<>();
    private LocationManager lm;
    private Engine engine;
    private String mac = "", note = "";
    private Location fix;
    private boolean on, marking;
    private double sum; private int got, ticks;

    synchronized void start(Context ctx, Engine e, String m) {
        if (on && m.equals(mac)) return;
        stop();
        engine = e; mac = m; note = ""; on = true;
        lm = (LocationManager) ctx.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
        if (ctx.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) { note = "Locate needs the Location permission (precise)."; return; }
        try {
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) { note = "Switch on Location (GPS) on the phone."; return; }
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
        } catch (Exception x) { note = "Could not start GPS: " + x.getMessage(); }
    }
    synchronized void stop() {
        on = false; marking = false; spots.clear(); fix = null; mac = "";
        h.removeCallbacksAndMessages(null);
        try { if (lm != null) lm.removeUpdates(this); } catch (Exception ignored) { }
    }
    synchronized void undo() { if (!spots.isEmpty()) spots.remove(spots.size() - 1); note = ""; }
    synchronized void clear() { spots.clear(); note = ""; }

    /** stand still: the signal is averaged over four seconds, then the spot is noted */
    synchronized void mark() {
        if (!on || marking) return;
        if (fix == null || System.currentTimeMillis() - fix.getTime() > 6000) { note = "No GPS position yet. Wait under open sky."; return; }
        if (fix.getAccuracy() > 30) { note = "GPS is only good to \u00b1" + Math.round(fix.getAccuracy()) + " m here. Wait, or move to open sky."; return; }
        marking = true; sum = 0; got = 0; ticks = 0; note = "";
        h.post(sample);
    }
    private final Runnable sample = new Runnable() { @Override public void run() {
        synchronized (Locator.this) {
            if (!marking) return;
            int[] s = engine.signal(mac);
            if (s != null && s[1] <= (s[2] == 1 ? 20 : 6)) { sum += s[0]; got++; }
            if (++ticks < 8) { h.postDelayed(this, 500); return; }
            marking = false;
            if (got < 3) { note = "The device was not heard at this spot. Move closer and try again."; return; }
            if (fix == null || fix.getAccuracy() > 30) { note = "GPS became too inaccurate. Try again."; return; }
            spots.add(new Locate.Spot(fix.getLatitude(), fix.getLongitude(), fix.getAccuracy(), sum / got));
        }
    } };

    @Override public synchronized void onLocationChanged(Location l) { fix = l; }
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }

    private static String f(double v) { return String.format(Locale.ROOT, "%.1f", v); }
    synchronized String statusJson() {
        StringBuilder sb = new StringBuilder("{\"on\":" + on + ",\"marking\":" + marking + ",\"note\":" + Engine.q(note));
        long age = fix == null ? -1 : (System.currentTimeMillis() - fix.getTime()) / 1000;
        sb.append(",\"gps\":").append(fix == null ? "null" : "{\"acc\":" + Math.round(fix.getAccuracy()) + ",\"age\":" + age + "}");
        int[] s = engine == null ? null : engine.signal(mac);
        sb.append(",\"rssi\":").append(s == null ? "null" : String.valueOf(s[0])).append(",\"heard\":").append(s == null ? -1 : s[1]);
        Locate.Result r = Locate.solve(spots, s != null && s[2] == 1);                   // also fills in each spot's x and y
        sb.append(",\"spots\":[");
        for (int i = 0; i < spots.size(); i++) { Locate.Spot p = spots.get(i); sb.append(i > 0 ? "," : "").append("{\"x\":" + f(p.x) + ",\"y\":" + f(p.y) + ",\"rssi\":" + Math.round(p.rssi) + ",\"acc\":" + Math.round(p.acc) + "}"); }
        sb.append("]");
        if (fix != null && !spots.isEmpty()) { double[] m = Locate.metres(spots.get(0).lat, spots.get(0).lon, fix.getLatitude(), fix.getLongitude()); sb.append(",\"you\":{\"x\":" + f(m[0]) + ",\"y\":" + f(m[1]) + "}"); }
        sb.append(",\"ok\":" + r.ok + ",\"why\":" + Engine.q(r.why) + ",\"warn\":" + Engine.q(r.note));
        if (r.ok) {
            sb.append(",\"x\":" + f(r.x) + ",\"y\":" + f(r.y) + ",\"err\":" + Math.round(r.err));
            if (fix != null && age <= 10) {
                double[] m = Locate.metres(fix.getLatitude(), fix.getLongitude(), r.lat, r.lon);
                double deg = (Math.toDegrees(Math.atan2(m[0], m[1])) + 360) % 360;
                sb.append(",\"dist\":" + Math.round(Math.hypot(m[0], m[1])) + ",\"deg\":" + Math.round(deg) + ",\"dir\":" + Engine.q(Locate.compass(deg)));
            }
        }
        return sb.append("}").toString();
    }
}
