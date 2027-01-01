package com.ngerchev.linkomat;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import com.yausername.youtubedl_android.YoutubeDL;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.UUID;

/** What the interface (assets/www/index.html) can ask the phone to do. */
final class Bridge {
    private final MainActivity a;
    private volatile int look;   // number of the latest preview

    Bridge(MainActivity a) { this.a = a; }

    @JavascriptInterface
    public String items() { return Store.json(a); }

    @JavascriptInterface
    public void start(String url, String kind, String q) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", UUID.randomUUID().toString());
            o.put("url", url);
            o.put("kind", "mp3".equals(kind) ? "mp3" : "mp4");
            o.put("q", q);
            o.put("state", "queued");
            o.put("t", System.currentTimeMillis());
            Store.add(a, o);
        } catch (Exception e) { return; }
        a.runOnUiThread(() -> {
            a.askNotifications();
            DownloadService.kick(a);
        });
    }

    /** Looks a link up in the background and answers through window.onInfo(number, details or null). */
    @JavascriptInterface
    public void info(String url, int n) {
        stopInfo();
        look = n;
        new Thread(() -> {
            String j = Engine.info(a.getApplicationContext(), url, "info-" + n);
            if (look == n) a.js("window.onInfo&&window.onInfo(" + n + "," + j + ")");
        }, "preview").start();
    }

    @JavascriptInterface
    public void stopInfo() {
        int old = look;
        look = 0;
        if (old != 0) new Thread(() -> {
            try { YoutubeDL.getInstance().destroyProcessById("info-" + old); } catch (Exception ignored) { }
        }).start();
    }

    @JavascriptInterface
    public void copyText(String id) {
        String t = Store.field(a, id, "desc");
        if (t.isEmpty()) return;
        a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Линкомат", t));
        a.runOnUiThread(() -> Toast.makeText(a, "Текстът е копиран.", Toast.LENGTH_SHORT).show());
    }

    /** A new file out of a finished one. op: cut, fit, frames, audio. */
    @JavascriptInterface
    public void make(String id, String op, double from, double to, int mb) {
        JSONObject src = Store.find(a, id);
        ArrayList<Uri> l = uris(id);
        if (src == null || l.isEmpty()) return;
        try {
            JSONObject o = new JSONObject();
            o.put("id", UUID.randomUUID().toString());
            for (String k : new String[]{"url", "title", "by", "thumb"}) if (src.has(k)) o.put(k, src.get(k));
            o.put("kind", op.equals("frames") ? "img" : op.equals("audio") ? "mp3" : src.optString("kind"));
            o.put("op", op).put("from", l.get(0).toString()).put("a", from).put("b", to).put("mb", mb);
            o.put("state", "queued").put("t", System.currentTimeMillis());
            Store.add(a, o);
        } catch (Exception e) { return; }
        a.runOnUiThread(() -> DownloadService.kick(a));
    }

    @JavascriptInterface
    public String savedText(String id, String want) {
        String t = Engine.savedText(a, id, want);
        return t == null ? "" : t;
    }

    /** Answers through window.onText(id, want, text or null). */
    @JavascriptInterface
    public void fetchText(String id, String want) {
        new Thread(() -> {
            String t = Engine.fetchText(a.getApplicationContext(), id, want);
            a.js("window.onText&&window.onText(" + JSONObject.quote(id) + "," + JSONObject.quote(want) + "," + t + ")");
        }, "text").start();
    }

    @JavascriptInterface
    public String search(String words) { return Engine.search(a, words); }

    @JavascriptInterface
    public void copy(String t) {
        a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Линкомат", t));
        a.runOnUiThread(() -> Toast.makeText(a, "Текстът е копиран.", Toast.LENGTH_SHORT).show());
    }

    @JavascriptInterface
    public void shareText(String t) { go(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)); }

    @JavascriptInterface
    public void retry(String id) {
        Store.set(a, id, true, "state", "queued", "err", null, "detail", null, "pct", 0);
        a.runOnUiThread(() -> DownloadService.kick(a));
    }

    @JavascriptInterface
    public void cancel(String id) { new Thread(() -> DownloadService.cancel(a, id)).start(); }

    @JavascriptInterface
    public String clipboard() {
        ClipboardManager cm = a.getSystemService(ClipboardManager.class);
        ClipData d = cm.getPrimaryClip();
        if (d == null || d.getItemCount() == 0) return "";
        CharSequence s = d.getItemAt(0).coerceToText(a);
        return s == null ? "" : s.toString();
    }

    private ArrayList<Uri> uris(String id) {
        ArrayList<Uri> l = new ArrayList<>();
        JSONObject o = Store.find(a, id);
        JSONArray u = o == null ? null : o.optJSONArray("uris");
        for (int i = 0; u != null && i < u.length(); i++) l.add(Uri.parse(u.optString(i)));
        return l;
    }

    private String mime(String id) { String k = Store.field(a, id, "kind"); return k.equals("mp3") ? "audio/mpeg" : k.equals("img") ? "image/jpeg" : "video/mp4"; }

    @JavascriptInterface
    public void open(String id) {
        ArrayList<Uri> l = uris(id);
        if (l.isEmpty()) return;
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(l.get(0), mime(id)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        go(i);
    }

    @JavascriptInterface
    public void share(String id) {
        ArrayList<Uri> l = uris(id);
        if (l.isEmpty()) return;
        Intent i;
        if (l.size() == 1) i = new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, l.get(0));
        else i = new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, l);
        ClipData cd = ClipData.newRawUri("", l.get(0));
        for (int k = 1; k < l.size(); k++) cd.addItem(new ClipData.Item(l.get(k)));
        i.setClipData(cd);
        i.setType(mime(id)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        go(Intent.createChooser(i, null));
    }

    private void go(Intent i) {
        a.runOnUiThread(() -> {
            try { a.startActivity(i); }
            catch (Exception e) { Toast.makeText(a, "Няма приложение, което да отвори файла.", Toast.LENGTH_LONG).show(); }
        });
    }

    /** Removes the entry; with files=true also deletes the files this app saved. */
    @JavascriptInterface
    public void remove(String id, boolean files) {
        if (files) for (Uri u : uris(id)) {
            try { a.getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
        }
        Store.remove(a, id);
        Engine.dropText(a, id);
    }

    @JavascriptInterface
    public String version() { return "1.0." + Updater.webVersion(a); }

    /** The page started properly, so a freshly downloaded interface is kept. */
    @JavascriptInterface
    public void uiReady() { Updater.pageWorks(a); }

    @JavascriptInterface
    public void reloadUi() { a.runOnUiThread(a::loadPage); }

    @JavascriptInterface
    public String updateInfo() { return Updater.json(); }

    @JavascriptInterface
    public void checkUpdates() { Updater.check(a, true, a::js); }

    @JavascriptInterface
    public void installUpdate() { a.runOnUiThread(a::installUpdate); }

    @JavascriptInterface
    public String engine() { return Engine.version(a); }

    @JavascriptInterface
    public void updateEngine() {
        new Thread(() -> {
            boolean fresh = Engine.update(a.getApplicationContext(), 0, false);
            a.js("window.onEngine&&window.onEngine(" + fresh + ")");
        }).start();
    }
}
