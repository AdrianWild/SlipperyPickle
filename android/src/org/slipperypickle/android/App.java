package org.slipperypickle.android;

import android.content.Context;

import org.slipperypickle.core.Demo;
import org.slipperypickle.core.Engine;

import java.io.File;

/**
 * The Engine shared by the screen and the scan service. Demo mode gets its OWN engine and its own
 * folder, wiped each time, so made-up devices never reach your real snapshots, known list or history.
 */
final class App {
    private App() {}
    private static Engine real, demo;

    private static File dir(Context c, String name) {
        // App-specific storage: readable over USB (Android/data/org.slipperypickle.android/files), removed on uninstall.
        File d = c.getApplicationContext().getExternalFilesDir(null);
        if (d == null) d = c.getApplicationContext().getFilesDir();
        return new File(d, name);
    }
    /** the engine holding real observations (what the scan service feeds) */
    static synchronized Engine engine(Context c) {
        if (real == null) {
            real = new Engine(dir(c, "slipperypickle"));
            real.resume(12 * 3600);       // after Android ends the app: same session (if recent), same settings
            if (org.slipperypickle.core.Oui.size() == 0)        // maker names for factory addresses
                try (java.io.InputStream in = c.getApplicationContext().getAssets().open("oui.txt")) { org.slipperypickle.core.Oui.load(in); } catch (Exception ignored) { }
        }
        return real;
    }
    /** the engine the screen should show right now */
    static synchronized Engine active(Context c) { return demo != null ? demo : engine(c); }

    static synchronized void setDemo(Context c, boolean on) {
        Demo.stop();
        demo = null;
        if (!on) return;
        File d = dir(c, "demo");
        File[] sessions = d.listFiles();
        if (sessions != null) for (File s : sessions) { File[] fs = s.listFiles(); if (fs != null) for (File f : fs) f.delete(); s.delete(); }
        demo = new Engine(d);
        Demo.start(demo);
    }
}
