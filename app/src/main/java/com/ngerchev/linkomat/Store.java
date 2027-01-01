package com.ngerchev.linkomat;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The list of downloads, newest first. Kept in preferences so it survives restarts. */
final class Store {
    private static final int MAX = 300;
    private static List<JSONObject> items;
    /** Set by the open screen; called after every change. */
    static volatile Runnable onChange;

    private Store() { }

    private static void load(Context c) {
        if (items != null) return;
        items = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(c.getSharedPreferences("linkomat", 0).getString("items", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                // The process died in the middle of this one.
                if ("run".equals(o.optString("state")) || "queued".equals(o.optString("state"))) {
                    o.put("state", "fail");
                    o.put("err", "Прекъснато е, защото приложението беше спряно.");
                }
                items.add(o);
            }
        } catch (JSONException ignored) { }
    }

    private static void save(Context c) {
        c.getSharedPreferences("linkomat", 0).edit().putString("items", new JSONArray(items).toString()).apply();
    }

    private static void changed() {
        Runnable r = onChange;
        if (r != null) r.run();
    }

    static synchronized String json(Context c) {
        load(c);
        return new JSONArray(items).toString();
    }

    static void add(Context c, JSONObject o) {
        synchronized (Store.class) {
            load(c);
            items.add(0, o);
            while (items.size() > MAX) items.remove(items.size() - 1);
            save(c);
        }
        changed();
    }

    /** Changes fields given as key, value, key, value… A null value removes the key. */
    static void set(Context c, String id, boolean persist, Object... kv) {
        synchronized (Store.class) {
            JSONObject o = find(c, id);
            if (o == null) return;
            try {
                for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
            } catch (JSONException ignored) { }
            if (persist) save(c);
        }
        changed();
    }

    static synchronized JSONObject find(Context c, String id) {
        load(c);
        for (JSONObject o : items) if (id.equals(o.optString("id"))) return o;
        return null;
    }

    static synchronized String field(Context c, String id, String key) {
        JSONObject o = find(c, id);
        return o == null ? "" : o.optString(key, "");
    }

    /** Oldest waiting download, or null. */
    static synchronized JSONObject nextQueued(Context c) {
        load(c);
        for (int i = items.size() - 1; i >= 0; i--)
            if ("queued".equals(items.get(i).optString("state"))) return items.get(i);
        return null;
    }

    /** True while something is being downloaded or waits its turn. */
    static synchronized boolean busy(Context c) {
        load(c);
        for (JSONObject o : items) if ("run".equals(o.optString("state")) || "queued".equals(o.optString("state"))) return true;
        return false;
    }

    static void remove(Context c, String id) {
        synchronized (Store.class) {
            JSONObject o = find(c, id);
            if (o != null) items.remove(o);
            save(c);
        }
        changed();
    }
}
