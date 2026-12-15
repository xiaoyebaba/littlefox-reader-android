package cn.littlefox.reader;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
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
    private static final int MAX_APK_BYTES = 200 * 1024 * 1024;
    static final int INSTALL_PERMISSION = 71;
    private final Activity activity;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean busy;
    private boolean awaitingPermission;
    private Dialog dialog;
    private Release pendingOffer;

    AppUpdater(Activity activity, Bundle state) {
        this.activity = activity;
        awaitingPermission = state != null && state.getBoolean("updatePermissionPending");
    }

    void save(Bundle state) { state.putBoolean("updatePermissionPending", awaitingPermission); }

    void check(boolean manual) {
        UpdateActivity page = activity instanceof UpdateActivity ? (UpdateActivity) activity : null;
        if (manual && page == null) {
            pendingOffer = null;
            activity.startActivity(new Intent(activity, UpdateActivity.class));
            return;
        }
        if (busy) return;
        if (awaitingPermission) {
            if (page != null) showInstallReady();
            return;
        }
        busy = true;
        if (page != null) page.showState("正在检查更新…", "", "", null, false);
        worker.execute(() -> {
            try {
                Release release = fetchRelease();
                boolean newer = release.code > versionCode(packageInfo());
                done(() -> {
                    if (page != null) {
                        if (newer) showAvailable(page, release);
                        else page.showState("已是最新版本", "", "重新检查", () -> check(true), false);
                    } else if (newer) {
                        pendingOffer = release;
                        showPendingOffer();
                    }
                });
            } catch (Exception error) {
                android.util.Log.w("LittleFoxUpdate", "Update check failed", error);
                done(() -> {
                    if (page != null) page.showState("检查更新失败", "请确认网络可以访问 GitHub。",
                        "重试", () -> check(true), false);
                });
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
        dialog = FoxTheme.prompt(activity, "发现新版本 " + release.name,
            "打开软件更新页查看并下载新版本。", "查看更新", () -> check(true));
    }

    private void showAvailable(UpdateActivity page, Release release) {
        page.showState("发现新版本 " + release.name, String.format(java.util.Locale.CHINA,
            "安装包 %.1f MB", release.size / (1024.0 * 1024)), "下载更新", () -> download(page, release), true);
    }

    private void download(UpdateActivity page, Release release) {
        if (busy) return;
        busy = true;
        page.downloadProgress(0, release.size);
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
                            activity.runOnUiThread(() -> {
                                if (!activity.isFinishing() && !activity.isDestroyed()) {
                                    page.downloadProgress(nextPercent, release.size);
                                }
                            });
                        }
                    }
                    if (size != release.size) throw new IOException("Incomplete APK");
                } finally { connection.disconnect(); }
                if (!MessageDigest.isEqual(digest.digest(), release.sha256)) throw new IOException("APK checksum mismatch");
                verifyPackage(partial, release.code);
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                android.system.Os.rename(partial.getAbsolutePath(), verified.getAbsolutePath());
                done(this::showInstallReady);
            } catch (Exception error) {
                android.util.Log.w("LittleFoxUpdate", "Update download failed", error);
                done(() -> page.showState("更新未下载完成", "下载或安装包校验失败，请重试。",
                    "重新下载", () -> download(page, release), true));
            } finally { if (partial != null) partial.delete(); }
        });
    }

    private void showInstallReady() {
        ((UpdateActivity) activity).showState("安装包已就绪", "下载和校验已完成，安装时请按 Android 提示确认。",
            "安装更新", this::install, true);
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
        UpdateActivity page = (UpdateActivity) activity;
        if (!UpdateApkProvider.apk(activity).isFile()) {
            page.showState("安装包已失效", "请重新检查并下载更新。", "检查更新", () -> check(true), false);
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            dialog = FoxTheme.prompt(activity, "允许安装更新",
                "在系统设置中开启「允许来自此来源的应用」，返回后即可确认安装。", "打开设置", () -> {
                    try {
                        awaitingPermission = true;
                        activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName())), INSTALL_PERMISSION);
                    } catch (ActivityNotFoundException | SecurityException e) {
                        awaitingPermission = false;
                        page.showState("无法打开安装权限设置", "", "重试安装", this::install, true);
                    }
                });
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateApkProvider.URI,
            "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { activity.startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException e) {
            page.showState("无法启动 Android 安装器", "", "重试安装", this::install, true);
        }
    }

    void permissionReturned() {
        if (!awaitingPermission) return;
        awaitingPermission = false;
        if (activity.getPackageManager().canRequestPackageInstalls()) install();
        else showInstallReady();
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
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(45000);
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
