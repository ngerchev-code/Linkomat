package com.ngerchev.linkomat;

import java.util.ArrayList;
import java.util.List;

/** yt-dlp options. No Android classes here, so this can be tested on a computer. */
final class Options {
    private Options() { }

    static List<String[]> build(String dir, boolean mp3, String q, boolean first) {
        List<String[]> o = new ArrayList<>();
        add(o, "-o", dir + "/%(title).150B.%(ext)s");
        add(o, "--no-playlist");
        add(o, "-I", "1:20");               // a post with several videos gives all; a huge playlist stops at 20
        add(o, "--match-filters", "!is_live");
        add(o, "--no-mtime");
        add(o, "--newline");
        add(o, "--no-quiet");
        add(o, "--progress");
        add(o, "--no-simulate");
        add(o, "--socket-timeout", "25");
        add(o, "--retries", "5");
        add(o, "--concurrent-fragments", "4");
        add(o, "--print", "before_dl:@@M@@%(.{title,uploader,duration,thumbnail,description})j");
        add(o, "--print", "after_move:@@F@@%(filepath)s");
        add(o, "--embed-metadata");
        if (mp3) {
            add(o, "-f", "ba/b");
            add(o, "-x");
            add(o, "--audio-format", "mp3");
            add(o, "--audio-quality", ("320".equals(q) || "128".equals(q) ? q : "192") + "K");
            if (first) {
                add(o, "--embed-thumbnail");
                add(o, "--convert-thumbnails", "jpg");
            }
        } else {
            boolean best = !("1080".equals(q) || "720".equals(q) || "480".equals(q));
            add(o, "-f", "bv*+ba/b/bv*");
            // H.264 + AAC where the site has them: plays in every gallery, TV and Viber.
            add(o, "-S", (best ? "res" : "res:" + q) + ",vcodec:h264,acodec:aac");
            add(o, "--merge-output-format", "mp4");
            // Repacking is instant; the second attempt re-encodes old formats that MP4 cannot hold.
            add(o, first ? "--remux-video" : "--recode-video", "mp4");
        }
        return o;
    }

    /** Only reads title, picture and length, downloads nothing. */
    static List<String[]> info() {
        List<String[]> o = new ArrayList<>();
        add(o, "--no-playlist");
        add(o, "-I", "1");
        add(o, "--skip-download");
        add(o, "--ignore-no-formats-error");
        add(o, "--socket-timeout", "15");
        add(o, "--print", "@@M@@%(.{title,uploader,duration,thumbnail,is_live})j");
        return o;
    }

    /** First question: which subtitles exist. */
    static List<String[]> captionList() {
        List<String[]> o = new ArrayList<>();
        add(o, "--no-playlist");
        add(o, "-I", "1");
        add(o, "--skip-download");
        add(o, "--ignore-no-formats-error");
        add(o, "--socket-timeout", "20");
        add(o, "--print", "@@M@@%(.{language,subtitles,automatic_captions})j");
        return o;
    }

    static List<String[]> captions(String dir, String lang, boolean auto) {
        List<String[]> o = new ArrayList<>();
        add(o, "-o", dir + "/t.%(ext)s");
        add(o, "--no-playlist");
        add(o, "-I", "1");
        add(o, "--skip-download");
        add(o, "--ignore-no-formats-error");
        add(o, "--socket-timeout", "20");
        add(o, auto ? "--write-auto-subs" : "--write-subs");
        add(o, "--sub-langs", lang);
        add(o, "--sub-format", "json3/vtt/srt/best");
        return o;
    }

    private static void add(List<String[]> o, String... a) { o.add(a); }
}
