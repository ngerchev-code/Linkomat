package com.ngerchev.linkomat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

import com.yausername.youtubedl_android.YoutubeDL;

import org.json.JSONObject;

/** Keeps downloads going while the app is in the background. One at a time, in order. */
public class DownloadService extends Service {
    private static final int LIVE = 1;
    private Thread worker;
    private long lastNote;

    static void kick(Context c) { c.startForegroundService(new Intent(c, DownloadService.class)); }

    /** Call off the main thread. */
    static void cancel(Context c, String id) {
        Store.set(c, id, true, "state", "cancel", "phase", null);
        Tools.kill(id);
        try { YoutubeDL.getInstance().destroyProcessById(id); } catch (Exception ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("live", "Сваляне в момента", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("done", "Готови файлове", NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        startForeground(LIVE, live("Линкомат", "Подготвя", 0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        synchronized (this) {
            if (worker == null) {
                worker = new Thread(this::work, "downloads");
                worker.start();
            }
        }
        return START_NOT_STICKY;
    }

    private void work() {
        while (true) {
            JSONObject next;
            synchronized (this) {
                next = Store.nextQueued(this);
                if (next == null) {
                    worker = null;
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf();
                    return;
                }
            }
            String id = next.optString("id");
            if (next.optString("op").isEmpty()) Engine.run(this, next, () -> tick(id));
            else Tools.run(this, next, () -> tick(id));
            finished(id);
        }
    }

    private void tick(String id) {
        long now = System.currentTimeMillis();
        if (now - lastNote < 700) return;
        lastNote = now;
        String t = Store.field(this, id, "title");
        int p = 0;
        try { p = Integer.parseInt(Store.field(this, id, "pct")); } catch (NumberFormatException ignored) { }
        getSystemService(NotificationManager.class).notify(LIVE, live(t.isEmpty() ? "Линкомат" : t, Store.field(this, id, "phase"), p, p == 0 || p == 100));
    }

    private void finished(String id) {
        String state = Store.field(this, id, "state");
        boolean ok = "done".equals(state);
        if (!ok && !"fail".equals(state)) return;
        String t = Store.field(this, id, "title");
        Notification n = base("done")
                .setContentTitle(t.isEmpty() ? "Линкомат" : t)
                .setContentText(ok ? ("mp3".equals(Store.field(this, id, "kind")) ? "MP3 е в Музика / Линкомат"
                        : "img".equals(Store.field(this, id, "kind")) ? "Снимките са в Снимки / Линкомат" : "MP4 е във Филми / Линкомат")
                        : Store.field(this, id, "err"))
                .setAutoCancel(true).build();
        getSystemService(NotificationManager.class).notify(id.hashCode(), n);
    }

    private Notification.Builder base(String channel) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notify).setColor(0xFF6B1136).setContentIntent(open);
    }

    private Notification live(String title, String text, int pct, boolean endless) {
        return base("live").setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
                .setProgress(100, pct, endless).build();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }
}
