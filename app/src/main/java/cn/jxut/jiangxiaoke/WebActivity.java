package cn.jxut.jiangxiaoke;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebResourceResponse;
import android.webkit.WebViewClient;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 校内页面容器：Cookie 与原生网络层双向共享，门户登录后自动认领为原生登录态 */
public class WebActivity extends AppCompatActivity {

    private static final String TAG = "JXK";

    public static final String EXTRA_URL = "extra_url";
    public static final String EXTRA_TITLE = "extra_title";
    /** 每次落到登录页都执行一次的注入脚本（例如把页面切到「手机号登录」并填好号码） */
    public static final String EXTRA_JS = "extra_js";

    /**
     * 走完登录回调后再跳一页。
     *
     * eteams（请假）换票成功会落到它自己的「应用」首页，可用户点的是请假，想看的是待办。
     * 这个 extra 让 WebView 在回调那一次加载完成后自己再往前走一步，落在该去的地方。
     */
    public static final String EXTRA_AFTER = "extra_after";

    private WebView web;
    private ProgressBar progress;
    private TextView title;
    private String injectJs;
    /** 登录回调落地后要补的一次跳转；只用一次，避免来回打转 */
    private String afterUrl;
    private boolean afterDone;
    private boolean adopted;
    /** 登录页提示只弹一次，免得页面重定向几次就弹几次 */
    private boolean authHintShown;
    /** 页面里 <input type="file"> 点了之后，等原生选完文件再回填给它 */
    private ValueCallback<Uri[]> fileCallback;
    /** 本次拍照要写的临时文件；用户选了文件而不是拍照时它就是个空壳，事后按大小判掉 */
    private Uri captureUri;
    private static final int REQ_FILE = 4101;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        setContentView(R.layout.activity_web);

        String url = getIntent().getStringExtra(EXTRA_URL);
        String pageTitle = getIntent().getStringExtra(EXTRA_TITLE);
        injectJs = getIntent().getStringExtra(EXTRA_JS);
        afterUrl = getIntent().getStringExtra(EXTRA_AFTER);
        if (url == null || url.isEmpty()) {
            url = Jxut.APP_URL;
        }
        if (pageTitle == null || pageTitle.isEmpty()) {
            pageTitle = "校园门户";
        }

        web = findViewById(R.id.web);
        // 校内系统都是老式 JSP，出问题只能靠看页面里到底发生了什么（DOM、console、
        // 真实发出去的请求）。开调试口子，adb forward 之后用 chrome://inspect 就能连。
        WebView.setWebContentsDebuggingEnabled(true);
        progress = findViewById(R.id.webProgress);
        title = findViewById(R.id.webTitle);
        title.setText(pageTitle);

        ImageButton back = findViewById(R.id.webBack);
        back.setOnClickListener(v -> {
            if (web.canGoBack()) {
                web.goBack();
            } else {
                finish();
            }
        });
        // 校内 H5 多数页面自己不带导航，一层层退很烦；长按直接回到 App
        back.setOnLongClickListener(v -> {
            finish();
            return true;
        });
        ImageButton refresh = findViewById(R.id.webRefresh);
        refresh.setOnClickListener(v -> web.reload());

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setUserAgentString(Http.UA);
        // 校内页面（尤其正方的 .do）会用 JSESSIONID 变化返回不同内容，
        // 一旦第一次抓到「登录超时」的响应被缓存，后面怎么修 Cookie 都命中旧缓存。
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        // 门户和正方、请假各有各的 Cookie，按目标域名分别注入，别混着灌。
        // 注意 origin 必须是「协议+域名」，传整条带路径的 URL 进去 CookieManager 会拒收，
        // 表现就是网页里明明已登录却弹「请先登录」。
        String openHost = Http.hostOf(url);
        String origin = openHost.isEmpty() ? url
                : (Cookies.isPrimaryHost(openHost) ? Jxut.BASE : "https://" + openHost);
        Log.i(TAG, "cookie-before=" + cm.getCookie(origin));
        Map<String, String> cookies = Cookies.allFor(openHost);
        // 门户主域的身份 Cookie（sid / Auth-Token / auth_code）以 App 为准：
        // App 说「已登录」时，网页也必须看到同一个会话，否则用户点「网页登录」
        // 看到的就是一张登录表单——明明首页写着已登录。其余 Cookie 只补 WebView
        // 还没有的，避免把网页里刚续期的新值盖成旧的。
        boolean primaryHost = Cookies.isPrimaryHost(openHost);
        // stale 表示原生这份可能已经过期/被服务端轮换过，而 WebView 里那份反而可能是新的。
        // 这种时候再把原生身份 Cookie 强灌进去，就是拿旧令牌盖掉一份还能用的会话——
        // 用户看到的就是「刚在网页里登好，点第二条链接又要我登录」。
        boolean stale = Jxut.sessionStale();
        java.util.Set<String> present = cookieNames(cm.getCookie(origin));
        int added = 0;
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            boolean authCookie = forceAuthCookies(primaryHost, stale, e.getKey());
            if (!authCookie && present.contains(e.getKey())) {
                continue;
            }
            cm.setCookie(origin, e.getKey() + "=" + e.getValue() + "; path=/");
            added++;
        }
        // setCookie 只是把 Cookie 交给 WebView 的存储层，是异步落盘的。
        // 不 flush 就 loadUrl，首个请求常常还没带上 Cookie——正方会直接回
        // {"flag":0,"msgContent":"登录超时"}，看起来就像「注入没生效」。
        cm.flush();
        Log.i(TAG, "cookie-inject host=" + openHost + " have=" + cookies.size()
                + " added=" + added + " after=" + cm.getCookie(origin));
        if (!openHost.isEmpty()) {
            synchronized (injectedHosts) {
                injectedHosts.add(openHost);
            }
        }

        web.clearCache(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v,
                    android.webkit.WebResourceRequest req) {
                return proxyDocument(req);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String u) {
                if (u == null) {
                    return false;
                }
                if (u.startsWith("http")) {
                    // 页面里点链接跳到另一个子域（门户 → 教务 jw / 请假 jk）时，
                    // WebView 的 Cookie jar 里只有入口域那一套，新域等于空手进去，
                    // 于是「有些链接点开就是已登录，有些点开又要登录」。这里在导航
                    // 真正发出前把目标域的 Cookie 补进去。
                    injectCookiesForHost(u);
                    return false;
                }
                // blob:/data: 是页面自己造的内存地址（附件预览、图片看大图都走这个），
                // 拦掉就等于点了没反应；只有真正的外部 scheme 才交给系统
                if (u.startsWith("blob:") || u.startsWith("data:") || u.startsWith("about:")
                        || u.startsWith("javascript:")) {
                    return false;
                }
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                    android.webkit.WebResourceRequest req) {
                if (req == null || req.getUrl() == null) {
                    return false;
                }
                String u = req.getUrl().toString();
                if (u.startsWith("http")) {
                    injectCookiesForHost(u);
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String u, Bitmap favicon) {
                Log.i(TAG, "page-start " + u);
            }

            @Override
            public void onPageFinished(WebView view, String u) {
                progress.setVisibility(View.GONE);
                Log.i(TAG, "page-done  " + u + "  title=" + view.getTitle());
                String t = view.getTitle();
                // SPA 首帧常常还没有 title，WebView 会把地址当成 title 报上来，别拿它当标题
                if (t != null && !t.isEmpty() && !t.startsWith("http")) {
                    title.setText(t);
                }
                syncCookies(u);
                adoptSession(u);
                checkSsoSuccess(view, u);
                // 掉登录落到统一认证/请假登录页：说明一次，并告诉用户怎么出去，
                // 否则那个页面会自己不停重定向，看起来就是「一直在登录」。
                if (!authHintShown && isAuthPage(u)) {
                    authHintShown = true;
                    Log.i(TAG, "auth-page " + u);
                    Toast.makeText(WebActivity.this,
                            "请假系统要求重新登录 · 按返回键可退出，或到「我的」重新登录",
                            Toast.LENGTH_LONG).show();
                }
                // 换票回调落地（此时地址已经是 eteams 自己的首页）再走一步到目标页。
                // 只跳一次：之后用户在里面自己点，别再把他弹回来。
                //
                // 必须等一拍：page-done 这一刻 eteams 自己的登录态初始化（localStorage、
                // 会话接口）还没跑完，立刻 loadUrl 会被当成「刚进来没登录」，直接渲染成
                // 发起流程的模块列表，而不是待办。
                if (!afterDone && afterUrl != null && !afterUrl.isEmpty()
                        && u != null && u.contains("jk.educationgroup.cn")) {
                    afterDone = true;
                    final String target = afterUrl;
                    Log.i(TAG, "after-auth -> " + target);
                    view.postDelayed(() -> {
                        if (!isFinishing()) {
                            view.loadUrl(target);
                        }
                    }, 1200);
                }
                // 兜底再补一次：个别文档没走代取（比如被判定成静态资源），
                // 页面里的 XHR 就还是裸发 POST。
                if (u != null && u.contains(ZhengfangApi.HOST)) {
                    view.evaluateJavascript(HOOK_JS, null);
                }
                // 登录页重新加载（比如上一次提交失败）时再注入一次，免得用户又面对一个默认扫码的空页面
                if (injectJs != null && u != null && u.contains("/sso/auth")) {
                    injectLater(view);
                }
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                progress.setVisibility(View.GONE);
                Log.w(TAG, "page-error " + errorCode + " " + description + " " + failingUrl);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                progress.setProgress(newProgress);
            }

            /**
             * 请假表单的「上传附件」点了没反应，根子在这：WebView 对
             * {@code <input type="file">} 默认什么都不做，必须由宿主实现这个回调去起系统选择器。
             * 不实现的话连异常都没有，就是纯静默。
             */
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                // 上一轮可能被用户按返回丢在半路，WebView 那边还挂着等；先收掉再开新的
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                    fileCallback = null;
                }
                fileCallback = callback;
                boolean multiple = params != null
                        && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                String[] accept = params != null ? params.getAcceptTypes() : null;
                Log.i(TAG, "file-chooser multiple=" + multiple + " accept="
                        + (accept == null ? "null" : String.join(",", accept)));
                Intent chooser = Intent.createChooser(
                        UploadPicker.build(accept, multiple), "选择附件");
                Intent capture = captureIntent();
                if (capture != null) {
                    // 用 INITIAL_INTENTS 而不是自己去 resolveActivity：后者在 Android 11+
                    // 受包可见性限制，查不到就白白少掉「拍照」这一项
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{capture});
                }
                try {
                    startActivityForResult(chooser, REQ_FILE);
                    return true;
                } catch (Exception e) {
                    Log.w(TAG, "file-chooser fail: " + e);
                    fileCallback = null;
                    captureUri = null;
                    callback.onReceiveValue(null);
                    Toast.makeText(WebActivity.this, "没有可用的文件管理器",
                            Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        // 入口地址先由原生侧跟随跳转到终态再交给 WebView，避开网关下发的不规范 Location
        final String start = url;
        progress.setVisibility(View.VISIBLE);
        new Thread(() -> {
            String resolved = Jxut.APP_URL.equals(start) ? Jxut.entryUrl() : start;
            Log.i(TAG, "load " + resolved);
            runOnUiThread(() -> web.loadUrl(resolved));
        }).start();
    }

    /**
     * 第二件事：左侧一级菜单（学籍成绩 / 培养管理 / …）点下去内容区是一片白。
     *
     * 正方是这么干的：{@code showMenuErji()} 里 append 一个 <b>src=''</b> 的 iframe，
     * 真正的内容地址要等用户再点二级菜单才塞进去。空 src 的 iframe 不会什么都不做，
     * 浏览器会拿它去加载**当前文档的地址**——也就是整个 xsMain.jsp 框架页。
     * 结果：内容区嵌套了一整份教务系统（再套一层 iframe），手机屏幕上就是纯白。
     *
     * 两处一起处理：
     *   1. 拦下这个空 src（MutationObserver 兜住所有动态插入的 iframe，先钉成 about:blank）；
     *   2. 包一层 showMenuErji，点完一级菜单顺手点开它下面第一个二级项，
     *      别再让人对着空白猜「是不是坏了」。
     */
    private static final String HOOK_MENU = "(function(){"
            + "try{"
            + "var mo=new MutationObserver(function(ms){"
            + "for(var i=0;i<ms.length;i++){var ns=ms[i].addedNodes;"
            + "for(var j=0;j<ns.length;j++){var n=ns[j];"
            + "if(n.nodeName==='IFRAME'&&!n.getAttribute('src')){"
            + "try{n.setAttribute('src','about:blank')}catch(e){}}}}});"
            + "mo.observe(document.documentElement,{childList:true,subtree:true});"
            + "}catch(e){}"
            + "function wrap(){"
            + "var o=window.showMenuErji;"
            + "if(typeof o!=='function'||o.__jxk){return}"
            + "var w=function(t){"
            + "try{o.apply(this,arguments)}catch(e){return}"
            + "try{"
            + "var code=t&&t.getAttribute?t.getAttribute('data-code'):'';"
            + "var fs=document.querySelectorAll('#mainContentPanle iframe');"
            + "var f=fs[fs.length-1];"
            + "if(f&&(!f.getAttribute('src')||f.src.indexOf('xsMain.jsp')>=0)){f.src='about:blank'}"
            + "if(code){"
            + "var first=document.querySelector('.treeview[data-parent=\"'+code+'\"] li[data-url]');"
            + "if(first){first.click()}"
            + "}"
            + "}catch(e){}"
            + "};"
            + "w.__jxk=1;window.showMenuErji=w;"
            + "}"
            + "if(document.readyState==='complete'){wrap()}else{window.addEventListener('load',wrap)}"
            + "})();";

    /**
     * 正方首页的「我的课表」是这么写的：
     * <pre>$("#kbLoading").load("/jxkjxy_jsxsd/framework/main_index_loadkb.jsp", {rq: ...})</pre>
     * jQuery 的 .load(url, data) 只要带 data 就走 POST，而 shouldInterceptRequest 拿不到
     * 请求体，没法用原生会话代取——这个请求只能由 WebView 自己发。在 Cookie 注入失效的
     * 机型上它不带 JSESSIONID，正方就回 {@code ({"flag":2,"msgContent":"请先登录系统"})}，
     * 表现是整页都渲染正常、只有课表那一格是一串 JSON。
     *
     * 这段脚本把「表单编码的 XHR POST」原地改写成 GET（参数拼到 query 上）。正方的
     * .jsp/.do 统统用 request.getParameter 取值，GET/POST 完全等价；改写后请求落进
     * proxyDocument，由原生会话代取，Cookie 那点差异就被绕过去了。
     * 真正的表单 POST（登录、上传）不是 XHR，不受影响。
     */
    private static final String HOOK_JS = "(function(){"
            + "if(window.__jxkXhr){return}window.__jxkXhr=1;"
            + "var X=window.XMLHttpRequest;if(!X){return}"
            + "var o=X.prototype.open,s=X.prototype.send;"
            + "X.prototype.open=function(m,u,a){"
            + "try{this.__jxkM=String(m||'GET').toUpperCase();this.__jxkU=u;"
            + "this.__jxkA=(a===false?false:true)}catch(e){}"
            + "return o.apply(this,arguments)};"
            + "X.prototype.send=function(b){"
            + "try{"
            + "if(this.__jxkM==='POST'&&typeof b==='string'&&b.length>0"
            + "&&b.indexOf('=')>0&&b.indexOf('{')<0&&b.indexOf('<')<0){"
            + "var u=this.__jxkU;"
            + "if(u){var n=u+(u.indexOf('?')<0?'?':'&')+b;"
            + "o.call(this,'GET',n,this.__jxkA);this.__jxkM='GET';return s.call(this,null)}"
            + "}"
            + "}catch(e){}"
            + "return s.apply(this,arguments)};"
            + "})();" + HOOK_MENU;

    private static final byte[] HOOK_TAG =
            ("<script>" + HOOK_JS + "</script>").getBytes(StandardCharsets.US_ASCII);

    /**
     * 统一认证那条链路的中间页是这么写的：
     * <pre>&lt;meta http-equiv="refresh" content="0; url=/sso/auth?redirect=..."&gt;</pre>
     * 这个页面本来是 <b>门户域</b>（jxut.educationgroup.cn）吐出来的，相对路径 /sso/auth
     * 基于门户域解析才对。可我们代取之后 WebView 的地址栏还停在 jw.educationgroup.cn，
     * 于是它把跳转解析成 jw/sso/auth —— 一个不存在的地址，页面就白了。
     *
     * 这里把 refresh 的相对地址补成绝对地址。用 ISO-8859-1 做「字节<->字符串」的
     * 无损往返，GBK 页面也不会被搅乱（补进去的都是 ASCII）。
     */
    private static byte[] fixMetaRefresh(byte[] body) {
        String s = new String(body, StandardCharsets.ISO_8859_1);
        int i = s.indexOf("http-equiv=\"refresh\"");
        if (i < 0) {
            i = s.indexOf("http-equiv='refresh'");
        }
        if (i < 0) {
            return body;
        }
        int u = s.indexOf("url=", i);
        if (u < 0) {
            return body;
        }
        u += 4;
        while (u < s.length() && (s.charAt(u) == '"' || s.charAt(u) == '\'' || s.charAt(u) == ' ')) {
            u++;
        }
        if (u < s.length() && s.charAt(u) == '/') {
            return (s.substring(0, u) + "https://jxut.educationgroup.cn" + s.substring(u))
                    .getBytes(StandardCharsets.ISO_8859_1);
        }
        return body;
    }

    /**
     * 把钩子插进 &lt;head&gt; 之后——必须早于页面自己的脚本：首页的 $.load 在 body 里
     * 立刻执行，插到 &lt;/body&gt; 前就已经晚了。没有 head 的片段（iframe 内容）插在开头。
     */
    private static byte[] withHook(byte[] body) {
        int at = 0;
        int head = indexOfIgnoreCase(body, "<head", 0);
        if (head >= 0) {
            int gt = head;
            while (gt < body.length && body[gt] != '>') {
                gt++;
            }
            if (gt < body.length) {
                at = gt + 1;
            }
        } else if (body.length > 2 && (body[0] & 0xFF) == 0xEF
                && (body[1] & 0xFF) == 0xBB && (body[2] & 0xFF) == 0xBF) {
            at = 3; // 别把 BOM 挤到 script 后面
        }
        byte[] out = new byte[body.length + HOOK_TAG.length];
        System.arraycopy(body, 0, out, 0, at);
        System.arraycopy(HOOK_TAG, 0, out, at, HOOK_TAG.length);
        System.arraycopy(body, at, out, at + HOOK_TAG.length, body.length - at);
        return out;
    }

    /** 在字节里找 ASCII 片段（忽略大小写），绕开「响应头不写 charset」的编码坑 */
    private static int indexOfIgnoreCase(byte[] data, String needle, int from) {
        byte[] n = needle.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = Math.max(0, from); i <= data.length - n.length; i++) {
            for (int j = 0; j < n.length; j++) {
                int c = data[i + j];
                if (c >= 'A' && c <= 'Z') {
                    c += 32;
                }
                if (c != n[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /**
     * 拍照上传附件。
     *
     * 相机是另一个进程，拿不到我们 cache 目录的 {@code file://} 路径（Android 7 起直接抛
     * FileUriExposedException），所以要换成 FileProvider 的 {@code content://} 并把读写权限
     * 随 Intent 一起授出去。文件每次用新名字：上一轮取消留下的 0 字节空壳不会顶替这一张。
     */
    private Intent captureIntent() {
        captureUri = null;
        try {
            File dir = new File(getCacheDir(), "upload");
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            File f = new File(dir, "attach_" + System.currentTimeMillis() + ".jpg");
            Uri u = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            captureUri = u;
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, u);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return i;
        } catch (Exception e) {
            Log.w(TAG, "capture intent fail: " + e);
            captureUri = null;
            return null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_FILE) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        ValueCallback<Uri[]> cb = fileCallback;
        fileCallback = null;
        Uri shot = captureUri;
        captureUri = null;
        if (cb == null) {
            return;
        }
        if (resultCode != Activity.RESULT_OK) {
            // 取消也必须回一次 null。不回的话页面那个 input 会一直停在「正在选择」，
            // 用户再点第二下就彻底没反应了 —— 正是会被当成「上传坏了」的那种状态。
            Log.i(TAG, "file-chooser cancel");
            cb.onReceiveValue(null);
            return;
        }
        Uri[] picked = UploadPicker.collect(data);
        // 拍照时有的相机会往 data 里塞一张缩略图 Uri（几十 KB 的小图，传上去看不清字），
        // 以我们自己的原图文件为准。用「文件是否真有内容」区分这次是拍照还是选文件：
        // 选文件那一次这个临时文件是没写过的 0 字节。
        if (shot != null && sizeOf(shot) > 0) {
            picked = new Uri[]{shot};
        }
        if (picked.length == 0) {
            cb.onReceiveValue(null);
        } else {
            Log.i(TAG, "file-picked " + picked.length + " first=" + picked[0]);
            cb.onReceiveValue(picked);
        }
    }

    /** 拍照临时文件的字节数；取不到就当 0，等价于「这张没拍成」 */
    private long sizeOf(Uri u) {
        try (android.os.ParcelFileDescriptor pfd =
                     getContentResolver().openFileDescriptor(u, "r")) {
            return pfd == null ? 0 : pfd.getStatSize();
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * onPageFinished 时页面的内联脚本未必已绑定完事件：modeSwitch 的 click 监听是在文档
     * 末尾的脚本里注册的，而主文档还经过原生代取，250ms 常常赶在绑定之前——点了个寂寞，
     * 页面照样停在扫码。留 600ms 并在一次加载里补一拍，确保切换真的生效。
     */
    private void injectLater(final WebView view) {
        view.postDelayed(() -> {
            if (injectJs != null && view == web) {
                view.evaluateJavascript(injectJs, null);
                // 再补一拍：有些 WebView 首帧脚本注册更慢，早于它点击仍然无效；
                // 注入脚本自身带状态判断，重复执行不会把表单切回扫码。
                view.postDelayed(() -> {
                    if (injectJs != null && view == web && !isFinishing()) {
                        view.evaluateJavascript(injectJs, null);
                    }
                }, 500);
            }
        }, 600);
    }

    /**
     * 主文档改由原生会话代取，再把原始字节交给 WebView 渲染。
     *
     * 为什么不用 WebView 自己带 Cookie 去请求：实测有的 WebView 上
     * {@code CookieManager.getCookie()} 明确返回了 JSESSIONID，但真实请求的
     * Cookie 头是 null（正方随后回 {"flag":0,"msgContent":"登录超时"}）。
     * 原生这条链路本来就能过，索性让原生取回字节，WebView 只负责渲染，
     * 绕开各机型 Cookie 行为不一致的问题。
     *
     * 只接管「非门户域名」的 GET 主文档：门户（jxut）上 WebView 的 Cookie
     * 是正常工作的，且登录表单要靠 WebView 自己提交，不能拦。
     */
    private WebResourceResponse proxyDocument(android.webkit.WebResourceRequest req) {
        try {
            if (!"GET".equalsIgnoreCase(req.getMethod())) {
                // POST 的请求体拿不到，代理不了；页面里由 HOOK_JS 提前改写成 GET。
                // 这里留一行日志：以后再看到「某块内容是 JSON」，照着 URL 就知道漏了谁。
                if (ZhengfangApi.HOST.equals(Http.hostOf(req.getUrl().toString()))) {
                    Log.i(TAG, "skip-post " + req.getUrl());
                }
                return null;
            }
            String u = req.getUrl().toString();
            String host = Http.hostOf(u);
            if (host.isEmpty() || Cookies.isPrimaryHost(host) || !u.startsWith("http")) {
                return null;
            }
            // 请假 / 审批（eteams）靠「带 code 的回调地址」换自己的 token，服务端是在
            // 那个响应里 Set-Cookie 的。代取只把 body 交给 WebView，Set-Cookie 就丢了，
            // 换票等于白做 —— 这个域名一律放行，让 WebView 自己走完整链路。
            if (u.contains("jk.educationgroup.cn")) {
                return null;
            }
            // 主文档 + 内嵌 iframe 文档都要代取。正方首页是 frameset/iframe 结构，
            // 只代取主文档的话框架能出来、内容区却还是「请先登录系统」。
            // 只认文档类请求：HTML/JSON/.do/.jsp，静态 css/js/img 交给 WebView 自己取。
            if (!req.isForMainFrame() && !looksLikeDocument(req, u)) {
                return null;
            }
            if (Cookies.allFor(host).isEmpty()) {
                return null;
            }
            Http.Resp r = Http.get(u, null);
            // 正方会话有闲时过期：网页一打开就撞上过期的 JSESSIONID，内嵌页会回
            // 「请先登录系统」。这里顺手用门户的 SSO 续一次会话再重试，让入口自愈。
            if (r.code == 200 && ZhengfangApi.isLoginPage(r.body, u) && renewZhengfang()) {
                r = Http.get(u, null);
            }
            if (r.code != 200 || r.bytes == null || r.bytes.length == 0) {
                return null;
            }
            // 续不上就是门户那边也过期了，这时候显示的是正方自己的登录页。
            // 不说一句用户会以为「又坏了」，其实扫个码就好。
            if (!loginHintShown && ZhengfangApi.isLoginPage(r.body, u)) {
                loginHintShown = true;
                runOnUiThread(() -> Toast.makeText(this,
                        "教务会话已过期，点页面上的「统一身份认证登录」重新登录",
                        Toast.LENGTH_LONG).show());
            }
            String charset = charsetOf(r.contentType, r.bytes);
            String mime = r.contentType == null || r.contentType.isEmpty()
                    ? "text/html" : r.contentType.split(";")[0].trim();
            byte[] payload = mime.toLowerCase().startsWith("text/html")
                    ? withHook(fixMetaRefresh(r.bytes)) : r.bytes;
            Log.i(TAG, "proxy " + r.code + " " + payload.length + "B " + charset
                    + " hook=" + (payload.length - r.bytes.length) + " [" + mime + "] " + u);
            return new WebResourceResponse(mime, charset,
                    new ByteArrayInputStream(payload));
        } catch (Exception e) {
            Log.w(TAG, "proxy fail: " + e);
            return null;
        }
    }

    private long lastRenewAt;
    private boolean renewing;
    /** 会话过期只提醒一次，别每个 iframe 都弹一遍 */
    private boolean loginHintShown;

    /** 续一次正方会话；10 秒内只试一次，失败就别反复打 SSO */
    private boolean renewZhengfang() {
        long now = System.currentTimeMillis();
        if (renewing || now - lastRenewAt < 10000L) {
            return false;
        }
        lastRenewAt = now;
        renewing = true;
        // 换票会先丢掉旧 JSESSIONID。万一门户那边也已经过期，换票必然失败，
        // 这时旧 Cookie 其实还有一线生机（比如刚被判成登录页只是偶发）——
        // 清空就等于把「可能还能用」变成「一定不能用」，页面直接掉登录页。
        Map<String, String> backup = Cookies.allFor(ZhengfangApi.HOST);
        try {
            ZhengfangApi.clearSession();
            ZhengfangApi.ensureSession();
            Log.i(TAG, "renew 正方会话 ok");
            return true;
        } catch (Exception e) {
            for (Map.Entry<String, String> en : backup.entrySet()) {
                Cookies.putFor(ZhengfangApi.HOST, en.getKey(), en.getValue());
            }
            Log.w(TAG, "renew 正方会话失败，已回滚旧 Cookie: " + e);
            return false;
        } finally {
            renewing = false;
        }
    }

    /** 判断是不是「文档类」请求：内嵌页、接口 JSON；静态资源不要拦 */
    private static boolean looksLikeDocument(android.webkit.WebResourceRequest req, String url) {
        String path = url.toLowerCase();
        int q = path.indexOf('?');
        if (q > 0) {
            path = path.substring(0, q);
        }
        if (path.endsWith(".do") || path.endsWith(".jsp") || path.endsWith(".action")
                || path.endsWith("/")) {
            return true;
        }
        try {
            String accept = req.getRequestHeaders().get("Accept");
            if (accept == null) {
                return false;
            }
            accept = accept.toLowerCase();
            // JS/CSS/图片的 Accept 不会包含 text/html
            return accept.contains("text/html") || accept.contains("application/json");
        } catch (Exception e) {
            return false;
        }
    }

    /** 响应头没写 charset 时（正方就很常见）从页面里的 meta 猜，否则中文全是乱码 */
    private static String charsetOf(String contentType, byte[] data) {
        if (contentType != null) {
            int i = contentType.toLowerCase().indexOf("charset=");
            if (i >= 0) {
                String c = contentType.substring(i + 8).trim();
                int semi = c.indexOf(';');
                if (semi > 0) {
                    c = c.substring(0, semi).trim();
                }
                c = c.replace("\"", "").replace("'", "");
                if (!c.isEmpty() && Charset.isSupported(c)) {
                    return c;
                }
            }
        }
        String head = new String(data, 0, Math.min(data.length, 2048), Charset.forName("ISO-8859-1"))
                .toLowerCase();
        int i = head.indexOf("charset=");
        if (i >= 0) {
            String c = head.substring(i + 8).replace("\"", " ").replace("'", " ")
                    .replace(">", " ").replace("/", " ").trim().split("\\s+")[0];
            if (!c.isEmpty() && Charset.isSupported(c)) {
                return c;
            }
        }
        return "UTF-8";
    }

    /** Cookie 头里已有的名字集合：`a=1; b=2` → {a, b} */
    static java.util.Set<String> cookieNames(String header) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (header == null || header.isEmpty()) {
            return out;
        }
        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                String name = part.substring(0, eq).trim();
                if (!name.isEmpty()) {
                    out.add(name);
                }
            }
        }
        return out;
    }

    /** 门户的身份 Cookie：这几枚决定「网页认不认这个人」，必须以 App 的登录态为准 */
    static boolean isAuthCookie(String name) {
        if (name == null) {
            return false;
        }
        return "sid".equals(name) || "Auth-Token".equals(name) || "auth_code".equals(name);
    }

    /**
     * 注入时是否要用原生值**覆盖** WebView 里已有的同名 Cookie。
     *
     * 只有在「门户主域 + 原生会话不处于 stale」时才覆盖：这时 App 说已登录，网页也必须
     * 看到同一个会话。stale 说明原生那份可能已经过期，覆盖只会把网页里还能用的新值盖成旧的。
     * 无论哪种情况，WebView 里**缺失**的 Cookie 都会照常补上，只是不覆盖已有的。
     */
    static boolean forceAuthCookies(boolean primaryHost, boolean stale, String name) {
        return primaryHost && !stale && isAuthCookie(name);
    }

    /** 已经注入过 Cookie 的域，避免每点一个链接都重复灌一遍 */
    private final java.util.Set<String> injectedHosts = new java.util.HashSet<>();

    /**
     * 给即将导航到的域补 Cookie。
     *
     * 只补「这个域自己的那一份」（{@link Cookies#allFor}），绝不把门户那套灌给 jk/jw——
     * 那正是「点开请假就要重新登录」的来源。jk 的 Cookie 只有 eteams 自己换票时才下发，
     * 这里的存在意义是：用户在门户里点开一条 jk 链接时，把上次换票留下的 token 带上。
     */
    private void injectCookiesForHost(String u) {
        try {
            String host = Http.hostOf(u);
            if (host.isEmpty()) {
                return;
            }
            synchronized (injectedHosts) {
                if (injectedHosts.contains(host)) {
                    return;
                }
                injectedHosts.add(host);
            }
            Map<String, String> cs = Cookies.allFor(host);
            if (cs.isEmpty()) {
                return;
            }
            String origin = Cookies.isPrimaryHost(host) ? Jxut.BASE : "https://" + host;
            CookieManager cm = CookieManager.getInstance();
            java.util.Set<String> present = cookieNames(cm.getCookie(origin));
            int added = 0;
            for (Map.Entry<String, String> e : cs.entrySet()) {
                if (present.contains(e.getKey())) {
                    continue;
                }
                cm.setCookie(origin, e.getKey() + "=" + e.getValue() + "; path=/");
                added++;
            }
            cm.flush();
            Log.i(TAG, "cookie-inject-host " + host + " have=" + cs.size() + " added=" + added);
        } catch (Exception e) {
            Log.w(TAG, "inject fail " + e);
        }
    }

    /** 把 WebView 的 Cookie 回写到原生存储；同时覆盖当前页与主域，避免漏掉子路径 Cookie */
    private void syncCookies(String pageUrl) {
        try {
            CookieManager cm = CookieManager.getInstance();
            harvest(cm.getCookie(Jxut.BASE), Jxut.BASE);
            if (pageUrl != null && !pageUrl.isEmpty() && !pageUrl.startsWith(Jxut.BASE)) {
                harvest(cm.getCookie(pageUrl), pageUrl);
            }
            // 不 flush 的话 Cookie 只停留在内存，应用更新或进程回收后就丢了
            cm.flush();
        } catch (Exception ignored) {
        }
    }

    private void harvest(String all, String origin) {
        if (all == null || all.isEmpty()) {
            return;
        }
        String host = Http.hostOf(origin);
        for (String part : all.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = part.substring(0, eq).trim();
            String v = part.substring(eq + 1).trim();
            if (!k.isEmpty() && !v.isEmpty()) {
                Cookies.putFor(host, k, v);
            }
        }
    }

    /**
     * 门户是真正的入口：用户在 WebView 里登录后，这里把会话「认领」为原生登录态，
     * 让首页、课表、电费等原生模块共用同一份凭据。
     */
    private void adoptSession(String pageUrl) {
        // 以前这里判的是 isLoggedIn()。v2.8.2 起软失效不再摘标志，这个标志长期为真，
        // 于是「网页里明明登着、原生探测失败」时认领逻辑再也不会跑——恰恰是最该跑的场景。
        // 判据换成「没登录过，或者上次探测失败过」。
        if (!Jxut.needsSessionCheck() || adopted) {
            return;
        }
        // 原来这里写的是「URL 含 /sso/auth 就直接 return」，本意是别在登录回调的中转页
        // 认领失败。但它把最该认领的场景一起挡掉了：已经登录时打开 /sso/auth，网关直接
        // 返回的就是「登录成功」落地页，地址仍然是 /sso/auth。用户看到网页上顶着姓名，
        // App 首页却因为这句判断一直停在「会话已过期」。
        // 是否登录交给 probe 用 cookie 说话，不看 URL 长什么样：没登录时 probe 自然失败，
        // 不会误认领；已登录时 syncWebCookies 拿到新 cookie，就能把原生登录态带回来。
        adopted = true;
        new Thread(() -> {
            // 网页这会儿已经用 WebView 自己的 cookie 显示成登录态了，原生那张表却可能
            // 还留着轮换前的旧 Auth-Token。直接 probe 必然失败，于是「网页上是林小北、
            // App 首页却说未登录」。先把 WebView 那份（含挂在 /sso 下的 auth_code）收回来。
            Jxut.syncWebCookies();
            Jxut.Probe p = Jxut.probe();
            Log.i(TAG, "probe ok=" + p.ok + " code=" + p.code + " len=" + p.length
                    + " url=" + p.url);
            if (!p.ok) {
                adopted = false;
                return;
            }
            Jxut.saveSession(p.sid, p.name);
            runOnUiThread(() -> {
                String label = !p.name.isEmpty() ? p.name
                        : (!p.sid.isEmpty() ? p.sid : "校内账号");
                Toast.makeText(this, "已登录：" + label, Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    /**
     * 真正的「网页已登录、App 说没登录」是这么来的：
     *
     * 原生 probe 打的是 {@code /app/1?groupid=...}，学校把这个地址改成 404 了；
     * 而 WebView 打开 {@code /sso/auth} 时网关会自己走完 OAuth，直接渲染「登录成功」页。
     * 于是两条路得出相反结论。Cookie 怎么同步都救不回来——探测地址本身是死的。
     *
     * 所以认领登录态改看页面内容：成功页一定有「登录成功」+「XX，欢迎登录」，
     * 没登录时则是登录表单（有 fm1 / formMode）。两者互斥，比猜 URL 可靠。
     */
    static final String SSO_SUCCESS_JS =
            "(function(){var t=document.body?(document.body.innerText||''):'';"
            + "var m=t.match(/([\\u4e00-\\u9fa5]{2,6})[，,]\\s*欢迎登录/);"
            + "var ok=t.indexOf('登录成功')>=0&&!!m;"
            + "return JSON.stringify({ok:ok,name:m?m[1]:''});})()";

    private boolean ssoSuccessChecked;

    private void checkSsoSuccess(final WebView view, String u) {
        // 同 adoptSession：不能拿 isLoggedIn() 当「会话有效」。软失效时标志仍为真，
        // 而这时正需要靠页面内容把登录态认领回来。
        if (ssoSuccessChecked || !Jxut.needsSessionCheck()) {
            return;
        }
        if (u == null || !u.contains("/sso/auth")) {
            return;
        }
        view.evaluateJavascript(SSO_SUCCESS_JS, value -> {
            String s = value == null ? "" : value.replace("\\\"", "\"");
            if (!s.contains("\"ok\":true")) {
                return;
            }
            String name = jsonField(s, "name");
            ssoSuccessChecked = true;
            // 学号和登录标志都还留在本地（软失效只记 stale、不摘标志），姓名从成功页上拿
            Jxut.saveSession(Jxut.studentId(), name);
            Log.i(TAG, "sso success adopted name=" + name + " sid=" + Jxut.studentId());
            runOnUiThread(() -> Toast.makeText(this,
                    "已登录：" + (name.isEmpty() ? "校内账号" : name),
                    Toast.LENGTH_SHORT).show());
        });
    }

    /** 从 evaluateJavascript 回传的 JSON 字符串里取一个字段，不引入 JSON 库 */
    static String jsonField(String json, String key) {
        if (json == null || json.isEmpty()) {
            return "";
        }
        String token = "\"" + key + "\":\"";
        int i = json.indexOf(token);
        if (i < 0) {
            return "";
        }
        i += token.length();
        int j = json.indexOf('"', i);
        return j < 0 ? "" : json.substring(i, j);
    }

    /**
     * 网页返回。
     *
     * 不能无脑 canGoBack()：请假系统掉登录后会被扔到统一认证页，而那个页面
     * 自己在做 appid/redirect 的重定向，history 一直在涨——canGoBack 永远为真，
     * 用户按十几次返回都出不去，只能杀应用。落在登录页时直接退出这一层。
     */
    @Override
    public void onBackPressed() {
        if (web != null && isAuthPage(web.getUrl())) {
            finish();
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        super.onBackPressed();
    }

    /** 统一认证登录页 / 请假自己的登录页：这两种页面按返回就该走人 */
    static boolean isAuthPage(String u) {
        if (u == null) {
            return false;
        }
        return u.contains("/sso/auth")
                || u.contains("jk.educationgroup.cn/passport/login")
                || u.contains("jk.educationgroup.cn/login.jsp");
    }

    @Override
    protected void onPause() {
        if (web != null) {
            web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
        }
    }

    @Override
    protected void onDestroy() {
        // 页面自己在等文件，这里再没机会回填了；不回会把 WebView 的 FileChooser 挂住
        if (fileCallback != null) {
            fileCallback.onReceiveValue(null);
            fileCallback = null;
        }
        if (web != null) {
            web.destroy();
        }
        super.onDestroy();
    }
}
