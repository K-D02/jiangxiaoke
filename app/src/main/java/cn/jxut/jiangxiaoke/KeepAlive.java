package cn.jxut.jiangxiaoke;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * 登录态保活。
 *
 * 门户会话是滑动过期的：只要还有请求进来，过期时间就往后推。
 * 前台每几分钟探一次，后台靠闹钟续——否则「放着不用几小时」之后
 * 会话被回收，表现就是「回来就要重新登录」。
 *
 * <p><b>为什么不用 setInexactRepeating</b>：不精确重复闹钟在 Doze 下会被系统
 * 攒到「维护窗口」才放行，一拖可能就是几小时，等它跑起来会话早过期了。
 * 改用一次性 {@code setAndAllowWhileIdle}：Doze 中也能唤醒（系统保证
 * 每次唤醒间隔不短于 9~15 分钟），触发后在 Receiver 里重排下一次。
 * 这条链路才是「关掉屏幕也不掉登录」的关键。</p>
 */
public final class KeepAlive {

    private static final String TAG = "JXK-KEEP";
    /**
     * 续期间隔。学校侧空闲回收大约 30 分钟，这里 15 分钟留余量——
     * 即使某次被系统推迟一个窗口，也还赶得上。
     */
    public static final long INTERVAL_MS = 15 * 60 * 1000L;
    private static final int REQ = 0x4b4c;

    private KeepAlive() {
    }

    public static void schedule(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            long at = System.currentTimeMillis() + INTERVAL_MS;
            boolean exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || am.canScheduleExactAlarms();
            PendingIntent pi = pi(ctx);
            try {
                if (exact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                }
            } catch (SecurityException e) {
                // 精确闹钟权限被系统收回时退回普通 Doze 闹钟，别让续期整条链断掉
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
            Log.i(TAG, "keep-alive scheduled in " + (INTERVAL_MS / 60000) + " min exact=" + exact);
        } catch (Exception e) {
            Log.w(TAG, "schedule failed: " + e);
        }
    }

    public static void cancel(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.cancel(pi(ctx));
            }
        } catch (Exception ignored) {
        }
    }

    private static PendingIntent pi(Context ctx) {
        Intent i = new Intent(ctx, KeepAliveReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(ctx, REQ, i, flags);
    }
}
