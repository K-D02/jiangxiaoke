package cn.jxut.jiangxiaoke;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.util.Calendar;
import java.util.List;
import java.util.Set;

/**
 * 本地提醒调度：全部基于本地课表与本地座位记录，不依赖后台网络。
 *
 * 每条提醒都是「一次性闹钟 → 触发时发通知 → 立刻排下一次」：
 *   - 课前 30 分钟：找最近一节还没提醒过的课（最多往后看 8 天，周末也能排到周一早课）；
 *   - 今日课程：每天 07:00 汇总当天课程（锁屏可见）；
 *   - 图书馆座位：到期前 15 分钟提醒。
 * 系统允许精确闹钟时用 setExactAndAllowWhileIdle，否则退回 setAndAllowWhileIdle。
 */
public final class NotifyScheduler {

    private static final String TAG = "JXK-NOTIFY";

    public static final String ACTION_CLASS = "cn.jxut.jiangxiaoke.NOTIFY_CLASS";
    public static final String ACTION_DAILY = "cn.jxut.jiangxiaoke.NOTIFY_DAILY";
    public static final String ACTION_SEAT = "cn.jxut.jiangxiaoke.NOTIFY_SEAT";
    /** 座位到期时刻的清理闹钟：把过期记录从本地删掉 */
    public static final String ACTION_SEAT_CLEAN = "cn.jxut.jiangxiaoke.NOTIFY_SEAT_CLEAN";

    static final String EXTRA_AT = "at";
    static final String EXTRA_START_AT = "start_at";
    static final String EXTRA_DONE_KEY = "done_key";
    static final String EXTRA_NAME = "name";
    static final String EXTRA_ROOM = "room";
    static final String EXTRA_TEACHER = "teacher";
    static final String EXTRA_TIME_TEXT = "time_text";
    static final String EXTRA_DAY = "day_start";

    static final int REQ_CLASS = 7201;
    static final int REQ_DAILY = 7202;
    static final int REQ_SEAT = 7203;
    static final int REQ_SEAT_CLEAN = 7204;

    /** 每日「今日课程」通知时间：早上 7:00 */
    public static final int DAILY_HOUR = 7;
    public static final int DAILY_MINUTE = 0;

    private NotifyScheduler() {
    }

    /** 进入 App 时顺手重排一次：课表/设置可能在别处改过 */
    public static void onAppOpen(Context ctx) {
        try {
            rescheduleAll(ctx);
        } catch (Exception e) {
            Log.w(TAG, "onAppOpen failed: " + e);
        }
    }

    public static void rescheduleAll(Context ctx) {
        if (ctx == null) {
            return;
        }
        Store.init(ctx);
        scheduleClass(ctx);
        scheduleDaily(ctx);
        scheduleSeat(ctx);
    }

    // ==================== 课前 30 分钟 ====================

    /** 一次即将触发的课前提醒 */
    public static class ClassTrigger {
        public long at;
        public long startAt;
        public Course course;
        public String doneKey = "";
    }

    /**
     * 找最近一条待触发的课前提醒（纯函数，便于单测）。
     *
     * @param now               当前毫秒
     * @param leadMinutes       提前分钟数，固定 30
     * @param courses           全部课程
     * @param termMondayMidnight 第一周周一零点
     * @param totalWeeks        学期总周数
     * @param doneKeys          已提醒过的 key（triggerAt|course.key）
     * @param ignoreWeeks       与课表页一致：开启后不按周次过滤
     */
    public static ClassTrigger nextClassTrigger(long now, int leadMinutes,
                                                List<Course> courses, long termMondayMidnight,
                                                int totalWeeks, Set<String> doneKeys,
                                                boolean ignoreWeeks) {
        if (courses == null || courses.isEmpty()) {
            return null;
        }
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(now);
        zero(base);
        ClassTrigger best = null;
        // 最多往后看 8 天：周日晚上也能把周一早八的提醒排上
        for (int d = 0; d <= 8; d++) {
            Calendar cur = (Calendar) base.clone();
            cur.add(Calendar.DAY_OF_MONTH, d);
            long dayStart = cur.getTimeInMillis();
            int week = weekOfDay(dayStart, termMondayMidnight);
            if (week < 1 || week > totalWeeks) {
                continue;
            }
            int dow = cur.get(Calendar.DAY_OF_WEEK);
            dow = (dow == Calendar.SUNDAY) ? 7 : dow - 1;
            for (Course c : courses) {
                if (c == null || c.day != dow) {
                    continue;
                }
                if (!ignoreWeeks && !c.activeIn(week)) {
                    continue;
                }
                long startAt = ClassTime.startAtMillis(cur, c.start);
                if (startAt < 0) {
                    continue;
                }
                long at = startAt - leadMinutes * 60000L;
                if (at <= now) {
                    continue;
                }
                String doneKey = at + "|" + c.key();
                if (doneKeys != null && doneKeys.contains(doneKey)) {
                    continue;
                }
                if (best == null || at < best.at) {
                    best = new ClassTrigger();
                    best.at = at;
                    best.startAt = startAt;
                    best.course = c;
                    best.doneKey = doneKey;
                }
            }
        }
        return best;
    }

    /** 某天零点属于第几周（不夹到 1..总周数；开学前算 <=0） */
    static int weekOfDay(long dayMidnight, long termMondayMidnight) {
        long days = Math.round((dayMidnight - termMondayMidnight) / 86400000d);
        return (int) Math.floor(days / 7.0) + 1;
    }

    static void scheduleClass(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (!NotifyPrefs.isClassEnabled(app)) {
            cancel(app, REQ_CLASS, ACTION_CLASS);
            return;
        }
        try {
            long now = System.currentTimeMillis();
            boolean ignoreWeeks = Store.getBool("ignore_weeks", false);
            Calendar term = Timetable.mondayOf(Calendar.getInstance());
            ClassTrigger tr = nextClassTrigger(now, NotifyPrefs.CLASS_LEAD_MINUTES,
                    Timetable.load(), term.getTimeInMillis(), Timetable.totalWeeks(),
                    NotifyPrefs.classDone(), ignoreWeeks);
            if (tr == null) {
                cancel(app, REQ_CLASS, ACTION_CLASS);
                return;
            }
            Intent i = new Intent(app, NotifyReceiver.class)
                    .setAction(ACTION_CLASS)
                    .putExtra(EXTRA_AT, tr.at)
                    .putExtra(EXTRA_START_AT, tr.startAt)
                    .putExtra(EXTRA_DONE_KEY, tr.doneKey)
                    .putExtra(EXTRA_NAME, tr.course.name)
                    .putExtra(EXTRA_ROOM, tr.course.room)
                    .putExtra(EXTRA_TEACHER, tr.course.teacher)
                    .putExtra(EXTRA_TIME_TEXT, ClassTime.rangeText(tr.course.start, tr.course.end));
            setAlarm(app, REQ_CLASS, tr.at, i);
        } catch (Exception e) {
            Log.w(TAG, "scheduleClass failed: " + e);
        }
    }

    // ==================== 今日课程锁屏通知 ====================

    /** 下一个 07:00（今天还没到就用今天，否则明天） */
    public static long nextDailyAt(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, DAILY_HOUR);
        c.set(Calendar.MINUTE, DAILY_MINUTE);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long target = c.getTimeInMillis();
        if (target <= now) {
            c.add(Calendar.DAY_OF_MONTH, 1);
            target = c.getTimeInMillis();
        }
        return target;
    }

    static void scheduleDaily(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (!NotifyPrefs.isDailyEnabled(app)) {
            cancel(app, REQ_DAILY, ACTION_DAILY);
            return;
        }
        try {
            long at = nextDailyAt(System.currentTimeMillis());
            long dayStart = startOfDay(at + 60_000L);
            Intent i = new Intent(app, NotifyReceiver.class)
                    .setAction(ACTION_DAILY)
                    .putExtra(EXTRA_DAY, dayStart);
            setAlarm(app, REQ_DAILY, at, i);
        } catch (Exception e) {
            Log.w(TAG, "scheduleDaily failed: " + e);
        }
    }

    // ==================== 图书馆座位到期 ====================

    /** 座位的提醒触发时刻；已过期返回 -1；已进入 15 分钟窗口则立即（now+2s）补一次 */
    public static long seatTrigger(long expireAt, long now) {
        if (expireAt <= now) {
            return -1;
        }
        long at = expireAt - NotifyPrefs.SEAT_LEAD_MINUTES * 60000L;
        return Math.max(now + 2000L, at);
    }

    static void scheduleSeat(Context ctx) {
        Context app = ctx.getApplicationContext();
        try {
            long now = System.currentTimeMillis();
            // 过期的座位记录随手清掉，首页只留还要用到的预约
            SeatStore.pruneExpired(now);

            // 到期清理闹钟：不管提醒开关开没开，到点都自动删除过期记录。
            // 排在最近一条到期记录之后 1 秒，触发后再排下一条。
            long nextExpire = -1;
            for (SeatStore.Seat s : SeatStore.load()) {
                if (s.expireAt > now && (nextExpire < 0 || s.expireAt < nextExpire)) {
                    nextExpire = s.expireAt;
                }
            }
            if (nextExpire > 0) {
                Intent clean = new Intent(app, NotifyReceiver.class).setAction(ACTION_SEAT_CLEAN);
                setAlarm(app, REQ_SEAT_CLEAN, nextExpire + 1000L, clean);
            } else {
                cancel(app, REQ_SEAT_CLEAN, ACTION_SEAT_CLEAN);
            }

            if (!NotifyPrefs.isSeatEnabled(app)) {
                cancel(app, REQ_SEAT, ACTION_SEAT);
                return;
            }
            long best = -1;
            for (SeatStore.Seat s : SeatStore.load()) {
                if (s.reminded || s.expireAt <= now) {
                    continue;
                }
                long t = seatTrigger(s.expireAt, now);
                if (t > 0 && (best < 0 || t < best)) {
                    best = t;
                }
            }
            if (best < 0) {
                cancel(app, REQ_SEAT, ACTION_SEAT);
                return;
            }
            Intent i = new Intent(app, NotifyReceiver.class).setAction(ACTION_SEAT);
            setAlarm(app, REQ_SEAT, best, i);
        } catch (Exception e) {
            Log.w(TAG, "scheduleSeat failed: " + e);
        }
    }

    // ==================== 闹钟基础设施 ====================

    static long startOfDay(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        zero(c);
        return c.getTimeInMillis();
    }

    private static void zero(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
    }

    private static int piFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return flags;
    }

    private static void setAlarm(Context ctx, int req, long at, Intent intent) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        PendingIntent pi = PendingIntent.getBroadcast(ctx, req, intent, piFlags());
        boolean exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms();
        if (exact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
        Log.i(TAG, "scheduled req=" + req + " in " + Math.max(0, (at - System.currentTimeMillis()) / 60000)
                + " min, exact=" + exact);
    }

    private static void cancel(Context ctx, int req, String action) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            Intent i = new Intent(ctx, NotifyReceiver.class).setAction(action);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, req, i, piFlags());
            am.cancel(pi);
            pi.cancel();
        } catch (Exception ignored) {
        }
    }
}
