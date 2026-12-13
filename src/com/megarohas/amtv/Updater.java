package com.megarohas.amtv;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * In-app update from this fork's GitHub Releases: check, download amtv.apk, verify it is our package
 * signed by the same key and newer, then hand it to PackageInstaller. Nothing here runs unless the
 * user asks (the start-up check only looks, it never downloads).
 */
final class Updater {
    /** state: checking | uptodate | available | downloading | installing | perm | error. */
    /** Always called on the main thread. */
    interface Listener { void on(String state, String ver, int pct, String msg); }

    private static final String API = "https://api.github.com/repos/zxc20057423/apple-music-android-tv/releases/latest";
    private static final String DL = "https://github.com/zxc20057423/apple-music-android-tv/releases/download/";
    private static final long MAX = 50L << 20;                // size sanity cap
    private static final Pattern TAG = Pattern.compile("v?(\\d+(\\.\\d+){0,3})");

    /** What the user is asked to confirm: the exact release found by the last check. */
    static final class Candidate {
        final String url, ver;
        Candidate(String url, String ver) { this.url = url; this.ver = ver; }
    }

    // All state is process-wide and guarded by LOCK, so it outlives any one Activity: the worker and the
    // status receiver only ever use the application context, and talk to whichever Activity is current (sink).
    private static final Object LOCK = new Object();
    private static final long STALE = 10 * 60_000L;          // an install session nobody finished is abandoned after this
    private static boolean busy;                              // one check/download/install at a time, until the installer reports or the session is abandoned
    private static int gen;                                   // owner token of the current attempt; claim() and a stale cleanup move it on, so a superseded worker's later actions are no-ops
    private static String url, ver;                           // what the last check found
    private static BroadcastReceiver rx;                      // registered on the application context while a session is open
    private static int sid = -1;                              // that session
    private static long since;
    private static Intent pending;                            // the installer's confirmation screen, if it could not be shown yet
    private static final Handler UI = new Handler(Looper.getMainLooper());   // the one queue every UI notification goes through
    private static volatile Listener sink;
    private static String lState, lVer, lMsg;                 // the latest state/result, kept for whichever Activity attaches next (LOCK)
    private static int lPct;

    private final Activity act;                               // UI-thread use only (settings screen); never touched by workers
    private final Context ctx;
    private final Listener ls;

    Updater(Activity act, Listener ls) {
        this.act = act;
        this.ctx = act.getApplicationContext();
        this.ls = ls;
        sink = ls;
    }

    private static void emit(String state, String v, int pct, String msg) { emit(-1, state, v, pct, msg); }

    /**
     * t = the caller's attempt token (-1: not a worker). False, and nothing sent, if that attempt has been superseded.
     * The listener is posted to the main-thread Handler while holding LOCK (never called inline, even from the UI thread),
     * so the queue order is the state order and a superseded attempt's late message can never be queued after a newer one's.
     * The listener therefore always runs on the main thread.
     */
    private static boolean emit(int t, String state, String v, int pct, String msg) {
        synchronized (LOCK) {
            if (t >= 0 && t != gen) return false;
            lState = state; lVer = v; lPct = pct; lMsg = msg;   // kept even when no Activity is attached
            Listener l = sink;
            if (l != null) UI.post(() -> l.on(state, v, pct, msg));
        }
        return true;
    }

    /** A new page is ready: hand it the latest state/result, which may have arrived while there was no Activity. */
    void replay() {
        synchronized (LOCK) {                                // enqueued under LOCK: ordered with every emit()
            if (lState == null) return;
            final String st = lState, v = lVer, m = lMsg;
            final int p = lPct;
            UI.post(() -> ls.on(st, v, p, m));
        }
    }

    private static void finish(int t, String state, String v, String msg) {
        synchronized (LOCK) {
            if (t != gen) return;                            // superseded: the guard belongs to a newer attempt now
            if (sid < 0) busy = false;                       // a session that could not be abandoned keeps the guard
        }
        emit(t, state, v, 0, msg);
    }

    /**
     * Release a stale install session. The guard is only given up once the abandon is confirmed (it succeeded, or the
     * session is verifiably gone); otherwise the session stays tracked. True if the session is gone. Caller holds LOCK.
     */
    private boolean sweep() {
        if (sid < 0) return true;
        if (SystemClock.elapsedRealtime() - since <= STALE) return false;
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        if (!abandon(pi, sid)) { emit("error", null, 0, "cleanup"); return false; }
        closeRx();
        gen++;                                               // the staging worker of that session, if still alive, no longer owns anything
        busy = false;
        return true;
    }

    /** True if the session is gone: abandoned now, or verifiably absent. */
    private static boolean abandon(PackageInstaller pi, int id) {
        try { pi.abandonSession(id); return true; }
        catch (Exception e) {
            try { return pi.getSessionInfo(id) == null; } catch (Exception e2) { return false; }
        }
    }

    /**
     * OK pressed while a session is open: bring its confirmation screen back, or clean a stale one up so the update can
     * be retried (the 10 minutes are judged here and on the next check/install, not by a timer). True if handled.
     */
    boolean recover() {
        synchronized (LOCK) {
            if (!busy || sid < 0) return false;
            if (!sweep()) { if (pending != null && SystemClock.elapsedRealtime() - since <= STALE) launch(pending); return true; }
            if (url != null) emit("available", ver, 0, null); else emit("error", null, 0, "timeout");
            return true;
        }
    }

    /** Take the guard and return this attempt's token (-1 if busy); an install session left open too long is abandoned first. Caller holds LOCK. */
    private int claim() {
        if (busy && sid >= 0) sweep();
        if (busy) return -1;
        busy = true;
        return ++gen;
    }

    /** Caller holds LOCK. */
    private void closeRx() {
        if (rx != null) {
            try { ctx.unregisterReceiver(rx); } catch (IllegalArgumentException ignored) { }
        }
        rx = null;
        pending = null;
        sid = -1;
    }

    private void launch(Intent i) {
        try { ctx.startActivity(new Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Log.w(MainActivity.TAG, "cannot show installer", e); }
    }

    /** Look for a strictly newer release. */
    void check() {
        final int t;
        synchronized (LOCK) { t = claim(); }
        if (t < 0) return;
        emit(t, "checking", null, 0, null);
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
                c.setInstanceFollowRedirects(false);          // a redirect here would be a non-200 and fail the check
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent", "AMTV-updater");
                c.setRequestProperty("Accept", "application/vnd.github+json");
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                JSONObject r = new JSONObject(new String(read(c.getInputStream(), 1 << 20), "UTF-8"));
                java.util.regex.Matcher m = TAG.matcher(r.optString("tag_name"));
                if (!m.matches()) throw new IOException("bad tag");
                String found = null;
                JSONArray assets = r.optJSONArray("assets");
                for (int i = 0; assets != null && i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String u = a.optString("browser_download_url");
                    if ("amtv.apk".equals(a.optString("name")) && u.startsWith(DL)) found = u;
                }
                boolean fresh = found != null && newer(m.group(1), current().versionName);
                synchronized (LOCK) {
                    url = fresh ? found : null;
                    ver = fresh ? m.group(1) : null;
                }
                finish(t, fresh ? "available" : "uptodate", fresh ? m.group(1) : null, null);
            } catch (Exception e) {
                Log.w(MainActivity.TAG, "update check failed", e);
                finish(t, "error", null, "check");
            }
        }).start();
    }

    /** The release a confirmation dialog should be bound to, or null. */
    Candidate candidate() {
        synchronized (LOCK) { return url == null ? null : new Candidate(url, ver); }
    }

    /** Download the confirmed release, verify it, install it. Call on the UI thread; c must still be the current candidate. */
    void install(Candidate c) {
        final int t;
        synchronized (LOCK) {
            if (recover()) return;                            // a session is still open: its screen comes back, or it is cleaned up
            if (c == null || url == null || !url.equals(c.url) || !ver.equals(c.ver)) { emit("error", null, 0, "update changed, check again"); return; }
            if (!ctx.getPackageManager().canRequestPackageInstalls()) {
                if (busy) return;
                try {
                    act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.getPackageName())));
                } catch (Exception e) {
                    Log.w(MainActivity.TAG, "no unknown-sources settings", e);
                }
                emit("perm", c.ver, 0, null);                 // the update stays "available": the next OK asks again, then downloads
                return;
            }
            t = claim();
            if (t < 0) return;
        }
        final String u0 = c.url, v = c.ver;
        new Thread(() -> {
            File f = null;
            try {
                // Private cache dir + a fresh name per attempt: the file that is verified is the file that is staged.
                for (File old : ctx.getCacheDir().listFiles((d, n) -> n.startsWith("update-") && n.endsWith(".apk"))) old.delete();
                f = File.createTempFile("update-", ".apk", ctx.getCacheDir());
                emit(t, "downloading", v, 0, null);
                download(u0, f, v, t);
                f.setReadOnly();
                verify(f);
                if (!emit(t, "installing", v, 0, null)) throw new IOException("superseded");
                commit(f, t);                                    // copies the bytes into the install session; the guard stays until the installer reports
                f.delete();
            } catch (Exception e) {
                Log.w(MainActivity.TAG, "update failed", e);
                if (f != null) f.delete();
                finish(t, "error", v, e instanceof IOException ? e.getMessage() : "failed");
            }
        }).start();
    }

    /** The Activity is going away: stop talking to it. A running download or install session carries on without it. */
    void destroy() {
        if (sink == ls) sink = null;
    }

    private PackageInfo current() throws PackageManager.NameNotFoundException {
        return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
    }

    /** Dotted numbers compared field by field, missing fields count as 0. */
    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long p = i < x.length ? Long.parseLong(x[i]) : 0, q = i < y.length ? parse(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    private static long parse(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }

    private static boolean okHost(URL u) {
        String h = u.getHost();
        return "https".equals(u.getProtocol()) && (h.equals("github.com") || h.endsWith(".githubusercontent.com"));
    }

    private void download(String first, File f, String v, int t) throws IOException {
        String u = first;
        long deadline = System.currentTimeMillis() + 10 * 60_000L;
        for (int hop = 0; hop < 6; hop++) {
            URL url = new URL(u);
            if (!okHost(url)) throw new IOException("host");
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);              // every hop is checked above
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "AMTV-updater");
            int code = c.getResponseCode();
            if (code / 100 == 3) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("redirect");
                u = new URL(url, loc).toString();
                continue;
            }
            if (code != 200) throw new IOException("HTTP " + code);
            long len = c.getContentLengthLong();
            if (len > MAX) throw new IOException("size");
            long got = 0;
            int last = -1;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                byte[] b = new byte[64 * 1024];
                for (int n; (n = in.read(b)) > 0; ) {
                    got += n;
                    if (got > MAX || System.currentTimeMillis() > deadline) throw new IOException("size");
                    out.write(b, 0, n);
                    int pct = len > 0 ? (int) (got * 100 / len) : 0;
                    if (pct != last) { last = pct; if (!emit(t, "downloading", v, pct, null)) throw new IOException("superseded"); }
                }
            }
            if (got == 0 || (len > 0 && got != len)) throw new IOException("incomplete");
            return;
        }
        throw new IOException("redirects");
    }

    /** Ours, newer, and signed by exactly the key of the installed app. */
    private void verify(File f) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo mine = current();
        PackageInfo apk = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (apk == null || !ctx.getPackageName().equals(apk.packageName)) throw new IOException("verify: package");
        if (apk.getLongVersionCode() <= mine.getLongVersionCode()) throw new IOException("verify: version");
        Set<String> a = signers(apk), b = signers(mine);
        if (a.isEmpty() || !a.equals(b)) throw new IOException("verify: signature");
    }

    private static Set<String> signers(PackageInfo p) {
        Set<String> out = new HashSet<>();
        if (p.signingInfo == null) return out;
        for (Signature s : p.signingInfo.getApkContentsSigners()) out.add(Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP));
        return out;
    }

    private void commit(File f, int t) throws IOException {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(ctx.getPackageName());
        int id = pi.createSession(sp);
        synchronized (LOCK) {
            if (t == gen) { sid = id; since = SystemClock.elapsedRealtime(); }   // tracked from creation, until abandoned/gone or the installer reports
            else { abandon(pi, id); throw new IOException("superseded"); }       // we were superseded before owning a session: it was never tracked, so drop it
        }
        // A random action, so only our own PendingIntent can reach the receiver (which launches an intent it is handed).
        String action = "com.megarohas.amtv.UPDATE." + Long.toHexString(new java.security.SecureRandom().nextLong());
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("amtv.apk", 0, f.length())) {
                byte[] b = new byte[64 * 1024];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                s.fsync(out);
            }
            synchronized (LOCK) {
                if (t != gen) throw new IOException("superseded");
                BroadcastReceiver r = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
                        synchronized (LOCK) {
                            if (rx != this) return;           // a session we already gave up on
                            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                                if (confirm != null) { pending = confirm; launch(confirm); }
                                return;
                            }
                            closeRx();
                        }
                        if (st == PackageInstaller.STATUS_SUCCESS) finish(t, "installing", null, null);
                        else finish(t, "error", null, "install: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                    }
                };
                IntentFilter flt = new IntentFilter(action);
                // Signature-level permission: on API 29-32 (no NOT_EXPORTED flag) other apps cannot spoof the status broadcast.
                String perm = ctx.getPackageName() + ".permission.UPDATE_STATUS";
                if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, flt, perm, null, Context.RECEIVER_NOT_EXPORTED);
                else ctx.registerReceiver(r, flt, perm, null);
                rx = r;
                since = SystemClock.elapsedRealtime();
            }
            Intent in = new Intent(action).setPackage(ctx.getPackageName());
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(ctx, id, in, fl).getIntentSender());
        } catch (IOException | RuntimeException e) {
            if (abandon(pi, id)) synchronized (LOCK) { if (t == gen && sid == id) closeRx(); }   // else it stays tracked and the guard held; sweep() retries
            throw e instanceof IOException ? (IOException) e : new IOException("install: " + e.getMessage());
        }
    }

    private static byte[] read(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) {
            o.write(b, 0, n);
            if (o.size() > max) throw new IOException("size");
        }
        return o.toByteArray();
    }
}
