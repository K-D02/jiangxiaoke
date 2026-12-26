package cn.jxut.jiangxiaoke;

import java.util.Calendar;
import java.util.Locale;

/**
 * 学校节次作息（用于课前提醒与今日课程文案）。
 *
 * 上午四节全校统一：8:00 / 9:00 / 10:05 / 11:05 开始；
 * 下午分夏季与冬季两套（学校通知：夏季 14:30 起，冬季 14:00 起）；
 * 9-10 节是晚自习，19:30 开始，21:00 结束。
 */
public final class ClassTime {

    /** 夏季作息下午第一节 14:30；冬季 14:00。上午与晚自习两套一致 */
    private static final int[] START_SUMMER = {
            0, 8 * 60, 9 * 60, 10 * 60 + 5, 11 * 60 + 5,
            14 * 60 + 30, 15 * 60 + 30, 16 * 60 + 30, 17 * 60 + 25,
            19 * 60 + 30, 20 * 60 + 20
    };
    private static final int[] START_WINTER = {
            0, 8 * 60, 9 * 60, 10 * 60 + 5, 11 * 60 + 5,
            14 * 60, 15 * 60, 16 * 60, 16 * 60 + 55,
            19 * 60 + 30, 20 * 60 + 20
    };
    private static final int[] END_SUMMER = {
            0, 8 * 60 + 50, 9 * 60 + 50, 10 * 60 + 55, 11 * 60 + 50,
            15 * 60 + 20, 16 * 60 + 20, 17 * 60 + 15, 18 * 60 + 10,
            20 * 60 + 20, 21 * 60
    };
    private static final int[] END_WINTER = {
            0, 8 * 60 + 50, 9 * 60 + 50, 10 * 60 + 55, 11 * 60 + 50,
            14 * 60 + 50, 15 * 60 + 50, 16 * 60 + 45, 17 * 60 + 40,
            20 * 60 + 20, 21 * 60
    };

    private ClassTime() {
    }

    /** 第 period 节（1..10）的开始时刻（0 点起的分钟数）；越界返回 -1 */
    public static int startMinute(int period, boolean winter) {
        int[] table = winter ? START_WINTER : START_SUMMER;
        if (period < 1 || period >= table.length) {
            return -1;
        }
        return table[period];
    }

    /** 第 period 节的结束时刻；越界返回 -1 */
    public static int endMinute(int period, boolean winter) {
        int[] table = winter ? END_WINTER : END_SUMMER;
        if (period < 1 || period >= table.length) {
            return -1;
        }
        return table[period];
    }

    public static String fmt(int minute) {
        if (minute < 0) {
            return "";
        }
        return String.format(Locale.CHINA, "%02d:%02d", minute / 60, minute % 60);
    }

    public static String startText(int period, boolean winter) {
        return fmt(startMinute(period, winter));
    }

    /** 「08:00-09:50」；起止有非法值时尽量给一个合理结果 */
    public static String rangeText(int start, int end, boolean winter) {
        int s = startMinute(start, winter);
        int e = endMinute(Math.max(end, start), winter);
        if (s < 0) {
            return "";
        }
        if (e < 0) {
            return fmt(s);
        }
        return fmt(s) + "-" + fmt(e);
    }

    /** 某天（day 的零点日历）第 period 节的开始时刻毫秒值；非法返回 -1 */
    public static long startAtMillis(Calendar day, int period, boolean winter) {
        int m = startMinute(period, winter);
        if (m < 0 || day == null) {
            return -1;
        }
        Calendar c = (Calendar) day.clone();
        c.set(Calendar.HOUR_OF_DAY, m / 60);
        c.set(Calendar.MINUTE, m % 60);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
