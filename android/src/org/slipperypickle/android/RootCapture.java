package org.slipperypickle.android;

import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import org.slipperypickle.core.Wifi80211;

import java.io.File;
import java.io.FileDescriptor;
import java.lang.reflect.Constructor;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs as ROOT, outside the app, started by RootAdapter with
 *     su -c 'CLASSPATH=<this apk> app_process /system/bin org.slipperypickle.android.RootCapture run <interface>'
 * It puts ONE Wi-Fi interface into monitor mode, hops channels, and prints what it hears as text
 * lines on standard output. The interface is either an external USB adapter whose driver the
 * phone's kernel already has (switched with nl80211), or the phone's own Qualcomm Wi-Fi chip
 * ("qcom:<module>": switched with the driver's con_mode setting; Wi-Fi is turned off meanwhile):
 *     P <mac> <rssi> <freq> <seq> <fingerprint> <network> <signature>    a device asking for a network
 *     B <bssid> <rssi> <freq> <network>                       an access point
 *     D <mac> <rssi> <freq> <bssid> <1|0|>                    a device using an access point (1 encrypted data, 0 plain, empty unknown)
 *     A <mac> <rssi> <freq> <bssid>                           a device asking to join an access point
 *     S <text>   status          E <text>   error
 * (fields are TAB separated). It only RECEIVES: nothing in here builds or sends a Wi-Fi frame.
 * The app can write "C <channel>" lines to its standard input to make it stay on one channel for
 * a few seconds at a time ("C 0" resumes hopping); nothing else is read from it.
 * When its standard input closes (the app stopped or died) it puts the interface back and exits.
 */
public final class RootCapture {
    private RootCapture() {}

    // nl80211 numbers (linux/nl80211.h, linux/genetlink.h)
    private static final int NETLINK_GENERIC = 16, GENL_ID_CTRL = 16, CTRL_CMD_GETFAMILY = 3, CTRL_ATTR_FAMILY_ID = 1, CTRL_ATTR_FAMILY_NAME = 2;
    private static final int CMD_SET_WIPHY = 2, CMD_SET_INTERFACE = 6, CMD_SET_CHANNEL = 65;
    private static final int ATTR_IFINDEX = 3, ATTR_IFTYPE = 5, ATTR_WIPHY_FREQ = 38;
    private static final int IFTYPE_STATION = 2, IFTYPE_MONITOR = 6;
    private static final int[] CHANNELS = {1, 6, 11, 2, 7, 12, 3, 8, 13, 4, 9, 5, 10, 36, 40, 44, 48, 149, 153, 157, 161};

    private static volatile boolean stopping;
    private static volatile int lockCh;         // > 0: stay on this channel (a device is being walked toward)
    private static volatile long lockUntil;     // the app renews the lock every few seconds; it lapses if the app stops asking
    private static String qcom;                 // driver module name when using the phone's own Qualcomm Wi-Fi
    private static final int QCOM_MONITOR = 4, QCOM_NORMAL = 0, ARPHRD_RADIOTAP = 803;

    private static String read(String path) {
        try { return new String(Files.readAllBytes(new File(path).toPath())).trim(); } catch (Exception e) { return ""; }
    }
    private static boolean write(String path, String v) {
        try { Files.write(new File(path).toPath(), v.getBytes(StandardCharsets.US_ASCII)); return true; } catch (Exception e) { return false; }
    }
    /** Qualcomm's phone driver changes mode as a whole; the interface comes back as a radiotap one */
    private static boolean qcomMode(String ifname, int mode) throws Exception {
        sh("ip", "link", "set", "dev", ifname, "down");
        if (!write("/sys/module/" + qcom + "/parameters/con_mode", String.valueOf(mode))) return false;
        for (int i = 0; i < 40; i++) {          // the driver restarts itself; wait for the interface to reappear
            Thread.sleep(250);
            boolean radiotap = read("/sys/class/net/" + ifname + "/type").equals(String.valueOf(ARPHRD_RADIOTAP));
            if (new File("/sys/class/net/" + ifname).isDirectory() && radiotap == (mode == QCOM_MONITOR)) return true;
        }
        return false;
    }
    private static int qcomChannel(String ifname, int ch) {
        return sh("iwpriv", ifname, "setMonChan", String.valueOf(ch), "0");
    }
    private static FileDescriptor nl;
    private static int family, seqNo = 1;

    private static void out(String line) {
        System.out.println(line);
        if (System.out.checkError()) System.exit(0);                // the app went away
    }
    private static int sh(String... cmd) {
        try { return new ProcessBuilder(cmd).redirectErrorStream(true).start().waitFor(); } catch (Exception e) { return -1; }
    }

    // ---------------------------------------------------------------- generic netlink, by hand
    private static ByteBuffer msg(int type, int flags, int cmd) {
        ByteBuffer b = ByteBuffer.allocate(256).order(ByteOrder.nativeOrder());
        b.putInt(0).putShort((short) type).putShort((short) flags).putInt(seqNo++).putInt(0);
        b.put((byte) cmd).put((byte) 1).putShort((short) 0);
        return b;
    }
    private static void attr(ByteBuffer b, int type, byte[] data) {
        b.putShort((short) (4 + data.length)).putShort((short) type).put(data);
        while (b.position() % 4 != 0) b.put((byte) 0);
    }
    private static void attr32(ByteBuffer b, int type, int v) { attr(b, type, ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putInt(v).array()); }
    /** send, then return the reply bytes (an ACK / error message, or the answer) */
    private static ByteBuffer talk(ByteBuffer b) throws Exception {
        int len = b.position();
        b.putInt(0, len);
        Os.write(nl, b.array(), 0, len);
        byte[] r = new byte[4096];
        int n = Os.read(nl, r, 0, r.length);
        return ByteBuffer.wrap(r, 0, Math.max(n, 0)).order(ByteOrder.nativeOrder());
    }
    /** 0 = accepted, otherwise the (negative) kernel error */
    private static int ack(ByteBuffer r) {
        if (r.limit() < 20) return -1;
        return r.getShort(4) == 2 ? r.getInt(16) : 0;               // NLMSG_ERROR carries the code; 0 is an ACK
    }
    private static void openNetlink() throws Exception {
        nl = Os.socket(OsConstants.AF_NETLINK, OsConstants.SOCK_RAW, NETLINK_GENERIC);
        ByteBuffer b = msg(GENL_ID_CTRL, 1, CTRL_CMD_GETFAMILY);
        attr(b, CTRL_ATTR_FAMILY_NAME, "nl80211\0".getBytes(StandardCharsets.US_ASCII));
        ByteBuffer r = talk(b);
        for (int p = 20; p + 4 <= r.limit(); ) {
            int alen = r.getShort(p) & 0xFFFF, atype = r.getShort(p + 2) & 0x3FFF;
            if (alen < 4) break;
            if (atype == CTRL_ATTR_FAMILY_ID) { family = r.getShort(p + 4) & 0xFFFF; return; }
            p += (alen + 3) / 4 * 4;
        }
        throw new Exception("this kernel has no nl80211");
    }
    private static int setType(int ifindex, int type) throws Exception {
        ByteBuffer b = msg(family, 1 | 4, CMD_SET_INTERFACE);
        attr32(b, ATTR_IFINDEX, ifindex); attr32(b, ATTR_IFTYPE, type);
        return ack(talk(b));
    }
    private static int setFreq(int ifindex, int mhz) throws Exception {
        for (int cmd : new int[]{CMD_SET_CHANNEL, CMD_SET_WIPHY}) {
            ByteBuffer b = msg(family, 1 | 4, cmd);
            attr32(b, ATTR_IFINDEX, ifindex); attr32(b, ATTR_WIPHY_FREQ, mhz);
            if (ack(talk(b)) == 0) return 0;
        }
        return -1;
    }
    static int freqOf(int ch) { return ch == 14 ? 2484 : ch <= 13 ? 2407 + 5 * ch : 5000 + 5 * ch; }

    // ---------------------------------------------------------------- packet socket
    private static FileDescriptor openPacket(int ifindex, int protocol) throws Exception {
        FileDescriptor fd = Os.socket(OsConstants.AF_PACKET, OsConstants.SOCK_RAW, 0);
        Class<?> c = Class.forName("android.system.PacketSocketAddress");
        Object addr = null;
        for (Constructor<?> k : c.getDeclaredConstructors()) {       // the constructor's shape changed between Android versions
            Class<?>[] t = k.getParameterTypes();
            k.setAccessible(true);
            if (t.length == 2 && t[0] == int.class && t[1] == int.class) addr = k.newInstance(protocol, ifindex);
            else if (t.length == 2 && t[0] == short.class && t[1] == int.class) addr = k.newInstance((short) protocol, ifindex);
            if (addr != null) break;
        }
        if (addr == null) throw new Exception("cannot address a packet socket on this Android version");
        Os.bind(fd, (SocketAddress) addr);
        return fd;
    }
    private static boolean readable(FileDescriptor fd, int ms) throws Exception {
        StructPollfd p = new StructPollfd();
        p.fd = fd; p.events = (short) OsConstants.POLLIN;
        return Os.poll(new StructPollfd[]{p}, ms) > 0;
    }

    public static void main(String[] a) {
        try {
            if (a.length < 2 || !a[0].equals("run")) { out("E\tusage: run <interface> [keepmode | qcom:<module>]"); return; }
            if (a.length > 2 && a[2].startsWith("qcom:")) qcom = a[2].substring(5);
            if (qcom != null && !qcom.matches("[A-Za-z0-9_]{1,40}")) { out("E\tbad driver name"); return; }
            run(a[1], a.length > 2 && a[2].equals("keepmode"));
        } catch (Throwable t) {
            // Reading fails the moment the stop sequence takes the interface down. That sequence runs on
            // another thread and ends the process itself, so wait for it instead of exiting under it.
            if (stopping) { try { Thread.sleep(60_000); } catch (InterruptedException ignored) { } }
            else out("E\t" + t);
        }
    }

    private static void run(final String ifname, final boolean keepMode) throws Exception {
        if (!ifname.matches("[A-Za-z0-9_.-]{1,15}")) { out("E\tbad interface name"); return; }
        File sys = new File("/sys/class/net/" + ifname);
        if (!sys.isDirectory()) { out("E\tno such interface: " + ifname); return; }
        if (qcom != null) {
            sh("svc", "wifi", "disable");                           // Android must let go of the chip first
            Thread.sleep(2500);
            if (!qcomMode(ifname, QCOM_MONITOR)) {
                qcomMode(ifname, QCOM_NORMAL); sh("svc", "wifi", "enable");
                out("E\tthis phone's Wi-Fi driver refused monitor mode"); return;
            }
        }
        final int ifindex = Integer.parseInt(read("/sys/class/net/" + ifname + "/ifindex"));
        if (qcom == null) openNetlink();
        if (!keepMode && qcom == null) {
            sh("ip", "link", "set", "dev", ifname, "down");
            int e = setType(ifindex, IFTYPE_MONITOR);
            if (e != 0 && sh("iw", "dev", ifname, "set", "type", "monitor") != 0) { sh("ip", "link", "set", "dev", ifname, "up"); out("E\tthe adapter refused monitor mode (kernel error " + e + ")"); return; }
        }
        sh("ip", "link", "set", "dev", ifname, "up");

        // stop cleanly when the app closes our input: back to a normal interface, then exit
        Thread watcher = new Thread(() -> {
            try {
                java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
                for (String line; (line = in.readLine()) != null; ) {
                    if (!line.matches("C \\d{1,3}")) continue;
                    int ch = Integer.parseInt(line.substring(2));
                    lockUntil = System.currentTimeMillis() + 15_000;
                    lockCh = ch;
                }
            } catch (Exception ignored) { }
            stopping = true;
            restore(ifname, ifindex, keepMode);
            System.exit(0);
        });
        watcher.setDaemon(true); watcher.start();

        // the protocol number's byte order differs between Android versions: try one, then the other
        // (the built-in Qualcomm chip hears nothing until it has been given a channel)
        if (qcom != null) qcomChannel(ifname, 6);
        FileDescriptor fd = null;
        for (int attempt = 0; attempt < 6; attempt++) {
            fd = openPacket(ifindex, attempt % 2 == 0 ? 0x0300 : 0x0003);
            if (readable(fd, 2500) || attempt == 5) break;
            Os.close(fd);
        }

        final List<Integer> hop = new ArrayList<>();
        if (qcom != null) { for (int ch : CHANNELS) if (qcomChannel(ifname, ch) == 0) hop.add(ch); }
        else if (!keepMode) for (int ch : CHANNELS) if (setFreq(ifindex, freqOf(ch)) == 0) hop.add(ch);     // keep what this adapter accepts
        out("S\tlistening on " + ifname + (hop.isEmpty() ? "" : ", " + hop.size() + " channels"));
        if (hop.size() > 1) {
            Thread hopper = new Thread(() -> {
                try {
                    int tuned = 0;
                    for (int i = 0; !stopping; ) {
                        boolean locked = lockCh > 0 && System.currentTimeMillis() < lockUntil;
                        int want = locked ? lockCh : hop.get(i);
                        if (!locked) i = (i + 1) % hop.size();
                        if (want != tuned) synchronized (RootCapture.class) {
                            if (stopping) break;
                            int rc = qcom != null ? qcomChannel(ifname, want) : setFreq(ifindex, freqOf(want));
                            if (rc == 0) tuned = want; else if (locked) lockCh = 0;      // a channel this radio cannot tune: keep hopping
                        }
                        Thread.sleep(locked ? 200 : qcom != null ? 450 : 300);
                    }
                } catch (Exception ignored) { }
            });
            hopper.setDaemon(true); hopper.start();
        }

        byte[] buf = new byte[4096];
        Map<String, Long> lastSent = new HashMap<>();
        long frames = 0, lastStat = System.currentTimeMillis();
        while (true) {
            int n = Os.read(fd, buf, 0, buf.length);
            if (n <= 0) continue;
            frames++;
            long now = System.currentTimeMillis();
            if (now - lastStat > 5000) { out("S\t" + frames + " frames" + (lockCh > 0 && now < lockUntil ? " \u00b7 staying on channel " + lockCh : "")); lastStat = now; if (lastSent.size() > 4000) lastSent.clear(); }
            Wifi80211.Frame f = Wifi80211.parse(buf, n);
            if (f == null) continue;
            // the same fact is repeated many times a second on air; report each at most once a second
            String key = f.kind + f.mac + f.bssid + f.ssid + f.enc;
            Long prev = lastSent.get(key);
            if (prev != null && now - prev < (f.kind == 'B' ? 3000 : 1000)) continue;
            lastSent.put(key, now);
            if (f.kind == 'P') out("P\t" + f.mac + "\t" + f.rssi + "\t" + f.freq + "\t" + f.seq + "\t" + f.fp + (f.fp2.isEmpty() ? "" : "+" + f.fp2) + "\t" + f.ssid + "\t" + f.sig);
            else if (f.kind == 'B') out("B\t" + f.bssid + "\t" + f.rssi + "\t" + f.freq + "\t" + f.ssid);
            else if (f.kind == 'A') out("A\t" + f.mac + "\t" + f.rssi + "\t" + f.freq + "\t" + f.bssid);
            else out("D\t" + f.mac + "\t" + f.rssi + "\t" + f.freq + "\t" + f.bssid + "\t" + (f.enc < 0 ? "" : String.valueOf(f.enc)));
        }
    }

    private static void restore(String ifname, int ifindex, boolean keepMode) {
        if (keepMode) return;
        if (qcom != null) {
            try { synchronized (RootCapture.class) { qcomMode(ifname, QCOM_NORMAL); } Thread.sleep(1500); } catch (Exception ignored) { }
            if (sh("cmd", "wifi", "set-wifi-enabled", "enabled") != 0) sh("svc", "wifi", "enable");
            return;
        }
        try {
            sh("ip", "link", "set", "dev", ifname, "down");
            synchronized (RootCapture.class) { setType(ifindex, IFTYPE_STATION); }
            sh("ip", "link", "set", "dev", ifname, "up");
        } catch (Exception ignored) { }
    }
}
