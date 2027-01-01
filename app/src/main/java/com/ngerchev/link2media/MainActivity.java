package com.ngerchev.link2media;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

/** Hosts the interface and receives links shared from other apps. */
public class MainActivity extends Activity {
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
        s.setAllowFileAccess(true);
        web.setBackgroundColor(getColor(R.color.sky));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                ready = true;
                deliver();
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
        web.loadUrl("file:///android_asset/www/index.html");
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

    void eval(String code) { if (web != null) web.evaluateJavascript(code, null); }

    void js(String code) { ui.post(() -> eval(code)); }

    @Override
    protected void onStart() {
        super.onStart();
        // Several quick changes become one refresh.
        Store.onChange = () -> { ui.removeCallbacks(push); ui.postDelayed(push, 60); };
        if (ready) push.run();
    }

    @Override
    protected void onStop() {
        Store.onChange = null;
        ui.removeCallbacks(push);
        super.onStop();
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
