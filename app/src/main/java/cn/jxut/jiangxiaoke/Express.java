package cn.jxut.jiangxiaoke;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 快递查询（快递100 公开接口，无需 key） */
public final class Express {

    private static final String KEY_HISTORY = "express_history";

    /** 快递100 公司编码 → 中文名（自动识别失败时给用户手动选，尽量只放编码确定的） */
    public static final String[][] COMPANIES = {
            {"shunfeng", "顺丰速运"},
            {"shunfengkuaiyun", "顺丰快运"},
            {"zhongtong", "中通快递"},
            {"zhongtongkuaiyun", "中通快运"},
            {"yuantong", "圆通速递"},
            {"shentong", "申通快递"},
            {"yunda", "韵达快递"},
            {"jtexpress", "极兔速递"},
            {"jd", "京东物流"},
            {"ems", "EMS"},
            {"youzhengguonei", "邮政快递包裹"},
            {"debangkuaidi", "德邦快递"},
            {"huitongkuaidi", "百世快递"},
            {"yousu", "优速快递"},
            {"kuayuesuyun", "跨越速运"},
            {"annengwuliu", "安能物流"},
            {"tiantian", "天天快递"},
            {"zhaijisong", "宅急送"},
            {"fengwang", "丰网速运"},
            {"suning", "苏宁物流"},
    };

    private Express() {
    }

    public static class Step {
        public String time = "";
        public String context = "";
    }

    public static class Result {
        public boolean ok;
        public String message = "";
        public String company = "";
        public String stateText = "";
        public int state = -1;
        public final List<Step> steps = new ArrayList<>();
    }

    public static String nameOf(String code) {
        for (String[] c : COMPANIES) {
            if (c[0].equals(code)) {
                return c[1];
            }
        }
        return code;
    }

    /** 依据单号前缀自动识别快递公司，识别不出返回空串 */
    public static String detect(String nu) {
        if (nu == null) {
            return "";
        }
        String s = nu.trim().toUpperCase();
        if (s.isEmpty()) {
            return "";
        }
        if (s.startsWith("SF")) {
            return "shunfeng";
        }
        if (s.startsWith("JT")) {
            return "jtexpress";
        }
        if (s.startsWith("JD")) {
            return "jd";
        }
        if (s.startsWith("YT")) {
            return "yuantong";
        }
        if (s.startsWith("DP")) {
            return "debangkuaidi";
        }
        if (s.startsWith("E") && s.length() >= 10) {
            return "ems";
        }
        // 中通：75/76/78/79 开头 12-14 位（79 是 2020 后新增号段，
        // 漏了它就会把 7916706541708 这类单号判成「识别不出」）
        if (s.startsWith("75") || s.startsWith("76") || s.startsWith("78") || s.startsWith("79")) {
            return "zhongtong";
        }
        if (s.startsWith("77") || s.startsWith("88")) {
            return "shentong";
        }
        if (s.startsWith("31") || s.startsWith("43") || s.startsWith("46")
                || s.startsWith("50") || s.startsWith("61")) {
            return "yunda";
        }
        return "";
    }

    public static Result query(String nu, String company) throws IOException {
        return query(nu, company, "");
    }

    /**
     * @param phone 收件人手机号；顺丰、京东等公司要求用后四位做归属校验，
     *              不传时这些单号会查不到轨迹。这里只把后四位送到快递服务。
     */
    public static Result query(String nu, String company, String phone) throws IOException {
        Result r = new Result();
        String code = (company == null || company.isEmpty()) ? detect(nu) : company;
        if (code == null || code.isEmpty()) {
            // 本地前缀规则只能覆盖几家大公司。快递100 自己的识别接口才是全集，
            // 少了这一步，优速、跨越、安能这类单号一律「查不到」。
            code = autoDetect(nu);
        }
        if (code == null || code.isEmpty()) {
            r.ok = false;
            r.message = "没能识别是哪家快递，点上方「快递公司」手动选一个再查";
            return r;
        }

        Map<String, String> h = new LinkedHashMap<>();
        h.put("Referer", "https://www.kuaidi100.com/");
        h.put("Accept", "application/json, text/javascript, */*; q=0.01");
        h.put("X-Requested-With", "XMLHttpRequest");

        String last4 = Phone.last4(phone);
        String url = "https://www.kuaidi100.com/query?type=" + Http.encode(code)
                + "&postid=" + Http.encode(nu)
                + "&temp=" + System.currentTimeMillis() % 10000
                + "&phone=" + Http.encode(last4);

        Http.Resp resp = Http.getPublic(url, h);
        String body = resp.body == null ? "" : resp.body.trim();
        if (body.isEmpty() || !body.startsWith("{")) {
            r.ok = false;
            r.message = "查询失败：接口无返回（HTTP " + resp.code + "）";
            return r;
        }
        Result parsed = parse(body, code);
        parsed.company = parsed.company.isEmpty() ? code : parsed.company;
        if (!parsed.ok && last4.isEmpty() && needsPhone(code)) {
            // 顺丰、京东这类要求收件人手机号做归属校验，不填就是查不到轨迹。
            // 直接说清楚要填什么，比一句「暂无物流信息」有用得多。
            parsed.message = parsed.message + "（" + nameOf(code) + "需要收件人手机号后四位）";
        }
        return parsed;
    }

    /** 这几家必须带手机号后四位才返回轨迹 */
    static boolean needsPhone(String code) {
        return "shunfeng".equals(code) || "jd".equals(code) || "shunfengkuaiyun".equals(code);
    }

    /**
     * 快递100 的单号识别接口。
     *
     * 注意用 {@code autoComNum} 而不是 {@code autonumber/auto}：后者现在要求带
     * 付费 key，无 key 直接回 {@code {"returnCode":"701","message":"key缺失"}}，
     * 等于每次都白跑一次请求还识别不出。{@code autoComNum} 免 key，
     * 返回 {@code {"auto":[{"comCode":"shunfeng",...}]}}。
     */
    static String autoDetect(String nu) {
        if (nu == null || nu.trim().isEmpty()) {
            return "";
        }
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Referer", "https://www.kuaidi100.com/");
            Http.Resp r = Http.getPublic(
                    "https://www.kuaidi100.com/autonumber/autoComNum?resultv2=1&text="
                            + Http.encode(nu.trim()), h);
            String b = r.body == null ? "" : r.body.trim();
            if (!b.startsWith("{")) {
                return "";
            }
            org.json.JSONObject o = new org.json.JSONObject(b);
            org.json.JSONArray arr = o.optJSONArray("auto");
            if (arr != null && arr.length() > 0) {
                org.json.JSONObject first = arr.optJSONObject(0);
                if (first != null) {
                    String code = first.optString("comCode", "");
                    if (!code.isEmpty()) {
                        return code;
                    }
                }
            }
            // 少数单号 auto 为空但 autoDest 有值（按目的地推断）
            org.json.JSONArray dest = o.optJSONArray("autoDest");
            if (dest != null && dest.length() > 0) {
                org.json.JSONObject first = dest.optJSONObject(0);
                return first == null ? "" : first.optString("comCode", "");
            }
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    /** 解析 kuaidi100 的返回体；抽成独立方法便于用真实报文做回归测试 */
    static Result parse(String body, String code) {
        Result r = new Result();

        JSONObject o;
        try {
            o = new JSONObject(body);
        } catch (Exception e) {
            r.ok = false;
            r.message = "查询失败：返回数据无法解析";
            return r;
        }
        // 快递100 有三代返回格式：老版 {"message":"ok"}、新版 {"status":"200","message":"ok"}、
        // 出错时还有 {"status":"201","msg":"..."}。只认 message=="ok" 会把新版全判成失败。
        String message = o.optString("message", o.optString("msg", ""));
        String status = o.optString("status", "");
        boolean okFlag = "ok".equalsIgnoreCase(message) || "200".equals(status);
        if (!okFlag) {
            r.ok = false;
            r.message = messageText(message.isEmpty() ? status : message);
            return r;
        }
        r.company = o.optString("com", code);
        r.state = o.optInt("state", -1);
        r.stateText = stateText(r.state);
        JSONArray data = o.optJSONArray("data");
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                JSONObject d = data.optJSONObject(i);
                if (d == null) {
                    continue;
                }
                Step s = new Step();
                s.time = d.optString("time", "");
                s.context = d.optString("context", "");
                if (s.context.contains("查无结果")) {
                    r.ok = false;
                    // 「查无结果」是接口占位，不等于单号错。实测同一单号在微信/官网能查到
                    // 轨迹，但快递100 免费接口三个通道都回这个占位——所以要说明白是
                    // 「这个接口没有」，而不是「这个单号有问题」，否则用户会一直重试。
                    r.message = "免费接口还没有这条轨迹（多数是未揽收，或不在它的合作范围）";
                    return r;
                }
                r.steps.add(s);
            }
        }
        if (r.steps.isEmpty()) {
            r.ok = false;
            r.message = "暂无物流信息";
            return r;
        }
        r.ok = true;
        return r;
    }

    private static String messageText(String m) {
        if (m == null || m.isEmpty() || "ok".equalsIgnoreCase(m)) {
            return "查询失败";
        }
        if (m.contains("单号") || m.contains("查无") || m.contains("无结果") || m.contains("暂无")) {
            return "单号有误或暂无记录，确认后重试";
        }
        if (m.contains("手机号") || m.contains("phone")) {
            return "该单号需要收件人手机号后四位";
        }
        if (m.contains("验证码") || m.contains("频繁") || m.contains("限流") || "201".equals(m)) {
            return "查询太频繁被限流，稍等一会儿再查";
        }
        if (m.contains("参数") || m.contains("type")) {
            return "快递公司选择有误，点上方「快递公司」重新选";
        }
        return m;
    }

    private static String stateText(int s) {
        switch (s) {
            case 0:
                return "在途中";
            case 1:
                return "已揽收";
            case 2:
                return "疑难件";
            case 3:
                return "已签收";
            case 4:
                return "已退签";
            case 5:
                return "派件中";
            case 6:
                return "已退回";
            case 7:
                return "已转投";
            default:
                return "运输中";
        }
    }

    // ---- 历史 ----

    public static class Item {
        public String nu = "";
        public String company = "";
        public long t;
    }

    public static List<Item> history() {
        List<Item> out = new ArrayList<>();
        String raw = Store.get(KEY_HISTORY, "");
        if (raw.isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.nu = o.optString("nu");
                it.company = o.optString("company");
                it.t = o.optLong("t");
                out.add(it);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void addHistory(String nu, String company) {
        List<Item> list = history();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).nu.equals(nu)) {
                list.remove(i);
                break;
            }
        }
        Item it = new Item();
        it.nu = nu;
        it.company = company;
        it.t = System.currentTimeMillis();
        list.add(0, it);
        while (list.size() > 12) {
            list.remove(list.size() - 1);
        }
        JSONArray arr = new JSONArray();
        try {
            for (Item x : list) {
                JSONObject o = new JSONObject();
                o.put("nu", x.nu);
                o.put("company", x.company);
                o.put("t", x.t);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        Store.put(KEY_HISTORY, arr.toString());
    }

    public static void clearHistory() {
        Store.remove(KEY_HISTORY);
    }
}
