package com.ngerchev.linkomat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Picks and reads the subtitles that a site offers. No Android screens or files here. */
final class Captions {
    private static final Pattern TIME = Pattern.compile("(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{3})\\s*-->\\s*(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{3})");

    private Captions() { }

    /** Returns {language key, "sub" or "auto"}, or null. want is "bg" or "orig". */
    static String[] pick(JSONObject info, String want) {
        JSONObject subs = info.optJSONObject("subtitles"), auto = info.optJSONObject("automatic_captions");
        List<String> s = keys(subs), a = keys(auto);
        if ("bg".equals(want)) {
            String k = starts(s, "bg", "bul");
            if (k != null) return new String[]{k, "sub"};
            k = starts(a, "bg", "bul");
            return k == null ? null : new String[]{k, "auto"};
        }
        String lang = info.isNull("language") ? "" : info.optString("language").split("-")[0];
        String k = lang.isEmpty() ? null : starts(s, lang);
        if (k != null) return new String[]{k, "sub"};
        for (String x : a) if (x.endsWith("-orig")) return new String[]{x, "auto"};
        k = lang.isEmpty() ? null : starts(a, lang);
        if (k != null) return new String[]{k, "auto"};
        k = starts(s, "en", "eng");
        if (k != null) return new String[]{k, "sub"};
        if (!s.isEmpty()) return new String[]{s.get(0), "sub"};
        // A long list is machine translations into every language, not what was said.
        return a.isEmpty() || a.size() > 5 ? null : new String[]{a.get(0), "auto"};
    }

    private static List<String> keys(JSONObject o) {
        List<String> l = new ArrayList<>();
        if (o != null) for (Iterator<String> i = o.keys(); i.hasNext(); ) {
            String k = i.next();
            if (!k.equals("live_chat")) l.add(k);
        }
        return l;
    }

    private static String starts(List<String> l, String... langs) {
        for (String g : langs) for (String k : l) if (k.equals(g)) return k;
        for (String g : langs) for (String k : l) if (k.startsWith(g + "-") && !k.endsWith("-orig")) return k;
        return null;
    }

    /** Reads json3, VTT or SRT into [{s: start, e: end, t: text}], in seconds, joined into readable pieces. */
    static JSONArray read(String file) throws JSONException {
        List<double[]> times = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        if (file.trim().startsWith("{")) {
            JSONArray ev = new JSONObject(file).optJSONArray("events");
            for (int i = 0; ev != null && i < ev.length(); i++) {
                JSONObject e = ev.getJSONObject(i);
                JSONArray g = e.optJSONArray("segs");
                if (g == null) continue;
                StringBuilder b = new StringBuilder();
                for (int k = 0; k < g.length(); k++) b.append(g.getJSONObject(k).optString("utf8"));
                double s = e.optDouble("tStartMs", 0) / 1000;
                put(times, texts, s, s + e.optDouble("dDurationMs", 2000) / 1000, b.toString());
            }
        } else {
            double[] now = null;
            StringBuilder b = new StringBuilder();
            for (String line : (file + "\n\n").split("\r?\n", -1)) {
                Matcher m = TIME.matcher(line);
                if (m.find()) { now = new double[]{sec(m, 1), sec(m, 5)}; b.setLength(0); }
                else if (line.trim().isEmpty()) {
                    if (now != null) put(times, texts, now[0], now[1], b.toString());
                    now = null;
                } else if (now != null) b.append(line).append(' ');
            }
        }
        return join(times, texts);
    }

    private static double sec(Matcher m, int g) {
        return (m.group(g) == null ? 0 : Integer.parseInt(m.group(g)) * 3600) + Integer.parseInt(m.group(g + 1)) * 60
                + Integer.parseInt(m.group(g + 2)) + Integer.parseInt(m.group(g + 3)) / 1000.0;
    }

    private static void put(List<double[]> times, List<String> texts, double s, double e, String t) {
        t = t.replaceAll("<[^>]*>", "").replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&#39;", "'").replace("&quot;", "\"").replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return;
        if (!texts.isEmpty() && texts.get(texts.size() - 1).equals(t)) { times.get(times.size() - 1)[1] = e; return; }
        times.add(new double[]{s, e});
        texts.add(t);
    }

    private static JSONArray join(List<double[]> times, List<String> texts) throws JSONException {
        JSONArray out = new JSONArray();
        StringBuilder b = new StringBuilder();
        double from = 0;
        for (int i = 0; i < texts.size(); i++) {
            if (b.length() == 0) from = times.get(i)[0];
            else b.append(' ');
            b.append(texts.get(i));
            boolean last = i == texts.size() - 1;
            double next = last ? Double.MAX_VALUE : times.get(i + 1)[0], end = Math.min(times.get(i)[1], next);
            if (last || b.length() > 110 || next - end > 1.5 || texts.get(i).matches(".*[.!?…]$")) {
                out.put(new JSONObject().put("s", round(from)).put("e", round(Math.max(end, from + 0.5))).put("t", b.toString()));
                b.setLength(0);
            }
        }
        return out;
    }

    private static double round(double d) { return Math.round(d * 100) / 100.0; }
}
