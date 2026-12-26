package cn.jxut.jiangxiaoke;

import java.util.Calendar;
import java.util.Locale;

/**
 * 学校节次作息（用于课前提醒与今日课程文案）。
 *
 * 优先使用从正方教务课表页抓到的真实时间表（每行行首写着「第一二节 08:20-09:50」等），
 * 同步课表成功时保存到本机；还没抓到（或页面结构变化）时退回同一套内置兜底作息
 * （上午 8:00 起、下午 14:00 起、晚自习 19:30-21:00），不再区分夏/冬两套。
 */
public final class ClassTime {

    /** 内置兜底作息（下午 14:00 起）；正常情况优先用教务抓取到的真实时间 */
    private static final int[] FALLBACK_START = {
            0, 8 * 60, 9 * 60, 10 * 60 + 5, 11 * 60 + 5,
            14 * 60, 15 * 60, 16 * 60, 16 * 60 + 55,
            19 * 60 + 30, 20 * 60 + 20
    };
    private static final int[] FALLBACK_END = {
            0, 8 * 60 + 50, 9 * 60 + 50, 10 * 60 + 55, 11 * 60 + 50,
            14 * 60 + 50, 15 * 60 + 50, 16 * 60 + 45, 17 * 60 + 40,
            20 * 60 + 20, 21 * 60
    };

    // ==================== 教务抓取的真实节次时间 ====================

    /** 教务课表最多查到 12 节，留到 20 兜底 */
    private static final int MAX_PERIOD = 20;
    private static final String KEY_FETCHED = "period_times_fetched";
    private static final String KEY_FETCHED_AT = "period_times_fetched_at";

    /** 一次抓取解析出的时间表：start[p] / end[p] 为第 p 节的起止分钟（0 点起） */
    public static final class PeriodTable {
        public final int[] start = new int[MAX_PERIOD + 1];
        public final int[] end = new int[MAX_PERIOD + 1];

        /** 一个「大节」的时间覆盖它包含的所有小节（如 1-2 节都记 08:20-09:50） */
        public void fill(int from, int to, int startMin, int endMin) {
            if (!valid(startMin, endMin)) {
                return;
            }
            int a = Math.max(1, Math.min(from, to));
            int b = Math.min(MAX_PERIOD, Math.max(from, to));
            for (int p = a; p <= b; p++) {
                start[p] = startMin;
                end[p] = endMin;
            }
        }

        public boolean hasAny() {
            for (int p = 1; p <= MAX_PERIOD; p++) {
                if (start[p] > 0 && end[p] > start[p]) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final int[] fetchedStart = new int[MAX_PERIOD + 1];
    private static final int[] fetchedEnd = new int[MAX_PERIOD + 1];
    private static boolean fetchedLoaded = false;

    private ClassTime() {
    }

    private static boolean valid(int startMin, int endMin) {
        return startMin >= 0 && endMin > startMin && endMin <= 24 * 60;
    }

    private static void ensureFetchedLoaded() {
        if (fetchedLoaded) {
            return;
        }
        fetchedLoaded = true;
        try {
            if (Store.ctx() == null) {
                return;
            }
            String raw = Store.get(KEY_FETCHED, "");
            if (raw == null || raw.isEmpty()) {
                return;
            }
            for (String seg : raw.split(";")) {
                int c = seg.indexOf(':');
                int d = seg.indexOf('-', c + 1);
                if (c <= 0 || d <= c) {
                    continue;
                }
                int p = Integer.parseInt(seg.substring(0, c).trim());
                int s = Integer.parseInt(seg.substring(c + 1, d).trim());
                int e = Integer.parseInt(seg.substring(d + 1).trim());
                if (p >= 1 && p <= MAX_PERIOD && valid(s, e)) {
                    fetchedStart[p] = s;
                    fetchedEnd[p] = e;
                }
            }
        } catch (Exception ignored) {
            // 数据损坏就当作没抓到，继续用内置作息
        }
    }

    /** 保存从教务抓到的节次时间；空表不覆盖旧值 */
    public static void saveFetched(PeriodTable table) {
        if (table == null || !table.hasAny()) {
            return;
        }
        ensureFetchedLoaded();
        StringBuilder sb = new StringBuilder();
        for (int p = 1; p <= MAX_PERIOD; p++) {
            if (!valid(table.start[p], table.end[p])) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(p).append(':').append(table.start[p]).append('-').append(table.end[p]);
        }
        for (int p = 0; p <= MAX_PERIOD; p++) {
            fetchedStart[p] = table.start[p];
            fetchedEnd[p] = table.end[p];
        }
        fetchedLoaded = true;
        try {
            Store.put(KEY_FETCHED, sb.toString());
            Store.putLong(KEY_FETCHED_AT, System.currentTimeMillis());
        } catch (Exception ignored) {
        }
    }

    /** 清除已抓取的时间表，回到内置作息（也用于测试隔离） */
    public static void clearFetched() {
        for (int p = 0; p <= MAX_PERIOD; p++) {
            fetchedStart[p] = 0;
            fetchedEnd[p] = 0;
        }
        fetchedLoaded = true;
        try {
            Store.remove(KEY_FETCHED, KEY_FETCHED_AT);
        } catch (Exception ignored) {
        }
    }

    /** 是否已有教务抓取的真实时间 */
    public static boolean hasFetched() {
        ensureFetchedLoaded();
        for (int p = 1; p <= MAX_PERIOD; p++) {
            if (fetchedStart[p] > 0) {
                return true;
            }
        }
        return false;
    }

    /** 上一回抓到时间表的本地时间（毫秒），没抓过为 0 */
    public static long fetchedAt() {
        try {
            return Store.ctx() == null ? 0L : Store.getLong(KEY_FETCHED_AT, 0L);
        } catch (Exception e) {
            return 0L;
        }
    }

    /** 给设置页看的抓取摘要：各大节开始时间，如「08:20 / 10:10 / 14:00 / 15:50 / 19:00」 */
    public static String fetchedSummary() {
        ensureFetchedLoaded();
        StringBuilder sb = new StringBuilder();
        // 课表只显示 1-10 节，摘要给这五个大节的开始时间（11-12 节中午课不列）
        for (int p = 1; p <= 10; p += 2) {
            if (fetchedStart[p] <= 0) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(" / ");
            }
            sb.append(fmt(fetchedStart[p]));
        }
        return sb.toString();
    }

    /** 第 period 节（1..20）的开始时刻（0 点起的分钟数）；越界返回 -1 */
    public static int startMinute(int period) {
        ensureFetchedLoaded();
        if (period >= 1 && period <= MAX_PERIOD && fetchedStart[period] > 0) {
            return fetchedStart[period];
        }
        if (period < 1 || period >= FALLBACK_START.length) {
            return -1;
        }
        return FALLBACK_START[period];
    }

    /** 第 period 节的结束时刻；越界返回 -1 */
    public static int endMinute(int period) {
        ensureFetchedLoaded();
        if (period >= 1 && period <= MAX_PERIOD && fetchedEnd[period] > 0) {
            return fetchedEnd[period];
        }
        if (period < 1 || period >= FALLBACK_END.length) {
            return -1;
        }
        return FALLBACK_END[period];
    }

    public static String fmt(int minute) {
        if (minute < 0) {
            return "";
        }
        return String.format(Locale.CHINA, "%02d:%02d", minute / 60, minute % 60);
    }

    public static String startText(int period) {
        return fmt(startMinute(period));
    }

    /** 「08:00-09:50」；起止有非法值时尽量给一个合理结果 */
    public static String rangeText(int start, int end) {
        int s = startMinute(start);
        int e = endMinute(Math.max(end, start));
        if (s < 0) {
            return "";
        }
        if (e < 0) {
            return fmt(s);
        }
        return fmt(s) + "-" + fmt(e);
    }

    /** 某天（day 的零点日历）第 period 节的开始时刻毫秒值；非法返回 -1 */
    public static long startAtMillis(Calendar day, int period) {
        int m = startMinute(period);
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
