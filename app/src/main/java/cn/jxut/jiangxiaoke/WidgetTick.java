package cn.jxut.jiangxiaoke;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.util.Calendar;

/**
 * 跨零点刷新小组件。
 *
 * 为什么不能只靠系统广播：
 *   - {@code ACTION_DATE_CHANGED} 在 Android 8 起属于隐式广播，静态注册的 receiver
 *     基本收不到，多数 ROM 直接忽略——小组件就一直是昨天的那份课；
 *   - {@code updatePeriodMillis} 最小 30 分钟，而且 Doze / 厂商省电会把它推迟到几小时，
 *     用户早上起来看到的还是前一天的课。
 *
 * 这里每天排两次一次性闹钟：00:02 和 07:00。OPPO/ColorOS 会把普通闹钟
 * 推迟到省电维护窗口，夜里那次经常到早上才放出来；早晨这一次是兜底，
 * 配合亮屏/解锁广播，用户拿起手机时看到的日期一定是新的。
 * 能申请到精确闹钟就用 {@code setExactAndAllowWhileIdle}，否则退回
 * {@code setAndAllowWhileIdle}（不需要 SCHEDULE_EXACT_ALARM 权限）。
 * 触发后立刻排下一轮，整个过程不需要用户打开 App。
 */
public final class WidgetTick {

    private static final String TAG = "JXK-WIDGET-TICK";
    private static final int REQ_MIDNIGHT = 0x4b4d;
    private static final int REQ_MORNING = 0x4b4e;

    private WidgetTick() {
    }

    public static void schedule(Context c) {
        if (c == null) {
            return;
        }
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            long midnight = nextMidnightMillis();
            long morning = nextMorningMillis();
            fire(am, c, midnight, REQ_MIDNIGHT, "midnight");
            fire(am, c, morning, REQ_MORNING, "morning");
        } catch (Exception e) {
            Log.w(TAG, "schedule failed: " + e);
        }
    }

    private static void fire(AlarmManager am, Context c, long at, int req, String name) {
        boolean exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || am.canScheduleExactAlarms();
        if (exact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, req));
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, req));
        }
        Log.i(TAG, "next " + name + " refresh in "
                + ((at - System.currentTimeMillis()) / 60000) + " min, exact=" + exact);
    }

    /** 下一个 00:02（本地时区）；抽成纯函数便于测试 */
    static long nextMidnightMillis() {
        return nextAt(0, 2);
    }

    /** 下一个 07:00：OPPO 夜里那次被推迟时的兜底 */
    static long nextMorningMillis() {
        return nextAt(7, 0);
    }

    private static long nextAt(int hour, int minute) {
        Calendar cal = Calendar.getInstance();
        // 当天这个点已经过了就顺延一天；没到就用今天
        if (cal.get(Calendar.HOUR_OF_DAY) > hour
                || (cal.get(Calendar.HOUR_OF_DAY) == hour
                && cal.get(Calendar.MINUTE) >= minute)) {
            cal.add(Calendar.DAY_OF_MONTH, 1);
        }
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static PendingIntent pi(Context c, int req) {
        // 打到 TodayWidget 的刷新动作：它内部会 refreshAll，三种版式一起更新
        Intent i = new Intent(c, TodayWidget.class).setAction(TodayWidget.ACTION_REFRESH);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(c, req, i, flags);
    }
}
