package com.ngerchev.linkomat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** Android's answer to an install started by Updater. */
public class UpdateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_SUCCESS) return;
        MainActivity a = MainActivity.visible;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // This phone wants a confirmation: show it only while the user is in the app, and stop trying quietly.
            Updater.prefs(c).edit().putString("asks", i.getStringExtra("version")).apply();
            Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (a != null && ask != null && !i.getBooleanExtra("quiet", false)) a.startActivity(ask);
            else {
                int id = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
                try { c.getPackageManager().getPackageInstaller().abandonSession(id); } catch (Exception ignored) { }
            }
        }
        Updater.notInstalled();
        if (a != null) a.js("window.onUpdate&&window.onUpdate(" + Updater.json() + ")");
    }
}
