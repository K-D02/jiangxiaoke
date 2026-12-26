package cn.jxut.jiangxiaoke;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 通知闹钟落点：发通知、标记已提醒、排下一次 */
public class NotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        Store.init(context);
        Context app = context.getApplicationContext();
        String action = String.valueOf(intent.getAction());
        if (NotifyScheduler.ACTION_CLASS.equals(action)) {
            handleClass(app, intent);
            NotifyScheduler.scheduleClass(app);
        } else if (NotifyScheduler.ACTION_DAILY.equals(action)) {
            handleDaily(app, intent);
            NotifyScheduler.scheduleDaily(app);
        } else if (NotifyScheduler.ACTION_SEAT.equals(action)) {
            handleSeat(app);
            NotifyScheduler.scheduleSeat(app);
        } else if (NotifyScheduler.ACTION_SEAT_CLEAN.equals(action)) {
            // 座位到期：删掉过期记录，并把清理/提醒闹钟排到下一条
            SeatStore.pruneExpired(System.currentTimeMillis());
            NotifyScheduler.scheduleSeat(app);
        }
    }

    private void handleClass(Context app, Intent intent) {
        if (!NotifyPrefs.isClassEnabled(app)) {
            return;
        }
        long at = intent.getLongExtra(NotifyScheduler.EXTRA_AT, 0);
        long startAt = intent.getLongExtra(NotifyScheduler.EXTRA_START_AT, 0);
        String doneKey = intent.getStringExtra(NotifyScheduler.EXTRA_DONE_KEY);
        String name = intent.getStringExtra(NotifyScheduler.EXTRA_NAME);
        String room = intent.getStringExtra(NotifyScheduler.EXTRA_ROOM);
        String teacher = intent.getStringExtra(NotifyScheduler.EXTRA_TEACHER);
        String timeText = intent.getStringExtra(NotifyScheduler.EXTRA_TIME_TEXT);
        if (doneKey != null && !doneKey.isEmpty()) {
            NotifyPrefs.markClassDone(doneKey);
        }
        if (name == null || name.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        // 闹钟因省电被拖到快下课甚至更晚：补发没有意义，跳过
        if (startAt > 0 && now > startAt + 15 * 60_000L) {
            return;
        }
        // 重新核对：用户可能刚把这门课删了 / 调了周次
        if (!stillScheduledToday(app, name, startAt)) {
            return;
        }
        NotifyHelper.notifyClass(app, name, room, teacher, timeText);
    }

    /** 今天（当前周次）是否仍有同名同开始时刻的课 */
    private static boolean stillScheduledToday(Context app, String name, long startAt) {
        Calendar cal = Calendar.getInstance();
        int dow = Timetable.dayOfWeekOf(cal);
        int week = Timetable.weekOf(cal);
        long startDay = NotifyScheduler.startOfDay(cal.getTimeInMillis());
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(startDay);
        for (Course c : Timetable.ofDay(dow, week)) {
            if (!name.equals(c.name)) {
                continue;
            }
            long courseStart = ClassTime.startAtMillis(day, c.start);
            if (startAt <= 0 || Math.abs(courseStart - startAt) < 60_000L) {
                return true;
            }
        }
        return false;
    }

    private void handleDaily(Context app, Intent intent) {
        if (!NotifyPrefs.isDailyEnabled(app)) {
            return;
        }
        long now = System.currentTimeMillis();
        long scheduledDay = intent.getLongExtra(NotifyScheduler.EXTRA_DAY, 0);
        // 被拖到第二天才触发就不补发昨天的课程了
        if (scheduledDay > 0 && scheduledDay != NotifyScheduler.startOfDay(now)) {
            return;
        }
        Calendar cal = Calendar.getInstance();
        int dow = Timetable.dayOfWeekOf(cal);
        int week = Timetable.weekOf(cal);
        List<Course> list = Timetable.ofDay(dow, week);
        if (list.isEmpty()) {
            return;
        }
        String title = "今日课程 · 周" + Course.dayName(dow) + " · " + list.size() + " 门";
        List<String> lines = new ArrayList<>();
        for (Course c : list) {
            StringBuilder sb = new StringBuilder();
            String range = ClassTime.rangeText(c.start, c.end);
            if (!range.isEmpty()) {
                sb.append(range).append("  ");
            }
            sb.append(c.name);
            if (c.room != null && !c.room.isEmpty()) {
                sb.append(" · ").append(c.room);
            }
            lines.add(sb.toString());
        }
        NotifyHelper.notifyDaily(app, title, lines);
    }

    private void handleSeat(Context app) {
        long now = System.currentTimeMillis();
        // 到期的记录先删掉：闹钟被系统拖过到期点时不补发提醒，首页也不再留「已过期」
        SeatStore.pruneExpired(now);
        if (!NotifyPrefs.isSeatEnabled(app)) {
            return;
        }
        List<SeatStore.Seat> all = SeatStore.load();
        boolean changed = false;
        for (SeatStore.Seat s : all) {
            if (s.reminded || s.expireAt <= now) {
                continue;
            }
            // 只提醒已经进入 15 分钟窗口的（留 1 分钟容差给提前到点的闹钟）
            if (s.expireAt - now <= NotifyPrefs.SEAT_LEAD_MINUTES * 60_000L + 60_000L) {
                int remain = (int) Math.max(1, Math.round((s.expireAt - now) / 60_000.0));
                NotifyHelper.notifySeat(app, s.place, s.expireAt, remain);
                s.reminded = true;
                changed = true;
            }
        }
        if (changed) {
            SeatStore.save(all);
        }
    }
}
