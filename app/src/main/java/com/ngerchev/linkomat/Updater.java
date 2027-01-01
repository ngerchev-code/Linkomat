package com.ngerchev.linkomat;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.ConnectivityManager;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Keeps the app current without the user looking for files.
 * 1. The interface (index.html) is small: it is replaced quietly from the repository's "web" branch.
 * 2. When the Android part itself changed ("shell" grew), the new APK is downloaded and installed over this one.
 * Everything is checked by SHA-256; Android also demands the same signing key. Saved files and the list stay.
 */
final class Updater {
    /** What this build offers to the page (Bridge); a page that needs more is skipped. */
    static final int BRIDGE_API = 1;

    /** Last known state, as the page shows it: none, loading, offer, ready, installing, error. */
    private static String state = "none";
    private static String version = "";
    private static long size;
    private static int pct;
    private static JSONObject apk;
    private static boolean busy;
    /** Version of the page that is on the screen now. */
    private static volatile int shown;

    private Updater() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("update", 0); }

    // ---- interface ----

    private static int assetVersion(Context c) {
        try (InputStream in = c.getAssets().open("www/web.json")) {
            return new JSONObject(new String(readAll(in), "UTF-8")).optInt("version", 0);
        } catch (Exception e) { return 0; }
    }

    private static File webFile(Context c, int v) { return new File(c.getFilesDir(), "www/" + v + "/index.html"); }

    static int webVersion(Context c) {
        int d = prefs(c).getInt("web", 0), a = assetVersion(c);
        return d > a && webFile(c, d).isFile() ? d : a;
    }

    /** The page to show. A downloaded page that fails to start three times in a row is dropped. */
    static InputStream page(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        int v = webVersion(c);
        shown = v;
        if (v > assetVersion(c)) {
            if (p.getInt("trial", 0) == v && p.getInt("tries", 0) >= 3) p.edit().putInt("bad", v).remove("web").remove("trial").remove("tries").commit();
            else {
                if (p.getInt("good", 0) != v) p.edit().putInt("trial", v).putInt("tries", p.getInt("tries", 0) + 1).commit();
                return new FileInputStream(webFile(c, v));
            }
        }
        shown = assetVersion(c);
        return c.getAssets().open("www/index.html");
    }

    /** True when a newer page is already stored than the one on the screen. */
    static boolean newerPageWaits(Context c) { return webVersion(c) > shown; }

    /** The page calls this once it has started properly. */
    static void pageWorks(Context c) {
        int v = prefs(c).getInt("trial", 0);
        if (v != 0) prefs(c).edit().putInt("good", v).remove("trial").remove("tries").apply();
    }

    // ---- check ----

    interface Out { void send(String js); }

    static synchronized String json() {
        try {
            return new JSONObject().put("state", state).put("version", version).put("size", size).put("pct", pct).toString();
        } catch (Exception e) { return "{}"; }
    }

    private static void show(Out out, String s) {
        synchronized (Updater.class) { state = s; }
        out.send("window.onUpdate&&window.onUpdate(" + json() + ")");
    }

    static void check(Context ctx, boolean asked, Out out) {
        final Context c = ctx.getApplicationContext();
        synchronized (Updater.class) {
            if (busy) return;
            busy = true;
        }
        new Thread(() -> {
            try {
                JSONObject m = manifest();
                boolean web = updatePage(c, m);
                if (web) out.send("window.onWebUpdate&&window.onWebUpdate()");
                JSONObject a = m.optJSONObject("apk");
                if (a != null && m.optInt("shell", 0) > BuildConfig.SHELL) {
                    synchronized (Updater.class) { apk = a; version = a.optString("version"); size = a.optLong("size"); }
                    if (readyFile(c) != null) show(out, "ready");
                    else if (asked || unmetered(c)) download(c, out);
                    else show(out, "offer");       // on mobile data, 100 MB are fetched only when the user agrees
                } else {
                    wipe(new File(c.getCacheDir(), "update"));
                    show(out, "none");
                    if (asked && !web) out.send("window.onNoUpdate&&window.onNoUpdate(false)");
                }
            } catch (Exception e) {
                Log.w("Linkomat", "update check failed: " + e);
                if (asked) out.send("window.onNoUpdate&&window.onNoUpdate(true)");
            } finally {
                synchronized (Updater.class) { busy = false; }
            }
        }, "update").start();
    }

    /** Right after the phone wakes up the first request often fails, so it is tried three times. */
    private static JSONObject manifest() throws Exception {
        for (int i = 1; ; i++) {
            try {
                return new JSONObject(new String(get(BuildConfig.UPDATE_BASE + "web.json?t=" + System.currentTimeMillis()), "UTF-8"));
            } catch (Exception e) {
                if (i == 3) throw e;
                Thread.sleep(i * 2000L);
            }
        }
    }

    private static boolean updatePage(Context c, JSONObject m) throws Exception {
        int v = m.getInt("version");
        if (v <= webVersion(c) || v == prefs(c).getInt("bad", 0) || m.optInt("api", 1) > BRIDGE_API) return false;
        JSONArray files = m.getJSONArray("files");
        String sha = null;
        for (int i = 0; i < files.length(); i++)
            if ("index.html".equals(files.getJSONObject(i).optString("name"))) sha = files.getJSONObject(i).getString("sha256");
        if (sha == null) return false;
        byte[] b = get(BuildConfig.UPDATE_BASE + "index.html?v=" + v);
        if (!hex(MessageDigest.getInstance("SHA-256").digest(b)).equalsIgnoreCase(sha)) throw new Exception("checksum");
        File to = webFile(c, v), root = new File(c.getFilesDir(), "www");
        wipe(root);
        if (!to.getParentFile().mkdirs()) throw new Exception("storage");
        try (OutputStream o = new FileOutputStream(to)) { o.write(b); }
        prefs(c).edit().putInt("web", v).remove("trial").remove("tries").commit();
        return true;
    }

    // ---- APK ----

    private static boolean unmetered(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        return cm != null && !cm.isActiveNetworkMetered();
    }

    private static synchronized File target(Context c) { return new File(c.getCacheDir(), "update/" + apk.optString("sha256") + ".apk"); }

    private static synchronized File readyFile(Context c) {
        if (apk == null) return null;
        File f = target(c);
        return f.isFile() && f.length() == apk.optLong("size") ? f : null;
    }

    private static void download(Context c, Out out) {
        File f = target(c), part = new File(f.getPath() + ".part");
        try {
            synchronized (Updater.class) { pct = 0; }
            show(out, "loading");
            wipe(f.getParentFile());
            if (!f.getParentFile().mkdirs()) throw new Exception("storage");
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            HttpURLConnection h = open(apk.getString("url"));
            try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(part)) {
                byte[] b = new byte[1 << 16];
                long done = 0;
                for (int n; (n = in.read(b)) > 0; ) {
                    o.write(b, 0, n);
                    d.update(b, 0, n);
                    done += n;
                    int p = (int) (done * 100 / Math.max(1, size));
                    if (p != pct) {
                        synchronized (Updater.class) { pct = p; }
                        show(out, "loading");
                    }
                }
            } finally { h.disconnect(); }
            if (!hex(d.digest()).equalsIgnoreCase(apk.getString("sha256")) || !part.renameTo(f)) throw new Exception("checksum");
            show(out, "ready");
        } catch (Exception e) {
            part.delete();
            show(out, "error");
        }
    }

    /** True when the finished APK may be installed without any question (Android 12+, after the one-time permission). */
    static boolean canInstallQuietly(Context c) {
        return Build.VERSION.SDK_INT >= 31 && readyFile(c) != null && c.getPackageManager().canRequestPackageInstalls()
                && !"installing".equals(state) && !version.equals(prefs(c).getString("asks", ""));
    }

    /** Hands the APK to Android. The answer arrives in UpdateReceiver; on success the app is simply replaced. */
    static void install(Context ctx, boolean quiet, Out out) {
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            File f = readyFile(c);
            if (f == null) { check(c, true, out); return; }
            show(out, "installing");
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            int id = -1;
            try {
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(c.getPackageName());
                sp.setSize(f.length());
                if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                id = pi.createSession(sp);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (InputStream in = new FileInputStream(f); OutputStream o = s.openWrite("app", 0, f.length())) {
                        byte[] b = new byte[1 << 17];
                        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                        s.fsync(o);
                    }
                    Intent i = new Intent(c, UpdateReceiver.class).putExtra("quiet", quiet).putExtra("version", version);
                    s.commit(PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
                }
            } catch (Exception e) {
                if (id != -1) try { pi.abandonSession(id); } catch (Exception ignored) { }
                show(out, "error");
            }
        }, "install").start();
    }

    /** Back to "ready" after a refused or unfinished install. */
    static synchronized void notInstalled() { state = "ready"; }

    // ---- helpers ----

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(30000);
        h.setUseCaches(false);
        if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
        return h;
    }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection h = open(url);
        try (InputStream in = h.getInputStream()) { return readAll(in); } finally { h.disconnect(); }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toByteArray();
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    private static void wipe(File f) { Engine.wipe(f); }
}
