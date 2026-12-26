package cn.jxut.jiangxiaoke;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 正方教务系统（jw.educationgroup.cn/jxkjxy_jsxsd）课表接入。
 *
 * 它和校园微门户（jxut.educationgroup.cn）是两个独立系统，但共用同一套统一身份认证：
 *   1. 门户登录后本地持有 SSO 的 Auth-Token；
 *   2. 打开 /jxkjxy/Logon.do?method=logonByZJ → 302 到
 *      jxut.educationgroup.cn/sso/api?client_id=A0024&redirect_uri=...Logon.do?method=logonByZJ
 *      （client_id 与门户完全相同，就是同一套认证，所以门户登录过就不必再输一次密码）；
 *   3. 已登录时 sso/api 用 meta refresh 把带 code 的回调地址吐回来；
 *   4. 带着 code 回到正方 Logon.do，正方在服务端换到学号并下发自己的 JSESSIONID；
 *   5. 之后 GET /jxkjxy_jsxsd/xskb/xskb_list.do 就是本人的整学期课表。
 *
 * 第 3 步是 meta refresh 而不是 302，普通跳转跟随抓不到，必须单独处理，
 * 否则会误判成「SSO 又要重新登录」。
 *
 * 课表页结构（已按真实页面核对）：
 *   table#kbtable → 每个 <tr> 是一个大节（第一二节 / 第三四节 / …），行首 <th> 是节次，
 *   之后 7 个 <td> 对应周一到周日。一个 td 里可能同时有多门课：
 *     可见块 div.kbcontent1  → 课程名 + 周次 + 教室，多门课之间用「------」分隔；
 *     隐藏块 div.kbcontent   → 同一批课程，额外带「老师」和「[01-02节]」。
 *   两块里的课程顺序一致，按序号配对就能拿到完整信息。
 */
public final class ZhengfangApi {

    private static final String TAG = "JXK";

    public static final String BASE = "https://jw.educationgroup.cn";
    public static final String HOST = "jw.educationgroup.cn";
    /** 统一身份认证入口（和微门户同一个 client_id） */
    public static final String SSO_ENTRY = BASE + "/jxkjxy/Logon.do?method=logonByZJ";
    /** 正方首页 */
    public static final String MAIN = BASE + "/jxkjxy_jsxsd/framework/xsMain.jsp";
    /** 课表页 */
    public static final String TIMETABLE = BASE + "/jxkjxy_jsxsd/xskb/xskb_list.do";

    private static final int MAX_HOP = 10;

    private ZhengfangApi() {
    }

    /** 有没有正方的会话 Cookie */
    public static boolean hasSession() {
        return Cookies.getFor(HOST, "JSESSIONID") != null
                && !Cookies.getFor(HOST, "JSESSIONID").isEmpty();
    }

    public static void clearSession() {
        Cookies.putFor(HOST, "JSESSIONID", "");
    }

    /** 页面像不像「还没登录」 */
    static boolean isLoginPage(String body, String url) {
        if (body == null) {
            return true;
        }
        String u = url == null ? "" : url;
        if (u.contains("/sso/auth")) {
            return true;
        }
        return body.contains("verifycode.servlet")
                || body.contains("userPassword")
                || body.contains("统一身份认证登录");
    }

    /**
     * 建会话：拿门户的 SSO 登录态换正方自己的 JSESSIONID。
     *
     * @throws IOException 门户会话已失效（需要重新登录门户），或正方返回异常
     */
    public static void ensureSession() throws IOException {
        Http.Resp r = Http.get(TIMETABLE, null);
        if (!isLoginPage(r.body, r.url)) {
            Log.i(TAG, "zf: 已有会话 code=" + r.code + " len=" + r.body.length());
            return;
        }
        Log.i(TAG, "zf: 未登录，走 SSO 换票 url=" + r.url);

        // 这条路全是 302 + meta refresh，跟着走到底
        r = follow(SSO_ENTRY, 0);
        dumpAs(r.body, "zf_logon.html");

        if (isLoginPage(r.body, r.url)) {
            throw new IOException("门户会话已失效，请重新登录");
        }

        r = Http.get(TIMETABLE, null);
        if (isLoginPage(r.body, r.url)) {
            throw new IOException("正方课表页仍要求登录 final=" + r.url);
        }
        Log.i(TAG, "zf: 换票成功 code=" + r.code + " len=" + r.body.length()
                + " session=" + (hasSession() ? "有" : "无"));
    }

    /**
     * 给系统浏览器准备一个「免登录」入口。
     *
     * 浏览器和我们不共享 Cookie，直接把 xsMain.jsp 丢过去必然是登录页。但统一认证是同一套：
     * 用门户登录态现换一个 code，把带 code 的回调地址交给浏览器，由浏览器自己完成最后一步
     * 换票、拿到它自己的 JSESSIONID —— 用户不用在浏览器里再登一次。
     *
     * code 是一次性的：拿到就必须立刻交出去，中途绝不能再拿它发任何请求，否则就被用掉了。
     *
     * @return 带 code 的回跳地址；门户没登录或链路异常时返回 null（调用方回退到首页）
     */
    /**
     * 换票链路是不是被踢回了门户首页。
     *
     * 未登录、或者门户那边的会话过期时，正方会把人一路 302 到
     * {@code https://jxut.educationgroup.cn/portal/home}——这时浏览器里看到的是一个
     * 需要登录的门户，而不是课表。识别出来才能改成「先登录」而不是硬开。
     */
    public static boolean isPortalLogin(String url) {
        if (url == null) {
            return false;
        }
        if (url.contains("/portal/home")) {
            return true;
        }
        // 门户会话过期时，sso/api 会把整条换票链踢回登录页：
        //   /sso/auth?redirect=/api?client_id=A0024&redirect_uri=...Logon.do...
        // 以前只认 /portal/home，这种落点被当成「有效入口」直接丢给浏览器，
        // 用户看到的就是「教务系统又要重新登录」。必须是登录页就回去重新登录。
        if (!url.contains("/sso/auth")) {
            return false;
        }
        // 带 code 的回调是正常换票的中转，不算未登录
        if (url.contains("code=")) {
            return false;
        }
        return true;
    }

    public static String browserLaunchUrl() {
        String cur = SSO_ENTRY;
        for (int i = 0; i < MAX_HOP; i++) {
            Http.Resp r;
            try {
                r = Http.peek(cur);
            } catch (Exception e) {
                Log.w(TAG, "zf: 浏览器入口中断 " + e);
                return null;
            }
            String loc = r.location;
            if (loc != null && !loc.isEmpty()) {
                if (loc.contains("Logon.do") && loc.contains("code=")) {
                    Log.i(TAG, "zf: 拿到浏览器免登录入口");
                    return loc;
                }
                cur = loc;
                continue;
            }
            String meta = metaRefresh(r.body, r.url == null ? cur : r.url);
            if (meta == null) {
                // 停在这里多半是门户登录页（未登录时正方会把整条链路踢回 /portal/home）。
                // 把落点交回去，让调用方判断是「继续开」还是「先登录」，别直接返回 null
                // 又把用户丢到教务首页再被踢一次。
                String stop = r.url == null ? cur : r.url;
                Log.w(TAG, "zf: 浏览器入口停在 " + stop + " code=" + r.code);
                return stop;
            }
            cur = meta;
        }
        return null;
    }

    /** 跟着 302 / meta refresh 一路走到头 */
    private static Http.Resp follow(String url, int depth) throws IOException {
        if (depth > MAX_HOP) {
            throw new IOException("跳转次数过多");
        }
        Http.Resp r = Http.get(url, null);
        String next = metaRefresh(r.body, r.url == null ? url : r.url);
        if (next == null) {
            return r;
        }
        Log.i(TAG, "zf: meta refresh -> " + next);
        return follow(next, depth + 1);
    }

    /** 解析 <meta http-equiv="refresh" content="0; url=/sso/auth?..."> */
    static String metaRefresh(String body, String base) {
        if (body == null || body.isEmpty() || !body.contains("refresh")) {
            return null;
        }
        Matcher m = Pattern.compile(
                "http-equiv=[\"']refresh[\"'][^>]*content=[\"'][^;]*;\\s*url=([^\"']+)[\"']",
                Pattern.CASE_INSENSITIVE).matcher(body);
        if (!m.find()) {
            return null;
        }
        String target = m.group(1).trim().replace("&amp;", "&");
        try {
            return URI.create(base).resolve(target).toString();
        } catch (Exception e) {
            return target;
        }
    }

    /** 抓课表页原文；失败抛异常，调用方据此决定要不要退回微门户 */
    public static String fetchTimetable() throws IOException {
        ensureSession();
        Http.Resp r = Http.get(TIMETABLE, null);
        String body = r.body == null ? "" : r.body;
        Log.i(TAG, "zf: 课表 code=" + r.code + " len=" + body.length() + " url=" + r.url);
        dumpAs(body, "zf_timetable.html");
        if (r.code >= 400 || isLoginPage(body, r.url)) {
            throw new IOException("正方课表读取失败 code=" + r.code + " url=" + r.url);
        }
        return body;
    }

    // ===================== 解析 =====================

    /**
     * 从课表页每一行行首的 th 抓取真实节次时间：
     *   第一二节 08:20-09:50 / 第三四节 10:10-11:40 / … / 中午第十一十二节 12:20-14:00
     * 抓不到返回空表（提醒回退内置作息）。
     */
    public static ClassTime.PeriodTable parsePeriodTimes(String html) {
        ClassTime.PeriodTable pt = new ClassTime.PeriodTable();
        if (html == null || html.isEmpty()) {
            return pt;
        }
        String table = extractTable(html);
        if (table == null) {
            return pt;
        }
        Pattern thPat = Pattern.compile("<th[^>]*>(.*?)</th>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Pattern timePat = Pattern.compile(
                "(\\d{1,2})\\s*[:：]\\s*(\\d{2})\\s*[-~—–至到]\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2})");
        int timedRows = 0;
        for (String row : rows(table)) {
            Matcher th = thPat.matcher(row);
            String cell = null;
            while (th.find()) {
                String raw = th.group(1);
                if (timePat.matcher(raw).find()) {
                    cell = raw;
                    break;
                }
            }
            if (cell == null) {
                continue;
            }
            Matcher tm = timePat.matcher(cell);
            if (!tm.find()) {
                continue;
            }
            int sh = Integer.parseInt(tm.group(1));
            int sm = Integer.parseInt(tm.group(2));
            int eh = Integer.parseInt(tm.group(3));
            int em = Integer.parseInt(tm.group(4));
            int sMin = sh * 60 + sm;
            int eMin = eh * 60 + em;
            int[] range = (sh <= 23 && sm <= 59 && eh <= 23 && em <= 59) ? periodRange(cell) : null;
            if (range == null) {
                // 节次名认不出就按行序：第 1 个有大节时间的行 = 1-2 节，第 2 个 = 3-4 节…
                int ps = timedRows * 2 + 1;
                range = new int[]{ps, ps + 1};
            }
            pt.fill(range[0], range[1], sMin, eMin);
            timedRows++;
        }
        return pt;
    }

    /**
     * 「第一二节」「第九十节」「中午第十一十二节」→ 起止节次。
     * 连写按单字数拆分：九十 = 9,10、十一十二 = 11,12；认不出返回 null。
     */
    static int[] periodRange(String cell) {
        if (cell == null) {
            return null;
        }
        String text = cell.replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replaceAll("\\s+", "");
        text = text.replaceAll("\\d{1,2}[:：]\\d{2}[^节]*$", "");
        int a = text.indexOf('第');
        int b = a >= 0 ? text.indexOf('节', a + 1) : -1;
        // 只认「第…节」格式；没有这个标记（如「星期一」）交给调用方按行序兜底
        if (a < 0 || b <= a + 1) {
            return null;
        }
        String seg = text.substring(a + 1, b);
        int first = -1, second = -1;
        for (int i = 0; i < seg.length(); i++) {
            char ch = seg.charAt(i);
            int v = -1;
            if (ch == '十') {
                int next = i + 1 < seg.length() ? cnDigit(seg.charAt(i + 1)) : -1;
                if (next > 0) {
                    v = 10 + next;
                    i++;
                } else {
                    v = 10;
                }
            } else {
                v = cnDigit(ch);
            }
            if (v <= 0) {
                continue;
            }
            if (first < 0) {
                first = v;
            } else if (second < 0) {
                second = v;
            } else {
                break;
            }
        }
        if (first < 0) {
            return null;
        }
        if (second < 0) {
            return new int[]{first, first};
        }
        int lo = Math.min(first, second);
        int hi = Math.max(first, second);
        if (lo < 1 || hi > 20) {
            return null;
        }
        return new int[]{lo, hi};
    }

    /** 中文数字单字 → 1..9；注意汉字 Unicode 码位不是数字顺序，不能按区间判断 */
    private static int cnDigit(char ch) {
        switch (ch) {
            case '一':
                return 1;
            case '二':
                return 2;
            case '三':
                return 3;
            case '四':
                return 4;
            case '五':
                return 5;
            case '六':
                return 6;
            case '七':
                return 7;
            case '八':
                return 8;
            case '九':
                return 9;
            default:
                return -1;
        }
    }

    /** 解析整学期课表 HTML */
    public static List<Course> parse(String html) {
        List<Course> out = new ArrayList<>();
        if (html == null || html.isEmpty()) {
            return out;
        }
        String table = extractTable(html);
        if (table == null) {
            Log.w(TAG, "zf parse: 没找到课表表格");
            return out;
        }
        Set<String> seen = new LinkedHashSet<>();
        int color = 0;
        int rowIndex = 0;

        for (String row : rows(table)) {
            List<String> tds = tds(row);
            // 表头行（0 个 td）和「备注」行（1 个 td）都不是课表
            if (tds.size() < 7) {
                continue;
            }
            rowIndex++;
            // 行首 th 是「第一二节 / 第三四节 …」，按顺序就是 1-2、3-4、5-6…
            int fallbackStart = rowIndex * 2 - 1;
            int fallbackEnd = rowIndex * 2;

            for (int day = 1; day <= 7; day++) {
                String td = tds.get(day - 1);
                List<String> visible = chunks(td, "kbcontent1");
                List<String> hidden = chunks(td, "kbcontent");
                if (visible.isEmpty()) {
                    continue;
                }
                for (int i = 0; i < visible.size(); i++) {
                    Course c = parseChunk(visible.get(i),
                            i < hidden.size() ? hidden.get(i) : "",
                            day, fallbackStart, fallbackEnd);
                    if (c == null) {
                        continue;
                    }
                    String key = c.name + "|" + c.day + "|" + c.start + "|" + c.end
                            + "|" + c.weeks + "|" + c.room;
                    if (!seen.add(key)) {
                        continue;
                    }
                    c.color = color++ % 6;
                    out.add(c);
                }
            }
        }
        Log.i(TAG, "zf parse: courses=" + out.size());
        return out;
    }

    /** 取 id="kbtable" 的整张表；没有这个 id 就退而求其次找含 kbcontent 的表 */
    private static String extractTable(String html) {
        int at = html.indexOf("id=\"kbtable\"");
        if (at < 0) {
            at = html.indexOf("id='kbtable'");
        }
        if (at < 0) {
            at = html.indexOf("kbcontent");
            if (at < 0) {
                return null;
            }
        }
        at = html.lastIndexOf("<table", at);
        if (at < 0) {
            return null;
        }
        int end = html.indexOf("</table>", at);
        if (end < 0) {
            return null;
        }
        return html.substring(at, end + 8);
    }

    private static List<String> rows(String table) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("<tr[^>]*>(.*?)</tr>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                .matcher(table);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static List<String> tds(String row) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("<td[^>]*>(.*?)</td>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                .matcher(row);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /**
     * 取格子里指定 class 的 div，按「------」拆成一门门课。
     * kbcontent1 与 kbcontent 必须严格区分——前者是 kbcontent 的子串，用 contains 会串到一起。
     */
    static List<String> chunks(String td, String wantClass) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("<div([^>]*)>(.*?)</div>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                .matcher(td);
        while (m.find()) {
            String cls = attrOf(m.group(1), "class");
            if (!wantClass.equals(cls)) {
                continue;
            }
            String inner = m.group(2);
            if (text(inner).replace("-", "").trim().isEmpty()) {
                continue;
            }
            // 多门课之间用一长串短横线分隔
            for (String part : inner.split("-{3,}")) {
                if (!text(part).replace("-", "").trim().isEmpty()) {
                    out.add(part);
                }
            }
        }
        return out;
    }

    private static Course parseChunk(String visible, String hidden,
                                     int day, int fallbackStart, int fallbackEnd) {
        List<String> lines = lines(visible);
        if (lines.isEmpty()) {
            return null;
        }
        Course c = new Course();
        c.day = day;
        c.name = lines.get(0);
        if (c.name.isEmpty()) {
            return null;
        }

        c.weeks = normalizeWeeks(attr(visible, "周次"));
        if (c.weeks.isEmpty()) {
            // 没有 font title 时按行猜：含「周」且只有数字/逗号/括号的那行就是周次
            for (int i = 1; i < lines.size(); i++) {
                if (looksLikeWeeks(lines.get(i))) {
                    c.weeks = normalizeWeeks(lines.get(i));
                    break;
                }
            }
        }

        c.room = attr(visible, "教室");
        if (c.room.isEmpty()) {
            for (int i = 1; i < lines.size(); i++) {
                String s = lines.get(i);
                if (looksLikeWeeks(s)) {
                    continue;
                }
                if (s.matches(".*(楼|教|室|馆|场|机房|实验).*") || s.matches("^[A-Za-z]{0,2}[0-9]{2,4}[- ]?[0-9]{0,4}$")) {
                    c.room = s;
                    break;
                }
            }
        }

        c.teacher = attr(hidden, "老师");
        if (c.teacher.isEmpty()) {
            c.teacher = attr(hidden, "教师");
        }

        int[] p = periodsBracket(attr(hidden, "节次"));
        if (p == null) {
            p = periodsBracket(attr(visible, "节次"));
        }
        if (p == null) {
            p = new int[]{fallbackStart, fallbackEnd};
        }
        c.start = p[0];
        c.end = p[1];
        return c.name.isEmpty() ? null : c;
    }

    /** 「1-17(周)[01-02节]」里专门取方括号那一段节次 */
    static int[] periodsBracket(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        Matcher m = Pattern.compile("\\[\\s*(\\d{1,2})\\s*[-~—]\\s*(\\d{1,2})\\s*节?\\s*\\]").matcher(s);
        if (m.find()) {
            int a = Integer.parseInt(m.group(1));
            int b = Integer.parseInt(m.group(2));
            if (a >= 1 && a <= 20 && b >= 1 && b <= 20) {
                return new int[]{Math.min(a, b), Math.max(a, b)};
            }
        }
        return null;
    }

    /** 取 div 上的属性值，例如 class="kbcontent1 sykb1" → kbcontent1 */
    private static String attrOf(String attrs, String name) {
        Matcher m = Pattern.compile(name + "\\s*=\\s*[\"']([^\"']*)[\"']",
                Pattern.CASE_INSENSITIVE).matcher(attrs);
        if (!m.find()) {
            return "";
        }
        return m.group(1).trim();
    }

    /** <font title='教室'>J10-313</font> 这类显式标注 */
    static String attr(String block, String key) {
        if (block == null || block.isEmpty()) {
            return "";
        }
        Matcher m = Pattern.compile("<font[^>]*title=[\"']([^\"']*)[\"'][^>]*>(.*?)</font>",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(block);
        while (m.find()) {
            String title = m.group(1);
            // 「周次(节次)」这种复合标注只认前缀，避免把节次当成周次
            if (title.startsWith(key)) {
                String v = text(m.group(2)).trim();
                if (!v.isEmpty()) {
                    return v;
                }
            }
        }
        return "";
    }

    static boolean looksLikeWeeks(String s) {
        if (s == null || !s.contains("周")) {
            return false;
        }
        return s.replaceAll("[0-9,，\\-~—周单双奇偶()（）第至\\s\\[\\]节]", "").isEmpty();
    }

    /**
     * 「1-17(周)」「1,3,5(单周)」「2-17周」→ App 认的表达式。
     * 单双周标记保留成后缀，Course.activeIn 会先摘标记再判区间。
     */
    static String normalizeWeeks(String s) {
        if (s == null) {
            return "";
        }
        String w = s.replace("周", "").replace("第", "")
                .replace("（", "(").replace("）", ")")
                .replace("，", ",").replace("；", ",").replace(";", ",")
                .replace("—", "-").replace("~", "-").replace("至", "-")
                .replace(" ", "");
        boolean odd = w.contains("单") || w.contains("奇");
        boolean even = w.contains("双") || w.contains("偶");
        // 方括号里的节次不是周次，先摘掉
        w = w.replaceAll("\\[[^\\]]*\\]", "");
        w = w.replaceAll("[^0-9,\\-]", "");
        w = w.replaceAll(",+", ",").replaceAll("^,|,$", "");
        if (w.isEmpty()) {
            return odd ? "单" : even ? "双" : "";
        }
        if (odd) {
            return w + "单";
        }
        if (even) {
            return w + "双";
        }
        return w;
    }

    /** 去标签、解实体，每个 <br> 变一行 */
    static String text(String html) {
        if (html == null) {
            return "";
        }
        String s = html.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("\u00a0", " ")
                .replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
        return s.trim();
    }

    private static List<String> lines(String html) {
        List<String> out = new ArrayList<>();
        for (String raw : text(html).split("\n")) {
            String s = raw.trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    private static void dumpAs(String html, String name) {
        try {
            File dir = Store.ctx().getExternalFilesDir(null);
            if (dir == null || html == null) {
                return;
            }
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(html.getBytes(StandardCharsets.UTF_8));
            fos.close();
        } catch (Exception ignored) {
        }
    }
}
