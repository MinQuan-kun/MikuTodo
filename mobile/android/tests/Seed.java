package com.minquankun.todoapp;

import android.app.Instrumentation;
import android.app.Activity;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class Seed extends Instrumentation {
    static final String ORIGIN = "https://todoapp-rust.minquan-kun.workers.dev/";

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            getTargetContext().getSharedPreferences("upgrade-test", 0).edit()
                .putString("sentinel", "keep-me").putInt("uid", getTargetContext().getApplicationInfo().uid).commit();
            File directory = new File(getTargetContext().getFilesDir(), "updates");
            directory.mkdirs();
            try (FileOutputStream file = new FileOutputStream(new File(directory, "update.apk"))) {
                file.write(new byte[] {1, 2, 3});
            }
            CountDownLatch done = new CountDownLatch(1);
            runOnMainSync(() -> {
                CookieManager.getInstance().setCookie(ORIGIN, "upgrade_test=keep-me; Secure; Path=/; Max-Age=3600");
                CookieManager.getInstance().flush();
                WebView web = new WebView(getTargetContext());
                web.getSettings().setJavaScriptEnabled(true);
                web.getSettings().setDomStorageEnabled(true);
                web.setWebViewClient(new WebViewClient() {
                    @Override public void onPageFinished(WebView view, String url) {
                        view.evaluateJavascript("localStorage.setItem('upgrade_test', 'keep-me')", value -> {
                            // Chromium batches localStorage disk commits. Keep the renderer alive until it flushes.
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                                view.destroy();
                                done.countDown();
                            }, 6500);
                        });
                    }
                });
                web.loadDataWithBaseURL(ORIGIN, "<html>Upgrade test</html>", "text/html", "UTF-8", null);
            });
            if (!done.await(15, TimeUnit.SECONDS)) throw new AssertionError("WebView seed timed out");
            result.putString("stream", "PASS seeded existing app data\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "FAIL " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
