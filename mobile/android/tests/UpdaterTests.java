package com.minquankun.todoapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import java.io.File;
import java.io.InputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

public final class UpdaterTests extends Instrumentation {
    private int assertions;

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }

    private void onUi(Runnable task) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> {
            try { task.run(); } catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError("UI test failed", failure.get());
    }

    private Object field(Object object, String name) throws Exception {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private JSONObject metadata(String version, File file) throws Exception {
        String name = "TodoApp_" + version + "_android.apk";
        String tag = "android-v" + version;
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath()))) {
            hash.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        }
        return new JSONObject().put("tag_name", tag).put("body", "Fixture release")
            .put("assets", new JSONArray().put(new JSONObject().put("name", name).put("state", "uploaded")
                .put("size", file.length()).put("digest", "sha256:" + hash)
                .put("browser_download_url", "https://github.com/MinQuan-kun/MikuTodo/releases/download/" + tag + "/" + name)));
    }

    private File asset(String name) throws Exception {
        File file = new File(getTargetContext().getCacheDir(), name);
        try (InputStream in = getContext().getAssets().open(name); FileOutputStream out = new FileOutputStream(file)) {
            byte[] bytes = new byte[8192];
            int n;
            while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
        }
        return file;
    }

    private void rejects(AndroidUpdates updater, File file, UpdateRelease release, String reason) throws Exception {
        try {
            updater.verify(file, release);
        } catch (java.io.IOException expected) {
            require(expected.getMessage().equals(reason), "Unexpected rejection " + expected);
            return;
        }
        throw new AssertionError("Accepted invalid APK " + reason);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            require("keep-me".equals(getTargetContext().getSharedPreferences("upgrade-test", 0)
                .getString("sentinel", "")), "Lost stored data");
            require(getTargetContext().getApplicationInfo().uid == getTargetContext()
                .getSharedPreferences("upgrade-test", 0).getInt("uid", -1), "Upgrade changed UID");
            require(CookieManager.getInstance().getCookie(Seed.ORIGIN).contains("upgrade_test=keep-me"), "Lost session cookie");
            CountDownLatch storage = new CountDownLatch(1);
            AtomicReference<String> stored = new AtomicReference<>();
            onUi(() -> {
                WebView web = new WebView(getTargetContext());
                web.getSettings().setJavaScriptEnabled(true);
                web.getSettings().setDomStorageEnabled(true);
                web.setWebViewClient(new WebViewClient() {
                    @Override public void onPageFinished(WebView view, String url) {
                        view.evaluateJavascript("localStorage.getItem('upgrade_test')", value -> {
                            stored.set(value); view.destroy(); storage.countDown();
                        });
                    }
                });
                web.loadDataWithBaseURL(Seed.ORIGIN, "<html>Upgrade test</html>", "text/html", "UTF-8", null);
            });
            require(storage.await(15, TimeUnit.SECONDS), "Storage check timed out");
            require("\"keep-me\"".equals(stored.get()), "Lost localStorage");

            MainActivity app = (MainActivity) startActivitySync(new Intent()
                .setClassName(getTargetContext(), "com.minquankun.todoapp.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            AndroidUpdates updater = (AndroidUpdates) field(app, "updates");
            onUi(updater::pause);
            require("3.1.3".equals(updater.version()), "Unexpected app version");
            require(!UpdateFileProvider.apk(app).exists(), "Obsolete installer retained");
            require(UpdateRelease.compare("3.10.0", "3.9.9") > 0, "Version comparison is lexical");
            File future = asset("future.apk"), wrong = asset("wrong-signer.apk"), old = asset("old.apk");
            JSONObject valid = metadata("3.1.4", future);
            JSONObject desktop = new JSONObject(valid.toString()).put("tag_name", "desktop-v99.0.0");
            JSONObject prerelease = new JSONObject(valid.toString()).put("prerelease", true);
            JSONObject draft = new JSONObject(valid.toString()).put("draft", true);
            JSONObject untrusted = new JSONObject(valid.toString());
            untrusted.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "https://example.com/malware.apk");
            JSONObject missingDigest = new JSONObject(valid.toString());
            missingDigest.getJSONArray("assets").getJSONObject(0).remove("digest");
            require(UpdateRelease.find(new JSONArray().put(desktop).put(prerelease).put(draft)
                .put(untrusted).put(missingDigest), "3.1.3") == null, "Accepted invalid release");
            require(UpdateRelease.find(new JSONArray().put(valid), "3.1.4") == null, "Reoffered installed version");
            UpdateRelease release = UpdateRelease.find(new JSONArray().put(valid).put(desktop), "3.1.3");
            require(release != null && release.version.equals("3.1.4"), "Failed to find Android release");
            updater.verify(future, release);
            assertions++;
            rejects(updater, wrong, UpdateRelease.find(new JSONArray().put(metadata("3.1.4", wrong)), "3.1.3"), "Different signer");
            rejects(updater, old, UpdateRelease.find(new JSONArray().put(metadata("3.1.2", old)), "3.1.1"), "Invalid package or version");
            File differentPackage = new File(getContext().getPackageCodePath());
            rejects(updater, differentPackage, UpdateRelease.find(new JSONArray()
                .put(metadata("3.1.4", differentPackage)), "3.1.3"), "Invalid package or version");
            byte[] altered = Files.readAllBytes(future.toPath());
            altered[altered.length / 2] ^= 1;
            File corrupt = new File(app.getCacheDir(), "corrupt.apk");
            Files.write(corrupt.toPath(), altered);
            rejects(updater, corrupt, release, "Invalid digest");
            ProviderInfo provider = app.getPackageManager().getProviderInfo(new ComponentName(app, UpdateFileProvider.class), 0);
            require(!provider.exported && provider.grantUriPermissions, "Provider exposes private APK");
            try {
                app.getContentResolver().openFileDescriptor(UpdateFileProvider.URI, "w");
                throw new AssertionError("Provider allows writes");
            } catch (SecurityException expected) { assertions++; }
            try {
                app.getContentResolver().openFileDescriptor(UpdateFileProvider.URI.buildUpon().path("/../secret").build(), "r");
                throw new AssertionError("Provider allows traversal");
            } catch (IllegalArgumentException expected) { assertions++; }
            onUi(() -> {
                updater.resume();
                updater.found(release, true);
                try {
                    AlertDialog notice = (AlertDialog) field(updater, "notice");
                    require(notice != null && notice.isShowing(), "Missing update notification");
                    notice.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            waitForIdleSync();
            onUi(() -> {
                require(app.findViewById(R.id.update_panel).isShown(), "Notification does not open update screen");
                require(((Button) app.findViewById(R.id.update_action)).getText().toString()
                    .contains("Tải và cài"), "Missing download button");
                updater.pause();
            });
            Files.copy(future.toPath(), UpdateFileProvider.apk(app).toPath());
            try (InputStream read = app.getContentResolver().openInputStream(UpdateFileProvider.URI)) {
                require(read.read() == 'P', "Installer cannot read APK");
            }
            Field ready = updater.getClass().getDeclaredField("ready");
            ready.setAccessible(true);
            ready.set(updater, true);
            onUi(() -> app.findViewById(R.id.update_action).performClick());
            result.putString("stream", "PASS " + assertions + " update and data-preservation assertions\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            android.util.Log.e("UpdaterTests", "Update tests failed", error);
            result.putString("stream", "FAIL " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
