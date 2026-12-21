package cn.jxut.jiangxiaoke;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 校园门户接口层。
 *
 * 门户（/wx/app/1）本身是个 Vue 聚合页，真正的业务散落在各子系统里。这里把
 * 已经用真实会话核对过的入口原生化，避免每次都要在 WebView 里一层层点：
 *
 *   学籍档案   POST /cjd/cjdHome/getStdInfo        → JSON
 *   缴费项目   POST /pay/home/getAppList           → JSON（含 sfqf 欠费标记）
 *   缴费明细   GET  /pay/pay/info                  → 服务端渲染 HTML（m-card 列表）
 *   借阅统计   GET  /ydxf/stdWxIndex               → 服务端渲染 HTML（stat-num/stat-label）
 *   借阅明细   GET  /ydxf/stdWxIndex/jyxx          → 服务端渲染 HTML（book-card）
 *   成绩查询   GET  /xsgl/cjcx/1                   → 服务端渲染 HTML（无数据时给错误页）
 *
 * 所有页面都是「登录态 + 服务端渲染」，因此只用 Http 带 Cookie 请求即可，
 * 解析逻辑全部抽成静态方法，便于用真实报文做回归测试。
 */
public final class PortalApi {

    private static final String TAG = "JXK";

    public static final String STD_INFO = Jxut.BASE + "/cjd/cjdHome/getStdInfo";
    public static final String APP_LIST = Jxut.BASE + "/pay/home/getAppList";
    public static final String PAY_INFO = Jxut.BASE + "/pay/pay/info";
    public static final String LIB_HOME = Jxut.BASE + "/ydxf/stdWxIndex";
    public static final String LIB_BOOKS = Jxut.BASE + "/ydxf/stdWxIndex/jyxx";
    public static final String SCORE = Jxut.BASE + "/xsgl/cjcx/1";

    private PortalApi() {
    }

    // ==================== 学籍档案 ====================

    public static class Profile {
        public String name = "";
        public String sid = "";
        public String college = "";
        public String major = "";
        public String clazz = "";
        public String nation = "";
        public String political = "";
        public String birthday = "";
        public String idCard = "";
        public String examNo = "";
        public String enroll = "";
        public String gradYear = "";

        /** 身份证只显示前 6 后 4，避免整串号码长期留在界面上 */
        public String idCardMasked() {
            if (idCard == null || idCard.length() < 10) {
                return idCard;
            }
            return idCard.substring(0, 6) + "********" + idCard.substring(idCard.length() - 4);
        }

        public boolean valid() {
            return !name.isEmpty() || !sid.isEmpty();
        }
    }

    public static Profile profile() throws IOException {
        Http.Resp r = Http.postForm(STD_INFO, "", null);
        return parseProfile(r.body);
    }

    static Profile parseProfile(String body) {
        Profile p = new Profile();
        if (body == null || !body.trim().startsWith("{")) {
            return p;
        }
        try {
            JSONObject root = new JSONObject(body);
            JSONObject o = root.optJSONObject("stdInfo");
            if (o == null) {
                return p;
            }
            p.name = text(o, "xm");
            p.sid = text(o, "xh");
            p.college = text(o, "xy");
            p.major = text(o, "zymc");
            p.clazz = text(o, "bjmc");
            p.nation = text(o, "mz");
            p.political = text(o, "zzmm");
            p.birthday = text(o, "csrq");
            p.idCard = text(o, "zjh");
            p.examNo = text(o, "ksh");
            p.enroll = text(o, "rxny");
            p.gradYear = text(o, "byny");
        } catch (Exception e) {
            Log.w(TAG, "profile parse failed: " + e);
        }
        return p;
    }

    // ==================== 缴费项目 ====================

    public static class Bill {
        public String name = "";
        public String itemName = "";
        public boolean owed;
    }

    public static List<Bill> bills() throws IOException {
        Http.Resp r = Http.postForm(APP_LIST, "", null);
        return parseBills(r.body);
    }

    static List<Bill> parseBills(String body) {
        List<Bill> out = new ArrayList<>();
        if (body == null || !body.trim().startsWith("{")) {
            return out;
        }
        try {
            JSONArray arr = new JSONObject(body).optJSONArray("appList");
            if (arr == null) {
                return out;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Bill b = new Bill();
                b.name = text(o, "name");
                b.itemName = text(o, "xmmc");
                b.owed = "1".equals(text(o, "sfqf"));
                if (!b.name.isEmpty()) {
                    out.add(b);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "bills parse failed: " + e);
        }
        return out;
    }

    // ==================== 缴费明细 ====================

    public static class PayRec {
        public String item = "";
        public String period = "";
        public String way = "";
        public String amount = "";
        public String date = "";
    }

    public static class PayInfo {
        public String name = "";
        public String sid = "";
        public String college = "";
        public String major = "";
        public String clazz = "";
        public final List<PayRec> records = new ArrayList<>();

        /** 已交金额合计；负数（退费冲正）也一并计入，与学校页面口径一致 */
        public double total() {
            double sum = 0;
            for (PayRec r : records) {
                Double v = number(r.amount);
                if (v != null) {
                    sum += v;
                }
            }
            return sum;
        }
    }

    public static PayInfo payInfo() throws IOException {
        Http.Resp r = Http.get(PAY_INFO, null);
        return parsePayInfo(r.body);
    }

    static PayInfo parsePayInfo(String html) {
        PayInfo info = new PayInfo();
        if (html == null || html.isEmpty()) {
            return info;
        }
        info.name = tag(html, "姓名：([^<\\s]{1,20})");
        info.sid = tag(html, "学号：(\\d{6,20})");
        info.college = tag(html, "学院：([^<\\s]{1,30})");
        info.major = tag(html, "专业：([^<\\s]{1,40})");
        info.clazz = tag(html, "班级：([^<\\s]{1,40})");

        Matcher m = Pattern.compile(
                "m-detail-name\">([^<]*)</div>\\s*<div class=\"m-detail-period\">([^<]*)</div>"
                        + "[\\s\\S]{0,600}?缴费方式</span>\\s*<b>([^<]*)</b>"
                        + "[\\s\\S]{0,300}?金额</span>\\s*<b>([^<]*)</b>"
                        + "[\\s\\S]{0,300}?收费日期</span>\\s*<b>([^<]*)</b>").matcher(html);
        while (m.find()) {
            PayRec r = new PayRec();
            r.item = clean(m.group(1));
            r.period = clean(m.group(2));
            r.way = clean(m.group(3));
            r.amount = clean(m.group(4));
            r.date = clean(m.group(5));
            info.records.add(r);
        }
        return info;
    }

    // ==================== 图书借阅 ====================

    public static class Book {
        public String title = "";
        public String author = "";
        public String isbn = "";
        public String callNo = "";
        public String borrowDate = "";
        public String dueDate = "";
        public String returnDate = "";
    }

    public static class Library {
        public int total;
        public int majorCount;
        public int generalCount;
        public int need;
        /** 专业类书籍的最低本数要求，页面上写作「专业类书籍借阅数少于 2 本」 */
        public int majorNeed;
        public boolean creditOk;
        public String creditNote = "";
        public final List<Book> books = new ArrayList<>();
    }

    public static Library library() throws IOException {
        Library lib = parseLibrary(Http.get(LIB_HOME, null).body);
        try {
            parseBooks(Http.get(LIB_BOOKS, null).body, lib);
        } catch (Exception e) {
            Log.w(TAG, "books fetch failed: " + e);
        }
        return lib;
    }

    static Library parseLibrary(String html) {
        Library lib = new Library();
        if (html == null || html.isEmpty()) {
            return lib;
        }
        Integer total = stat(html, "借阅总数");
        Integer major = stat(html, "专业书籍");
        Integer general = stat(html, "通识类");
        lib.total = total == null ? 0 : total;
        lib.majorCount = major == null ? 0 : major;
        lib.generalCount = general == null ? 0 : general;

        Matcher need = Pattern.compile("需完成\\s*(\\d+)\\s*本").matcher(html);
        if (need.find()) {
            lib.need = parseInt(need.group(1), 0);
        }
        Matcher majorNeed = Pattern.compile("专业类书籍借阅数少于\\s*(\\d+)\\s*本").matcher(html);
        if (majorNeed.find()) {
            lib.majorNeed = parseInt(majorNeed.group(1), 0);
        }
        lib.creditOk = html.contains("xf-badge get");
        Matcher note = Pattern.compile("xf-badge[^\"]*\">([^<]{1,20})<").matcher(html);
        if (note.find()) {
            lib.creditNote = clean(note.group(1));
        }
        return lib;
    }

    static Library parseBooks(String html, Library lib) {
        if (html == null || html.isEmpty()) {
            return lib;
        }
        Matcher m = Pattern.compile(
                "book-title\">\\s*《?([^<》]*)》?\\s*</div>"
                        + "([\\s\\S]{0,600}?)借阅日期：\\s*([^<]{0,24})").matcher(html);
        while (m.find()) {
            Book b = new Book();
            b.title = clean(m.group(1));
            String meta = m.group(2);
            b.author = metaField(meta, "作者");
            b.isbn = metaField(meta, "ISBN");
            b.callNo = metaField(meta, "索书号");
            b.borrowDate = clean(m.group(3));
            lib.books.add(b);
        }
        fillDates(html, lib.books);
        if (lib.majorNeed == 0) {
            Matcher mn = Pattern.compile("专业类书籍借阅数少于\\s*(\\d+)\\s*本").matcher(html);
            if (mn.find()) {
                lib.majorNeed = parseInt(mn.group(1), 0);
            }
        }
        return lib;
    }

    /** 应还/还书日期在同一张卡片里，按卡片顺序补齐 */
    private static void fillDates(String html, List<Book> books) {
        if (books.isEmpty()) {
            return;
        }
        Matcher m = Pattern.compile(
                "借阅日期：[^<]*</div>\\s*<div[^>]*>\\s*<i[^>]*></i>\\s*应还日期：\\s*([^<]*)"
                        + "</div>\\s*<div[^>]*>\\s*<i[^>]*></i>\\s*还书日期：\\s*([^<]*)").matcher(html);
        int i = 0;
        while (m.find() && i < books.size()) {
            books.get(i).dueDate = clean(m.group(1));
            books.get(i).returnDate = clean(m.group(2));
            i++;
        }
    }

    private static String metaField(String meta, String key) {
        Matcher m = Pattern.compile(key + "：([^<]{1,80})").matcher(meta);
        return m.find() ? clean(m.group(1)) : "";
    }

    // ==================== 成绩 ====================

    public static class Score {
        public String course = "";
        public String credit = "";
        public String point = "";
        public String score = "";
        public String term = "";
    }

    public static class ScorePage {
        public boolean available;
        public String message = "";
        public final List<Score> scores = new ArrayList<>();

        public double creditSum() {
            double s = 0;
            for (Score x : scores) {
                Double v = number(x.credit);
                if (v != null) {
                    s += v;
                }
            }
            return s;
        }
    }

    public static ScorePage scores() throws IOException {
        Http.Resp r = Http.get(SCORE, null);
        return parseScores(r.body);
    }

    /**
     * 成绩页是服务端渲染：有成绩时输出表格，没成绩时输出 weui 提示页。
     * 这里两种都识别，宁可显示「学校还没发布」也不假装有数据。
     */
    static ScorePage parseScores(String html) {
        ScorePage page = new ScorePage();
        if (html == null || html.isEmpty()) {
            page.message = "没有取到成绩页面";
            return page;
        }
        String text = html.replaceAll("(?is)<script[\\s\\S]*?</script>", "")
                .replaceAll("(?is)<style[\\s\\S]*?</style>", "");
        Matcher warn = Pattern.compile("weui-msg__desc\">([^<]{1,80})<").matcher(text);
        if (warn.find()) {
            page.available = false;
            page.message = clean(warn.group(1));
            return page;
        }
        Matcher row = Pattern.compile("<tr[^>]*>([\\s\\S]{0,1200}?)</tr>").matcher(text);
        while (row.find()) {
            List<String> cells = new ArrayList<>();
            Matcher td = Pattern.compile("<td[^>]*>([\\s\\S]{0,200}?)</td>").matcher(row.group(1));
            while (td.find()) {
                cells.add(clean(td.group(1).replaceAll("<[^>]+>", "")));
            }
            if (cells.size() < 3) {
                continue;
            }
            Score s = new Score();
            s.course = cells.get(0);
            s.credit = cells.size() > 1 ? cells.get(1) : "";
            s.score = cells.size() > 2 ? cells.get(2) : "";
            s.point = cells.size() > 3 ? cells.get(3) : "";
            if (s.course.isEmpty() || s.course.contains("课程")) {
                continue;
            }
            page.scores.add(s);
        }
        page.available = !page.scores.isEmpty();
        if (!page.available && page.message.isEmpty()) {
            page.message = "学校尚未发布可查询的成绩";
        }
        return page;
    }

    // ==================== 门户模块清单 ====================
    //
    // 以下路径全部取自门户首页真实卡片（onclick 里的 window.location.href），
    // 分组按学校自己的栏目习惯整理，不做取舍。

    public static final String G_TEACH = "教务学习";
    public static final String G_STUDENT = "学工服务";
    public static final String G_PAY = "缴费财务";
    public static final String G_LIFE = "生活与其他";

    public static final String[][] MODULES = {
            {"我的课表", "/ksgl/stdSchedule/1", G_TEACH},
            {"成绩查询", "/xsgl/cjcx/1", G_TEACH},
            {"可信电子成绩单", "/cjd/cjdHome", G_TEACH},
            {"学生评教", "/ksgl/xspj/1", G_TEACH},
            {"教学信息填报", "/ksgl/xxyTb/index", G_TEACH},
            {"考研门户", "/kaoyan/kyBm/1", G_TEACH},
            {"博雅培优", "/byxy/byWxHome/1", G_TEACH},

            {"家庭情况", "/xsgl/jtqkInfo", G_STUDENT},
            {"我的投诉建议", "/xsgl/myTs/1", G_STUDENT},
            {"投诉建议", "/xsgl/stdTs", G_STUDENT},
            {"助学贷款/退伍补偿", "/xsgl/stdHj/1", G_STUDENT},
            {"住宿申请", "/sg/stdApply/1", G_STUDENT},
            {"报修", "/bx/addBxInfo/1", G_STUDENT},
            {"历史报修记录", "/bx/bxHistory/1", G_STUDENT},
            {"离校", "/lx/wxFlow/1", G_STUDENT},

            {"自助缴费", "/pay/home/1", G_PAY},
            {"缴费情况", "/pay/pay/info", G_PAY},
            {"修改银行卡号", "/xsgl/yhkh/1", G_PAY},
            {"普通话报名缴费", "/kz/orderFee/studentOrder/1", G_PAY},

            {"图书借阅", "/ydxf/stdWxIndex", G_LIFE},
            {"图书馆预约", "/tsg/homeWx/1", G_LIFE},
            {"我的二维码", "/wx/wxRun/detail/1?path=qrcode", G_LIFE},
            {"个人绑定查询", "/jtxf/zhbd/my", G_LIFE},
            {"在线商城", "/jx/wxMall/1", G_LIFE},
            {"无线自助", "/wx/wxRun/detail/1?path=cwym", G_LIFE},
            {"报名系统", "/bm/stdBm/1", G_LIFE},
            {"修改手机号", "/sso/auth/modifySjh/1", G_LIFE},
            {"修改密码", "/sso/auth/findPw/1", G_LIFE},
            {"防疫信息上报", "/jksb/tb/tbIndex", G_LIFE},
            {"考证照片上传", "/kz/sczp/1", G_LIFE},
            {"医保照片", "/xsgl/ybzp/1", G_LIFE},
            {"一卡通照片", "/xsgl/yktzp/1", G_LIFE},
            {"大门门禁照片", "/xsgl/mjApp/upload/1", G_LIFE},
            {"宿舍门禁照片", "/sg/stdImg/1", G_LIFE},
            {"阅读心得上传", "/ydxf/scYdxdByWx/index", G_LIFE},
    };

    /** 把相对路径补成完整地址；外链原样返回 */
    public static String url(String path) {
        if (path == null || path.isEmpty()) {
            return Jxut.APP_URL;
        }
        if (path.startsWith("http")) {
            return path;
        }
        return Jxut.BASE + (path.startsWith("/") ? path : "/" + path);
    }

    // ==================== 小工具 ====================

    private static String text(JSONObject o, String key) {
        String s = o.optString(key, "");
        return s == null || "null".equals(s) ? "" : s.trim();
    }

    private static String tag(String html, String regex) {
        Matcher m = Pattern.compile(regex).matcher(html);
        return m.find() ? clean(m.group(1)) : "";
    }

    /** 取 stat-num 后面紧跟的标签名，反向定位数字 */
    private static Integer stat(String html, String label) {
        Matcher m = Pattern.compile(
                "stat-num[^\"]*\">\\s*(-?\\d+)\\s*</div>\\s*<div class=\"stat-label\">\\s*"
                        + Pattern.quote(label)).matcher(html);
        if (m.find()) {
            return parseInt(m.group(1), 0);
        }
        return null;
    }

    static String clean(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replaceAll("\\s+", " ").trim();
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    static Double number(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = Pattern.compile("-?\\d+(\\.\\d+)?").matcher(s.replace(",", ""));
        if (m.find()) {
            try {
                return Double.parseDouble(m.group());
            } catch (Exception ignored) {
            }
        }
        return null;
    }
}
