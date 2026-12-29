package com.minquankun.todoapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;

final class AndroidUpdates {
    private static final long CHECK_INTERVAL = 6 * 60 * 60 * 1000L;
    private static final long RETRY_INTERVAL = 15 * 60 * 1000L;
    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SharedPreferences prefs;
    private final View panel;
    private final TextView status;
    private final TextView details;
    private final Button action;
    private final Button recheck;
    private final Button banner;
    private final ProgressBar progress;
    private final String current;
    private final ConnectivityManager connectivity;
    private boolean networkRegistered;
    private boolean resumed;
    private boolean checking;
    private boolean downloading;
    private boolean ready;
    private boolean awaitingPermission;
    private boolean installOnResume;
    private boolean failed;
    private long lastAttempt;
    private String announced = "";
    private UpdateRelease available;
    private AlertDialog notice;
    private volatile HttpsURLConnection connection;
    private final Runnable poll = () -> check(false);
    private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) {
            handler.post(() -> { if (resumed) schedule(1500); });
        }
    };

    AndroidUpdates(Activity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("android-updater", Activity.MODE_PRIVATE);
        panel = activity.findViewById(R.id.update_panel);
        status = activity.findViewById(R.id.update_status);
        details = activity.findViewById(R.id.update_details);
        action = activity.findViewById(R.id.update_action);
        recheck = activity.findViewById(R.id.update_check);
        banner = activity.findViewById(R.id.update_banner);
        progress = activity.findViewById(R.id.update_progress);
        connectivity = (ConnectivityManager) activity.getSystemService(Activity.CONNECTIVITY_SERVICE);
        try {
            current = installed().versionName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
        ((TextView) activity.findViewById(R.id.update_current)).setText("Phiên bản hiện tại " + current);
        activity.findViewById(R.id.update_close).setOnClickListener(v -> close());
        activity.findViewById(R.id.offline_update).setOnClickListener(v -> open());
        banner.setOnClickListener(v -> open());
        recheck.setOnClickListener(v -> check(true));
        action.setOnClickListener(v -> { if (ready) install(); else download(); });
        // An installed upgrade removes its old installer on first launch. Only one private APK is retained.
        File apk = UpdateFileProvider.apk(activity);
        apk.delete();
        new File(apk.getParentFile(), "update.part.apk").delete();
        try {
            connectivity.registerDefaultNetworkCallback(network);
            networkRegistered = true;
        } catch (RuntimeException ignored) {
            // The foreground timer still works if network callbacks are unavailable.
        }
    }

    private void ui(Runnable task) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) task.run();
        });
    }

    String version() { return current; }

    void resume() {
        resumed = true;
        if (awaitingPermission) {
            awaitingPermission = false;
            if (activity.getPackageManager().canRequestPackageInstalls()) install();
            else status.setText("Chưa được phép cài cập nhật. Chọn “Cài bản cập nhật” để thử lại.");
        } else if (installOnResume) {
            installOnResume = false;
            install();
        }
        schedule(3500);
    }

    void pause() {
        resumed = false;
        handler.removeCallbacks(poll);
    }

    void destroy() {
        pause();
        if (notice != null) notice.dismiss();
        if (networkRegistered) connectivity.unregisterNetworkCallback(network);
        worker.shutdownNow();
        HttpsURLConnection active = connection;
        if (active != null) active.disconnect();
    }

    private void schedule(long delay) {
        handler.removeCallbacks(poll);
        if (resumed) handler.postDelayed(poll, delay);
    }

    void open() {
        panel.setVisibility(View.VISIBLE);
        if (!checking && !downloading && available == null) check(true);
    }

    boolean close() {
        if (panel.getVisibility() != View.VISIBLE) return false;
        panel.setVisibility(View.GONE);
        return true;
    }

    void check(boolean manual) {
        if (checking || downloading) return;
        long elapsed = android.os.SystemClock.elapsedRealtime() - lastAttempt;
        long interval = failed ? RETRY_INTERVAL : CHECK_INTERVAL;
        if (!manual && lastAttempt != 0 && elapsed < interval) {
            schedule(interval - elapsed);
            return;
        }
        checking = true;
        lastAttempt = android.os.SystemClock.elapsedRealtime();
        recheck.setEnabled(false);
        if (manual) status.setText("Đang kiểm tra phiên bản mới…");
        worker.execute(() -> {
            try {
                String json;
                HttpsURLConnection request = connect(UpdateRelease.API);
                try (InputStream in = request.getInputStream();
                     ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                    byte[] block = new byte[8192];
                    int count;
                    while ((count = in.read(block)) != -1) {
                        if (buffer.size() + count > 2 * 1024 * 1024) throw new IOException("Response too large");
                        buffer.write(block, 0, count);
                    }
                    json = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
                } finally {
                    request.disconnect();
                }
                UpdateRelease found = UpdateRelease.find(new JSONArray(json), current);
                ui(() -> {
                    failed = false;
                    checking = false;
                    recheck.setEnabled(true);
                    if (found != null) found(found, !manual);
                    else {
                        status.setText("Bạn đang dùng phiên bản mới nhất.");
                        available = null;
                        ready = false;
                        action.setVisibility(View.GONE);
                        banner.setVisibility(View.GONE);
                        details.setText("");
                        UpdateFileProvider.apk(activity).delete();
                    }
                    schedule(CHECK_INTERVAL);
                });
            } catch (Exception e) {
                ui(() -> {
                    failed = true;
                    checking = false;
                    recheck.setEnabled(true);
                    if (manual) status.setText("Chưa thể kiểm tra cập nhật. Kiểm tra kết nối mạng rồi thử lại.");
                    schedule(RETRY_INTERVAL);
                });
            }
        });
    }

    void found(UpdateRelease release, boolean notify) {
        if (available == null || !available.version.equals(release.version)) {
            ready = false;
            UpdateFileProvider.apk(activity).delete();
        }
        available = release;
        status.setText("Miku Todo " + release.version + " đã có bản mới.");
        details.setText("Bản cập nhật sẽ thay thế ứng dụng hiện tại và giữ dữ liệu của bạn.\n\n"
            + release.notes);
        action.setVisibility(View.VISIBLE);
        action.setText(ready ? "Cài bản cập nhật" : "Tải và cài cập nhật");
        banner.setText("Có Miku Todo " + release.version + " · Cập nhật");
        banner.setVisibility(View.VISIBLE);
        if (!notify || !resumed || panel.isShown() || announced.equals(release.version)
                || (release.version.equals(prefs.getString("later-version", ""))
                    && System.currentTimeMillis() < prefs.getLong("later-until", 0))) return;
        announced = release.version;
        notice = new AlertDialog.Builder(activity)
            .setTitle("Có phiên bản mới")
            .setMessage("Miku Todo " + release.version + " đã sẵn sàng. Cập nhật để nhận các cải tiến mới.")
            .setPositiveButton("Xem cập nhật", (dialog, which) -> open())
            .setNegativeButton("Để sau", (dialog, which) -> prefs.edit()
                .putString("later-version", release.version)
                .putLong("later-until", System.currentTimeMillis() + 24 * 60 * 60 * 1000L).apply())
            .show();
    }

    private HttpsURLConnection connect(String address) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects <= 6; redirects++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || (!"api.github.com".equals(host)
                    && !"github.com".equals(host) && !"release-assets.githubusercontent.com".equals(host)
                    && !"objects.githubusercontent.com".equals(host))) throw new IOException("Invalid host");
            HttpsURLConnection request = (HttpsURLConnection) url.openConnection();
            connection = request;
            request.setInstanceFollowRedirects(false);
            request.setUseCaches(false);
            request.setConnectTimeout(15000);
            request.setReadTimeout(30000);
            request.setRequestProperty("User-Agent", "MikuTodoAndroid/" + current);
            request.setRequestProperty("Accept", "api.github.com".equals(host)
                ? "application/vnd.github+json" : "application/octet-stream");
            int code;
            try {
                code = request.getResponseCode();
            } catch (IOException e) {
                request.disconnect();
                throw e;
            }
            if (code == 200) return request;
            String next = request.getHeaderField("Location");
            request.disconnect();
            if (code < 300 || code > 399 || next == null) throw new IOException("HTTP " + code);
            url = new URL(url, next);
        }
        throw new IOException("Too many redirects");
    }

    private void download() {
        if (available == null || downloading || checking) return;
        final UpdateRelease release = available;
        downloading = true;
        action.setEnabled(false);
        recheck.setEnabled(false);
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        status.setText("Đang tải bản cập nhật… Bạn có thể tiếp tục làm việc trong lúc tải.");
        worker.execute(() -> {
            File apk = UpdateFileProvider.apk(activity);
            File partial = new File(apk.getParentFile(), "update.part.apk");
            try {
                if (!apk.getParentFile().isDirectory() && !apk.getParentFile().mkdirs()) throw new IOException("Storage");
                HttpsURLConnection request = connect(release.url);
                try (InputStream in = request.getInputStream(); FileOutputStream out = new FileOutputStream(partial)) {
                    byte[] block = new byte[32768];
                    long total = 0;
                    int count, lastProgress = -1;
                    while ((count = in.read(block)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
                        total += count;
                        if (total > release.size) throw new IOException("Invalid size");
                        out.write(block, 0, count);
                        int percent = (int) (total * 100 / release.size);
                        if (percent != lastProgress) {
                            lastProgress = percent;
                            ui(() -> progress.setProgress(percent));
                        }
                    }
                } finally {
                    request.disconnect();
                }
                verify(partial, release);
                Files.move(partial.toPath(), apk.toPath(), StandardCopyOption.REPLACE_EXISTING);
                ui(() -> {
                    downloading = false;
                    ready = true;
                    action.setEnabled(true);
                    recheck.setEnabled(true);
                    action.setText("Cài bản cập nhật");
                    progress.setVisibility(View.GONE);
                    status.setText("Đã tải và xác minh bản cập nhật. Android sẽ yêu cầu bạn xác nhận cài đặt.");
                    if (resumed) install();
                    else installOnResume = true;
                });
            } catch (Exception e) {
                ui(() -> {
                    downloading = false;
                    action.setEnabled(true);
                    recheck.setEnabled(true);
                    progress.setVisibility(View.GONE);
                    status.setText("Chưa tải hoặc xác minh được bản cập nhật. Kiểm tra mạng và dung lượng rồi thử lại.");
                });
            } finally {
                partial.delete();
            }
        });
    }

    @SuppressWarnings("deprecation")
    private PackageInfo installed() throws PackageManager.NameNotFoundException {
        return activity.getPackageManager().getPackageInfo(activity.getPackageName(),
            Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signatures(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28
            ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
    }

    @SuppressWarnings("deprecation")
    void verify(File apk, UpdateRelease release) throws Exception {
        if (apk.length() != release.size) throw new IOException("Invalid size");
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(apk)) {
            byte[] block = new byte[32768];
            int count;
            while ((count = in.read(block)) != -1) hash.update(block, 0, count);
        }
        StringBuilder hex = new StringBuilder();
        for (byte value : hash.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        if (!release.sha256.equals(hex.toString())) throw new IOException("Invalid digest");
        PackageInfo next = activity.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(),
            Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
        PackageInfo old = installed();
        if (next == null || !old.packageName.equals(next.packageName) || !release.version.equals(next.versionName)
                || (Build.VERSION.SDK_INT >= 28 ? next.getLongVersionCode() <= old.getLongVersionCode()
                    : next.versionCode <= old.versionCode)) throw new IOException("Invalid package or version");
        Signature[] before = signatures(old), after = signatures(next);
        if (before == null || after == null || before.length == 0 || before.length != after.length)
            throw new IOException("Invalid signer");
        for (Signature signature : before) {
            boolean matches = false;
            for (Signature candidate : after) if (signature.equals(candidate)) matches = true;
            if (!matches) throw new IOException("Different signer");
        }
    }

    private void install() {
        if (!ready || available == null) return;
        if (!UpdateFileProvider.apk(activity).isFile()) {
            ready = false;
            action.setText("Tải và cài cập nhật");
            status.setText("Tệp cập nhật không còn trên thiết bị. Hãy tải lại.");
            return;
        }
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                status.setText("Cho phép Miku Todo cài ứng dụng từ nguồn này, rồi quay lại để tiếp tục cập nhật.");
                awaitingPermission = true;
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(UpdateFileProvider.URI, UpdateFileProvider.MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("Miku Todo update", UpdateFileProvider.URI));
            activity.startActivity(intent);
        } catch (RuntimeException e) {
            awaitingPermission = false;
            status.setText("Chưa thể mở trình cài đặt Android. Hãy chọn “Cài bản cập nhật” để thử lại.");
        }
    }
}
