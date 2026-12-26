package cn.jxut.jiangxiaoke;

import android.util.Base64;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 江西科技学院统一身份认证接入层。
 *
 * 真实的登录流程（已通过抓包核对）：
 *   1. 打开校园应用地址 → 302 到 /wx/oauthClient → 302 到 /sso/api → 302 到 /sso/auth
 *      这一步会在会话里登记 OAuth 待授权状态
 *   2. GET /sso/auth/genCode 取图形验证码（同一会话）
 *   3. POST /sso/auth/login  form: loginType=account
 *        username = Base64(学号)
 *        password = SHA256( Base64(密码) )  十六进制小写
 *        code     = 验证码
 *      → 302 回到 /wx/oauthApi/getAccessToken?code=xxx → 下发登录凭据 → 进入 /wx/app
 */
public final class Jxut {

    public static final String BASE = "https://jxut.educationgroup.cn";
    /** 校园管理（教务 / 电费 / 门户等模块入口） */
    public static final String APP_URL =
            BASE + "/wx/app/1?groupid=e293302db5aa4029b67965c18113f250&random=7";
    public static final String SSO_AUTH = BASE + "/sso/auth";
    public static final String CAPTCHA = BASE + "/sso/auth/genCode";
    public static final String LOGIN = BASE + "/sso/auth/login";
    /** 扫码登录的二维码图片（需 serverUID） */
    public static final String QR_IMAGE = BASE + "/sso/qrAuth/qrcode";
    /** 扫码登录状态推送（WebSocket 路径） */
    public static final String QR_WS_PATH = "/sso/qrAuth.ws";

    private Jxut() {
    }

    public static final class Result {
        public boolean ok;
        /** 学校 2026-07 起对账号密码登录要求“微信扫码+人脸实名验证”，提交成功后不再直接发会话 */
        public boolean needsFace;
        public String message = "";
        public String finalUrl = "";
    }

    /**
     * 认出学校统一身份认证新增的“微信扫码+人脸实名验证”中间页。
     *
     * <p>学校信息处 2026-07-08 的通知：账号登录改成“学号/工号 + 密码 + 人脸验证”，
     * 密码提交成功后服务端不给会话，而是返回一个要微信扫码刷脸的页面；手机号登录同理。
     * 这一页不在 /sso/auth 登录页面上，不能当成登录成功，也不能靠 OCR 自动重登。</p>
     *
     * <p>没有固定 HTML 结构可依赖（学校随时可能改版），所以按可见文案认：出现“人脸、
     * 刷脸、实人、实名认证、活体”等字样；或者已经从 /sso/auth 跳走、页面又要求微信扫一扫。</p>
     */
    public static boolean needsFaceVerify(String url, String body) {
        String b = body == null ? "" : body;
        String u = url == null ? "" : url;
        if (b.contains("人脸") || b.contains("刷脸") || b.contains("实人") || b.contains("活体")
                || b.contains("实名认证") || b.contains("实名验证")) {
            return true;
        }
        if (u.isEmpty() || u.contains("/sso/auth")) {
            return false;
        }
        return b.contains("微信") && (b.contains("扫一扫") || b.contains("扫码"));
    }

    /**
     * 建立会话并登记 OAuth 状态（打开登录页前调用一次）。
     *
     * 必须走完整三步，一步都不能省：
     *   /wx/app/1  →  /wx/oauthClient  →  /sso/api?...redirect_uri=/wx/oauthApi/getAccessToken
     *   →  /sso/auth?redirect=/api?...
     *
     * 中间的 /sso/api 那一步把「授权完成后回调到哪里」登记进会话；最后一步的
     * /sso/auth 带 redirect 参数，才会下发 auth_code 并让登录成功后的回跳落到
     * getAccessToken。直接打一个不带参数的 /sso/auth 只能拿到登录页 HTML，
     * 看着有 auth_code，实际 OAuth 上下文是空的——账号密码登录成功后回跳失败、
     * 教务换票拿不到 code，表现就是「又要重新登录」。
     *
     * 这几跳都是 meta refresh（不是 302），Http.get 只跟 302，所以要手动解析 meta。
     */
    public static void prepare() throws IOException {
        String cur = APP_URL;
        for (int i = 0; i < 6; i++) {
            Http.Resp r = Http.get(cur, null);
            String meta = ZhengfangApi.metaRefresh(r.body, r.url == null ? cur : r.url);
            if (meta != null && !meta.equals(cur)) {
                cur = meta;
                continue;
            }
            break;
        }
    }

    /** 取验证码图片（PNG/JPEG 字节） */
    public static byte[] captcha() throws IOException {
        Http.Resp r = Http.get(CAPTCHA, null);
        return r.bytes;
    }

    public static Result login(String sid, String password, String code) throws IOException {
        Result result = new Result();

        String form = "loginType=account"
                + "&username=" + Http.encode(base64(sid))
                + "&password=" + Http.encode(sha256(base64(password)))
                + "&code=" + Http.encode(code);

        Http.Resp r = Http.postForm(LOGIN, form, null);
        result.finalUrl = r.url == null ? "" : r.url;

        if (needsFaceVerify(result.finalUrl, r.body)) {
            result.ok = false;
            result.needsFace = true;
            result.message = "学校已启用微信扫码+人脸实名验证，请切换到「扫码」页签登录";
            return result;
        }

        String url = result.finalUrl;
        if (url.contains("/sso/auth")) {
            result.ok = false;
            result.message = parseError(r.body);
            return result;
        }

        result.ok = true;
        return result;
    }

    // ================= 微信扫码登录 =================

    /** 扫码通道回调（都在工作线程触发，UI 线程切换由调用方负责） */
    public interface QrListener {
        /** 二维码图（PNG 字节），每次刷新/重新注册都会回调一次 */
        void onImage(byte[] png);

        /** 过程提示，例如「已扫码，请在微信中确认」 */
        void onHint(String hint);

        /** 终态，只会回调一次 */
        void onDone(boolean ok, String message);
    }

    /**
     * 一次扫码登录会话。
     *
     * 链路（与网页端 sso.html + qrAuth/wsjs 完全一致）：
     *   1. GET /sso/auth 建立会话，服务端下发 auth_code
     *   2. wss /sso/qrAuth.ws 注册，拿到 serverUID
     *   3. GET /sso/qrAuth/qrcode?auth_code&serverUID 取二维码
     *   4. 微信扫码确认后服务端推送 auth_token，写入 Auth-Token cookie
     *   5. 用该 cookie 重新走 OAuth，落地成本地登录态
     */
    public static final class QrSession {

        private Wss ws;
        private volatile boolean stopped = false;
        private volatile boolean finished = false;
        private String authCode = "";

        public void start(QrListener l) {
            new Thread(() -> run(l), "qr-login").start();
        }

        private void run(QrListener l) {
            try {
                prepare();
                String code = Cookies.all().get("auth_code");
                if (code == null || code.isEmpty()) {
                    // 少数情况下网关不重新下发，直接取一次登录页兜底
                    Http.get(SSO_AUTH, null);
                    code = Cookies.all().get("auth_code");
                }
                if (code == null || code.isEmpty()) {
                    done(l, false, "无法建立扫码会话，请改用密码或手机号登录");
                    return;
                }
                authCode = code;

                ws = Wss.open(host(), QR_WS_PATH, "auth_code=" + authCode, new Wss.Listener() {
                    @Override
                    public void onText(String text) {
                        handle(text, l);
                    }

                    @Override
                    public void onClosed(String reason) {
                        if (!stopped && !finished) {
                            done(l, false, "扫码连接已断开（" + reason + "），点击二维码重试");
                        }
                    }
                });
                // 握手完成后才能发帧，所以注册消息在 open 返回之后发
                ws.send("{\"auth_code\":\"" + authCode + "\",\"method\":\"register\"}");
                heartbeat();
            } catch (Exception e) {
                done(l, false, "扫码服务连接失败：" + (e.getMessage() == null ? "网络异常" : e.getMessage()));
            }
        }

        private void handle(String text, QrListener l) {
            try {
                org.json.JSONObject o = new org.json.JSONObject(text);
                String method = o.optString("method", "");
                if ("register".equals(method)) {
                    String uid = o.optString("serverUID", "");
                    if (!uid.isEmpty()) {
                        loadImage(uid, l);
                        l.onHint("打开微信扫一扫，扫描二维码后在本机确认");
                    }
                } else if ("auth".equals(method)) {
                    org.json.JSONObject d = o.optJSONObject("data");
                    String token = d == null ? "" : d.optString("auth_token", "");
                    if (token.isEmpty()) {
                        done(l, false, "扫码已确认，但未取到登录凭据，请重试");
                        return;
                    }
                    Cookies.put("Auth-Token", token);
                    finish(l);
                } else if (method.toLowerCase().contains("scan")) {
                    l.onHint("已扫码，请在微信中点击确认登录");
                }
            } catch (Exception ignored) {
                // 心跳/状态帧不是 JSON 的情况直接忽略，不影响登录
            }
        }

        private void loadImage(String serverUid, QrListener l) {
            try {
                Http.Resp r = Http.get(QR_IMAGE + "?auth_code=" + authCode
                        + "&serverUID=" + serverUid + "&time=" + System.currentTimeMillis(), null);
                if (r.bytes != null && r.bytes.length > 0) {
                    l.onImage(r.bytes);
                } else {
                    l.onHint("二维码加载失败，点击重试");
                }
            } catch (IOException e) {
                l.onHint("二维码加载失败，点击重试");
            }
        }

        private void finish(QrListener l) {
            Probe p = probe();
            if (!p.ok) {
                // 有些网关要求重新走一遍 OAuth 授权才会认 Auth-Token
                try {
                    prepare();
                } catch (IOException ignored) {
                }
                p = probe();
            }
            if (p.ok) {
                saveSession(p.sid, p.name);
                done(l, true, "登录成功");
            } else {
                done(l, false, "扫码已确认，但会话建立失败，请改用密码或手机号登录");
            }
        }

        private void heartbeat() {
            Thread t = new Thread(() -> {
                while (!stopped && !finished && ws != null && !ws.isClosed()) {
                    try {
                        Thread.sleep(15000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (stopped || finished || ws == null || ws.isClosed()) {
                        return;
                    }
                    ws.send("{\"auth_code\":\"" + authCode + "\",\"method\":\"handshake\"}");
                }
            }, "qr-heartbeat");
            t.setDaemon(true);
            t.start();
        }

        private void done(QrListener l, boolean ok, String msg) {
            if (finished) {
                return;
            }
            finished = true;
            close();
            l.onDone(ok, msg);
        }

        public void stop() {
            stopped = true;
            close();
        }

        private void close() {
            stopped = true;
            if (ws != null) {
                ws.close();
            }
        }

        private static String host() {
            try {
                return java.net.URI.create(BASE).getHost();
            } catch (Exception e) {
                return "jxut.educationgroup.cn";
            }
        }
    }

    private static String parseError(String html) {
        if (html == null) {
            return "登录失败，请检查学号、密码与验证码";
        }
        Matcher m = Pattern.compile("id=\"errorBanner\"[^>]*>([^<]{1,120})<").matcher(html);
        if (m.find()) {
            String s = m.group(1).trim();
            if (!s.isEmpty()) {
                return s;
            }
        }
        if (html.contains("验证码")) {
            return "验证码错误或已过期";
        }
        if (html.contains("密码")) {
            return "学号或密码错误";
        }
        return "登录失败，请检查学号、密码与验证码";
    }

    public static boolean isLoggedIn() {
        return Store.getBool("logged_in", false);
    }

    public static String studentId() {
        return Store.get("sid", "");
    }

    public static String name() {
        return Store.get("name", "");
    }

    public static void saveSession(String sid) {
        saveSession(sid, "");
    }

    public static void saveSession(String sid, String name) {
        // 同步落盘：登录标志丢了，用户再从最近任务划掉应用就真掉登录了
        Store.putBoolSync("logged_in", true);
        Store.remove("session_stale_at");
        if (sid != null && !sid.isEmpty()) {
            Store.put("sid", sid);
        }
        if (name != null && !name.isEmpty()) {
            Store.put("name", name);
        }
        Store.putLong("login_at", System.currentTimeMillis());
        // 刚登录过就是一次新鲜会话，别让保活逻辑立刻又发一次请求
        Store.putLong("keepalive_at", System.currentTimeMillis());
    }

    /** 用户主动退出：连凭据一起清掉 */
    public static void logout() {
        Store.putBoolSync("logged_in", false);
        Store.remove("sid", "name", "session_stale_at");
        Cookies.clear();
        // 主动退出就是「这台手机别再替我登录了」，加密凭据也必须一起删，
        // 否则下次会话过期又会被自动登回去，等于退了个寂寞。
        Credential.clear();
        // 记下的通道和手机号同样属于「这台手机替我登录」的一部分，主动退出就该一起清掉
        Session.forget();
        // WebView 有自己的 cookie 存储，不清的话它会留着上一次的会话：
        // 下次打开登录页，隐藏 WebView 拿到的直接是「登录成功」落地页，
        // 根本没有登录表单可填——手机号通道就是这么被悄悄废掉的。
        clearWebCookies();
    }

    /**
     * 把 WebView 的 cookie 同步进原生存储。
     *
     * 网页里登录成功后，会话 cookie 只落在 WebView 自己的存储里，而 App 其它页面走的是
     * 原生 HTTP（HttpURLConnection + 自建 cookie 表），两者互不相通。
     * 能读到的前提是服务端这几枚 cookie 没带 HttpOnly（已核对：sid、auth_code、
     * 网关的 HWWAFSESID 都没带）。
     */
    public static void syncWebCookies() {
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            if (cm == null) {
                return;
            }
            cm.flush();
            // jk（请假）页下发的 Cookie 多数带 Domain=.educationgroup.cn，WebView 里按
            // jxut 取也能读到。其中 JSESSIONID 与门户同名，直接回写等于把门户会话换成
            // jk 的——下次 SSO 带着错会话去验，就会莫名其妙弹登录页。
            // 这里先取一份 jk 的串，凡是「名字和值都完全相同」的，说明这枚本来就是 jk 的，
            // 跳过不回写；门户自己的同名 Cookie 值不同，不受影响。
            java.util.Set<String> fromJk = new java.util.HashSet<>();
            String jkAll = cm.getCookie(LeaveApi.BASE + "/");
            if (jkAll != null && !jkAll.isEmpty()) {
                for (String p : jkAll.split(";")) {
                    String s = p.trim();
                    if (!s.isEmpty()) {
                        fromJk.add(s);
                    }
                }
            }
            // 按路径取两遍：auth_code 这类挂在 /sso 下，只按根路径取会漏
            String[] urls = {BASE, BASE + "/sso/auth"};
            for (String u : urls) {
                String all = cm.getCookie(u);
                if (all == null || all.isEmpty()) {
                    continue;
                }
                for (String pair : all.split(";")) {
                    String s = pair.trim();
                    int i = s.indexOf('=');
                    if (i <= 0) {
                        continue;
                    }
                    if (fromJk.contains(s)) {
                        continue;
                    }
                    // 走 putFor 而不是 put：前者会拦掉 eteams 专属名
                    Cookies.putFor(BASE, s.substring(0, i), s.substring(i + 1));
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** 清空 WebView 的 cookie（主动退出时调用） */
    public static void clearWebCookies() {
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            if (cm == null) {
                return;
            }
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Exception ignored) {
        }
    }

    /**
     * 会话失效（不是用户主动退出）：**不再摘登录标志**。
     *
     * 这是「划掉后台就掉登录」的根因所在。以前探测一失败就 putBool("logged_in", false)，
     * 连锁反应是：
     *   1. 首页立刻渲染成未登录；
     *   2. KeepAliveReceiver 开头 `if (!isLoggedIn()) return` 直接退出，保活闹钟彻底停摆；
     *   3. 下次闹钟再也不会.prepare() / 自动重登，用户就永久卡在未登录。
     *
     * 现在只记一个 stale 时间戳：界面继续显示已登录，后台闹钟照常续期，
     * 下次 tick 或下次冷启动还有机会把会话找回来。只有用户主动点「退出登录」
     * 才由 {@link #logout()} 真正清标志。
     */
    public static void logoutSoft() {
        // 连姓名也留着：冷启动时探测还没跑完，首页依旧显示「已登录 · 林小北」，
        // 而不是突然变成光秃秃的「已登录」。真正换账号时 logout() 会清掉它。
        Store.putLong("session_stale_at", System.currentTimeMillis());
    }

    /** 会话是否可用：不只是「曾经登录过」，还得没被判过期（stale） */
    public static boolean sessionValid() {
        return isLoggedIn() && !sessionStale();
    }

    /** 会话曾经探测失败、还在等后台续期。仅用于诊断与提示，不影响 isLoggedIn() */
    public static boolean sessionStale() {
        return Store.getLong("session_stale_at", 0) > 0;
    }

    /**
     * 是否值得再花一次网络请求去核实会话。
     *
     * {@link #isLoggedIn()} 现在只表示「这台手机曾经登录过」，从 v2.8.2 起软失效不再摘它，
     * 所以它长期为真、不能当「会话有效」用。真正需要「再确认一次」的时刻是：
     * 从没登录过，或者上次探测失败过（stale）。
     *
     * 抽成纯函数是因为判断写反的后果很隐蔽：写反之后「网页明明登着、App 说没登录」
     * 的认领逻辑再也不会跑，而首页依旧显示已登录，从界面上根本看不出来。
     */
    public static boolean needsSessionCheck() {
        return needsSessionCheck(isLoggedIn(), sessionStale());
    }

    static boolean needsSessionCheck(boolean loggedIn, boolean stale) {
        return !loggedIn || stale;
    }

    /** 续期成功后调用，把 stale 标记清掉 */
    public static void clearStale() {
        Store.remove("session_stale_at");
    }

    /** 会话探测结果，带上可观察的细节，便于在日志里定位问题 */
    public static final class Probe {
        public boolean ok;
        /** 是否拿到了明确结论。false 表示网络异常/中转页，不能据此判用户掉登录 */
        public boolean known;
        /** 页面上确实出现了登录表单。这是「真的没登录」最硬的证据，比 known 更精确 */
        public boolean form;
        public int code;
        public String url = "";
        public int length;
        public String name = "";
        public String sid = "";
    }

    /**
     * 用原生 Cookie 探测门户会话是否有效。
     *
     * 以前这里打的是 {@code /app/1?groupid=...}，学校把那个地址改成了 404，
     * 于是「探测失败 → logoutSoft」天天误判，用户看到的是「网页明明登着、App 说过期」。
     * 现在改用 {@link #SSO_AUTH} 这个今天仍然可用的地址，并且**只看页面内容**：
     *   - 「登录成功」+「XX，欢迎登录」且没有登录表单 → 确实登着；
     *   - 有 fm1/formMode/loginType 等 → 确实没登录；
     *   - 两者都不是（404、OAuth 中转壳、网络异常）→ known=false，不能当掉登录处理。
     *
     * 学号在新版成功页上不再出现，所以优先用页面里的「姓名(学号)」旧格式，
     * 取不到就沿用地里已经存的那份（logoutSoft 不清 sid），不强行造一个。
     */
    public static Probe probe() {
        Probe p = new Probe();
        try {
            Http.Resp r = Http.get(SSO_AUTH, null);
            p.code = r.code;
            p.url = r.url == null ? "" : r.url;
            classify(p, r.body, studentId());
        } catch (Exception e) {
            p.ok = false;
            p.known = false;
            p.url = "exception:" + e.getClass().getSimpleName();
        }
        return p;
    }

    /** 把一次 /sso/auth 响应翻译成探测结论。抽成纯函数，便于逐种页面回归 */
    static void classify(Probe p, String body, String localSid) {
        String b = body == null ? "" : body;
        p.length = b.length();
        p.known = false;
        p.ok = false;

        Matcher old = Pattern.compile(
                "([\\u4e00-\\u9fa5]{2,6})\\s*[(（]\\s*(\\d{6,16})\\s*[)）]").matcher(b);
        if (old.find()) {
            p.name = old.group(1);
            p.sid = old.group(2);
        } else {
            Matcher welcome = Pattern.compile(
                    "([\\u4e00-\\u9fa5]{2,6})\\s*[，,]\\s*欢迎登录").matcher(b);
            if (welcome.find()) {
                p.name = welcome.group(1);
            }
        }

        boolean form = hasLoginForm(b);
        p.form = form;
        // 旧版成功页直接印「姓名(学号)」，没有「登录成功」四个字，同样算登着
        boolean success = !p.name.isEmpty() && !form
                && (b.contains("登录成功") || !p.sid.isEmpty());
        // code=0 是还没发出请求的初值/网络异常，不能当成明确的错误页
        boolean hardError = (p.code >= 400 && p.code < 600)
                || b.contains("HTTP状态 404") || b.contains("HTTP Status 404")
                || b.contains("未找到");

        p.ok = success && !hardError;
        p.known = success || form || hardError;
        if (p.sid.isEmpty()) {
            p.sid = localSid == null ? "" : localSid;
        }
    }

    /** 登录表单特征。成功页上这些全都不存在，两者互斥 */
    static boolean hasLoginForm(String body) {
        if (body == null) {
            return false;
        }
        // 只用实测过的特征：成功页上 fm1 / formMode 都不存在（CDP 逐字核对过）。
        // loginType、errorBanner 这类词可能作为通用脚本残留在成功页里，不能拿来判定。
        return body.contains("fm1") || body.contains("formMode")
                || body.contains("请输入验证码");
    }

    public static boolean probeSession() {
        return probe().ok;
    }

    /**
     * 解析后的真实入口地址：避开网关下发的不规范跳转，直接给 WebView 一个终态地址。
     * APP_URL 已经 404，Query 到它时改给 /sso/auth——已登录会直接渲染成功页，
     * 没登录就落在登录页，总好过把 404 页面丢给用户。
     */
    public static String entryUrl() {
        try {
            Http.Resp r = Http.get(APP_URL, null);
            String u = r.url == null ? "" : r.url;
            if (r.code == 200 && u.startsWith(BASE) && !u.contains("/sso/")) {
                return u;
            }
        } catch (IOException ignored) {
        }
        return SSO_AUTH;
    }

    /** 从门户页面里解析「姓名(学号)」 */
    public static synchronized String[] identify() {
        Probe p = probe();
        return new String[]{p.name, p.sid};
    }

    private static String base64(String s) {
        return Base64.encodeToString(s.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    public static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                String h = Integer.toHexString(b & 0xff);
                if (h.length() == 1) {
                    sb.append('0');
                }
                sb.append(h);
            }
            return sb.toString();
        } catch (Exception e) {
            return s;
        }
    }
}
