package com.ngerchev.linkomat;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Makes new files out of a downloaded one, on the phone itself: a cut, a smaller copy, photos, sound. */
final class Tools {
    private static final Map<String, Process> RUNNING = new ConcurrentHashMap<>();

    private Tools() { }

    /** A failure whose text is meant for the user. */
    private static final class Plain extends Exception {
        Plain(String s) { super(s); }
    }

    static void kill(String id) {
        Process p = RUNNING.get(id);
        if (p != null) p.destroy();
    }

    /** item: op (cut, fit, frames, audio), from (uri), kind of the result, a, b (seconds), mb. Never throws. */
    static void run(Context c, JSONObject item, Runnable tick) {
        String id = item.optString("id"), op = item.optString("op"), kind = item.optString("kind");
        File dir = new File(c.getCacheDir(), "dl/" + id);
        try {
            Store.set(c, id, true, "state", "run", "pct", 0, "phase", "Подготвя", "err", null, "detail", null);
            tick.run();
            Engine.init(c);
            if (!dir.isDirectory() && !dir.mkdirs()) throw new Plain("Няма достатъчно място в телефона.");
            File in = new File(dir, "in");
            copy(c, Uri.parse(item.optString("from")), in);
            double len = length(in);
            if (len <= 0) throw new Plain("Файлът не може да се прочете.");
            String name = item.optString("title").replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
            if (name.length() > 80) name = name.substring(0, 80).trim();
            if (name.isEmpty()) name = "Линкомат";
            List<File> out = new ArrayList<>();
            double dur = len;

            if (op.equals("cut")) {
                double a = Math.max(0, item.optDouble("a", 0)), b = Math.min(len, item.optDouble("b", len));
                if (b - a < 0.3) throw new Plain("Избраният момент е извън файла. Дължината му е " + clock(len) + ".");
                dur = b - a;
                File f = new File(dir, name + " " + clock(a).replace(':', '.') + "-" + clock(b).replace(':', '.') + "." + kind);
                List<String> x = args("-ss", num(a), "-i", in.getPath(), "-t", num(dur));
                if (kind.equals("mp3")) add(x, "-vn", "-c:a", "libmp3lame", "-b:a", "192k");
                else add(x, "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart");
                x.add(f.getPath());
                ffmpeg(c, id, x, dur, "Изрязва", tick);
                out.add(f);
            } else if (op.equals("audio")) {
                File f = new File(dir, name + ".mp3");
                ffmpeg(c, id, args("-i", in.getPath(), "-vn", "-c:a", "libmp3lame", "-b:a", "192k", f.getPath()), len, "Вади звука", tick);
                out.add(f);
            } else if (op.equals("fit")) {
                out.add(fit(c, id, in, len, item.optInt("mb", 20), new File(dir, name + " " + item.optInt("mb", 20) + "MB.mp4"), tick));
            } else if (op.equals("frames")) {
                int n = 8;
                for (int i = 0; i < n; i++) {
                    File f = new File(dir, name + " " + (i + 1) + ".jpg");
                    ffmpeg(c, id, args("-ss", num(len * (i + 0.5) / n), "-i", in.getPath(), "-frames:v", "1", "-q:v", "2", f.getPath()), 0, "Вади снимки " + (i + 1) + "/" + n, tick);
                    if (f.length() > 0) out.add(f);
                }
                dur = 0;
                if (out.isEmpty()) throw new Plain("В този файл няма картина.");
            }
            if (cancelled(c, id)) return;
            JSONArray uris = new JSONArray();
            long size = 0;
            for (File f : out) {
                size += f.length();
                uris.put(Engine.publish(c, f, kind).toString());
            }
            Store.set(c, id, true, "state", "done", "uris", uris, "size", size, "dur", dur, "phase", null);
        } catch (Exception e) {
            if (cancelled(c, id)) return;
            String m = String.valueOf(e.getMessage());
            Store.set(c, id, true, "state", "fail", "err", e instanceof Plain ? m
                            : e instanceof FileNotFoundException || e instanceof SecurityException ? "Файлът вече го няма в телефона."
                            : m.contains("No space left") ? "Няма достатъчно място в телефона." : "Обработката не се получи.",
                    "detail", e instanceof Plain ? null : m);
        } finally {
            Engine.wipe(dir);
            tick.run();
        }
    }

    private static File fit(Context c, String id, File in, double len, int mb, File f, Runnable tick) throws Exception {
        long goal = mb * 1_000_000L;
        if (in.length() <= goal) throw new Plain("Видеото и без това е под " + mb + " MB. Сподели го направо.");
        double total = goal * 0.95 * 8 / 1000 / len;      // kilobits a second for picture and sound together
        for (int round = 0; round < 3; round++) {
            int sound = total > 500 ? 96 : total > 250 ? 64 : 40, v = (int) total - sound;
            if (v < 60) throw new Plain("Видеото е твърде дълго за " + mb + " MB. Избери по-голям размер или първо изрежи част.");
            int side = v < 350 ? 360 : v < 900 ? 480 : v < 2200 ? 720 : 1080;
            String scale = "scale=w='if(gt(iw,ih),-2,trunc(min(iw," + side + ")/2)*2)':h='if(gt(iw,ih),trunc(min(ih," + side + ")/2)*2,-2)'";
            ffmpeg(c, id, args("-i", in.getPath(), "-vf", scale, "-c:v", "libx264", "-preset", "veryfast", "-b:v", v + "k",
                    "-maxrate", v * 5 / 4 + "k", "-bufsize", v * 2 + "k", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", sound + "k",
                    "-movflags", "+faststart", f.getPath()), len, round == 0 ? "Смалява до " + mb + " MB" : "Доизглажда размера", tick);
            if (f.length() <= goal) return f;
            total *= 0.93 * goal / f.length();
        }
        throw new Plain("Не успях да го събера в " + mb + " MB. Избери по-голям размер.");
    }

    // ---- ffmpeg ----

    private static List<String> args(String... a) { return new ArrayList<>(Arrays.asList(a)); }

    private static void add(List<String> l, String... a) { l.addAll(Arrays.asList(a)); }

    /** The same program and libraries that the download engine unpacks. */
    private static void ffmpeg(Context c, String id, List<String> args, double len, String phase, Runnable tick) throws Exception {
        if (cancelled(c, id)) throw new Exception("cancelled");
        Store.set(c, id, false, "phase", phase, "pct", 0);
        tick.run();
        List<String> cmd = args(new File(c.getApplicationInfo().nativeLibraryDir, "libffmpeg.so").getPath(),
                "-hide_banner", "-nostdin", "-y", "-v", "error", "-progress", "pipe:1", "-nostats");
        cmd.addAll(args);
        File packs = new File(c.getNoBackupFilesDir(), "youtubedl-android/packages");
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        pb.environment().put("LD_LIBRARY_PATH", packs + "/python/usr/lib:" + packs + "/ffmpeg/usr/lib");
        pb.environment().put("TMPDIR", c.getCacheDir().getPath());
        Process p = pb.start();
        RUNNING.put(id, p);
        StringBuilder err = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            int last = 0;
            for (String s; (s = r.readLine()) != null; ) {
                if (s.startsWith("out_time_us=") && len > 0) {
                    try {
                        int pct = (int) Math.min(99, Long.parseLong(s.substring(12).trim()) / 10000 / len);
                        if (pct > last) { last = pct; Store.set(c, id, false, "pct", pct); tick.run(); }
                    } catch (NumberFormatException ignored) { }
                } else if (!s.matches("[a-z_0-9]+=.*") && err.length() < 600) err.append(s).append('\n');
            }
            int code = p.waitFor();
            if (code != 0) throw new Exception("ffmpeg " + code + ": " + err);
        } finally {
            RUNNING.remove(id);
            p.destroy();
        }
    }

    private static void copy(Context c, Uri u, File to) throws Exception {
        try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(to)) {
            if (in == null) throw new FileNotFoundException();
            byte[] b = new byte[1 << 17];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        }
    }

    private static double length(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getPath());
            return Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) / 1000.0;
        } catch (Exception e) {
            return 0;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    private static boolean cancelled(Context c, String id) {
        String s = Store.field(c, id, "state");
        return s.isEmpty() || "cancel".equals(s);
    }

    private static String num(double d) { return String.format(Locale.ROOT, "%.3f", d); }

    private static String clock(double d) {
        int s = (int) d;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }
}
