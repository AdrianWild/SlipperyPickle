package org.slipperypickle.android;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.slipperypickle.core.Engine;

import java.util.ArrayList;
import java.util.List;

/**
 * The screen: one local HTML page (assets/index.html) in a WebView, talking to the Engine through
 * the small Bridge below. The page is bundled with the app and the app has no internet permission.
 */
public class MainActivity extends Activity {
    private WebView web;
    private Engine engine;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        engine = App.engine(this);
        engine.scanning = ScanService.running;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0B0F14"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0B0F14"));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setBlockNetworkLoads(true);
        web.getSettings().setAllowContentAccess(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setWebViewClient(new WebViewClient() {          // the bundled page only - never navigate anywhere else
            @Override public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest r) { return true; }
        });
        web.addJavascriptInterface(new Bridge(), "SP");
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        rootView = root;
        applySee();
        // Android 15+ draws apps edge to edge: keep the page clear of the status and navigation bars.
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });
        web.loadUrl("file:///android_asset/index.html");
    }

    /** true while the device list is showing: the volume keys then change its sorting */
    private volatile boolean volKeys;
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent ev) {
        int k = ev.getKeyCode();
        if (volKeys && (k == android.view.KeyEvent.KEYCODE_VOLUME_UP || k == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (ev.getAction() == android.view.KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0)
                web.evaluateJavascript("window.spVol && spVol(" + (k == android.view.KeyEvent.KEYCODE_VOLUME_UP) + ")", null);
            return true;
        }
        return super.dispatchKeyEvent(ev);
    }

    private View rootView;
    /** "See-through screen": the whole app is drawn partly transparent, so the screen behind it shows through. */
    private void applySee() {
        float solid = 1f - Math.max(0, Math.min(85, App.engine(this).see)) / 100f;
        if (rootView != null) rootView.setAlpha(solid);
        int bar = Color.argb(Math.round(255 * solid), 0x0B, 0x0F, 0x14);        // the status and navigation bars follow
        getWindow().setStatusBarColor(bar);
        getWindow().setNavigationBarColor(bar);
    }

    @Override public void onBackPressed() {
        web.evaluateJavascript("window.spBack ? spBack() : false", handled -> { if (!"true".equals(handled)) moveTaskToBack(true); });
    }

    // ---------------------------------------------------------------- scanning + permissions
    private List<String> missing() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) need.add("android.permission.BLUETOOTH_SCAN");
        need.add("android.permission.ACCESS_FINE_LOCATION");
        List<String> out = new ArrayList<>();
        for (String p : need) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) out.add(p);
        return out;
    }
    private void startScan() {
        List<String> ask = missing();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            ask.add("android.permission.POST_NOTIFICATIONS");           // wanted for tag alerts, not required to scan
        if (!ask.isEmpty() && !askedOnce) { askedOnce = true; requestPermissions(ask.toArray(new String[0]), 1); return; }
        if (!missing().isEmpty()) {
            engine.statusNote = "Scanning needs the Nearby devices and Location permissions (Android only gives scan results to apps that hold them). Allow them in Settings > Apps > SlipperyPickle > Permissions.";
            askedOnce = false;
            return;
        }
        engine.statusNote = "";
        App.setDemo(this, false);
        startForegroundService(new Intent(this, ScanService.class));
    }
    private boolean askedOnce, scanBeforeDemo;
    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == 2) {      // Active mode needs the Bluetooth one; the Wi-Fi one only gates the distance tool
            engine.active = Build.VERSION.SDK_INT < 31 || checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED;
            return;
        }
        startScan();
    }

    /** Methods the page can call. Each returns JSON (or nothing). Called on a WebView thread, not the UI thread. */
    final class Bridge {
        private Engine e() { return App.active(MainActivity.this); }
        @JavascriptInterface public String state() { return e().stateJson(); }
        @JavascriptInterface public String detail(String mac) { return e().detailJson(mac); }
        @JavascriptInterface public String snapshot(String label) { return e().snapshot(label, false); }
        @JavascriptInterface public String compare() { return e().compareJson(); }
        @JavascriptInterface public String learnKnown() { return e().learnKnown(); }
        @JavascriptInterface public void markKnown(String mac) { e().markKnown(mac); }
        @JavascriptInterface public void clear(String which) { e().clear(which); }
        @JavascriptInterface public void setAuto(int mins) { e().setAuto(mins); }
        @JavascriptInterface public void setHideKnown(boolean on) { e().setHideKnown(on); }
        @JavascriptInterface public void setSaveLoc(boolean on) { Engine r = App.engine(MainActivity.this); r.setSaveLoc(on); SnapWhere.I.sync(MainActivity.this, r); }
        /** True when the cellular radio is off, which on Android means airplane mode is on. */
        @JavascriptInterface public boolean cellOff() {
            return android.provider.Settings.Global.getInt(getContentResolver(), android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        }
        /** "switched" when done here (rooted phones); "settings" when Android's own switch was opened instead. */
        @JavascriptInterface public String setCell(boolean on) {
            if (RootAdapter.cell(on)) return "switched";
            try { startActivity(new android.content.Intent(android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS)); return "settings"; }
            catch (Exception x) { return "none"; }
        }
        /** Show a saved snapshot position in the phone's own map app. False when no app can show it. */
        @JavascriptInterface public boolean openMap(double lat, double lon, String label) {
            try {
                String at = String.format(java.util.Locale.ROOT, "%.6f,%.6f", lat, lon);
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("geo:" + at + "?q=" + at + "(" + android.net.Uri.encode(label == null || label.isEmpty() ? "Snapshot" : label) + ")")));
                return true;
            } catch (Exception x) { return false; }
        }
        @JavascriptInterface public void volKeys(boolean on) { volKeys = on; }
        /** the maker's website, opened in the phone's browser (this app itself has no internet access) */
        @JavascriptInterface public void openSite() {
            try { startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://Eclecticdesigns.ca"))); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void setSee(int percent) { App.engine(MainActivity.this).setSee(percent); runOnUiThread(MainActivity.this::applySee); }
        @JavascriptInterface public void newSession() { e().newSession(); }
        // ---- external Wi-Fi adapter on a rooted phone (listening only)
        @JavascriptInterface public void rootScan() { RootAdapter.I.scan(); }
        @JavascriptInterface public String rootStatus() { return RootAdapter.I.statusJson(); }
        @JavascriptInterface public void rootStart(String name) { if (ScanService.running) RootAdapter.I.start(MainActivity.this, App.engine(MainActivity.this), name); }
        @JavascriptInterface public void rootStop() { RootAdapter.I.stop(); }
        @JavascriptInterface public void rootStopOne(String name) { RootAdapter.I.stop(name); }
        /** while a Wi-Fi device's screen is open, keep the listening radio on that device's channel ("" = hop again) */
        @JavascriptInterface public void locateStart(String mac) { if (!App.active(MainActivity.this).demo) Locator.I.start(MainActivity.this, App.engine(MainActivity.this), mac); }
        @JavascriptInterface public void locateMark() { Locator.I.mark(); }
        @JavascriptInterface public void locateUndo() { Locator.I.undo(); }
        @JavascriptInterface public void locateClear() { Locator.I.clear(); }
        @JavascriptInterface public void locateStop() { Locator.I.stop(); }
        @JavascriptInterface public String locateStatus() { return Locator.I.statusJson(); }
        @JavascriptInterface public void rootFocus(String mac) { RootAdapter.I.focus(mac == null || mac.isEmpty() ? 0 : App.engine(MainActivity.this).focusFreq(mac)); }
        // ---- active tools: refused unless Active mode is on, never with demo data
        @JavascriptInterface public void setActive(boolean on) {
            runOnUiThread(() -> {
                Engine real = App.engine(MainActivity.this);
                if (!on) { real.active = false; real.rangeOn = false; return; }
                List<String> ask = new ArrayList<>();
                if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) ask.add("android.permission.BLUETOOTH_CONNECT");
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED) ask.add("android.permission.NEARBY_WIFI_DEVICES");
                if (!ask.isEmpty()) { requestPermissions(ask.toArray(new String[0]), 2); return; }
                real.active = true;
            });
        }
        /** option under Active mode; cannot be on without it */
        @JavascriptInterface public void setRange(boolean on) { Engine real = App.engine(MainActivity.this); real.rangeOn = on && real.active; }
        @JavascriptInterface public void activeStart(String kind, String mac, String label) {
            Engine real = App.engine(MainActivity.this);
            if (!real.active || e() != real) return;
            if (kind.equals("range")) { if (!real.rangeOn) return; lastTool = kind; WifiRange.I.start(MainActivity.this, mac, label); return; }
            if (kind.equals("sdp")) { lastTool = kind; ClassicScan.I.services(MainActivity.this, real, mac, label); return; }
            if (!kind.equals("ring") && !kind.equals("info") && !kind.equals("probe")) return;
            lastTool = kind;
            ActiveTools.I.start(MainActivity.this, kind, mac, label);
        }
        @JavascriptInterface public String activeStatus() { return "range".equals(lastTool) ? WifiRange.I.statusJson() : "sdp".equals(lastTool) ? ClassicScan.I.statusJson() : ActiveTools.I.statusJson(); }
        /** one Bluetooth Classic search (about 12 s); transmits, so only with Active mode on and a real scan running */
        @JavascriptInterface public void classicSearch() {
            Engine real = App.engine(MainActivity.this);
            if (real.active && e() == real && ScanService.running) ClassicScan.I.search(MainActivity.this, real);
        }
        /** load the driver file found for a plugged-in adapter (rooted phones) */
        @JavascriptInterface public void rootLoadDriver() { RootAdapter.I.loadDriver(); }
        private volatile String lastTool = "";
        @JavascriptInterface public void setScan(boolean on) {
            runOnUiThread(() -> { if (on) { askedOnce = false; startScan(); } else stopService(new Intent(MainActivity.this, ScanService.class)); });
        }
        @JavascriptInterface public void setDemo(boolean on) {
            runOnUiThread(() -> {
                if (on) { scanBeforeDemo = ScanService.running; stopService(new Intent(MainActivity.this, ScanService.class)); }
                App.setDemo(MainActivity.this, on);
                if (!on && scanBeforeDemo) { scanBeforeDemo = false; askedOnce = false; startScan(); }   // pick the real scan up again
            });
        }
        @JavascriptInterface public void share() {
            String text = e().lastReport();
            if (text.isEmpty()) return;
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "SlipperyPickle report").putExtra(Intent.EXTRA_TEXT, text);
            runOnUiThread(() -> startActivity(Intent.createChooser(send, "Share report")));
        }
    }
}
