package dev.stardive.android;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import dev.stardive.core.Status;

/** The floating status pill: what it heard, what it is doing, and a Stop or Cancel button. */
final class Overlay {
    private final Context context;
    private final WindowManager windows;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout pill;
    private TextView label, detail;
    private Button button;
    private Runnable onStop, onCancel;
    private boolean showingCancel;

    Overlay(Context accessibilityContext) {
        context = accessibilityContext;
        windows = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    private int dp(int v) { return Math.round(v * context.getResources().getDisplayMetrics().density); }

    void show(final Runnable stop, final Runnable cancel) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (pill != null) return;
                onStop = stop; onCancel = cancel;
                pill = new LinearLayout(context);
                pill.setOrientation(LinearLayout.HORIZONTAL);
                pill.setGravity(Gravity.CENTER_VERTICAL);
                pill.setPadding(dp(16), dp(8), dp(8), dp(8));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.argb(235, 12, 12, 16));
                bg.setCornerRadius(dp(24));
                pill.setBackground(bg);
                LinearLayout text = new LinearLayout(context);
                text.setOrientation(LinearLayout.VERTICAL);
                label = new TextView(context);
                label.setTextColor(Color.WHITE);
                label.setTextSize(14);
                label.setSingleLine(true);
                detail = new TextView(context);
                detail.setTextColor(Color.argb(180, 255, 255, 255));
                detail.setTextSize(12);
                detail.setMaxLines(2);
                text.addView(label);
                text.addView(detail);
                button = new Button(context);
                button.setAllCaps(false);
                button.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { (showingCancel ? onCancel : onStop).run(); }
                });
                pill.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
                pill.addView(button, new LinearLayout.LayoutParams(-2, dp(40)));
                WindowManager.LayoutParams p = new WindowManager.LayoutParams(dp(320), -2,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                        PixelFormat.TRANSLUCENT);
                p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                p.y = dp(36);
                windows.addView(pill, p);
                set(new Status(Status.Phase.THINKING, "Starting", "", 0));
            }
        });
    }

    void set(final Status s) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (pill == null) return;
                label.setText(s.countdown > 0 ? s.label + " " + s.countdown : s.label);
                detail.setText(s.detail.isEmpty() && s.phase == Status.Phase.LISTENING ? "Say what you want done." : s.detail);
                showingCancel = s.countdown > 0;
                button.setText(showingCancel ? "Cancel" : "Stop");
                label.setTextColor(tint(s.phase));
            }
        });
    }

    private static int tint(Status.Phase p) {
        switch (p) {
            case LISTENING: return Color.rgb(0x4d, 0xd0, 0xe1);
            case THINKING: return Color.rgb(0x9f, 0xa8, 0xda);
            case ACTING: return Color.rgb(0x64, 0xb5, 0xf6);
            case CONFIRMING: return Color.rgb(0xff, 0xb7, 0x4d);
            case DONE: return Color.rgb(0x81, 0xc7, 0x84);
            default: return Color.rgb(0xe5, 0x73, 0x73);
        }
    }

    void hide() {
        ui.post(new Runnable() {
            @Override public void run() {
                if (pill == null) return;
                try { windows.removeView(pill); } catch (RuntimeException ignored) { }
                pill = null;
            }
        });
    }
}
