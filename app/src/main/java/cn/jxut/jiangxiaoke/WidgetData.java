package cn.jxut.jiangxiaoke;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** 桌面小组件用的纯数据逻辑，不碰 UI，便于单测 */
public final class WidgetData {

    private WidgetData() {
    }

    /** 某周某天的课，按节次排好 */
    public static List<Course> lessonsOn(List<Course> all, int week, int day) {
        return lessonsOn(all, week, day, false);
    }

    /** ignoreWeeks 为真时不按周次表达式过滤（应急开关） */
    public static List<Course> lessonsOn(List<Course> all, int week, int day, boolean ignoreWeeks) {
        List<Course> out = new ArrayList<>();
        if (all == null) {
            return out;
        }
        for (Course c : all) {
            if (c != null && c.day == day && (ignoreWeeks || c.activeIn(week))) {
                out.add(c);
            }
        }
        Collections.sort(out, Comparator.comparingInt((Course c) -> c.start).thenComparingInt(c -> c.end));
        return out;
    }

    /** 「明天 · 第 1-2 节 · 操作系统」 */
    public static String nextLabel(Calendar now, int offsetDays, Course c) {
        if (c == null) {
            return "接下来没有课";
        }
        String when = offsetDays == 0 ? "今天" : offsetDays == 1 ? "明天" : offsetDays + " 天后";
        return when + " · 第 " + c.start + "-" + c.end + " 节 · " + c.name;
    }

    /** 从今天起找到下一节课，返回相差天数与课程本身 */
    public static Next findNext(List<Course> all, Calendar now, int maxDays) {
        for (int d = 0; d <= maxDays; d++) {
            Calendar day = (Calendar) now.clone();
            day.add(Calendar.DAY_OF_MONTH, d);
            List<Course> list = lessonsOn(all, Timetable.weekOf(day), Timetable.dayOfWeekOf(day));
            if (!list.isEmpty()) {
                return new Next(d, list.get(0));
            }
        }
        return new Next(-1, null);
    }

    /** 带应急开关的跨天查找 */
    public static Next findNextWith(List<Course> all, Calendar now, int maxDays, boolean ignoreWeeks) {
        for (int d = 0; d <= maxDays; d++) {
            Calendar day = (Calendar) now.clone();
            day.add(Calendar.DAY_OF_MONTH, d);
            List<Course> list = lessonsOn(all, Timetable.weekOf(day), Timetable.dayOfWeekOf(day), ignoreWeeks);
            if (!list.isEmpty()) {
                return new Next(d, list.get(0));
            }
        }
        return new Next(-1, null);
    }

    public static final class Next {
        public final int days;
        public final Course course;

        Next(int days, Course course) {
            this.days = days;
            this.course = course;
        }
    }

    // ================= 小组件的前后天 =================

    /** 小组件最多能翻多少天：和首页一致，挡住无意义的长翻 */
    public static final int MAX_DAY_OFFSET = 30;

    /** 把偏移夹在 ±MAX_DAY_OFFSET 之内，防止连点把值刷到离谱 */
    public static int clampDayOffset(int offset) {
        return Math.max(-MAX_DAY_OFFSET, Math.min(MAX_DAY_OFFSET, offset));
    }

    /** 小组件标题：「周一 · 12/09」——桌面宽度就这么多，日期用斜杠更省地方 */
    public static String dayTitle(Calendar day) {
        SimpleDateFormat md = new SimpleDateFormat("MM/dd", Locale.CHINA);
        return "周" + Course.dayName(Timetable.dayOfWeekOf(day)) + " · " + md.format(day.getTime());
    }

    /**
     * 小组件副标题：「今天 · 第 15 周 · 4 节课」/「3 天前 · 第 14 周 · 没课」。
     *
     * 偏移量放在最前面，是因为翻过几天之后「这是哪一天」比「第几周」更要紧；
     * 第 0 天仍然说「今天」，和首页、单日弹层的说法保持一致。
     */
    public static String daySubtitle(int offset, int week, int count, boolean inTerm) {
        if (!inTerm) {
            return offset == 0 ? "不在本学期内" : offsetLabel(offset) + " · 不在本学期内";
        }
        String base = "第 " + week + " 周 · " + (count == 0 ? "没课" : count + " 节课");
        return offsetLabel(offset) + " · " + base;
    }

    /** 「今天」「昨天」「明天」「3 天前」「3 天后」 */
    public static String offsetLabel(int offset) {
        if (offset == 0) {
            return "今天";
        }
        if (offset == -1) {
            return "昨天";
        }
        if (offset == 1) {
            return "明天";
        }
        return offset < 0 ? (-offset) + " 天前" : offset + " 天后";
    }
}
