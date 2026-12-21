package cn.jxut.jiangxiaoke;

import android.util.Log;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 请假 / 审批（泛微 eteams 那一套，jk.educationgroup.cn）。
 *
 * <p>它和教务不是同一个系统，但认证是同一个：打开页面时前端会去问
 * {@code checkIntunifyauthByDomain}，拿到一个带 tk 的跳转地址，接着被扔到
 * {@code jxut.educationgroup.cn/sso/api?...&client_id=A9901}。有门户登录态就直接发 code，
 * 没有就被踢到 {@code /sso/auth} 登录页。
 *
 * <p>所以这里的做法和 {@link ZhengfangApi#browserLaunchUrl()} 一样：拿门户 Cookie 换一个
 * code，把「已经带着 code 的回调地址」交给 WebView。WebView 自己去换票、自己存 token，
 * 我们不需要往里注 Cookie（那台机器上注入本来也不生效）。
 */
public final class LeaveApi {

    private static final String TAG = "JXK";

    public static final String BASE = "https://jk.educationgroup.cn";

    /** 请假系统的落地页：待办 / 我发起的审批都在这一页 */
    public static final String TODO = BASE + "/mobile/workflow/index/list/todo";

    /** 应用首页：审批之外还能进「我的请求」「应用」。注意要带 index.html——裸 /mobile/ 现在 404 */
    public static final String HOME = BASE + "/mobile/index.html";

    /**
     * 问服务端「这个域名走哪个统一认证入口」。返回的 data.redirectUrl 里带着 tk，
     * 这个 tk 对这个应用是固定的，不用每次自己拼。
     */
    private static final String CHECK =
            BASE + "/papi/passport/login/checkIntunifyauthByDomain"
                    + "?domain=" + "https%3A%2F%2Fjk.educationgroup.cn" + "&loginType=pc";

    private static final int MAX_HOP = 8;

    private LeaveApi() {
    }

    /** 换票链路拿到的地址是不是「已经登录好了」的回调（带 code，回 jk 域） */
    public static boolean isAuthCallback(String url) {
        return url != null
                && url.contains("/papi/iaauthclient/oauth/login")
                && url.contains("code=");
    }

    /** 换票被踢回统一认证登录页 = 门户会话没了，得先登录 */
    public static boolean isLoginPage(String url) {
        return url != null && url.contains("/sso/auth");
    }

    /**
     * 换一个「打开就已是登录状态」的请假系统地址。
     *
     * @return 带 code 的回调地址；门户没登录 / 换票失败时返回 null
     */
    public static String launchUrl() {
        String ticket = ticketUrl();
        if (ticket == null) {
            Log.w(TAG, "leave: 没拿到统一认证入口");
            return null;
        }
        String sso = null;
        try {
            Http.Resp r = Http.peek(ticket);
            sso = r.location;
            if (sso == null || sso.isEmpty()) {
                // 少数情况下服务端不是 302，而是吐一个带 location 的壳页面
                sso = firstUrl(r.body);
            }
        } catch (Exception e) {
            Log.w(TAG, "leave: 取票入口失败 " + e);
            return null;
        }
        if (sso == null || sso.isEmpty()) {
            return null;
        }
        // 走到这里 sso 是 jxut 域的 /sso/api?...client_id=A9901，带门户 Cookie 请求它就会发 code
        String cur = sso;
        for (int i = 0; i < MAX_HOP; i++) {
            Http.Resp r;
            try {
                r = Http.peek(cur);
            } catch (IOException e) {
                Log.w(TAG, "leave: 换票中断 " + e);
                return null;
            }
            String loc = r.location;
            if (loc != null && !loc.isEmpty()) {
                if (isAuthCallback(loc)) {
                    Log.i(TAG, "leave: 拿到请假免登录入口");
                    return loc;
                }
                if (isLoginPage(loc)) {
                    Log.w(TAG, "leave: 门户未登录，停在 " + loc);
                    return null;
                }
                cur = loc;
                continue;
            }
            if (isAuthCallback(r.url)) {
                return r.url;
            }
            Log.w(TAG, "leave: 换票停在 " + (r.url == null ? cur : r.url));
            return null;
        }
        return null;
    }

    /** 取 checkIntunifyauthByDomain 里那个带 tk 的地址 */
    static String ticketUrl() {
        try {
            Http.Resp r = Http.getPublic(CHECK, null);
            String u = jsonString(r.body, "redirectUrl");
            if (u == null || u.isEmpty()) {
                return null;
            }
            // 服务端偶尔给相对地址（relativeUrl 那种），补成绝对地址
            return u.startsWith("http") ? u : BASE + (u.startsWith("/") ? u : "/" + u);
        } catch (Exception e) {
            Log.w(TAG, "leave: check 接口失败 " + e);
            return null;
        }
    }

    /** 从 JSON 里抠一个字符串字段，不引第三方库 */
    static String jsonString(String json, String key) {
        if (json == null) {
            return null;
        }
        int i = json.indexOf("\"" + key + "\"");
        if (i < 0) {
            return null;
        }
        int colon = json.indexOf(':', i);
        if (colon < 0) {
            return null;
        }
        int q = json.indexOf('"', colon + 1);
        if (q < 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int p = q + 1; p < json.length(); p++) {
            char c = json.charAt(p);
            if (c == '\\' && p + 1 < json.length()) {
                char n = json.charAt(++p);
                if (n == 'u' && p + 4 < json.length()) {
                    try {
                        sb.append((char) Integer.parseInt(json.substring(p + 1, p + 5), 16));
                        p += 4;
                    } catch (Exception ignored) {
                    }
                } else {
                    sb.append(n == 'n' ? '\n' : n);
                }
                continue;
            }
            if (c == '"') {
                break;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** 从一段 HTML 里找第一个 http(s) 地址（兜底用） */
    static String firstUrl(String body) {
        if (body == null) {
            return null;
        }
        int i = body.indexOf("https://");
        if (i < 0) {
            return null;
        }
        int end = i;
        while (end < body.length() && "\"' <>".indexOf(body.charAt(end)) < 0) {
            end++;
        }
        return body.substring(i, end);
    }

    /** 给 WebView 用的额外请求头：告诉站点是手机端，别给桌面布局 */
    public static Map<String, String> mobileHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Referer", BASE + "/");
        return h;
    }

    /** 解码一次 URL（排查日志用，别在生产路径上依赖） */
    static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
