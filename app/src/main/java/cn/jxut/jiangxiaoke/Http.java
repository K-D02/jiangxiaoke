package cn.jxut.jiangxiaoke;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 HTTP 客户端：手动处理 302 跳转 + Cookie 持久化。
 * 只依赖 HttpURLConnection，避免额外依赖。
 */
public final class Http {

    public static final class Resp {
        public int code;
        public String url;
        public String body = "";
        public byte[] bytes = new byte[0];
        public String contentType = "";
        /** 3xx 的跳转目标（已解析成绝对地址）。不跟随的时候靠它拿 SSO 回跳地址 */
        public String location = "";
    }

    private static final int MAX_REDIRECT = 12;

    private Http() {
    }

    public static Resp get(String url, Map<String, String> headers) throws IOException {
        return exec("GET", url, null, headers, true, 0, true);
    }

    /** 外部公开接口调用：不附带校内 Cookie，也不记录对方的 Cookie，避免登录态外泄 */
    public static Resp getPublic(String url, Map<String, String> headers) throws IOException {
        return exec("GET", url, null, headers, true, 0, false);
    }

    public static Resp postForm(String url, String body, Map<String, String> headers) throws IOException {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        if (headers != null) {
            h.putAll(headers);
        }
        return exec("POST", url, body, h, true, 0, true);
    }

    /**
     * 只看第一跳，不跟 302。
     *
     * SSO 换票那条链路上，带 {@code code=...} 的回跳地址只出现在 Location 头里，
     * 一旦跟过去，code 就被消费掉了。要把它原样交给系统浏览器，就必须停在 302 这一步。
     */
    public static Resp peek(String url) throws IOException {
        return exec("GET", url, null, null, false, 0, true);
    }

    private static Resp exec(String method, String url, String body,
                             Map<String, String> headers, boolean follow, int depth,
                             boolean withCookies) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json,*/*;q=0.8");
            // 按域名取 Cookie：门户（jxut）用全局那份，正方（jw）用它自己那份，
            // 避免两边同名 Cookie 互相覆盖导致「莫名其妙掉登录」。
            Map<String, String> cookies = withCookies
                    ? Cookies.allFor(hostOf(url)) : java.util.Collections.emptyMap();
            if (!cookies.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> e : cookies.entrySet()) {
                    if (sb.length() > 0) {
                        sb.append("; ");
                    }
                    sb.append(e.getKey()).append('=').append(e.getValue());
                }
                conn.setRequestProperty("Cookie", sb.toString());
            }
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            if (body != null) {
                conn.setDoOutput(true);
                OutputStream os = conn.getOutputStream();
                os.write(body.getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.close();
            }

            int code = conn.getResponseCode();
            if (withCookies) {
                storeCookies(conn.getHeaderFields(), hostOf(url));
            }

            String loc = conn.getHeaderField("Location");
            String abs = (loc == null || loc.isEmpty()) ? null : resolve(url, loc);

            if (code >= 300 && code < 400 && follow && depth < MAX_REDIRECT && abs != null) {
                Log.i("JXK", "redirect " + code + " loc=" + loc + " -> " + abs);
                return exec("GET", abs, null, headers, true, depth + 1, withCookies);
            }

            Resp r = new Resp();
            r.code = code;
            r.url = url;
            r.location = abs == null ? "" : abs;
            r.contentType = conn.getContentType() == null ? "" : conn.getContentType();
            InputStream is;
            try {
                is = conn.getInputStream();
            } catch (IOException e) {
                is = conn.getErrorStream();
            }
            byte[] data = is == null ? new byte[0] : readAll(is);
            r.bytes = data;
            boolean binary = r.contentType.contains("image") || r.contentType.contains("octet-stream");
            r.body = binary ? "" : new String(data, StandardCharsets.UTF_8);
            return r;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void storeCookies(Map<String, List<String>> headers, String host) {
        if (headers == null) {
            return;
        }
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            String k = e.getKey();
            if (k == null || !k.equalsIgnoreCase("Set-Cookie")) {
                continue;
            }
            for (String raw : e.getValue()) {
                if (raw == null) {
                    continue;
                }
                int semi = raw.indexOf(';');
                String pair = semi > 0 ? raw.substring(0, semi) : raw;
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String name = pair.substring(0, eq).trim();
                String value = pair.substring(eq + 1).trim();
                if (!name.isEmpty()) {
                    Cookies.putFor(host, name, value);
                }
            }
        }
    }

    /** 取 URL 的 host，取不到就当主站处理（宁可多带 Cookie 也不要漏） */
    static String hostOf(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }

    private static String resolve(String base, String location) {
        if (location == null || location.isEmpty()) {
            return base;
        }
        String loc = location.trim();
        String out;
        if (loc.startsWith("//")) {
            out = "https:" + loc;
        } else {
            try {
                out = URI.create(base).resolve(loc).toString();
            } catch (Exception e) {
                out = loc;
            }
        }
        return normalize(out);
    }

    /**
     * 校内网关会下发把 context path 拼进域名的畸形地址（例如 wxjxut.educationgroup.cn/wx/xxx），
     * 相对合并后会得到 host/wxhost/wx/xxx。这里只在「路径」中出现重复主域时截断修正；
     * 绝不检查 query，避免误伤 redirect_uri 里正常出现的域名。
     */
    private static String normalize(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            String path = uri.getPath();
            if (host == null || path == null) {
                return url;
            }
            int idx = path.indexOf(host);
            if (idx > 0) {
                String tail = path.substring(idx + host.length());
                if (tail.startsWith("/")) {
                    String q = uri.getRawQuery();
                    String fixed = uri.getScheme() + "://" + host + tail + (q == null ? "" : "?" + q);
                    Log.i("JXK", "url-normalize " + url + " -> " + fixed);
                    return fixed;
                }
            }
            return url;
        } catch (Exception e) {
            return url;
        }
    }

    private static byte[] readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        is.close();
        return bos.toByteArray();
    }

    public static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    public static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36 JiangXiaoKe/1.0";
}
