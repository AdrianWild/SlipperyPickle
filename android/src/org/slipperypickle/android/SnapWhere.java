package org.slipperypickle.android;

import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;

import org.slipperypickle.core.Engine;

/**
 * Where the phone was when a snapshot was taken. Only runs when the setting "Save location with
 * snapshots" is on AND scanning is on; otherwise the app asks Android for no position at all.
 * It keeps the newest fix in memory and hands it to the engine when a snapshot is saved.
 */
final class SnapWhere implements LocationListener, Engine.Where {
    static final SnapWhere I = new SnapWhere();
    private static final long MAX_AGE_MS = 120_000;      // an older fix is not "where the snapshot was taken"
    private LocationManager lm;
    private Location fix;
    private boolean on;

    /** Start or stop to match the setting and the scanning state. Safe to call at any time. */
    synchronized void sync(Context ctx, Engine e) {
        e.where = this;
        boolean want = e.saveLoc && e.scanning;
        if (want == on) return;
        if (!want) { stop(); return; }
        Context app = ctx.getApplicationContext();
        if (app.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) return;
        lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5_000, 0, this, Looper.getMainLooper());
            if (lm.getAllProviders().contains(LocationManager.NETWORK_PROVIDER) && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 30_000, 0, this, Looper.getMainLooper());
            on = true;
        } catch (Exception ignored) { }
    }
    synchronized void stop() {
        on = false; fix = null;
        try { if (lm != null) lm.removeUpdates(this); } catch (Exception ignored) { }
    }
    @Override public synchronized double[] here() {
        if (!on || fix == null) return null;
        if ((SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1_000_000 > MAX_AGE_MS) return null;
        return new double[]{fix.getLatitude(), fix.getLongitude(), fix.hasAccuracy() ? fix.getAccuracy() : 0};
    }
    @Override public synchronized void onLocationChanged(Location l) {
        // keep the better of the two sources: a new fix replaces the old one unless it is much less exact and the old one is still fresh
        if (fix != null && l.hasAccuracy() && fix.hasAccuracy() && l.getAccuracy() > fix.getAccuracy() * 2
            && (l.getElapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1_000_000 < 45_000) return;
        fix = l;
    }
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }
}
