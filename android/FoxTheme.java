package cn.littlefox.reader;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class FoxTheme {
    static final int GREEN = Color.rgb(18, 145, 111);
    static final int INK = Color.rgb(35, 57, 54);
    static final int MUTED = Color.rgb(85, 106, 99);
    static final int PAPER = Color.rgb(247, 248, 242);
    static final int MINT = 0xffe4f4ed;

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(Context context, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }

    static TextView text(Context context, String label, int size, int color, boolean bold) {
        TextView text = new TextView(context);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(null, Typeface.BOLD);
        return text;
    }

    static Button button(Context context, String label, boolean primary, Runnable action) {
        Button button = new Button(context);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(15);
        button.setTextColor(primary ? Color.WHITE : INK);
        button.setMinHeight(dp(context, 48));
        button.setMinWidth(dp(context, 48));
        button.setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10));
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24355950),
            rounded(context, primary ? GREEN : MINT, 16), null));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    static Dialog prompt(Activity owner, String title, String message, String confirm, Runnable action) {
        Dialog dialog = new Dialog(owner);
        LinearLayout content = new LinearLayout(owner);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(owner, 22);
        content.setPadding(padding, padding, padding, padding);
        content.addView(text(owner, title, 22, INK, true));
        TextView details = text(owner, message, 15, MUTED, false);
        details.setPadding(0, dp(owner, 10), 0, dp(owner, 18));
        content.addView(details);
        content.addView(button(owner, confirm, true, () -> { dialog.dismiss(); action.run(); }),
            new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams secondary = new LinearLayout.LayoutParams(-1, -2);
        secondary.topMargin = dp(owner, 8);
        content.addView(button(owner, "稍后", false, dialog::dismiss), secondary);
        ScrollView scroll = new ScrollView(owner);
        scroll.setBackground(rounded(owner, Color.WHITE, 24));
        scroll.setClipToOutline(true);
        scroll.addView(content);
        dialog.setContentView(scroll);
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        dialog.getWindow().setGravity(Gravity.CENTER);
        dialog.show();
        int width = owner.getResources().getDisplayMetrics().widthPixels;
        dialog.getWindow().setLayout(Math.min(dp(owner, 420), width - dp(owner, 48)),
            ViewGroup.LayoutParams.WRAP_CONTENT);
        return dialog;
    }
}
