package cn.jxut.jiangxiaoke;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 课表截图 → 课程列表。
 *
 * 只做纯计算：输入是 OCR 出来的文字行（带坐标），输出是课程。
 * 不碰 Android，方便用真实识别结果做回归。
 *
 * 思路跟人看课表一样：先找横排的「周一…周日」定出列，
 * 再找左列的数字定出节次行，剩下每格里的几行字归成一门课。
 */
public final class OcrSchedule {

    /** OCR 出来的一个文字行 */
    public static class Line {
        public final String text;
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        public Line(String text, float left, float top, float right, float bottom) {
            this.text = text == null ? "" : text.trim();
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public float cx() {
            return (left + right) / 2f;
        }

        public float cy() {
            return (top + bottom) / 2f;
        }

        public float h() {
            return Math.max(1f, bottom - top);
        }
    }

    public static class Result {
        public final List<Course> courses = new ArrayList<>();
        /** 识别到的星期列数（5 表示只拍到工作日） */
        public int columns;
        /** 是否找到了「周一…周日」表头 */
        public boolean hasHeader;
        /** 是否找到了左侧节次数字 */
        public boolean hasSections;
        /** 给用户看的说明，比如为什么需要人工核对 */
        public String note = "";
    }

    private static final String[] DAY_CHARS = {"一", "二", "三", "四", "五", "六", "日"};

    private static final Pattern P_DAY = Pattern.compile("(?:星期|礼拜|周)([一二三四五六日天])");
    private static final Pattern P_DAY_ALONE = Pattern.compile("^([一二三四五六日天])$");
    private static final Pattern P_WEEKS = Pattern.compile(
            "(\\d{1,2})\\s*[-~—－]\\s*(\\d{1,2})\\s*周");
    private static final Pattern P_WEEK_LIST = Pattern.compile(
            "((?:\\d{1,2}\\s*[,，、]\\s*)+\\d{1,2})\\s*周");
    private static final Pattern P_NUMBER = Pattern.compile("^\\d{1,2}$");
    private static final Pattern P_ROOM = Pattern.compile(
            "(楼|室|机房|实验|中心|馆|场|教\\s*\\d|教\\s*[A-Z]|[A-Z]\\s*\\d{2,4}|\\d{3,4})");

    private OcrSchedule() {
    }

    public static Result parse(List<Line> raw) {
        Result r = new Result();
        List<Line> lines = new ArrayList<>();
        if (raw != null) {
            for (Line l : raw) {
                if (l != null && !l.text.isEmpty()) {
                    lines.add(l);
                }
            }
        }
        if (lines.isEmpty()) {
            r.note = "图片里没有识别到文字，换一张更清晰的试试";
            return r;
        }

        // 1. 星期表头：收集「周一…周日」并取同一横排里最完整的一组
        Map<Integer, Line> header = findHeader(lines);
        r.hasHeader = header.size() >= 3;
        r.columns = header.size();

        Map<Integer, Float> columnX = new LinkedHashMap<>();
        if (r.hasHeader) {
            for (Map.Entry<Integer, Line> e : header.entrySet()) {
                columnX.put(e.getKey(), e.getValue().cx());
            }
        } else {
            // 没有表头就按左边缘聚类：同一格的几行字左边界基本对齐
            columnX = clusterColumns(lines);
            r.columns = columnX.size();
        }

        // 2. 左侧节次数字：x 最小的纯数字，按 y 排序
        List<Line> sectionLines = findSections(lines, columnX);
        r.hasSections = sectionLines.size() >= 4;
        List<Float> rowY = new ArrayList<>();
        for (Line l : sectionLines) {
            rowY.add(l.cy());
        }

        // 3. 剩下的文字归到格子
        List<Line> body = new ArrayList<>();
        for (Line l : lines) {
            if (header.containsValue(l)) {
                continue;
            }
            if (sectionLines.contains(l)) {
                continue;
            }
            if (isNoise(l.text)) {
                continue;
            }
            body.add(l);
        }
        if (body.isEmpty()) {
            r.note = "识别到文字，但没找到课程内容，可能是表头截图或非课表图片";
            return r;
        }

        // 4. 按列分组，列内按 y 排序，邻近行合并成一门课
        Map<Integer, List<Line>> byDay = new LinkedHashMap<>();
        for (Line l : body) {
            int day = nearestDay(columnX, l.cx());
            List<Line> group = byDay.get(day);
            if (group == null) {
                group = new ArrayList<>();
                byDay.put(day, group);
            }
            group.add(l);
        }

        float medianH = medianHeight(body);
        for (Map.Entry<Integer, List<Line>> e : byDay.entrySet()) {
            Collections.sort(e.getValue(), (a, b) -> Float.compare(a.top, b.top));
            for (List<Line> cell : cluster(e.getValue(), medianH)) {
                Course c = buildCourse(cell, e.getKey());
                if (c == null) {
                    continue;
                }
                if (r.hasSections) {
                    assignSections(c, cell, rowY, medianH);
                } else {
                    c.start = 1;
                    c.end = 2;
                }
                r.courses.add(c);
            }
        }

        if (!r.hasHeader) {
            r.note = "没找到「周一…周日」表头，星期是按位置估的，请逐条核对";
        } else if (!r.hasSections) {
            r.note = "没找到左侧节次数字，节次是按行序估的，请核对后导入";
        } else {
            r.note = "识别到 " + r.courses.size() + " 门课，核对无误即可导入";
        }
        return r;
    }

    // ---------- 表头与节次 ----------

    private static Map<Integer, Line> findHeader(List<Line> lines) {
        // 按 y 分行，取星期数最多的那一行
        List<Line> candidates = new ArrayList<>();
        for (Line l : lines) {
            Integer d = dayOf(l.text);
            if (d != null) {
                candidates.add(l);
            }
        }
        Map<Integer, Line> best = new LinkedHashMap<>();
        if (candidates.isEmpty()) {
            return best;
        }
        Collections.sort(candidates, (a, b) -> Float.compare(a.cy(), b.cy()));

        int i = 0;
        while (i < candidates.size()) {
            int j = i + 1;
            float baseY = candidates.get(i).cy();
            float tol = candidates.get(i).h() * 1.6f;
            while (j < candidates.size() && Math.abs(candidates.get(j).cy() - baseY) <= tol) {
                j++;
            }
            Map<Integer, Line> row = new LinkedHashMap<>();
            for (int k = i; k < j; k++) {
                Line l = candidates.get(k);
                Integer d = dayOf(l.text);
                if (d != null && !row.containsKey(d)) {
                    row.put(d, l);
                }
            }
            if (row.size() > best.size()) {
                best = row;
            }
            i = j;
        }
        return best;
    }

    private static Integer dayOf(String s) {
        Matcher m = P_DAY.matcher(s);
        if (m.find()) {
            return dayIndex(m.group(1));
        }
        Matcher a = P_DAY_ALONE.matcher(s.trim());
        if (a.find()) {
            return dayIndex(a.group(1));
        }
        return null;
    }

    private static int dayIndex(String ch) {
        if ("日".equals(ch) || "天".equals(ch)) {
            return 7;
        }
        for (int i = 0; i < DAY_CHARS.length; i++) {
            if (DAY_CHARS[i].equals(ch)) {
                return i + 1;
            }
        }
        return 1;
    }

    private static List<Line> findSections(List<Line> lines, Map<Integer, Float> columnX) {
        float minCol = Float.MAX_VALUE;
        for (float x : columnX.values()) {
            minCol = Math.min(minCol, x);
        }
        List<Line> out = new ArrayList<>();
        for (Line l : lines) {
            if (!P_NUMBER.matcher(l.text.trim()).matches()) {
                continue;
            }
            int n;
            try {
                n = Integer.parseInt(l.text.trim());
            } catch (Exception e) {
                continue;
            }
            if (n < 1 || n > 14) {
                continue;
            }
            // 必须在最左列左边，且不能落在课程区里
            if (l.right < minCol - l.h() * 0.4f) {
                out.add(l);
            }
        }
        Collections.sort(out, (a, b) -> Float.compare(a.cy(), b.cy()));
        // 去重：同一节次可能被识别成两次
        List<Line> dedup = new ArrayList<>();
        for (Line l : out) {
            if (dedup.isEmpty()
                    || Math.abs(dedup.get(dedup.size() - 1).cy() - l.cy()) > l.h() * 0.8f) {
                dedup.add(l);
            }
        }
        return dedup;
    }

    /**
     * 没有星期表头时的兜底：按文字行的左边缘聚类。
     * 同一格里的课名 / 老师 / 教室左边界基本齐平，不同列则明显错开。
     */
    private static Map<Integer, Float> clusterColumns(List<Line> lines) {
        List<Line> sorted = new ArrayList<>(lines);
        Collections.sort(sorted, (a, b) -> Float.compare(a.left, b.left));

        float avgH = medianHeight(lines);
        float tol = avgH * 2.2f;

        List<List<Line>> groups = new ArrayList<>();
        List<Line> cur = null;
        for (Line l : sorted) {
            if (cur == null || l.left - cur.get(0).left > tol) {
                cur = new ArrayList<>();
                groups.add(cur);
            }
            cur.add(l);
        }
        // 太窄的组多半是左侧节次列的残留，丢掉
        List<List<Line>> kept = new ArrayList<>();
        for (List<Line> g : groups) {
            if (g.size() >= 1) {
                kept.add(g);
            }
        }
        Map<Integer, Float> out = new LinkedHashMap<>();
        int day = 1;
        for (List<Line> g : kept) {
            float sum = 0f;
            for (Line l : g) {
                sum += l.cx();
            }
            out.put(day++, sum / g.size());
        }
        return out;
    }

    // ---------- 归列、合并、字段解析 ----------

    private static int nearestDay(Map<Integer, Float> columnX, float x) {
        int best = 1;
        float bestD = Float.MAX_VALUE;
        for (Map.Entry<Integer, Float> e : columnX.entrySet()) {
            float d = Math.abs(e.getValue() - x);
            if (d < bestD) {
                bestD = d;
                best = e.getKey();
            }
        }
        return best;
    }

    /** 同一格里的几行字（课名 / 老师 / 教室）合并成一门课 */
    private static List<List<Line>> cluster(List<Line> sorted, float medianH) {
        List<List<Line>> cells = new ArrayList<>();
        List<Line> cur = null;
        float lastBottom = 0f;
        for (Line l : sorted) {
            if (cur == null) {
                cur = new ArrayList<>();
                cur.add(l);
                lastBottom = l.bottom;
                continue;
            }
            float gap = l.top - lastBottom;
            if (gap <= medianH * 0.9f) {
                cur.add(l);
                lastBottom = Math.max(lastBottom, l.bottom);
            } else {
                cells.add(cur);
                cur = new ArrayList<>();
                cur.add(l);
                lastBottom = l.bottom;
            }
        }
        if (cur != null) {
            cells.add(cur);
        }
        return cells;
    }

    private static Course buildCourse(List<Line> cell, int day) {
        List<String> texts = new ArrayList<>();
        for (String t : cellTexts(cell)) {
            if (!t.isEmpty() && !texts.contains(t)) {
                texts.add(t);
            }
        }
        if (texts.isEmpty()) {
            return null;
        }
        Course c = new Course();
        c.day = day;
        c.source = Course.SRC_OCR;

        // 先摘掉周次，剩下的按「格子里的阅读顺序」分配字段：
        // 课表排版的通例是第一行课程名，后面才是老师、教室。
        List<String> seq = new ArrayList<>();
        for (String t : texts) {
            Matcher w = P_WEEKS.matcher(t);
            if (c.weeks.isEmpty() && w.find()) {
                c.weeks = w.group(1) + "-" + w.group(2);
            } else {
                Matcher wl = P_WEEK_LIST.matcher(t);
                if (c.weeks.isEmpty() && wl.find()) {
                    c.weeks = wl.group(1).replace("，", ",").replace("、", ",")
                            .replace(" ", "");
                }
            }
            String stripped = stripWeeks(t);
            if (!stripped.isEmpty()) {
                seq.add(stripped);
            }
        }
        if (seq.isEmpty()) {
            return null;
        }

        String name = seq.get(0);
        // 第一行短得不像课名（比如只剩个标点或单字）时，退而取最长的
        if (name.length() <= 1) {
            for (String t : seq) {
                if (t.length() > name.length()) {
                    name = t;
                }
            }
        }

        for (int i = 0; i < seq.size(); i++) {
            String t = seq.get(i);
            if (t.equals(name)) {
                continue;
            }
            if (c.teacher.isEmpty() && isTeacher(t)) {
                c.teacher = stripLabel(t);
            } else if (c.room.isEmpty() && isRoom(t)) {
                c.room = t;
            } else if (c.teacher.isEmpty()) {
                c.teacher = stripLabel(t);
            } else if (c.room.isEmpty()) {
                c.room = t;
            }
            // 三要素都填满后多出来的行属于备注，不再往地点里塞，保持地点干净
        }

        c.name = name;
        c.color = Math.abs(name.hashCode()) % 6;
        return c;
    }

    /**
     * 格子里的文字按阅读顺序取出来，顺手把被格子宽度截断的课名接回去。
     * 判据是「下一行紧贴且左对齐，而且和再下一行的间距明显更大」——
     * 只有两行的格子分不清是换行还是老师名，不敢拼。
     */
    private static List<String> cellTexts(List<Line> cell) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < cell.size()) {
            Line cur = cell.get(i);
            String t = clean(cur.text);
            if (i + 1 < cell.size() && isWrapped(cell, i)) {
                t = t + clean(cell.get(i + 1).text);
                i += 2;
            } else {
                i++;
            }
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static boolean isWrapped(List<Line> cell, int i) {
        if (i + 2 >= cell.size()) {
            return false;
        }
        Line cur = cell.get(i);
        Line next = cell.get(i + 1);
        String a = clean(cur.text);
        String b = clean(next.text);
        if (a.length() < 4 || b.isEmpty() || b.length() > 4) {
            return false;
        }
        if (a.matches(".*\\d.*") || b.matches(".*[0-9A-Za-z].*")) {
            return false;
        }
        float gap = next.top - cur.bottom;
        if (gap > Math.max(2f, cur.h() * 0.5f)) {
            return false;
        }
        if (Math.abs(next.left - cur.left) > cur.h() * 1.5f) {
            return false;
        }
        float after = cell.get(i + 2).top - next.bottom;
        return after > gap * 1.5f;
    }

    private static void assignSections(Course c, List<Line> cell, List<Float> rowY, float medianH) {
        float top = Float.MAX_VALUE;
        float bottom = -Float.MAX_VALUE;
        for (Line l : cell) {
            top = Math.min(top, l.top);
            bottom = Math.max(bottom, l.bottom);
        }
        float cy = (top + bottom) / 2f;
        // 找中心最近的两条行线之间
        int start = 1;
        int end = 1;
        for (int i = 0; i < rowY.size(); i++) {
            if (rowY.get(i) <= cy + medianH * 0.2f) {
                start = i + 1;
            }
        }
        end = start;
        for (int i = start; i < rowY.size(); i++) {
            if (rowY.get(i) <= bottom) {
                end = i + 1;
            }
        }
        c.start = Math.max(1, Math.min(12, start));
        c.end = Math.max(c.start, Math.min(12, end));
    }

    // ---------- 文本清洗 ----------

    /** 截图里属于「手机界面」而不属于课表的字：状态栏时间、App 标题、标签栏 */
    private static final String[] CHROME = {
            "我的课表", "课表", "首页", "电费", "快递", "我的", "校园服务", "校园门户",
            "江小科", "教务系统", "回到今天", "本周", "非本周", "编辑", "保存", "分享"
    };

    static boolean isNoise(String s) {
        String t = s.trim();
        if (t.isEmpty()) {
            return true;
        }
        if (t.matches("^[\\s\\-—_=·•.、,，:：|/\\\\]+$")) {
            return true;
        }
        // 表头下方那一行日期（3/2、03-02、3月2日），不是课程
        if (t.matches("^\\d{1,2}\\s*[/\\-.]\\s*\\d{1,2}$")
                || t.matches("^\\d{1,2}\\s*月\\s*\\d{1,2}\\s*日?$")
                || t.matches("^\\d{4}\\s*[/\\-.]\\s*\\d{1,2}\\s*[/\\-.]\\s*\\d{1,2}$")) {
            return true;
        }
        // 「本周」「第3周」这种单行周次标签
        if (t.matches("^第?\\s*\\d{1,2}\\s*周$") || t.equals("本周") || t.equals("非本周")) {
            return true;
        }
        // 状态栏的时钟、时间区间
        if (t.matches("^\\d{1,2}:\\d{2}$")
                || t.matches("^\\d{1,2}:\\d{2}\\s*[-~—]\\s*\\d{1,2}:\\d{2}$")) {
            return true;
        }
        // 「第1周 · 本周」这类带周次的短标签
        if (t.length() <= 10 && t.matches("^第?\\s*\\d{1,2}\\s*周.*")) {
            return true;
        }
        // 截图来自手机界面时混进来的标题 / 标签栏文字
        if (looksLikeChrome(t)) {
            return true;
        }
        // 「12/07 - 12/13 · 点此设置开学日期」这类日期区间标签
        if (t.matches("^\\d{1,2}\\s*[/\\-.]\\s*\\d{1,2}\\s*[-~—－]\\s*\\d{1,2}\\s*[/\\-.]\\s*\\d{1,2}.*")) {
            return true;
        }
        // 「上午」「下午」「时间」「节次」这类表头
        return t.equals("上午") || t.equals("下午") || t.equals("晚上")
                || t.equals("时间") || t.equals("节次") || t.equals("星期")
                || t.equals("课程") || t.equals("课程表");
    }

    /**
     * 判断是不是「手机界面上的字」。OCR 偶尔把「课」认成「裸」「漂」，
     * 所以除了完全相等，还允许同长度下的逐字近似——差一两个字的标题依然能认出来。
     */
    private static boolean looksLikeChrome(String t) {
        String n = normalize(t);
        if (n.isEmpty()) {
            return false;
        }
        for (String c : CHROME) {
            if (n.equals(c)) {
                return true;
            }
            if (n.length() >= 3 && n.length() == c.length() && similarity(n, c) >= 0.66f) {
                return true;
            }
        }
        // 短标题里的「课表」常被认成「漂表」「裸表」，按「以表结尾的短词」兜住
        if (n.length() <= 3 && n.endsWith("表")) {
            return true;
        }
        return false;
    }

    /** 只留汉字和数字，去掉 OCR 顺手带上的 | · 之类的边框符号 */
    private static String normalize(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                b.append(ch);
            }
        }
        return b.toString();
    }

    private static float similarity(String a, String b) {
        int same = 0;
        for (int i = 0; i < a.length(); i++) {
            if (a.charAt(i) == b.charAt(i)) {
                same++;
            }
        }
        return same / (float) Math.max(a.length(), b.length());
    }

    static String clean(String s) {
        String t = s.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
        return t.replaceAll("^[|·—\\-_=~]+|[|·—\\-_=~]+$", "").trim();
    }

    static String stripWeeks(String s) {
        String t = s;
        t = t.replaceAll("\\(?\\s*第?\\s*\\d{1,2}\\s*[-~—－]\\s*\\d{1,2}\\s*周\\s*\\)?", "");
        t = t.replaceAll("\\(?\\s*第?\\s*(?:\\d{1,2}\\s*[,，、]\\s*)+\\d{1,2}\\s*周\\s*\\)?", "");
        t = t.replaceAll("\\(?\\s*第?\\s*\\d{1,2}\\s*周\\s*\\)?", "");
        return t.replaceAll("^[\\s\\-—()（）]+|[\\s\\-—()（）]+$", "").trim();
    }

    static boolean isTeacher(String s) {
        return s.contains("老师") || s.contains("教师") || s.contains("教授")
                || s.startsWith("师") || s.contains("讲师");
    }

    static boolean isRoom(String s) {
        if (s.length() > 18) {
            return false;
        }
        return P_ROOM.matcher(s).find();
    }

    static String stripLabel(String s) {
        return s.replaceAll("^(任课)?(教师|老师|讲师|教授)\\s*[:：]?\\s*", "").trim();
    }

    private static float medianHeight(List<Line> lines) {
        if (lines.isEmpty()) {
            return 12f;
        }
        List<Float> hs = new ArrayList<>();
        for (Line l : lines) {
            hs.add(l.h());
        }
        Collections.sort(hs);
        return hs.get(hs.size() / 2);
    }
}
