package cn.jxut.jiangxiaoke;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 持久化 Cookie（登录态跨进程重启保留，用于注入 WebView）。
 *
 * 两套存储：
 *   - 门户（jxut.educationgroup.cn）的 Cookie 仍是全局的，老代码、WebView 注入都按这套读写；
 *   - 其它站点（正方教务 jw.educationgroup.cn）的 Cookie 按域名分开存。
 *
 * 分开的原因很实在：正方和门户各有一套 JSESSIONID 之类的同名 Cookie，
 * 混在一个扁平表里会互相覆盖，表现就是「两边都莫名其妙掉登录」。
 */
public final class Cookies {

    private static final String KEY_GLOBAL = "cookies";
    private static final String KEY_HOST = "cookies_host";
    /** 作用域规则版本：2 起把 jk 从门户全局表里摘出去；3 起连父域回写的污染一起清 */
    private static final String KEY_VER = "cookies_ver";
    private static final int VER = 3;

    /**
     * 只在 eteams 出现的 Cookie 名。它们被写进门户表就是跨域污染。
     *
     * 为什么光改 putFor 的 host 还不够：jk 页面下发的 Cookie 大多带
     * {@code Domain=.educationgroup.cn}，WebView 里对 jxut 同样可见，
     * 于是回写时「读到什么就存什么」还是会把它们塞进门户表。
     */
    private static final String[] JK_ONLY_NAMES = {
            "access_token", "ETEAMSID", "tenant_key", "csrfToken",
            "oaaddress", "serviceUrl", "caslogouturl", "intunifyauth_client", "auth_type"
    };

    private static final LinkedHashMap<String, String> MAP = new LinkedHashMap<>();
    /** host → (name → value) */
    private static final LinkedHashMap<String, LinkedHashMap<String, String>> HOSTS =
            new LinkedHashMap<>();

    private static boolean loaded = false;

    private Cookies() {
    }

    private static synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        MAP.clear();
        HOSTS.clear();

        String raw = Store.get(KEY_GLOBAL, "");
        if (!raw.isEmpty()) {
            try {
                JSONObject o = new JSONObject(raw);
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    MAP.put(k, o.optString(k));
                }
            } catch (Exception ignored) {
            }
        }

        String hostRaw = Store.get(KEY_HOST, "");
        if (!hostRaw.isEmpty()) {
            try {
                JSONObject all = new JSONObject(hostRaw);
                java.util.Iterator<String> hs = all.keys();
                while (hs.hasNext()) {
                    String host = hs.next();
                    JSONObject one = all.optJSONObject(host);
                    if (one == null) {
                        continue;
                    }
                    LinkedHashMap<String, String> m = new LinkedHashMap<>();
                    java.util.Iterator<String> it = one.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        m.put(k, one.optString(k));
                    }
                    HOSTS.put(host, m);
                }
            } catch (Exception ignored) {
            }
        }
        migratePollutedGlobal();
    }

    /**
     * 清理历史污染：历史上 jk 被当成门户主站，eteams 的 Cookie 直接写进了全局表。
     *
     * 摘掉全部 {@link #JK_ONLY_NAMES}（这些名字只可能来自 eteams）；一旦确实摘到过，
     * 说明这张表被污染过，里面的 JSESSIONID 也无法确认还是不是门户的——一并删掉，
     * 让下次 prepare() 重新建一个，比留着一个错会话安全。
     */
    private static void migratePollutedGlobal() {
        if (Store.getInt(KEY_VER, 1) >= VER) {
            return;
        }
        if (cleanPolluted(MAP)) {
            save();
        }
        Store.putInt(KEY_VER, VER);
    }

    /**
     * 纯函数版：把全局表里确定属于 eteams 的 Cookie 摘掉，返回是否改动过。
     * 抽出来是为了能直接单测——这段错一次就是「点过请假就掉门户登录」。
     */
    static boolean cleanPolluted(java.util.Map<String, String> global) {
        if (global == null || global.isEmpty()) {
            return false;
        }
        boolean polluted = false;
        for (String k : JK_ONLY_NAMES) {
            if (global.remove(k) != null) {
                polluted = true;
            }
        }
        if (!polluted) {
            return false;
        }
        // eteams 那枚裸 `token` 与门户的 Auth-Token 不同名，一并摘掉；
        // JSESSIONID 两边同名、分不清归属，删掉让下次 prepare() 重建更安全
        global.remove("token");
        global.remove("JSESSIONID");
        return true;
    }

    /**
     * 门户这一套（jxut 主站及其子域）的 Cookie：走全局表，兼容既有逻辑。
     *
     * 这里必须**把 jk（泛微 eteams 请假/审批）也排除掉**。
     * 以前只排除了 jw，结果 jk 页面的 19 个 Cookie（access_token / ETEAMSID /
     * JSESSIONID / tenant_key / csrfToken…）被当成门户 Cookie 写进全局表，
     * 把门户同名的 JSESSIONID 覆盖掉——表现就是「点过请假，门户/教务就开始掉登录」，
     * 而打开请假页时注入的又是门户那套 Cookie，eteams 不认，于是又要求登录。
     *
     * 判断只认域名层级，不看路径：jk / jw 各自独立，其余 *.educationgroup.cn 仍归门户。
     */
    public static boolean isPrimaryHost(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String h = host.toLowerCase();
        return h.endsWith("educationgroup.cn")
                && !h.startsWith("jw.") && !h.startsWith("jk.");
    }

    /**
     * 这枚 Cookie 该不该由 {@code host} 收下。jk 自己的域照收；其它域一律拒收 eteams 专属名。
     *
     * 纯函数，便于单测——判错一次就是「点过请假，门户/教务开始掉登录」。
     */
    static boolean isForeignForHost(String host, String name) {
        if (host == null || name == null || name.isEmpty()) {
            return false;
        }
        if (host.toLowerCase().startsWith("jk.")) {
            return false;
        }
        for (String n : JK_ONLY_NAMES) {
            if (n.equals(name)) {
                return true;
            }
        }
        return false;
    }

    public static synchronized void put(String name, String value) {
        ensureLoaded();
        if (name == null || name.isEmpty()) {
            return;
        }
        MAP.put(name, value);
        save();
    }

    /** 按域名写 Cookie；主站自动落回全局表 */
    public static synchronized void putFor(String host, String name, String value) {
        host = hostOf(host);
        if (isForeignForHost(host, name)) {
            // 跨域来的 eteams Cookie，宁可丢掉也不许污染门户表
            return;
        }
        if (isPrimaryHost(host)) {
            put(name, value);
            return;
        }
        ensureLoaded();
        if (host == null || host.isEmpty() || name == null || name.isEmpty()) {
            return;
        }
        LinkedHashMap<String, String> m = HOSTS.get(host);
        if (m == null) {
            m = new LinkedHashMap<>();
            HOSTS.put(host, m);
        }
        m.put(name, value);
        save();
    }

    /** 只取全局（门户）那一份 */
    public static synchronized Map<String, String> all() {
        ensureLoaded();
        return new LinkedHashMap<>(MAP);
    }

    /** 该域名应当携带的 Cookie：主站给全局表，其它站点只给它自己那份 */
    public static synchronized Map<String, String> allFor(String host) {
        ensureLoaded();
        host = hostOf(host);
        if (isPrimaryHost(host)) {
            return new LinkedHashMap<>(MAP);
        }
        LinkedHashMap<String, String> m = HOSTS.get(host);
        return m == null ? new LinkedHashMap<>() : new LinkedHashMap<>(m);
    }

    /** 传进来的是整条 URL 也能认：取它的 host，免得调用方多写一次解析 */
    private static String hostOf(String hostOrUrl) {
        if (hostOrUrl == null) {
            return "";
        }
        int at = hostOrUrl.indexOf("://");
        if (at < 0) {
            return hostOrUrl;
        }
        String rest = hostOrUrl.substring(at + 3);
        int slash = rest.indexOf('/');
        return slash < 0 ? rest : rest.substring(0, slash);
    }

    public static synchronized String getFor(String host, String name) {
        ensureLoaded();
        host = hostOf(host);
        if (isPrimaryHost(host)) {
            String v = MAP.get(name);
            return v == null ? "" : v;
        }
        LinkedHashMap<String, String> m = HOSTS.get(host);
        if (m == null) {
            return "";
        }
        String v = m.get(name);
        return v == null ? "" : v;
    }

    public static synchronized boolean isEmpty() {
        ensureLoaded();
        return MAP.isEmpty() && HOSTS.isEmpty();
    }

    public static synchronized void clear() {
        ensureLoaded();
        MAP.clear();
        HOSTS.clear();
        save();
    }

    private static void save() {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, String> e : MAP.entrySet()) {
                o.put(e.getKey(), e.getValue());
            }
        } catch (Exception ignored) {
        }
        Store.put(KEY_GLOBAL, o.toString());

        JSONObject hosts = new JSONObject();
        try {
            for (Map.Entry<String, LinkedHashMap<String, String>> e : HOSTS.entrySet()) {
                JSONObject one = new JSONObject();
                for (Map.Entry<String, String> c : e.getValue().entrySet()) {
                    one.put(c.getKey(), c.getValue());
                }
                hosts.put(e.getKey(), one);
            }
        } catch (Exception ignored) {
        }
        Store.put(KEY_HOST, hosts.toString());
    }
}
