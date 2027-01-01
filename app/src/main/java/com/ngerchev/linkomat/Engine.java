package com.ngerchev.linkomat;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;

/** Runs yt-dlp + ffmpeg and puts the result in the phone's Music / Movies folders. Worker thread only. */
final class Engine {
    private static final long HOUR = 3600_000L;
    private static final Pattern PCT = Pattern.compile("\\[download\\]\\s+([\\d.]+)%");
    private static final Pattern FRAG = Pattern.compile("\\(frag (\\d+)/(\\d+)\\)");
    private static final String META = "@@M@@";
    private static final String FILE = "@@F@@";
    private static boolean ready;

    private Engine() { }

    static synchronized void init(Context c) throws Exception {
        if (ready) return;
        YoutubeDL.getInstance().init(c);
        FFmpeg.getInstance().init(c);
        ready = true;
    }

    static String version(Context c) {
        String v = YoutubeDL.getInstance().version(c);
        return v == null ? "" : v;
    }

    /** Sites change often; the engine replaces itself with the newest official yt-dlp. */
    static synchronized boolean update(Context c, long notWithin, boolean nightly) {
        SharedPreferences p = c.getSharedPreferences("linkomat", 0);
        String key = nightly ? "upd_nightly" : "upd";
        if (System.currentTimeMillis() - p.getLong(key, 0) < notWithin) return false;
        try {
            init(c);
            YoutubeDL.UpdateStatus s = YoutubeDL.getInstance().updateYoutubeDL(c,
                    nightly ? YoutubeDL.UpdateChannel._NIGHTLY : YoutubeDL.UpdateChannel._STABLE);
            // After a repair from the nightly channel stay on it until the next regular check.
            p.edit().putLong(key, System.currentTimeMillis()).putLong("upd", System.currentTimeMillis()).apply();
            return s == YoutubeDL.UpdateStatus.DONE;
        } catch (Exception e) {
            return false;
        }
    }

    /** Downloads one item. Never throws: the outcome is written into the store. */
    static void run(Context c, JSONObject item, Runnable tick) {
        String id = item.optString("id");
        File dir = new File(c.getCacheDir(), "dl/" + id);
        try {
            Store.set(c, id, true, "state", "run", "pct", 0, "phase", "Подготвя", "err", null, "detail", null);
            tick.run();
            init(c);
            update(c, 72 * HOUR, false);

            List<File> files = new ArrayList<>();   // only files the engine reported as finished
            String error = attempt(c, item, dir, true, files, tick);
            if (files.isEmpty() && !wasCancelled(c, id) && worthRetry(error)) {
                Store.set(c, id, false, "pct", 0, "phase", "Обновява двигателя и пробва пак");
                tick.run();
                update(c, HOUR, true);
                wipe(dir);
                error = attempt(c, item, dir, false, files, tick);
            }
            if (wasCancelled(c, id)) return;

            if (files.isEmpty()) {
                Store.set(c, id, true, "state", "fail", "err", explain(error), "detail", tail(error));
                return;
            }
            Store.set(c, id, false, "phase", "Записва в телефона", "pct", 100);
            tick.run();
            JSONArray uris = new JSONArray();
            long size = 0;
            for (File f : files) {
                size += f.length();
                uris.put(publish(c, f, item.optString("kind")).toString());
            }
            String title = Store.field(c, id, "title");
            if (title.isEmpty()) title = files.get(0).getName().replaceFirst("\\.[^.]+$", "");
            Store.set(c, id, true, "state", "done", "uris", uris, "size", size, "title", title, "phase", null);
        } catch (Exception e) {
            if (!wasCancelled(c, id))
                Store.set(c, id, true, "state", "fail", "err", explain(String.valueOf(e.getMessage())), "detail", tail(String.valueOf(e)));
        } finally {
            wipe(dir);
            tick.run();
        }
    }

    /** Fills files; returns the engine's error text, empty when there was none. */
    private static String attempt(Context c, JSONObject item, File dir, boolean first, List<File> files, Runnable tick) throws Exception {
        String id = item.optString("id");
        boolean mp3 = "mp3".equals(item.optString("kind"));
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No space left: " + dir);

        YoutubeDLRequest r = new YoutubeDLRequest(item.optString("url"));
        for (String[] o : Options.build(dir.getAbsolutePath(), mp3, item.optString("q"), first)) {
            if (o.length == 1) r.addOption(o[0]); else r.addOption(o[0], o[1]);
        }
        final int[] part = {0};
        final int[] last = {-1};
        try {
            YoutubeDL.getInstance().execute(r, id, false, (p, eta, line) -> {
                if (line.startsWith(FILE)) files.add(new File(line.substring(FILE.length())));
                else onLine(c, id, mp3, line, part, last, tick);
                return Unit.INSTANCE;
            });
            return files.isEmpty() ? "is_live or nothing to download" : "";
        } catch (YoutubeDL.CanceledException e) {
            return "cancelled";
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    private static void onLine(Context c, String id, boolean mp3, String line, int[] part, int[] last, Runnable tick) {
        if (line.startsWith(META)) {
            try {
                JSONObject m = new JSONObject(line.substring(META.length()));
                // Only the first entry names the item when a post holds several videos.
                if (Store.field(c, id, "title").isEmpty())
                    Store.set(c, id, true, "title", m.optString("title"), "by", m.isNull("uploader") ? "" : m.optString("uploader"),
                            "dur", m.optDouble("duration", 0), "thumb", m.isNull("thumbnail") ? "" : m.optString("thumbnail"),
                            "desc", m.isNull("description") ? "" : cut(m.optString("description"), 2000));
                tick.run();
            } catch (Exception ignored) { }
            return;
        }
        if (line.startsWith("[download] Destination")) {
            part[0]++;
            last[0] = -1;
            Store.set(c, id, false, "pct", 0, "phase", !mp3 && part[0] == 2 ? "Изтегля звука" : "Изтегля");
            return;
        }
        if (line.startsWith("[ExtractAudio]")) Store.set(c, id, false, "pct", 100, "phase", "Прави MP3");
        else if (line.startsWith("[Merger]")) Store.set(c, id, false, "pct", 100, "phase", "Сглобява видеото");
        else if (line.startsWith("[VideoConvertor]") || line.startsWith("[VideoRemuxer]")) Store.set(c, id, false, "pct", 100, "phase", "Прави MP4");
        Matcher m = PCT.matcher(line);
        if (m.find()) {
            int p = (int) Float.parseFloat(m.group(1));
            // For streams in pieces the percentage jumps around; the piece count does not.
            Matcher f = FRAG.matcher(line);
            if (f.find()) p = Integer.parseInt(f.group(1)) * 100 / Math.max(1, Integer.parseInt(f.group(2)));
            if (p > last[0]) {
                last[0] = p;
                Store.set(c, id, false, "pct", p);
                tick.run();
            }
        }
    }

    /** Title, picture and length of a link as JSON, or null when the site gives nothing. Call off the main thread. */
    static String info(Context c, String url, String process) {
        try {
            init(c);
            YoutubeDLRequest r = new YoutubeDLRequest(url);
            for (String[] o : Options.info()) {
                if (o.length == 1) r.addOption(o[0]); else r.addOption(o[0], o[1]);
            }
            final String[] found = {null};
            YoutubeDL.getInstance().execute(r, process, false, (p, eta, line) -> {
                if (line.startsWith(META)) found[0] = line.substring(META.length());
                return Unit.INSTANCE;
            });
            return found[0] == null ? null : new JSONObject(found[0]).toString();
        } catch (Exception e) {
            return null;
        }
    }

    // ---- what is said in a video ----

    private static File textFile(Context c, String id, String want) { return new File(c.getFilesDir(), "text/" + id + "." + want + ".json"); }

    /** Saved text, or null. */
    static String savedText(Context c, String id, String want) {
        try { return read(textFile(c, id, want)); } catch (IOException e) { return null; }
    }

    static void dropText(Context c, String id) {
        textFile(c, id, "bg").delete();
        textFile(c, id, "orig").delete();
    }

    /** Gets the site's subtitles: {lang, auto, segs}. {none: true} when it has none; null on a failure. Off the main thread. */
    static String fetchText(Context c, String id, String want) {
        File dir = new File(c.getCacheDir(), "text-" + id + "-" + want);
        try {
            init(c);
            String url = Store.field(c, id, "url");
            final String[] found = {null};
            execute(url, Options.captionList(), "text-" + id + want, line -> {
                if (line.startsWith(META)) found[0] = line.substring(META.length());
            });
            if (found[0] == null) return null;
            String[] k = Captions.pick(new JSONObject(found[0]), want);
            if (k == null) return "{\"none\":true}";
            wipe(dir);
            if (!dir.mkdirs()) return null;
            execute(url, Options.captions(dir.getPath(), k[0], k[1].equals("auto")), "text-" + id + want, line -> { });
            File[] got = dir.listFiles();
            if (got == null || got.length == 0) return null;
            JSONArray segs = Captions.read(read(got[0]));
            if (segs.length() == 0) return "{\"none\":true}";
            String j = new JSONObject().put("lang", k[0]).put("auto", k[1].equals("auto")).put("segs", segs).toString();
            File to = textFile(c, id, want);
            to.getParentFile().mkdirs();
            try (OutputStream o = new java.io.FileOutputStream(to)) { o.write(j.getBytes("UTF-8")); }
            return j;
        } catch (Exception e) {
            return null;
        } finally {
            wipe(dir);
        }
    }

    /** {item id: {s, t}} with the first place where the words are said. */
    static String search(Context c, String words) {
        JSONObject out = new JSONObject();
        String q = words.trim().toLowerCase(Locale.ROOT);
        File[] l = new File(c.getFilesDir(), "text").listFiles();
        if (q.length() < 2 || l == null) return "{}";
        for (File f : l) try {
            String[] n = f.getName().split("\\.");
            String all = read(f);
            if (out.has(n[0])) continue;
            JSONArray segs = new JSONObject(all).getJSONArray("segs");
            for (int i = 0; i < segs.length(); i++) {
                JSONObject g = segs.getJSONObject(i);
                if (!g.optString("t").toLowerCase(Locale.ROOT).contains(q)) continue;
                out.put(n[0], g.put("want", n[1]));
                break;
            }
        } catch (Exception ignored) { }
        return out.toString();
    }

    private interface Line { void on(String line); }

    private static void execute(String url, List<String[]> options, String process, Line l) throws Exception {
        YoutubeDLRequest r = new YoutubeDLRequest(url);
        for (String[] o : options) {
            if (o.length == 1) r.addOption(o[0]); else r.addOption(o[0], o[1]);
        }
        YoutubeDL.getInstance().execute(r, process, false, (p, eta, line) -> {
            l.on(line);
            return Unit.INSTANCE;
        });
    }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toString("UTF-8");
        }
    }

    private static String cut(String s, int max) { return s.length() > max ? s.substring(0, max) + "…" : s; }

    private static boolean wasCancelled(Context c, String id) {
        String s = Store.field(c, id, "state");
        return s.isEmpty() || "cancel".equals(s);
    }

    private static boolean worthRetry(String e) {
        String s = e.toLowerCase(Locale.ROOT);
        return !(s.contains("unsupported url") || s.contains("is not a valid url") || s.contains("drm") || s.contains("private")
                || s.contains("no space left") || s.contains("is_live") || s.contains("failed to resolve") || s.contains("network is unreachable"));
    }

    static String explain(String e) {
        String s = e.toLowerCase(Locale.ROOT);
        if (s.contains("no space left")) return "Няма достатъчно място в телефона.";
        if (s.contains("failed to resolve") || s.contains("network is unreachable") || s.contains("timed out") || s.contains("no address associated"))
            return "Няма връзка със сайта. Провери интернета и опитай пак.";
        if (s.contains("is_live")) return "Няма какво да се свали. Ако е предаване на живо, опитай, след като свърши.";
        if (s.contains("drm")) return "Сайтът защитава това съдържание (DRM) и то не може да се сваля.";
        if (s.contains("unsupported url") || s.contains("is not a valid url")) return "На тази страница не намирам видео или звук.";
        if (s.contains("not a bot") || s.contains("429") || s.contains("rate-limit") || s.contains("rate limit") || s.contains("ip address is blocked"))
            return "Сайтът временно ограничава тази мрежа. Опитай след малко или смени Wi‑Fi с мобилни данни.";
        if (s.contains("private") || s.contains("log in") || s.contains("login") || s.contains("sign in") || s.contains("cookies"))
            return "Публикацията иска вход в профил. Линкомат сваля само публично съдържание.";
        if (s.contains("not available") || s.contains("unavailable") || s.contains("404") || s.contains("removed"))
            return "Видеото е изтрито или не е достъпно от България.";
        return "Сайтът не даде файла. Опитай пак или обнови двигателя от настройките.";
    }

    private static String tail(String s) {
        s = s.trim();
        int i = s.lastIndexOf("ERROR:");
        if (i >= 0) s = s.substring(i);
        return s.length() > 600 ? s.substring(0, 600) + "…" : s;
    }

    /** Puts a finished file in Music, Movies or Pictures / Линкомат. kind: mp3, mp4 or img. */
    static Uri publish(Context c, File f, String kind) throws IOException {
        boolean mp3 = "mp3".equals(kind), img = "img".equals(kind);
        ContentResolver cr = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
        v.put(MediaStore.MediaColumns.MIME_TYPE, mp3 ? "audio/mpeg" : img ? "image/jpeg" : "video/mp4");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, (mp3 ? Environment.DIRECTORY_MUSIC : img ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_MOVIES) + "/Линкомат");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri base = mp3 ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : img ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri u = cr.insert(base, v);
        if (u == null) throw new IOException("MediaStore insert failed");
        try (InputStream in = new FileInputStream(f); OutputStream out = cr.openOutputStream(u)) {
            if (out == null) throw new IOException("MediaStore open failed");
            byte[] b = new byte[1 << 17];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        } catch (IOException e) {
            cr.delete(u, null, null);
            throw e;
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(u, done, null, null);
        return u;
    }

    static void wipe(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File x : in) wipe(x);
        f.delete();
    }
}
