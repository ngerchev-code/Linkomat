package com.ngerchev.linkomat;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.Collections;

/** Hosts the interface and receives links shared from other apps. */
public class MainActivity extends Activity {
    private static final String PAGE = "https://appassets.androidplatform.net/www/index.html";
    /** Set while the screen is in front of the user. */
    static MainActivity visible;
    private boolean wantsInstall;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable push = () -> eval("window.onItems&&window.onItems(" + Store.json(this) + ")");
    private WebView web;
    private boolean ready;
    private String shared;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.setBackgroundColor(getColor(R.color.sky));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                ready = true;
                deliver();
                if (Updater.newerPageWaits(MainActivity.this)) eval("window.onWebUpdate&&window.onWebUpdate()");
            }

            /** The page and its fonts come from the app itself; nothing at this address goes to the network. */
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!"appassets.androidplatform.net".equals(u.getHost())) return null;
                String path = String.valueOf(u.getPath());
                try {
                    if (path.equals("/www/index.html")) return new WebResourceResponse("text/html", "utf-8", 200, "OK",
                            Collections.singletonMap("Cache-Control", "no-store"), Updater.page(MainActivity.this));
                    if (path.startsWith("/www/fonts/") && !path.contains(".."))
                        return new WebResourceResponse("font/woff2", null, getAssets().open(path.substring(1)));
                } catch (Exception ignored) { }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) { }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(this), "Android");
        setContentView(web);
        if (state == null) take(getIntent());
        loadPage();
        // Unpack the engine early, so the first download starts quickly.
        new Thread(() -> {
            try { Engine.init(getApplicationContext()); } catch (Exception ignored) { }
        }).start();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        take(i);
        deliver();
    }

    private void take(Intent i) {
        if (i != null && Intent.ACTION_SEND.equals(i.getAction())) shared = i.getStringExtra(Intent.EXTRA_TEXT);
    }

    private void deliver() {
        if (!ready || shared == null) return;
        eval("window.onShared&&window.onShared(" + JSONObject.quote(shared) + ")");
        shared = null;
    }

    void loadPage() {
        ready = false;
        if (web != null) web.loadUrl(PAGE);
    }

    /** From the "Инсталирай" button. The first time Android asks to allow installs from this app. */
    void installUpdate() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            wantsInstall = true;
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) { wantsInstall = false; }
            return;
        }
        Updater.install(this, false, this::js);
    }

    void eval(String code) { if (web != null) web.evaluateJavascript(code, null); }

    void js(String code) { ui.post(() -> eval(code)); }

    @Override
    protected void onStart() {
        super.onStart();
        // Several quick changes become one refresh.
        Store.onChange = () -> { ui.removeCallbacks(push); ui.postDelayed(push, 60); };
        if (ready) push.run();
        visible = this;
        if (wantsInstall) {
            wantsInstall = false;
            if (getPackageManager().canRequestPackageInstalls()) { installUpdate(); return; }
        }
        Updater.check(this, false, this::js);
    }

    @Override
    protected void onStop() {
        Store.onChange = null;
        ui.removeCallbacks(push);
        visible = null;
        super.onStop();
        // Left the app with an update ready and nothing downloading: replace it now, unnoticed.
        if (!wantsInstall && !Store.busy(this) && Updater.canInstallQuietly(this)) Updater.install(this, true, this::js);
    }

    @Override
    protected void onDestroy() {
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack?window.onBack():false", v -> { if (!"true".equals(v)) moveTaskToBack(true); });
    }

    void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }
}
