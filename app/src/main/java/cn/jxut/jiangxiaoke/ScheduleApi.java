package cn.jxut.jiangxiaoke;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 教务课表接入。
 *
 * 已核对的真实地址：https://jxut.educationgroup.cn/ksgl/stdSchedule/{周次}
 * 页面虽是 Vue 渲染，但服务端把整学期数据直接内联成 JS 变量：
 *   var course = [ 7 天 ][ 10 节 ] 的网格，每格是 JSON 字符串，字段：
 *     kcmc 课程名 / xm 教师 / jsmc 教室 / jc 节次(如 0102) / zc 周次(如 1-17)
 *     xq 星期(1=周一) / xqmc 校区 / bjmc 班级 / xnxq 学年学期 / id 唯一标识
 * 因此一次请求即可拿到整学期课表，不需要按周抓取。
 */
public final class ScheduleApi {

    private static final String TAG = "JXK";

    private ScheduleApi() {
    }

    public static String url(int week) {
        return Jxut.BASE + "/ksgl/stdSchedule/" + week;
    }

    public static String fetch(int week) throws IOException {
        Http.Resp r = Http.get(url(week), null);
        String body = r.body == null ? "" : r.body;
        Log.i(TAG, "schedule fetch week=" + week + " code=" + r.code
                + " len=" + body.length() + " final=" + r.url);
        // 会话过期时教务会 302 到统一身份认证页，解析出来是 0 门课。
        // 必须把它当失败，否则用户只看到「课表没同步」，不知道要重新登录。
        boolean bounced = r.url != null && (r.url.contains("login")
                || r.url.contains("auth") || r.url.contains("sso"));
        if (r.code >= 400 || bounced || !body.contains("var course")) {
            throw new IOException("教务会话失效或页面异常 code=" + r.code
                    + " final=" + r.url);
        }
        return body;
    }

    /** 一次同步的明细：抓了哪几周、各抓到几门、哪几周失败 */
    public static final class SyncReport {
        public final List<Course> courses = new ArrayList<>();
        public final int[] weeks;
        public final int[] counts;
        public int failures;

        SyncReport(int[] weeks) {
            this.weeks = weeks;
            this.counts = new int[weeks.length];
        }

        public String summary() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < weeks.length; i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(weeks[i]).append("周:").append(counts[i]);
            }
            if (failures > 0) {
                sb.append(" · 失败").append(failures).append("周");
            }
            return sb.toString();
        }
    }

    /**
     * 该向教务请求哪几周：一周都不能漏。
     *
     * 之前按「均匀采样 8 周」抓，当前第 15 周、学期 17 周时采到的是
     * 1/3/6/8/10/12/15/17，正好没有第 16 周——服务端若按周返回课表，
     * 下周的满课就永远进不来。现在改成逐周全量抓，最多 20 周。
     */
    public static int[] sampleWeeks(int current, int total) {
        if (total < 1) {
            total = 1;
        }
        total = Math.min(total, 20);
        int[] out = new int[total];
        for (int i = 0; i < total; i++) {
            out[i] = i + 1;
        }
        return out;
    }

    /** 同步整学期课表（兼容旧调用） */
    public static List<Course> syncAll() throws IOException {
        return syncAllDetailed().courses;
    }

    /** 逐周抓取并合并，返回带明细的结果 */
    public static SyncReport syncAllDetailed() throws IOException {
        int current = Math.max(1, Timetable.currentWeek());
        int[] weeks = sampleWeeks(current, Timetable.totalWeeks());
        SyncReport report = new SyncReport(weeks);
        IOException last = null;

        // 并发抓，不然 17 周串行要等十几秒。每格存那一周的页面或异常。
        final String[] pages = new String[weeks.length];
        final IOException[] errors = new IOException[weeks.length];
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors
                .newFixedThreadPool(Math.min(6, weeks.length));
        java.util.List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < weeks.length; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                try {
                    pages[idx] = fetch(weeks[idx]);
                } catch (IOException e) {
                    errors[idx] = e;
                }
            }));
        }
        try {
            for (java.util.concurrent.Future<?> f : futures) {
                f.get();
            }
        } catch (Exception e) {
            Log.w(TAG, "schedule fetch interrupted: " + e);
        } finally {
            pool.shutdownNow();
        }

        for (int i = 0; i < weeks.length; i++) {
            if (errors[i] != null) {
                last = errors[i];
                report.failures++;
                continue;
            }
            String html = pages[i];
            // 全部周的原文落盘，便于逐周比对教务原始数据与 App 解析结果
            dumpAs(html, "schedule_raw_w" + weeks[i] + ".html");
            List<Course> one = parse(html);
            report.counts[i] = one.size();
            for (Course c : one) {
                mergeInto(report, c);
            }
            if (one.isEmpty() && html != null && !html.isEmpty()) {
                dump(html);
            }
        }
        if (report.courses.isEmpty() && last != null) {
            throw last;
        }
        Log.i(TAG, "schedule merged courses=" + report.courses.size()
                + " fetched=" + (weeks.length - report.failures)
                + " detail=" + report.summary());
        Store.put("schedule_sync_detail", report.summary());
        return report;
    }

    /**
     * 把某周页面里的一门课并进总表。
     * 同一课程块（教务 id + 星期 + 节次 + 教室）在不同周页面里可能带不同的周次表达式，
     * 这里取并集，既不会重复堆课，也不会因为只保留第一份而丢掉后面几周。
     */
    static void mergeInto(SyncReport report, Course c) {
        for (Course x : report.courses) {
            if (!sameBlock(x, c)) {
                continue;
            }
            x.weeks = unionWeeks(x.weeks, c.weeks);
            if (x.teacher.isEmpty() && !c.teacher.isEmpty()) {
                x.teacher = c.teacher;
            }
            if (x.room.isEmpty() && !c.room.isEmpty()) {
                x.room = c.room;
            }
            return;
        }
        c.color = report.courses.size() % 6;
        report.courses.add(c);
    }

    static boolean sameBlock(Course a, Course b) {
        if (!a.serverId.isEmpty() && !b.serverId.isEmpty()) {
            return a.serverId.equals(b.serverId)
                    && a.day == b.day && a.start == b.start && a.end == b.end
                    && eq(a.room, b.room);
        }
        return sameSlot(a, b);
    }

    /** 周次并集；任一边留空表示「每周」，并集也是每周 */
    static String unionWeeks(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return "";
        }
        TreeSet<Integer> set = new TreeSet<>();
        collectWeeks(a, set);
        collectWeeks(b, set);
        if (set.isEmpty()) {
            return a;
        }
        StringBuilder out = new StringBuilder();
        int start = -1, prev = -1;
        for (int w : set) {
            if (start < 0) {
                start = prev = w;
                continue;
            }
            if (w == prev + 1) {
                prev = w;
                continue;
            }
            appendRange(out, start, prev);
            start = prev = w;
        }
        appendRange(out, start, prev);
        return out.toString();
    }

    private static void appendRange(StringBuilder out, int a, int b) {
        if (out.length() > 0) {
            out.append(',');
        }
        out.append(a == b ? String.valueOf(a) : a + "-" + b);
    }

    private static void collectWeeks(String expr, TreeSet<Integer> out) {
        String s = expr.replace("周", "").replace(" ", "");
        for (String part : s.split("[,，;；]")) {
            if (part.isEmpty()) {
                continue;
            }
            int dash = part.indexOf('-');
            try {
                if (dash > 0) {
                    int a = Integer.parseInt(part.substring(0, dash).trim());
                    int b = Integer.parseInt(part.substring(dash + 1).trim());
                    for (int w = Math.min(a, b); w <= Math.max(a, b); w++) {
                        out.add(w);
                    }
                } else if (part.matches("[0-9]+")) {
                    out.add(Integer.parseInt(part));
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** 周次、星期、节次、教室都一样才算同一个课位；教师/周次要参与判重 */
    static boolean sameSlot(Course a, Course b) {
        return a.day == b.day && a.start == b.start && a.end == b.end
                && eq(a.name, b.name) && eq(a.room, b.room)
                && eq(a.weeks, b.weeks);
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    /** 解析页面内联的 course 网格 */
    public static List<Course> parse(String html) {
        List<Course> out = new ArrayList<>();
        if (html == null || html.isEmpty()) {
            return out;
        }
        String raw = extractGrid(html);
        if (raw == null) {
            Log.w(TAG, "schedule: course grid not found");
            return out;
        }
        try {
            JSONArray grid = new JSONArray(raw);
            Map<String, Course> unique = new LinkedHashMap<>();
            for (int day = 0; day < grid.length(); day++) {
                JSONArray row = grid.optJSONArray(day);
                if (row == null) {
                    continue;
                }
                for (int period = 0; period < row.length(); period++) {
                    String cell = row.optString(period, "");
                    if (cell == null || cell.isEmpty() || "null".equals(cell)) {
                        continue;
                    }
                    JSONObject o;
                    try {
                        o = new JSONObject(cell);
                    } catch (Exception e) {
                        continue;
                    }
                    Course c = new Course();
                    c.serverId = o.optString("id", "").trim();
                    c.name = o.optString("kcmc", "").trim();
                    c.teacher = o.optString("xm", "").trim();
                    c.room = o.optString("jsmc", "").trim();
                    c.weeks = normalizeWeeks(o.optString("zc", ""), o.optString("zcmx", ""));
                    int xq = o.optInt("xq", 0);
                    c.day = (xq >= 1 && xq <= 7) ? xq : day + 1;
                    int[] span = periods(o.optString("jc", ""), period + 1);
                    c.start = span[0];
                    c.end = span[1];
                    if (c.name.isEmpty()) {
                        continue;
                    }
                    // 同一 id 可能在同一天出现多次（一次课分两段、单双周换教室），
                    // 只按 id|day 去重会把后面的整段吞掉——这就是「同步后少了几门课」。
                    Course existing = unique.get(cellKey(c, o.optString("id", "")));
                    if (existing == null) {
                        unique.put(cellKey(c, o.optString("id", "")), c);
                    }
                }
            }
            int i = 0;
            for (Course c : unique.values()) {
                c.color = i++ % 6;
                out.add(c);
            }
        } catch (Exception e) {
            Log.w(TAG, "schedule parse failed: " + e);
        }
        return out;
    }

    /** 取 "var course = [ ... ]" 中的 JSON 文本（按括号配平，避免正则截断） */
    private static String extractGrid(String html) {
        int decl = html.indexOf("var course = ");
        if (decl < 0) {
            decl = html.indexOf("var course=");
        }
        if (decl < 0) {
            return null;
        }
        int start = html.indexOf('[', decl);
        if (start < 0) {
            return null;
        }
        int depth = 0;
        boolean inStr = false;
        for (int i = start; i < html.length(); i++) {
            char ch = html.charAt(i);
            if (inStr) {
                if (ch == '\\') {
                    i++;
                } else if (ch == '"') {
                    inStr = false;
                }
                continue;
            }
            if (ch == '"') {
                inStr = true;
            } else if (ch == '[') {
                depth++;
            } else if (ch == ']') {
                depth--;
                if (depth == 0) {
                    return html.substring(start, i + 1);
                }
            }
        }
        return null;
    }

    /** 单元格判重：id 相同也不能吞掉不同节次 / 不同周次 / 不同教室的课 */
    static String cellKey(Course c, String id) {
        return (id == null || id.isEmpty() ? c.name + "|" + c.teacher : id)
                + "|" + c.day + "|" + c.start + "|" + c.end
                + "|" + c.weeks + "|" + c.room;
    }

    /**
     * 教务的 zc 有时带中文或写成「1-16周」，zcmx 则是精确的 ",1,3,5,"。
     * 后者更可信，用来兜住前者解析失败的情况。
     */
    static String normalizeWeeks(String zc, String zcmx) {
        String a = zc == null ? "" : zc.replace("周", "").replace(" ", "")
                .replace("，", ",").replace("；", ",").replace(";", ",");
        if (a.matches("[0-9,\\-]+")) {
            return a;
        }
        String b = zcmx == null ? "" : zcmx.replace(" ", "");
        StringBuilder out = new StringBuilder();
        for (String p : b.split(",")) {
            if (p.matches("[0-9]+")) {
                if (out.length() > 0) {
                    out.append(',');
                }
                out.append(Integer.parseInt(p));
            }
        }
        return out.toString();
    }

    /** "0102" → {1,2}；"03" → {3,3}；"1-2" / "1~2" 也要认，别当成第 12 节 */
    static int[] periods(String jc, int fallback) {
        if (jc == null) {
            return new int[]{fallback, fallback};
        }
        String s = jc.trim();
        String[] parts = s.split("[-~—至到]+");
        if (parts.length == 2 && parts[0].matches("[0-9]+") && parts[1].matches("[0-9]+")) {
            try {
                int a = Integer.parseInt(parts[0]);
                int b = Integer.parseInt(parts[1]);
                if (a >= 1 && a <= 20 && b >= 1 && b <= 20) {
                    return new int[]{Math.min(a, b), Math.max(a, b)};
                }
            } catch (Exception ignored) {
            }
        }
        String digits = s.replaceAll("[^0-9]", "");
        if (digits.length() >= 4) {
            try {
                int a = Integer.parseInt(digits.substring(0, 2));
                int b = Integer.parseInt(digits.substring(2, 4));
                if (a >= 1 && a <= 20 && b >= 1 && b <= 20) {
                    return new int[]{Math.min(a, b), Math.max(a, b)};
                }
            } catch (Exception ignored) {
            }
        }
        if (digits.length() == 2) {
            try {
                int a = Integer.parseInt(digits);
                if (a >= 1 && a <= 20) {
                    return new int[]{a, a};
                }
            } catch (Exception ignored) {
            }
        }
        return new int[]{fallback, fallback};
    }

    /** 原始页面落盘，便于按真实结构校准解析 */
    private static void dump(String html) {
        dumpAs(html, "schedule.html");
    }

    private static void dumpAs(String html, String name) {
        try {
            File dir = Store.ctx().getExternalFilesDir(null);
            if (dir == null) {
                return;
            }
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(html.getBytes(StandardCharsets.UTF_8));
            fos.close();
            Log.i(TAG, "schedule dump -> " + f.getAbsolutePath());
        } catch (Exception e) {
            Log.w(TAG, "schedule dump failed: " + e.getMessage());
        }
    }
}
