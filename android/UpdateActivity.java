package cn.littlefox.reader;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;

public final class UpdateActivity extends Activity {
    private AppUpdater updater;
    private TextView status, detail;
    private ProgressBar progress;
    private Button primary, recheck;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        buildPage();
        updater = new AppUpdater(this, saved);
        updater.check(true);
    }

    private int dp(int value) { return FoxTheme.dp(this, value); }

    private void buildPage() {
        LinearLayout root = column();
        root.setBackgroundColor(FoxTheme.PAPER);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(6), dp(16), dp(6));
        bar.setBackgroundColor(Color.WHITE);
        Button back = FoxTheme.button(this, "‹", false, this::finish);
        back.setTextSize(24);
        back.setContentDescription("返回");
        bar.addView(back, new LinearLayout.LayoutParams(dp(48), -2));
        TextView title = FoxTheme.text(this, "软件更新", 20, FoxTheme.INK, true);
        title.setPadding(dp(12), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = column();
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        LinearLayout version = card(FoxTheme.MINT);
        version.addView(FoxTheme.text(this, "当前版本", 14, FoxTheme.MUTED, false));
        String name;
        try { name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) { name = "未知"; }
        version.addView(FoxTheme.text(this, name, 32, FoxTheme.INK, true));
        content.addView(version, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout update = card(Color.WHITE);
        status = FoxTheme.text(this, "正在检查更新…", 20, FoxTheme.INK, true);
        detail = FoxTheme.text(this, "", 15, FoxTheme.MUTED, false);
        update.addView(status);
        update.addView(detail, spaced(8));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(FoxTheme.GREEN));
        update.addView(progress, spaced(12));
        primary = FoxTheme.button(this, "检查更新", true, () -> updater.check(true));
        update.addView(primary, spaced(16));
        recheck = FoxTheme.button(this, "重新检查", false, () -> updater.check(true));
        update.addView(recheck, spaced(8));
        content.addView(update, spaced(12));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        root.requestApplyInsets();
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout card(int color) {
        LinearLayout card = column();
        card.setBackground(FoxTheme.rounded(this, color, 18));
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        return card;
    }

    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(top);
        return layout;
    }

    void showState(String title, String message, String actionLabel, Runnable action, boolean allowRecheck) {
        status.setText(title);
        detail.setText(message);
        detail.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        progress.setVisibility(View.GONE);
        primary.setVisibility(action == null ? View.GONE : View.VISIBLE);
        primary.setText(actionLabel);
        primary.setOnClickListener(action == null ? null : view -> action.run());
        recheck.setVisibility(allowRecheck ? View.VISIBLE : View.GONE);
    }

    void downloadProgress(int percent, int bytes) {
        showState(percent < 100 ? "正在下载更新" : "正在校验安装包", String.format(Locale.CHINA,
            "%d%% · %.1f MB", percent, bytes / (1024.0 * 1024)), "", null, false);
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(percent);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        updater.save(state);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == AppUpdater.INSTALL_PERMISSION) updater.permissionReturned();
    }

    @Override protected void onDestroy() {
        if (updater != null) updater.destroy();
        super.onDestroy();
    }
}
