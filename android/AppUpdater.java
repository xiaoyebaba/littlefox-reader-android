package cn.littlefox.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.ProgressBar;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

final class AppUpdater {
    private static final String RELEASES = "https://github.com/xiaoyebaba/littlefox-reader-android/releases/";
    private static final int MAX_APK_BYTES = 100 * 1024 * 1024;
    static final int INSTALL_PERMISSION = 71;
    private final Activity activity;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean busy;
    private boolean awaitingPermission;
    private AlertDialog dialog;
    private Release pendingOffer;

    AppUpdater(Activity activity, Bundle state) {
        this.activity = activity;
        awaitingPermission = state != null && state.getBoolean("updatePermissionPending");
    }

    void save(Bundle state) { state.putBoolean("updatePermissionPending", awaitingPermission); }

    void check(boolean manual) {
        if (busy || awaitingPermission) return;
        busy = true;
        worker.execute(() -> {
            try {
                Release release = fetchRelease();
                boolean newer = release.code > versionCode(packageInfo());
                done(() -> {
                    if (newer) {
                        pendingOffer = release;
                        showPendingOffer();
                    } else if (manual) {
                        toast("当前已是最新版本 " + release.name);
                    }
                });
            } catch (Exception error) {
                android.util.Log.w("LittleFoxUpdate", "Update check failed", error);
                done(() -> { if (manual) toast("检查更新失败，请确认可以访问 GitHub 后重试"); });
            }
        });
    }

    void showPendingOffer() {
        if (pendingOffer == null || busy || !activity.hasWindowFocus() ||
                (dialog != null && dialog.isShowing())) return;
        Release release = pendingOffer;
        pendingOffer = null;
        offer(release);
    }

    private Release fetchRelease() throws Exception {
        HttpsURLConnection connection = connect(RELEASES + "latest/download/update.json");
        try (InputStream in = connection.getInputStream()) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) != -1;) {
                if (bytes.size() + n > 16384) throw new IOException("Update manifest too large");
                bytes.write(buffer, 0, n);
            }
            return new Release(new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)));
        } finally { connection.disconnect(); }
    }

    private void offer(Release release) {
        if (dialog != null && dialog.isShowing()) return;
        dialog = new AlertDialog.Builder(activity).setTitle("发现新版本 " + release.name)
            .setMessage("下载完成后，按 Android 的提示确认安装。")
            .setNegativeButton("稍后", null)
            .setPositiveButton("下载更新", (d, which) -> download(release)).show();
    }

    private void download(Release release) {
        if (busy) return;
        busy = true;
        ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        dialog = new AlertDialog.Builder(activity).setTitle("正在下载更新")
            .setView(progress).setCancelable(false).show();
        worker.execute(() -> {
            File verified = UpdateApkProvider.apk(activity);
            File partial = null;
            try {
                partial = File.createTempFile("littlefox-update-", ".apk", activity.getCacheDir());
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                HttpsURLConnection connection = connect(RELEASES + "download/v" + release.name + "/LittleFox.apk");
                try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(partial)) {
                    byte[] buffer = new byte[32768];
                    int size = 0;
                    int percent = -1;
                    for (int n; (n = in.read(buffer)) != -1;) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        size += n;
                        if (size > release.size) throw new IOException("Unexpected APK size");
                        out.write(buffer, 0, n);
                        digest.update(buffer, 0, n);
                        int nextPercent = (int) (100L * size / release.size);
                        if (nextPercent != percent) {
                            percent = nextPercent;
                            activity.runOnUiThread(() -> progress.setProgress(nextPercent));
                        }
                    }
                    if (size != release.size) throw new IOException("Incomplete APK");
                } finally { connection.disconnect(); }
                if (!MessageDigest.isEqual(digest.digest(), release.sha256)) throw new IOException("APK checksum mismatch");
                verifyPackage(partial, release.code);
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                android.system.Os.rename(partial.getAbsolutePath(), verified.getAbsolutePath());
                done(() -> { dialog.dismiss(); install(); });
            } catch (Exception error) {
                android.util.Log.w("LittleFoxUpdate", "Update download failed", error);
                done(() -> { dialog.dismiss(); toast("下载或校验失败，请稍后重试"); });
            } finally { if (partial != null) partial.delete(); }
        });
    }

    private PackageInfo packageInfo() throws PackageManager.NameNotFoundException {
        return activity.getPackageManager().getPackageInfo(activity.getPackageName(), signingFlags());
    }

    private static int signingFlags() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private void verifyPackage(File file, int expectedVersion) throws Exception {
        PackageInfo installed = packageInfo();
        PackageInfo update = activity.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), signingFlags());
        if (update == null || !installed.packageName.equals(update.packageName) ||
                versionCode(update) != expectedVersion || versionCode(update) <= versionCode(installed)) {
            throw new IOException("Unexpected package or version");
        }
        boolean sameSigner = Build.VERSION.SDK_INT >= 28
            ? installed.signingInfo != null && update.signingInfo != null && Arrays.equals(
                installed.signingInfo.getApkContentsSigners(), update.signingInfo.getApkContentsSigners())
            : installed.signatures != null && update.signatures != null && Arrays.equals(installed.signatures, update.signatures);
        if (!sameSigner) throw new IOException("APK signer mismatch");
    }

    private void install() {
        if (!UpdateApkProvider.apk(activity).isFile()) { toast("下载文件已失效，请重新检查更新"); return; }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            dialog = new AlertDialog.Builder(activity).setTitle("允许安装更新")
                .setMessage("在系统设置中开启「允许来自此来源的应用」，返回后即可确认安装。")
                .setNegativeButton("取消", null).setPositiveButton("打开设置", (d, which) -> {
                    try {
                        awaitingPermission = true;
                        activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName())), INSTALL_PERMISSION);
                    } catch (ActivityNotFoundException | SecurityException e) {
                        awaitingPermission = false;
                        toast("无法打开安装权限设置");
                    }
                }).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateApkProvider.URI,
            "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { activity.startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException e) { toast("无法启动 Android 安装器"); }
    }

    void permissionReturned() {
        if (!awaitingPermission) return;
        awaitingPermission = false;
        if (activity.getPackageManager().canRequestPackageInstalls()) install();
        else toast("未开启安装权限，可从检查更新重新开始");
    }

    private static HttpsURLConnection connect(String address) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects < 5; redirects++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null ||
                    (url.getPort() != -1 && url.getPort() != 443) ||
                    !("github.com".equals(host) || "release-assets.githubusercontent.com".equals(host) ||
                        "objects.githubusercontent.com".equals(host))) throw new IOException("Unexpected update URL");
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("User-Agent", "LittleFox-Android-Updater");
            boolean keep = false;
            try {
                int status = connection.getResponseCode();
                if (status == 200) { keep = true; return connection; }
                String location = connection.getHeaderField("Location");
                if (status < 300 || status >= 400 || location == null) throw new IOException("HTTP " + status);
                url = new URL(url, location);
            } finally { if (!keep) connection.disconnect(); }
        }
        throw new IOException("Too many redirects");
    }

    private void done(Runnable task) {
        activity.runOnUiThread(() -> {
            busy = false;
            if (!activity.isFinishing() && !activity.isDestroyed()) task.run();
        });
    }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_SHORT).show(); }

    void destroy() {
        worker.shutdownNow();
        if (dialog != null) dialog.dismiss();
    }

    private static final class Release {
        final int code, size;
        final String name;
        final byte[] sha256 = new byte[32];

        Release(JSONObject json) throws Exception {
            code = json.getInt("versionCode");
            size = json.getInt("apkBytes");
            name = json.getString("versionName");
            String hex = json.getString("sha256");
            if (code <= 0 || size <= 0 || size > MAX_APK_BYTES ||
                    !name.matches("[0-9]+\\.[0-9]+\\.[0-9]+") || !hex.matches("[a-fA-F0-9]{64}")) {
                throw new IOException("Invalid update manifest");
            }
            for (int i = 0; i < sha256.length; i++) sha256[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
    }
}
