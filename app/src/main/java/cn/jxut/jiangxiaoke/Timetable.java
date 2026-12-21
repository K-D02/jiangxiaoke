package cn.jxut.jiangxiaoke;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 课表数据（本地存储 + 周次计算） */
public final class Timetable {

    public static final int TOTAL_WEEKS_DEFAULT = 20;
    private static final String KEY = "courses";
    private static final String KEY_TERM = "term_monday";
    private static final String KEY_TOTAL = "total_weeks";
    /** 上次从教务同步成功的时刻；只用于展示「同步于 xx」 */
    private static final String KEY_SYNC_AT = "schedule_sync_at";
    /** 这份本地课表是「哪个账号 + 哪个学期」的，换账号或换学期都会对不上 */
    private static final String KEY_CACHE_TAG = "schedule_cache_tag";

    private Timetable() {
    }

    public static long lastSyncAt() {
        return Store.getLong(KEY_SYNC_AT, 0);
    }

    public static void markSynced() {
        Store.putLong(KEY_SYNC_AT, System.currentTimeMillis());
        Store.put(KEY_CACHE_TAG, cacheTag());
    }

    /**
     * 缓存归属标记：学号 + 第一周周一。
     *
     * 课表按学期走，同一个学号换了学期，旧课表就是错的；换账号同理。
     * 把这两者拼成一个字符串随课表一起落盘，才有办法判断「本地这份还能不能用」。
     */
    public static String cacheTag() {
        return Jxut.studentId() + "|" + termMondayText();
    }

    /** 本地课表是否属于当前账号、当前学期 */
    public static boolean cacheMatchesCurrent() {
        return cacheTag().equals(Store.get(KEY_CACHE_TAG, ""));
    }

    /**
     * 该不该自动同步。
     *
     * 现在的策略是「只补空缺，不追新鲜」：课表存在本地，除非用户自己点 ↻，
     * 否则一天开十次也不会再打教务接口。只有两种情况值得发一次请求——
     * 本地根本没有课表（第一次登录、清了数据），或者本地那份是别的学期/别的账号的。
     * 失败后的冷却期内一律不试，免得用户每切一次页就打一遍教务接口。
     */
    public static boolean shouldAutoSync(boolean hasCourses, boolean cacheMatchesCurrent,
                                         long retryAfter, long now) {
        if (now < retryAfter) {
            return false;
        }
        return !hasCourses || !cacheMatchesCurrent;
    }

    /** 「3 小时前」「昨天 16:20」这类相对时间，让用户看得出课表是新鲜的 */
    public static String syncAgoText(long at) {
        if (at <= 0) {
            return "";
        }
        long diff = System.currentTimeMillis() - at;
        if (diff < 60 * 1000L) {
            return "刚刚";
        }
        if (diff < 60 * 60 * 1000L) {
            return (diff / (60 * 1000L)) + " 分钟前";
        }
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.CHINA);
        if (diff < 24 * 60 * 60 * 1000L) {
            return "今天 " + hm.format(new Date(at));
        }
        if (diff < 48 * 60 * 60 * 1000L) {
            return "昨天 " + hm.format(new Date(at));
        }
        return new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(at));
    }

    public static List<Course> load() {
        List<Course> list = new ArrayList<>();
        String raw = Store.get(KEY, "");
        if (raw.isEmpty()) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                list.add(Course.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static void save(List<Course> list) {
        JSONArray arr = new JSONArray();
        for (Course c : list) {
            arr.put(c.toJson());
        }
        Store.put(KEY, arr.toString());
        // 课表增删改后桌面小组件马上跟上；没有添加小组件时 refresh 自己会安静退出
        Widgets.refreshAll(Store.ctx());
    }

    public static void add(Course c) {
        List<Course> list = load();
        list.add(c);
        save(list);
    }

    /** 手动补课：标记来源，之后教务同步不会把它冲掉 */
    public static void addManual(Course c) {
        c.source = Course.SRC_MANUAL;
        add(c);
    }

    /** 图片识别导入：整批追加，同样不参与教务覆盖 */
    public static int addRecognized(List<Course> items) {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        List<Course> list = load();
        java.util.Set<String> exist = new java.util.HashSet<>();
        for (Course c : list) {
            exist.add(c.key());
        }
        int n = 0;
        for (Course c : items) {
            c.source = Course.SRC_OCR;
            if (exist.add(c.key())) {
                list.add(c);
                n++;
            }
        }
        save(list);
        return n;
    }

    /** 教务同步的结果统计 */
    public static class MergeResult {
        public final List<Course> list = new ArrayList<>();
        public int added;
        public int updated;
        public int removed;
        /** 保留下来的手动 / 识别课程数 */
        public int keptLocal;
        /** 本次抓取不完整时，保留下来的旧教务课程数 */
        public int keptStale;
    }

    /**
     * 把教务同步结果并进本地课表。
     *
     * 规则：教务只覆盖自己那一份，手动补的课和图片识别的课原样保留——
     * 这正是「漏课可以自己补、补完不会被下次同步抹掉」的实现。
     */
    public static MergeResult mergeWithServer(List<Course> server) {
        return mergeWithServer(server, true);
    }

    /**
     * @param allowRemoval 本次抓取是否完整到足以删掉「服务端不再返回」的课。
     *                    采样周有失败时传 false：宁可多留一门旧课，也不要因为网络抖动
     *                    把真实课程删掉——那正是用户说的「同步一次就少几门」。
     */
    public static MergeResult mergeWithServer(List<Course> server, boolean allowRemoval) {
        List<Course> local = load();
        MergeResult r = new MergeResult();

        java.util.Map<String, Course> oldServer = new java.util.LinkedHashMap<>();
        java.util.Map<String, Course> localOnly = new java.util.LinkedHashMap<>();
        for (Course c : local) {
            if (c.isLocalOnly()) {
                localOnly.put(c.key(), c);
            } else {
                oldServer.put(c.key(), c);
            }
        }

        java.util.Map<String, Course> serverMap = new java.util.LinkedHashMap<>();
        if (server != null) {
            for (Course c : server) {
                c.source = Course.SRC_SERVER;
                serverMap.put(c.key(), c);
            }
        }

        for (String k : serverMap.keySet()) {
            if (!oldServer.containsKey(k)) {
                r.added++;
            }
        }
        for (String k : oldServer.keySet()) {
            if (!serverMap.containsKey(k)) {
                r.removed++;
            }
        }
        r.updated = serverMap.size() - r.added;

        r.list.addAll(serverMap.values());
        if (!allowRemoval) {
            for (java.util.Map.Entry<String, Course> e : oldServer.entrySet()) {
                if (!serverMap.containsKey(e.getKey())) {
                    r.list.add(e.getValue());
                    r.keptStale++;
                }
            }
        }
        for (java.util.Map.Entry<String, Course> e : localOnly.entrySet()) {
            // 同名同节次的以教务为准，避免重复堆叠
            if (!serverMap.containsKey(e.getKey())) {
                r.list.add(e.getValue());
                r.keptLocal++;
            }
        }
        return r;
    }

    public static void remove(Course c) {
        List<Course> list = load();
        for (int i = 0; i < list.size(); i++) {
            Course x = list.get(i);
            if (x.name.equals(c.name) && x.day == c.day && x.start == c.start && x.end == c.end) {
                list.remove(i);
                break;
            }
        }
        save(list);
    }

    public static List<Course> ofWeek(int week) {
        return ofWeek(week, Store.getBool("ignore_weeks", false));
    }

    /**
     * @param ignoreWeeks 与教务网页一致：true 表示每周都列出所有课程，
     *                    false 才按 zc 周次表达式精确过滤。
     */
    public static List<Course> ofWeek(int week, boolean ignoreWeeks) {
        List<Course> out = new ArrayList<>();
        for (Course c : load()) {
            if (ignoreWeeks || c.activeIn(week)) {
                out.add(c);
            }
        }
        return out;
    }

    public static List<Course> ofDay(int day, int week) {
        return ofDay(day, week, Store.getBool("ignore_weeks", false));
    }

    public static List<Course> ofDay(int day, int week, boolean ignoreWeeks) {
        List<Course> out = new ArrayList<>();
        for (Course c : ofWeek(week, ignoreWeeks)) {
            if (c.day == day) {
                out.add(c);
            }
        }
        out.sort((a, b) -> Integer.compare(a.start, b.start));
        return out;
    }

    /** 周次表达式里出现的最大周数；空表达式按 0 算 */
    public static int maxWeekOf(String weeks) {
        if (weeks == null || weeks.trim().isEmpty()) {
            return 0;
        }
        int max = 0;
        String s = weeks.replace("周", "").replace(" ", "");
        // 单双周标记、括号（正方写成「1-16周(单)」）都要先摘掉，否则解析不出来，
        // 学期总周数就调不大，最后几周翻不到。
        s = s.replaceAll("[^0-9,\\-;；，]", "");
        for (String part : s.split("[,，;；]")) {
            try {
                int dash = part.indexOf('-');
                if (dash > 0) {
                    max = Math.max(max, Integer.parseInt(part.substring(dash + 1).trim()));
                } else if (part.matches("[0-9]+")) {
                    max = Math.max(max, Integer.parseInt(part));
                }
            } catch (Exception ignored) {
            }
        }
        return max;
    }

    public static int totalWeeks() {
        return Math.max(1, Store.getInt(KEY_TOTAL, TOTAL_WEEKS_DEFAULT));
    }

    public static void setTotalWeeks(int n) {
        Store.putInt(KEY_TOTAL, Math.max(1, Math.min(30, n)));
    }

    /** 第一周周一（yyyy-MM-dd）；未设置时取今天所在周的周一 */
    private static Calendar termMonday() {
        String raw = Store.get(KEY_TERM, "");
        Calendar c = Calendar.getInstance();
        if (!raw.isEmpty()) {
            try {
                Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).parse(raw);
                if (d != null) {
                    c.setTime(d);
                }
            } catch (Exception ignored) {
            }
        }
        setToMidnight(c);
        // 存进来的日子不一定是周一（有些学期的开学日就是周二）。
        // 课表按「周一…周日」排七列，若不归到那一周的周一，整张表每天的日期都会错位一天，
        // 「今天」的高亮和表头日期也会互相矛盾。
        Calendar mon = mondayOf(c);
        String monText = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(mon.getTime());
        if (!monText.equals(raw)) {
            Store.put(KEY_TERM, monText);
        }
        return mon;
    }

    private static void setToMidnight(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
    }

    public static Calendar mondayOf(Calendar any) {
        Calendar c = (Calendar) any.clone();
        setToMidnight(c);
        int dow = c.get(Calendar.DAY_OF_WEEK);
        int offset = (dow == Calendar.SUNDAY) ? -6 : (Calendar.MONDAY - dow);
        c.add(Calendar.DAY_OF_MONTH, offset);
        return c;
    }

    public static String termMondayText() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(termMonday().getTime());
    }

    public static void setTermMonday(String yyyyMMdd) {
        Store.put(KEY_TERM, yyyyMMdd);
    }

    public static int currentWeek() {
        Calendar term = termMonday();
        Calendar today = mondayOf(Calendar.getInstance());
        long diff = today.getTimeInMillis() - term.getTimeInMillis();
        int week = (int) Math.round(diff / (7d * 24 * 3600 * 1000)) + 1;
        return Math.max(1, Math.min(totalWeeks(), week));
    }

    /**
     * 某一天属于第几周。
     *
     * 与 {@link #currentWeek()} 不同，这里**不夹到 1..总周数**：
     * 首页要能往前翻到开学前、往后翻到学期后，那种日子必须能算出「-2 周」这种真实值，
     * 再由调用方判断「不在学期内」，而不是假装它是第 1 周。
     */
    public static int weekOf(Calendar any) {
        Calendar term = termMonday();
        Calendar mon = mondayOf(any);
        long diff = mon.getTimeInMillis() - term.getTimeInMillis();
        return (int) Math.round(diff / (7d * 24 * 3600 * 1000)) + 1;
    }

    /** 某一天是周几：1=周一 … 7=周日 */
    public static int dayOfWeekOf(Calendar any) {
        int d = any.get(Calendar.DAY_OF_WEEK);
        return d == Calendar.SUNDAY ? 7 : d - 1;
    }

    /** 第 week 周的周一 */
    public static Calendar mondayOfWeek(int week) {
        Calendar c = termMonday();
        c.add(Calendar.DAY_OF_MONTH, (week - 1) * 7);
        return c;
    }

    /** 第 week 周第 day 天（day: 1=周一 … 7=周日）那一天，零点 */
    public static Calendar dayDate(int week, int day) {
        Calendar c = mondayOfWeek(week);
        c.add(Calendar.DAY_OF_MONTH, day - 1);
        return c;
    }

    public static String dateOf(int week, int day) {
        return new SimpleDateFormat("MM/dd", Locale.CHINA).format(dayDate(week, day).getTime());
    }

    /** 单日视图的标题：「周二 · 12月15日」 */
    public static String dayTitle(Calendar any) {
        return "周" + Course.dayName(dayOfWeekOf(any)) + " · "
                + new SimpleDateFormat("M月d日", Locale.CHINA).format(any.getTime());
    }

    /**
     * 单日视图的副标题：「第 2 周 · 3 节课」/「今天 · 第 2 周 · 没课」/「不在本学期内」。
     *
     * 天数写成「没课」而不是「0 节课」，是为了让用户一眼看出这是结果而不是加载中。
     */
    public static String daySubtitle(int week, int count, boolean isToday, boolean inTerm) {
        if (!inTerm) {
            return "不在本学期内";
        }
        String base = "第 " + week + " 周 · " + (count == 0 ? "没课" : count + " 节课");
        return isToday ? "今天 · " + base : base;
    }

    /** 前后翻单日时判断是否还能走：返回夹在学期内的一天，越界则返回 false */
    public static boolean shiftDay(Calendar cursor, int delta) {
        Calendar next = (Calendar) cursor.clone();
        next.add(Calendar.DAY_OF_MONTH, delta);
        int w = weekOf(next);
        if (w < 1 || w > totalWeeks()) {
            return false;
        }
        cursor.setTimeInMillis(next.getTimeInMillis());
        return true;
    }

    public static String rangeText(int week) {
        Calendar a = mondayOfWeek(week);
        Calendar b = (Calendar) a.clone();
        b.add(Calendar.DAY_OF_MONTH, 6);
        SimpleDateFormat f = new SimpleDateFormat("MM/dd", Locale.CHINA);
        return f.format(a.getTime()) + " - " + f.format(b.getTime());
    }

    public static int todayDayOfWeek() {
        int d = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);
        return d == Calendar.SUNDAY ? 7 : d - 1;
    }
}
