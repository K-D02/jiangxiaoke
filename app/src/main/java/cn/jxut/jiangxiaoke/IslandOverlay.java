package cn.jxut.jiangxiaoke;

import android.app.PendingIntent;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 灵动岛式悬浮胶囊提醒。
 *
 * 说明：国产 ROM 的「流体云 / 焦点通知」是厂商私有接口，第三方普通应用拿不到；
 * 这里用悬浮窗权限画一个顶部深色胶囊，通知触发时从屏幕顶端滑入、停留数秒收起，
 * 点击直接回到对应页面。用户显式开启并且授予「显示在其他应用上层」后才工作。
 */
public final class IslandOverlay {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static View current;
    private static WindowManager currentWm;
    private static Runnable hideTask;

    private IslandOverlay() {
    }

    /** 是否具备弹出的条件：开关已开 + 悬浮窗权限已授予 */
    public static boolean canShow(Context ctx) {
        if (ctx == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.canDrawOverlays(ctx);
        }
        return true;
    }

    public static void show(final Context ctx, final String title, final String text,
                            final PendingIntent click) {
        if (ctx == null || title == null || title.isEmpty()) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        if (!canShow(app)) {
            return;
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> show(app, title, text, click));
            return;
        }
        removeNow();

        final float d = app.getResources().getDisplayMetrics().density;

        LinearLayout box = new LinearLayout(app);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(d, 14), dp(d, 9), dp(d, 18), dp(d, 9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2101520);
        bg.setCornerRadius(999 * d);
        bg.setStroke(Math.max(1, dp(d, 1)), 0x38FFFFFF);
        box.setBackground(bg);
        box.setElevation(10 * d);
        box.setClickable(true);

        View dot = new View(app);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(0xFF4ADE80);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(d, 8), dp(d, 8));
        dotLp.rightMargin = dp(d, 8);
        box.addView(dot, dotLp);

        TextView t1 = new TextView(app);
        t1.setText(title);
        t1.setTextColor(0xFFFFFFFF);
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t1.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        t1.setMaxWidth(dp(d, 150));
        box.addView(t1);

        if (text != null && !text.isEmpty()) {
            TextView t2 = new TextView(app);
            t2.setText(text);
            t2.setTextColor(0xFFB8C0CE);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t2.setSingleLine(true);
            t2.setEllipsize(TextUtils.TruncateAt.END);
            t2.setMaxWidth(dp(d, 170));
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp2.leftMargin = dp(d, 8);
            box.addView(t2, lp2);
        }
        box.setContentDescription("灵动岛通知：" + title + (text == null ? "" : " " + text));

        box.setOnClickListener(v -> {
            removeNow();
            if (click != null) {
                try {
                    click.send();
                } catch (Exception ignored) {
                }
            }
        });

        WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            return;
        }
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = statusBarHeight(app) + dp(d, 8);
        try {
            wm.addView(box, lp);
        } catch (Exception e) {
            return;
        }
        current = box;
        currentWm = wm;

        box.setAlpha(0f);
        box.setTranslationY(-dp(d, 34));
        box.animate().alpha(1f).translationY(0f).setDuration(220).start();

        hideTask = () -> {
            if (box != current) {
                return;
            }
            box.animate().alpha(0f).translationY(-dp(d, 26)).setDuration(180)
                    .withEndAction(IslandOverlay::removeNow).start();
        };
        MAIN.postDelayed(hideTask, 4500L);
    }

    public static void hide() {
        MAIN.post(IslandOverlay::removeNow);
    }

    private static void removeNow() {
        if (hideTask != null) {
            MAIN.removeCallbacks(hideTask);
            hideTask = null;
        }
        if (current != null && currentWm != null) {
            try {
                currentWm.removeViewImmediate(current);
            } catch (Exception ignored) {
            }
        }
        current = null;
        currentWm = null;
    }

    private static int overlayType() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        return WindowManager.LayoutParams.TYPE_PHONE;
    }

    private static int statusBarHeight(Context ctx) {
        int id = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? ctx.getResources().getDimensionPixelSize(id) : dp(ctx.getResources()
                .getDisplayMetrics().density, 24);
    }

    private static int dp(float d, float v) {
        return Math.round(v * d);
    }
}
