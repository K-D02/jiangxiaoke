package cn.jxut.jiangxiaoke;

import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import java.io.OutputStream;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 校园统一身份认证登录。
 *
 * 门户 SSO 本身支持三种登录通道，这里逐一原生化：
 *   1. 账号密码 + 图形验证码（/sso/auth/login，loginType=account）
 *   2. 手机号 + 短信动态码（checkUserTel → sendLoginCode → login，loginType=mobileCode）
 *   3. 微信扫码（wss /sso/qrAuth.ws 推送扫码结果）
 */
public class LoginActivity extends AppCompatActivity {

    /** 手机号通道的日志标签：这条链路看不见网页，出问题只能靠 logcat 还原现场 */
    private static final String TAG = "JXK-SMS";

    private static final int TAB_ACCOUNT = 0;
    private static final int TAB_SMS = 1;
    private static final int TAB_QR = 2;

    private EditText sidInput;
    private EditText pwdInput;
    private EditText codeInput;
    private ImageView captchaImage;
    private TextView errorText;
    private MaterialButton loginButton;

    private LinearLayout panelAccount;
    private LinearLayout panelSms;
    private LinearLayout panelQr;
    private LinearLayout tabAccount;
    private LinearLayout tabSms;
    private LinearLayout tabQr;
    private TextView tabAccountText;
    private TextView tabSmsText;
    private TextView tabQrText;
    private View tabAccountLine;
    private View tabSmsLine;
    private View tabQrLine;

    private EditText phoneInput;
    private EditText smsInput;
    private MaterialButton smsSend;
    private MaterialButton smsLogin;

    private ImageView qrImage;
    private TextView qrHint;
    private ProgressBar qrProgress;
    private MaterialButton qrRefresh;
    private MaterialButton qrSave;
    private TextView webFallback;

    /** -1 表示还没应用过页签：布局初始是账号面板，onCreate 里统一按推荐通道重设 */
    private int currentTab = -1;
    /** 用户已经自己选过通道：后台探测回来后别再替他切回扫码页 */
    private boolean tabPickedByUser;
    private boolean busy = false;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private int smsLeft = 0;
    private final Runnable smsTicker = new Runnable() {
        @Override
        public void run() {
            if (smsLeft <= 0) {
                smsSend.setEnabled(true);
                smsSend.setText(R.string.login_send_code);
                return;
            }
            smsSend.setText(smsLeft + " 秒");
            smsLeft--;
            ui.postDelayed(this, 1000);
        }
    };

    private Jxut.QrSession qrSession;
    private Bitmap qrBitmap;

    /** 手机号通道用的隐藏 WebView：只用来执行网页端自己的提交逻辑 */
    private WebView smsWeb;
    private boolean smsWebReady = false;
    private String pendingJs;
    private boolean smsLoginPending = false;
    /** 登录表单是否真的提交过。没提交就收到 onPageFinished 只是页面首次加载，不能当成失败 */
    private boolean smsSubmitted = false;
    private Object smsToken;
    private FrameLayout smsHolder;
    /** 本次发码开始轮询的时间，用于给「页面还没加载完」单独留额度 */
    private long smsPollStart = 0;
    /** 上次主动重载隐藏 WebView 的时间，避免卡在不可用状态时反复重载 */
    private long lastWebReload = 0;

    /** 上次发码/提交用的号码：登录成功后要记下来，下次会话过期才能自动发码 */
    private String smsTel = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        setContentView(R.layout.activity_login);
        bindViews();

        String savedSid = Store.get("last_sid", "");
        if (!savedSid.isEmpty()) {
            sidInput.setText(savedSid);
        }
        String savedPhone = Store.get("last_phone", "");
        if (!savedPhone.isEmpty()) {
            phoneInput.setText(savedPhone);
        }

        captchaImage.setOnClickListener(v -> loadCaptcha());
        loginButton.setOnClickListener(v -> doLogin());
        smsSend.setOnClickListener(v -> doSendSms());
        smsLogin.setOnClickListener(v -> doSmsLogin());
        qrRefresh.setOnClickListener(v -> restartQr());
        qrSave.setOnClickListener(v -> saveQrToGallery());

        tabAccount.setOnClickListener(v -> { tabPickedByUser = true; selectTab(TAB_ACCOUNT); });
        tabSms.setOnClickListener(v -> { tabPickedByUser = true; selectTab(TAB_SMS); });
        tabQr.setOnClickListener(v -> { tabPickedByUser = true; selectTab(TAB_QR); });
        webFallback.setOnClickListener(v -> openWebLogin());

        // 学校 2026-07 起账号密码、手机号登录都要求微信扫码+人脸实名验证；
        // 扫码登录在“江科”公众号已绑定并完成实人认证后只需微信里点“确认授权”，
        // 所以默认停在扫码页签，恢复会话/上次通道的代码随后会按需切走。
        selectTab(TAB_QR);
        restoreSessionIfPossible();
    }

    /**
     * 本地登录标志和真实会话可能脱节：应用数据被清掉一半、或上次登录没来得及落库，
     * 都会出现「Cookie 明明还有效，却被要求重新输密码」。
     *
     * 还有一种更隐蔽的脱节：WebView 里有有效会话、原生 cookie 表却是空的。不问一句就把用户
     * 挡在登录页，它还会连锁地废掉手机号通道（隐藏 WebView 打开直接是「登录成功」页）。
     * 所以先收一次 WebView 的 cookie，再探测。
     */
    private void restoreSessionIfPossible() {
        new Thread(() -> {
            boolean ok;
            try {
                Jxut.syncWebCookies();
                ok = Jxut.probe().ok;
            } catch (Exception e) {
                ok = false;
            }
            if (!ok) {
                // Cookie 也过期了。本机存着凭据时先自动换一个会话，
                // 用户就不会莫名其妙被要求再输一次密码。
                if (AutoLogin.allowed()) {
                    runOnUiThread(() -> {
                        loginButton.setEnabled(false);
                        loginButton.setText("正在恢复登录…");
                    });
                    AutoLogin.runAsync((done, msg) -> runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        loginButton.setEnabled(true);
                        loginButton.setText(getString(R.string.login_button));
                        if (done) {
                            Toast.makeText(this, "已恢复上次登录", Toast.LENGTH_SHORT).show();
                            finish();
                        } else {
                            loadCaptcha();
                            if (Credential.has()) {
                                showError(msg + "，请手动登录一次");
                            }
                            // 静默重登没成（密码改了、图形码认不出…），
                            // 至少把上次用的通道摆到眼前，别让用户从零再点一遍
                            applyResumePlan();
                        }
                    }));
                    return;
                }
                runOnUiThread(() -> {
                    loadCaptcha();
                    applyResumePlan();
                });
                return;
            }
            String[] id = Jxut.identify();
            Jxut.saveSession(id[1], id[0]);
            runOnUiThread(() -> {
                Toast.makeText(this, "已恢复上次登录", Toast.LENGTH_SHORT).show();
                finish();
            });
        }, "login-restore").start();
    }

    /**
     * 会话彻底失效、静默重登也不可用时，按上次用的通道把用户带回来。
     *
     * 短信码和扫码都不是能离线重放的东西，机器能做的只有「把该准备的都准备好」：
     * 手机号通道自动切页签、填号码、发一条新码，用户只需填 6 位；
     * 扫码通道直接把二维码摆出来，扫一下就完。这两种都比从零开始点一遍省事得多。
     */
    private void applyResumePlan() {
        // 会话探测跑在后台线程。用户可能已经在这段时间里点了「账号密码」页签，
        // 探测失败再回来 selectTab(TAB_QR)，就把人硬拽回扫码页了——
        // 「我选账号登录，怎么弹出微信认证」有一半是这么来的。
        if (tabPickedByUser) {
            return;
        }
        String mode = Session.resumeMode();
        if (Session.RESUME_AUTO.equals(mode) && !AutoLogin.allowed()) {
            // 密码这条路已经被「连续失败」的保险丝掐掉了（多半是改了密码），按上次的通道退一步
            mode = Session.resumeMode(Session.channel(), false, Session.hasPhone());
        }
        if (Session.RESUME_SMS.equals(mode)) {
            selectTab(TAB_SMS);
            phoneInput.setText(Session.phone());
            smsInput.setText("");
            // 先发码再写提示：doSendSms 会先把错误条清掉
            doSendSms();
            showError("已记住 " + Session.maskPhone(Session.phone())
                    + "，正在自动发送验证码；收到后填最新那条即可");
        } else if (Session.RESUME_QR.equals(mode)) {
            selectTab(TAB_QR);
            if (Session.autoLoginNeedsFace()) {
                showError("学校已启用微信扫码+人脸实名验证，密码无法自动重登，请扫码登录");
            } else {
                showError("上次是微信扫码登录，扫一下上面的码就能继续");
            }
        } else if (Session.RESUME_AUTO.equals(mode)) {
            selectTab(TAB_ACCOUNT);
        } else {
            // 新规下没有可自动恢复的通道：默认扫码（江科公众号已绑定时只需确认授权）
            selectTab(TAB_QR);
            showError("学校已启用微信扫码+人脸实名验证，推荐用微信扫码登录");
        }
    }

    private void bindViews() {
        sidInput = findViewById(R.id.loginSid);
        pwdInput = findViewById(R.id.loginPassword);
        codeInput = findViewById(R.id.loginCaptcha);
        captchaImage = findViewById(R.id.loginCaptchaImage);
        errorText = findViewById(R.id.loginError);
        loginButton = findViewById(R.id.loginButton);

        panelAccount = findViewById(R.id.panelAccount);
        panelSms = findViewById(R.id.panelSms);
        panelQr = findViewById(R.id.panelQr);
        tabAccount = findViewById(R.id.tabAccount);
        tabSms = findViewById(R.id.tabSms);
        tabQr = findViewById(R.id.tabQr);
        tabAccountText = findViewById(R.id.tabAccountText);
        tabSmsText = findViewById(R.id.tabSmsText);
        tabQrText = findViewById(R.id.tabQrText);
        tabAccountLine = findViewById(R.id.tabAccountLine);
        tabSmsLine = findViewById(R.id.tabSmsLine);
        tabQrLine = findViewById(R.id.tabQrLine);

        phoneInput = findViewById(R.id.loginPhone);
        smsInput = findViewById(R.id.loginSmsCode);
        smsSend = findViewById(R.id.loginSmsSend);
        smsLogin = findViewById(R.id.loginSmsButton);

        qrImage = findViewById(R.id.loginQrImage);
        qrHint = findViewById(R.id.loginQrHint);
        qrProgress = findViewById(R.id.loginQrProgress);
        qrRefresh = findViewById(R.id.loginQrRefresh);
        qrSave = findViewById(R.id.loginQrSave);
        qrSave.setEnabled(false);
        webFallback = findViewById(R.id.loginWebFallback);
        smsHolder = findViewById(R.id.loginSmsHolder);
    }

    // ================= 通道切换 =================

    private void selectTab(int tab) {
        if (currentTab == tab) {
            return;
        }
        currentTab = tab;
        hideKeyboard();
        hideError();

        panelAccount.setVisibility(tab == TAB_ACCOUNT ? View.VISIBLE : View.GONE);
        panelSms.setVisibility(tab == TAB_SMS ? View.VISIBLE : View.GONE);
        panelQr.setVisibility(tab == TAB_QR ? View.VISIBLE : View.GONE);

        int on = ContextCompat.getColor(this, R.color.text_primary);
        int off = ContextCompat.getColor(this, R.color.text_secondary);
        tabAccountText.setTextColor(tab == TAB_ACCOUNT ? on : off);
        tabSmsText.setTextColor(tab == TAB_SMS ? on : off);
        tabQrText.setTextColor(tab == TAB_QR ? on : off);
        tabAccountLine.setVisibility(tab == TAB_ACCOUNT ? View.VISIBLE : View.INVISIBLE);
        tabSmsLine.setVisibility(tab == TAB_SMS ? View.VISIBLE : View.INVISIBLE);
        tabQrLine.setVisibility(tab == TAB_QR ? View.VISIBLE : View.INVISIBLE);

        if (tab == TAB_QR) {
            if (qrBitmap == null) {
                startQr();
            }
        } else {
            stopQr();
        }
    }

    // ================= 账号密码 =================

    private void loadCaptcha() {
        captchaImage.setImageDrawable(null);
        hideError();
        new Thread(() -> {
            byte[] data = null;
            String err = null;
            try {
                Jxut.prepare();
                data = Jxut.captcha();
            } catch (Exception e) {
                err = e.getMessage() == null ? "网络异常" : e.getMessage();
            }
            final byte[] fd = data;
            final String fe = err;
            runOnUiThread(() -> {
                if (fd == null || fd.length == 0) {
                    showError("验证码加载失败：" + fe + "，点击图片重试");
                    return;
                }
                Bitmap bmp = BitmapFactory.decodeByteArray(fd, 0, fd.length);
                if (bmp != null) {
                    captchaImage.setImageBitmap(bmp);
                }
            });
        }).start();
    }

    private void doLogin() {
        if (busy) {
            return;
        }
        final String sid = sidInput.getText().toString().trim();
        final String pwd = pwdInput.getText().toString();
        final String code = codeInput.getText().toString().trim();

        if (sid.isEmpty()) {
            showError("请输入学号");
            return;
        }
        if (pwd.isEmpty()) {
            showError("请输入密码");
            return;
        }
        if (code.isEmpty()) {
            showError("请输入验证码");
            return;
        }

        hideKeyboard();
        setBusy(true, loginButton, "登录中…");
        hideError();

        new Thread(() -> {
            Jxut.Result result;
            try {
                result = Jxut.login(sid, pwd, code);
            } catch (Exception e) {
                result = new Jxut.Result();
                result.ok = false;
                result.message = "网络异常：" + (e.getMessage() == null ? "请检查网络后重试" : e.getMessage());
            }
            final Jxut.Result fr = result;
            boolean credSaved = false;
            boolean recorded = false;
            if (fr.needsFace) {
                // 学校新规：密码提交后被“微信扫码+人脸实名验证”页拦住，机器过不去
                Session.markAutoLoginNeedsFace();
            } else if (fr.ok) {
                // 服务端把表单收下、302 离开登录页，只能说明「凭据没被判错」。
                // 换票那一步没成的话会话并没有真的立起来，而 v2.8.2 起登录标志一旦写上去
                // 就不会再被软失效摘掉——一个假的「已登录」会一直挂着。所以先探一次再落标志。
                Jxut.Probe vp = Jxut.probe();
                if (!vp.ok) {
                    try {
                        Jxut.prepare();
                    } catch (Exception ignored) {
                    }
                    vp = Jxut.probe();
                }
                // 只有「页面上又出现登录表单」才算真失败：404/500、中转页这些都不该
                // 拿来否决一次服务端已经接受的登录。
                if (vp.form) {
                    fr.ok = false;
                    fr.message = "学校已启用微信扫码+人脸实名验证，请切换到「扫码」页签登录";
                    Session.markAutoLoginNeedsFace();
                } else {
                    Jxut.saveSession(vp.ok && !vp.sid.isEmpty() ? vp.sid : sid,
                            vp.ok ? vp.name : "");
                    recorded = true;
                }
            }
            if (fr.ok && recorded) {
                Store.put("last_sid", sid);
                // 这次密码登录没过人脸验证，说明当前环境还能走密码静默重登
                Session.clearAutoLoginNeedsFace();
                // 记通道 + 装续期闹钟：三条通道共用同一套长期登录能力
                Session.onLoggedIn(LoginActivity.this, Session.PWD, null);
                // 留一份加密凭据：会话滑动过期后靠它自动换新会话，用户不用反复登录。
                // 采用系统密钥库（AndroidKeyStore）加密，密钥不可导出，换机也解不开。
                credSaved = Credential.enabled() && Credential.save(sid, pwd);
                Credential.resetFailures();
                // 补一次姓名，异步拿不到也不影响登录态
                if (Jxut.name().isEmpty()) {
                    fillNameAsync();
                }
            }
            final boolean credSavedFinal = credSaved;
            runOnUiThread(() -> {
                setBusy(false, loginButton, getString(R.string.login_button));
                if (fr.ok) {
                    if (Credential.enabled() && !credSavedFinal) {
                        // 加密不可用就明说，别让用户等下个月才发现「怎么又要我登录」
                        Toast.makeText(getApplicationContext(),
                                "本机安全存储不可用，本次登录不会被记住",
                                Toast.LENGTH_LONG).show();
                    }
                    finish();
                } else {
                    codeInput.setText("");
                    if (fr.needsFace || (fr.message != null && fr.message.contains("人脸"))) {
                        // 先切页签再写提示：selectTab 内部会 hideError
                        selectTab(TAB_QR);
                        showError(fr.message);
                    } else {
                        showError(fr.message);
                        loadCaptcha();
                    }
                }
            });
        }).start();
    }

    // ================= 手机号动态码 =================
    //
    // 这条通道不自己拼表单了。
    // 原因是踩出来的：服务端的手机号并不从表单读，而是从会话里取（先发码才把号码写进会话）；
    // 同时表单里一旦出现 username/password 字段就会被判成账号登录，回一句「学号或密码错误」。
    // 参数名、隐藏域、分支条件全靠猜，猜错只给一句笼统提示，几乎无法反推。
    // 所以退一步：用不可见的 WebView 加载真正的登录页，让网页自己的 JS 去提交，
    // 原生只负责填入号码/动态码、点按钮、把结果和错误读回来。逻辑与用户在浏览器里点的完全一致。

    private void ensureSmsWeb() {
        if (smsWeb != null) {
            return;
        }
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(Http.UA);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        // 把原生会话灌进 WebView，否则网页端是未登录状态
        for (Map.Entry<String, String> e : Cookies.all().entrySet()) {
            cm.setCookie(Jxut.BASE, e.getKey() + "=" + e.getValue() + "; path=/");
        }
        // 这条通道靠注入 JS 驱动，网页里的报错默认是看不见的；把 console 与 JS 异常转进 logcat
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d("JXK-WEB", m.message() + " @" + m.lineNumber());
                return true;
            }
        });
        w.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                Log.d(TAG, "web finished " + url + " pending=" + (pendingJs != null)
                        + " loginPending=" + smsLoginPending);
                onWebSettled(v, url, 0);
            }

            @Override
            public void onReceivedError(WebView v, int code, String desc, String failing) {
                Log.w(TAG, "web error " + code + " " + desc + " " + failing);
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest req, WebResourceResponse res) {
                Log.w(TAG, "web http " + res.getStatusCode() + " " + req.getUrl());
            }
        });
        smsHolder.addView(w, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        smsWeb = w;
        w.loadUrl(Jxut.SSO_AUTH);
        Log.d(TAG, "web loading " + Jxut.SSO_AUTH);
    }

    /**
     * 页面里有没有登录表单（fm1）。有才说明这是可以填号码的那一页。
     *
     * SSO 只认 cookie：会话有效时打开 /sso/auth 拿到的是「登录成功」落地页，
     * 上面 sendSms / submitSmsLogin / usertel_code 一个都不存在。所以注入之前必须先问这一句。
     */
    static String pageKindJs() {
        return "javascript:(function(){return document.getElementById('fm1')?'form':'other';})()";
    }

    /** 页面可见文字（前 4000 字），用来辨认学校新加的“微信扫码+人脸实名验证”页 */
    static String pageTextJs() {
        return "javascript:(function(){return (((document.body&&document.body.innerText)||'')).slice(0,4000);})()";
    }

    /** evaluateJavascript 回调给的是 JSON 编码后的结果 */
    static String decodeJsText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        try {
            return new org.json.JSONArray("[" + raw + "]").getString(0);
        } catch (Exception e) {
            return raw;
        }
    }

    /**
     * 页面加载完先问一句「你是登录表单吗」，再决定接下来干什么。
     *
     * 之前是页面一加载完就把注入脚本丢过去，默认它一定是登录页。可 SSO 只要认出 cookie
     * 就直接给一张「登录成功」落地页——那种页面上 sendSms / submitSmsLogin / usertel_code
     * 全都不存在，注入变成一串静默失败的字符串拼接：不报错、不发码、不提交。
     * 1.5.2 里用户看到的「动态码错误或已过期」就是这么来的（那句话是 fallback 文案，
     * 页面其实什么都没说）。所以现在先认页面，再决定是「填表」还是「直接收下这个会话」。
     */
    private void onWebSettled(final WebView v, final String url, final int attempt) {
        v.evaluateJavascript(pageKindJs(), kind -> {
            boolean isForm = kind != null && kind.contains("form");
            Log.d(TAG, "web settled " + url + " form=" + isForm + " try=" + attempt);
            if (isForm) {
                smsWebReady = true;
                if (pendingJs != null) {
                    String js = pendingJs;
                    pendingJs = null;
                    evalJs(v, js, "queued");
                    smsSubmitted = true;
                } else if (smsLoginPending && smsSubmitted) {
                    checkSmsResult(url);
                }
                return;
            }
            // 不是登录表单：先看是不是学校新加的“扫码+人脸”核验页，不能当已有会话收下
            v.evaluateJavascript(pageTextJs(), raw -> {
                String text = decodeJsText(raw);
                Log.d(TAG, "web not form " + url + " textLen=" + text.length());
                if (Jxut.needsFaceVerify(url, text)) {
                    onFaceVerifyRequired();
                    return;
                }
                smsWebReady = false;
                if (attempt < 3) {
                    // 网关的挑战页/跳转壳会先来一版没有表单的页面，给它几拍
                    ui.postDelayed(() -> onWebSettled(v, url, attempt + 1), 800);
                    return;
                }
                // 没有登录表单也没有人脸字样：WebView 里本来就有有效会话，直接收下
                adoptExistingSession();
            });
        });
    }

    /**
     * 把 WebView 里已有的会话认领成 App 的登录态。
     *
     * 这条路径以前不存在，于是「原生探测失败但 WebView 还登着」的设备会卡在登录页，
     * 而所有走 WebView 的通道（手机号）全部失效——症状就是填完码报「动态码错误或已过期」。
     */
    private void adoptExistingSession() {
        syncWebCookiesToNative();
        new Thread(() -> {
            Jxut.Probe p = Jxut.probe();
            if (p.ok) {
                String[] id = Jxut.identify();
                Jxut.saveSession(id[1], id[0]);
            }
            final boolean ok = p.ok;
            runOnUiThread(() -> {
                if (ok) {
                    smsLoginPending = false;
                    setBusy(false, smsLogin, getString(R.string.login_button));
                    Toast.makeText(this, "已用本机现有登录态登入", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                giveUpOnWebSms();
            });
        }, "sms-adopt").start();
    }

    /**
     * 学校 2026-07 新规：账号/短信提交后要微信扫码+人脸实名验证。
     * 机器过不去这一步，别把那页当“已登录”，直接引导去「扫码」页签
     * （江科公众号已绑定时扫码只需要在微信里点“确认授权”）。
     */
    private void onFaceVerifyRequired() {
        Session.markAutoLoginNeedsFace();
        pendingJs = null;
        smsLoginPending = false;
        Log.i(TAG, "school requires wechat qr + face verification");
        runOnUiThread(() -> {
            setBusy(false, smsLogin, getString(R.string.login_button));
            smsSend.setEnabled(true);
            smsSend.setText(R.string.login_send_code);
            selectTab(TAB_QR);
            showError(getString(R.string.login_face_required));
        });
    }

    /** 网页这条路彻底走不通了，把话说清楚并把出口指出来 */
    private void giveUpOnWebSms() {
        smsWebReady = false;
        pendingJs = null;
        lastWebReload = 0;
        if (smsLoginPending) {
            smsLoginPending = false;
            setBusy(false, smsLogin, getString(R.string.login_button));
        }
        smsSend.setEnabled(true);
        smsSend.setText(R.string.login_send_code);
        showError("网页登录页没打开，手机号通道暂时用不了。请点下方「提示异常？改用网页登录」");
    }

    /** 注入并记下返回值：这条链路是黑盒，返回值是唯一能确认脚本真的跑过的东西 */
    private void evalJs(WebView w, String js, String label) {
        if (w == null) {
            return;
        }
        w.evaluateJavascript(js, r -> Log.d(TAG, "eval " + label + " -> " + r));
    }

    private void runSmsJs(String js) {
        if (smsWeb == null) {
            Log.w(TAG, "runSmsJs before web exists");
            return;
        }
        if (!smsWebReady) {
            pendingJs = js;
            // 页面已经加载完、但当时判定不是登录表单（或者被判定为不可用），
            // 不会有新的 onPageFinished 来派发这条脚本了，得主动重新载一次
            long now = System.currentTimeMillis();
            if (now - lastWebReload > 3000) {
                lastWebReload = now;
                Log.d(TAG, "web not ready, reload");
                smsWeb.reload();
            }
            return;
        }
        evalJs(smsWeb, js, "send");
    }

    /**
     * 提交登录表单专用。与 runSmsJs 的差别是要打上「已提交」标记：
     * 页面首次加载完也会回调 onPageFinished，那时表单还没提交，
     * 若不加区分就会被当成「登录失败」直接报错。
     */
    private void dispatchSmsJs(String js) {
        if (smsWeb == null) {
            Log.w(TAG, "dispatchSmsJs before web exists");
            return;
        }
        if (!smsWebReady) {
            pendingJs = js;
            return;
        }
        smsSubmitted = true;
        evalJs(smsWeb, js, "login");
    }

    private void doSendSms() {
        if (smsLeft > 0) {
            // 以前这里静默 return，用户点了没反应，只能拿上一条短信里那个已经作废的码去登，
            // 于是必然撞上「动态码错误或已过期」。现在至少把「你手上那个码还算不算数」说清楚。
            Toast.makeText(this, "刚发过一条了，用最新那条短信里的码；" + smsLeft + " 秒后才能再发",
                    Toast.LENGTH_LONG).show();
            return;
        }
        final String tel = phoneInput.getText().toString().trim();
        if (!isPhone(tel)) {
            showError("请输入 11 位手机号");
            return;
        }
        smsTel = compact(tel);
        hideKeyboard();
        hideError();
        smsSend.setEnabled(false);
        smsSend.setText("发送中…");
        Store.put("last_phone", tel);

        ensureSmsWeb();
        smsPollStart = System.currentTimeMillis();
        runSmsJs(sendSmsJs(tel));
        pollSmsSent(0);
    }

    /**
     * 切到网页的「手机号登录」页签。
     *
     * 这一步不能省。登录表单里有个隐藏字段 loginType，初始值是 {@code account}，
     * 只有点过「手机号登录」这个 &lt;a&gt; 之后才会被页面 JS 改成 {@code mobileCode}
     * （见页面里 loginTabs 的 click 处理）。直接填号码再调 submitSmsLogin()，
     * 提交体里的 loginType 仍是 account，服务端就按账号登录处理，
     * 回一句「用户名和密码不能为空」——这正是 1.5.1 里手机号登录失败的原因。
     */
    static String smsPanelJs() {
        return formModeJs()
                + "var tab=document.querySelector('#loginTabs a[data-panel=\"sms\"]');if(tab){tab.click();}"
                + "var lt=document.getElementById('loginType');if(lt){lt.value='mobileCode';}";
    }

    /**
     * 把页面从「扫码」切到「表单」。
     *
     * 登录页默认停在扫码模式，两个页签所在的 formMode 是隐藏的。隐藏域照样能提交，
     * 所以这一步不影响注入，但影响到两件事：一是 errorBanner 的可见性判断，
     * 二是用户在网页兜底里能不能看见自己该点哪。真人在浏览器里也是先点这个图标才看到页签的。
     */
    static String formModeJs() {
        // 页面默认停在扫码（qrMode 可见、formMode 隐藏），切换靠 modeSwitch 的 click
        // 处理函数同时改 class 和它内部的 currentMode 变量。所以必须点它，不能只改 class。
        // 用 getComputedStyle 判断当前真实显示状态：只有确实停在扫码态时才点一次，
        // 避免重复点击又切回扫码（这正是「账号密码却弹出二维码」的直接原因）。
        return "try{var f=document.getElementById('formMode');"
                + "var q=document.getElementById('qrMode');"
                + "var hidden=!f||getComputedStyle(f).display==='none';"
                + "var qrShown=q&&getComputedStyle(q).display!=='none';"
                + "if(hidden&&qrShown){var m=document.getElementById('modeSwitch');if(m){m.click();}}"
                + "}catch(e){}";
    }

    /** 只填号码并发码。sendSms() 内部自己串 checkUserTel → sendLoginCode */
    static String sendSmsJs(String tel) {
        return "javascript:(function(){" + smsPanelJs()
                + "var t=document.getElementById('usertel_text');if(t){t.value=" + jsStr(tel) + ";}"
                + "var e=document.getElementById('errorBanner');if(e){e.textContent='';e.classList.remove('visible');}"
                // 记下点击前按钮上的文案：sendSms() 里有 smsLock，页面自己在倒计时时这次点击会被它吞掉，
                // 一条短信都不会发。不记这一笔，就只能把「按钮上出现秒数」当成发码成功——
                // 用户于是等着一条永远不会来的短信，或者拿上一条已作废的码去登。
                + "var b0=document.getElementById('smsBtn');window.__jxkBtnBefore=b0?b0.textContent:'';"
                + "try{var lt2=document.getElementById('loginType');"
                + "console.log('JXK-SEND type='+(typeof sendSms)+' tel='+(t?t.value:'')"
                + "+' before='+window.__jxkBtnBefore+' panel='+(lt2?lt2.value:'?'));}catch(e){}"
                + "if(typeof sendSms==='function'){sendSms();}"
                + "})()";
    }

    /** 填号码与动态码并提交。提交的是页面自己的 fm1，字段名与网页端完全一致 */
    static String smsLoginJs(String tel, String code) {
        return "javascript:(function(){" + smsPanelJs()
                + "var t=document.getElementById('usertel_text');if(t){t.value=" + jsStr(compact(tel)) + ";}"
                + "var c=document.getElementById('usertel_code');if(c){c.value=" + jsStr(compact(code)) + ";}"
                // 提交前把表单实际字段打出来：这条链路出问题时，能一眼看出 loginType 是不是对的
                + "try{var f=document.getElementById('fm1');if(f){var d=[];"
                + "for(var i=0;i<f.elements.length;i++){var el=f.elements[i];"
                + "if(el.name&&el.value!==''){d.push(el.name+'='+el.value);}}"
                + "console.log('JXK-FORM '+d.join('&'));}}catch(e){}"
                + "if(typeof submitSmsLogin==='function'){submitSmsLogin();}"
                + "else{console.log('JXK-FORM submitSmsLogin missing');}"
                + "})()";
    }

    /**
     * 去掉号码/动态码里的所有空白与零宽字符。
     *
     * 短信里的码是给人眼看的，长按复制经常连着一个全角空格或换行；「12 3456」这种
     * 中间断开的也常见（尤其是系统短信卡片自动折行时）。服务端当然不认，只会回「动态码错误」，
     * 而用户看上去码是原样抄过去的——这类失败最难自查，不如在提交前吃掉。
     */
    static String compact(String s) {
        if (s == null) {
            return "";
        }
        return s.replaceAll("[\\s\\u00A0\\u3000\\u200B\\u200C\\u200D\\uFEFF]+", "");
    }

    /** 塞进 JS 字符串字面量前先转义，避免引号把脚本截断 */
    static String jsStr(String s) {
        String v = s == null ? "" : s.replace("\\", "\\\\").replace("'", "\\'");
        return "'" + v + "'";
    }

    /** sendSms() 内部要串两个请求，只能轮询它的按钮文案与错误条判断结果 */
    private void pollSmsSent(final int round) {
        // 页面还在加载时不计次：首次加载要下 40KB 页面 + 网关，慢的时候十几秒，
        // 以前这些等待也占轮询次数，结果页面刚加载完就判定「发码失败」了。
        if (System.currentTimeMillis() - smsPollStart > 30000) {
            smsSend.setEnabled(true);
            smsSend.setText(R.string.login_send_code);
            showError("网页加载太慢，没等到发码结果。请再点一次「发送验证码」");
            return;
        }
        if (round > 12) {
            smsSend.setEnabled(true);
            smsSend.setText(R.string.login_send_code);
            showError("验证码没发出去，请再点一次「发送验证码」");
            return;
        }
        ui.postDelayed(() -> {
            if (smsWeb == null || !smsWebReady) {
                pollSmsSent(0);
                return;
            }
            smsWeb.evaluateJavascript("javascript:(function(){"
                    + "var b=document.getElementById('smsBtn');"
                    + "var e=document.getElementById('errorBanner');"
                    + "var on=e&&e.classList.contains('visible');"
                    + "return JSON.stringify({b:b?b.textContent:'',e:on?e.textContent:'',v:!!on,"
                    + "before:window.__jxkBtnBefore||''});"
                    + "})()", value -> {
                try {
                    org.json.JSONObject o = new org.json.JSONObject(
                            new org.json.JSONArray("[" + value + "]").getString(0));
                    String btn = o.optString("b", "");
                    String msg = o.optString("e", "");
                    String before = o.optString("before", "");
                    // 点之前按钮就在倒计时：说明页面自己的 smsLock 还锁着，这次点击被吞了，
                    // 一条短信都没发。此时按钮上当然也有秒数，不能当成发送成功。
                    if (round <= 1 && before.contains("秒")) {
                        int left = countdownIn(before);
                        smsSend.setEnabled(true);
                        smsSend.setText(R.string.login_send_code);
                        smsLeft = Math.max(left, 20);
                        ui.post(smsTicker);
                        showError("刚才已经发过验证码了。" + (left > 0 ? left + " 秒后才能再发，" : "")
                                + "现在请用最新那条短信里的码");
                        return;
                    }
                    if (o.optBoolean("v", false) && !msg.isEmpty()) {
                        smsSend.setEnabled(true);
                        smsSend.setText(R.string.login_send_code);
                        showError(msg);
                        return;
                    }
                    if (btn.contains("秒")) {
                        Log.d(TAG, "code sent to " + phoneInput.getText().toString().trim()
                                + " btn=" + btn);
                        Toast.makeText(this, "验证码已发送，用最新那条短信里的码", Toast.LENGTH_SHORT).show();
                        smsLeft = 120;
                        ui.post(smsTicker);
                        return;
                    }
                } catch (Exception ignored) {
                }
                pollSmsSent(round + 1);
            });
        }, 700);
    }

    /** 从「123秒后重试」这类文案里取秒数，取不到就给 0 */
    static int countdownIn(String btnText) {
        if (btnText == null) {
            return 0;
        }
        Matcher m = Pattern.compile("(\\d{1,4})\\s*秒").matcher(btnText);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private void doSmsLogin() {
        if (busy) {
            return;
        }
        final String tel = compact(phoneInput.getText().toString());
        final String code = compact(smsInput.getText().toString());
        if (!isPhone(tel)) {
            showError("请输入 11 位手机号");
            return;
        }
        if (code.isEmpty()) {
            showError("请输入短信里的验证码");
            return;
        }
        hideKeyboard();
        hideError();
        setBusy(true, smsLogin, "登录中…");
        Store.put("last_phone", tel);
        smsTel = tel;
        // 输进来的码可能带着空白，把清洗后的值回写，用户看得见自己到底提交了什么
        if (!code.equals(smsInput.getText().toString())) {
            smsInput.setText(code);
        }

        ensureSmsWeb();
        smsLoginPending = true;
        smsSubmitted = false;
        final Object token = new Object();
        smsToken = token;
        Log.d(TAG, "submit tel=" + tel + " codeLen=" + code.length());
        dispatchSmsJs(smsLoginJs(tel, code));

        ui.postDelayed(() -> {
            if (smsToken == token && smsLoginPending) {
                smsLoginPending = false;
                setBusy(false, smsLogin, getString(R.string.login_button));
                readSmsError("登录超时，请重试");
            }
        }, 20000);
    }

    /**
     * 提交后页面停住了，这里判定到底发生了什么。
     *
     * 以前是拿 URL 猜的：只要地址里还有 /sso/auth 就当成失败，再配一句我们自己编的
     * 「动态码错误或已过期」。两处都错：
     *   1. 有的落地页确实还挂在 /sso/auth 下，登录成功也会被这句判死；
     *   2. 页面其实没报错时，这句编出来的话就成了唯一线索，把方向带偏得离谱——
     *      用户拿着一个已经用掉的码重试，那才是真的「错误或已过期」。
     * 现在改成先问页面要报错文案，没有报错就以服务端会话为准（probe），URL 不再参与判定。
     */
    private void checkSmsResult(String url) {
        readSmsBanner(msg -> {
            if (msg != null && !msg.trim().isEmpty()) {
                Log.d(TAG, "rejected at " + url + " -> " + msg);
                smsLoginPending = false;
                setBusy(false, smsLogin, getString(R.string.login_button));
                String shown = humanizeSmsError(msg.trim());
                showError(shown);
                if (isCodeRejected(msg)) {
                    // 码被否掉了，这个码已经没用了，没必要再让用户干等 120 秒才发新的
                    allowResendNow();
                }
                return;
            }
            Log.d(TAG, "no banner at " + url + ", probe session");
            // 页面没报错也可能是学校新加的“扫码+人脸”核验页：先认一下再探会话
            if (smsWeb != null) {
                final String curUrl = smsWeb.getUrl() == null ? "" : smsWeb.getUrl();
                smsWeb.evaluateJavascript(pageTextJs(), raw -> {
                    if (Jxut.needsFaceVerify(curUrl, decodeJsText(raw))) {
                        onFaceVerifyRequired();
                    } else {
                        syncWebCookiesToNative();
                        probeAfterWebLogin(0);
                    }
                });
            } else {
                syncWebCookiesToNative();
                probeAfterWebLogin(0);
            }
        });
    }

    /** 服务端说这个码不认（错、过期、或用过了） */
    static boolean isCodeRejected(String msg) {
        if (msg == null) {
            return false;
        }
        return msg.contains("动态码") || msg.contains("动态密码") || msg.contains("验证码");
    }

    /** 把重发冷却解除，让用户一点就能拿新码；页面此时已重新加载，它自己的锁也一起没了 */
    private void allowResendNow() {
        smsLeft = 0;
        ui.removeCallbacks(smsTicker);
        smsSend.setEnabled(true);
        smsSend.setText(R.string.login_send_code);
    }

    /** 读网页 errorBanner 的可见文案；读不到就给空串（不是失败，是「没说原因」） */
    private interface TextCallback {
        void onText(String text);
    }

    private void readSmsBanner(TextCallback cb) {
        if (smsWeb == null || !smsWebReady) {
            cb.onText("");
            return;
        }
        smsWeb.evaluateJavascript("javascript:(function(){"
                + "var e=document.getElementById('errorBanner');"
                + "return (e&&e.classList.contains('visible'))?e.textContent.trim():'';"
                + "})()", value -> cb.onText(decodeJsText(value).trim()));
    }

    /**
     * 网页里的会话 Cookie 搬回原生网络层。实现放在 Jxut，因为登录页启动时也要用同一份逻辑。
     */
    private void syncWebCookiesToNative() {
        Jxut.syncWebCookies();
    }

    /** 重定向链上可能还有 Set-Cookie，一次探测不成就补一拍再试，最多三轮 */
    private void probeAfterWebLogin(final int attempt) {
        new Thread(() -> {
            boolean ok = Jxut.probe().ok;
            if (ok) {
                String[] id = Jxut.identify();
                Jxut.saveSession(id[1], id[0]);
                // 记下号码：下次会话过期由我们自己把这条通道重新走一遍，用户只需填 6 位码
                String tel = smsTel.isEmpty() ? compact(phoneInput.getText().toString()) : smsTel;
                Session.onLoggedIn(LoginActivity.this, Session.SMS, tel);
            }
            final boolean fok = ok;
            runOnUiThread(() -> {
                if (fok) {
                    smsLoginPending = false;
                    setBusy(false, smsLogin, getString(R.string.login_button));
                    Toast.makeText(this, "登录成功", Toast.LENGTH_SHORT).show();
                    finish();
                } else if (attempt < 2) {
                    ui.postDelayed(() -> {
                        syncWebCookiesToNative();
                        probeAfterWebLogin(attempt + 1);
                    }, 900);
                } else if (smsWeb != null) {
                    // 三拍后仍没会话：最后一查是不是被“扫码+人脸”核验页挡住了
                    final String curUrl = smsWeb.getUrl() == null ? "" : smsWeb.getUrl();
                    smsWeb.evaluateJavascript(pageTextJs(), raw -> {
                        if (Jxut.needsFaceVerify(curUrl, decodeJsText(raw))) {
                            onFaceVerifyRequired();
                        } else {
                            showSmsNotDone();
                        }
                    });
                } else {
                    showSmsNotDone();
                }
            });
        }).start();
    }

    private void showSmsNotDone() {
        smsLoginPending = false;
        setBusy(false, smsLogin, getString(R.string.login_button));
        readSmsError("登录没完成，请重试；反复失败请改用网页登录");
    }

    private void readSmsError(String fallback) {
        readSmsBanner(msg -> {
            if (msg != null && !msg.trim().isEmpty()) {
                showError(humanizeSmsError(msg.trim()));
            } else {
                showError(fallback);
            }
        });
    }

    /**
     * 把服务端的原话换成能照着做的提示。
     *
     * 「手机号必填」是服务端**从会话里取不到号码**时给的：号码只在发码成功那一刻被写进服务端会话，
     * 表单里的 usertel 它并不认。所以不点「发送验证码」就直接填码登录，必然撞上这句。
     * 「用户名和密码不能为空」说明这次提交被当成了账号登录（loginType 没切过去），一般是登录页结构变了。
     * 至于「动态码错误」这类，服务端不会告诉你它认的是哪一条短信，只说不对——
     * 而绝大多数情况是手上那条已经被后发的一条顶掉了，所以要把「只能用最新一条」讲明白。
     */
    static String humanizeSmsError(String msg) {
        if (msg == null) {
            return "";
        }
        String t = msg.trim();
        if (t.isEmpty()) {
            return t;
        }
        if (t.contains("手机号必填") || t.contains("手机号不能为空") || t.contains("请先填写手机号")) {
            return "请先点「发送验证码」，再把收到的动态码填进来";
        }
        if (t.contains("用户名和密码不能为空")) {
            return "登录方式没被识别，请点下方「改用网页登录」";
        }
        if (isCodeRejected(t)) {
            return "这个验证码不对或已失效。一条新短信会顶掉前一条，只有最新那条能用——"
                    + "点「发送验证码」重新发一条，收到后马上填";
        }
        return t;
    }

    private static boolean isPhone(String s) {
        return s != null && s.matches("^1\\d{10}$");
    }

    // ================= 微信扫码 =================

    private void startQr() {
        restartQr();
    }

    private void restartQr() {
        stopQr();
        qrBitmap = null;
        qrImage.setImageDrawable(null);
        qrImage.setVisibility(View.INVISIBLE);
        qrHint.setText(R.string.login_qr_wait);
        qrHint.setVisibility(View.VISIBLE);
        qrProgress.setVisibility(View.VISIBLE);
        qrSave.setEnabled(false);
        hideError();

        final Jxut.QrSession session = new Jxut.QrSession();
        qrSession = session;
        session.start(new Jxut.QrListener() {
            @Override
            public void onImage(byte[] png) {
                Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
                if (bmp == null) {
                    return;
                }
                runOnUiThread(() -> {
                    if (qrSession != session) {
                        return;
                    }
                    qrBitmap = bmp;
                    qrImage.setImageBitmap(bmp);
                    qrImage.setVisibility(View.VISIBLE);
                    qrHint.setVisibility(View.GONE);
                    qrProgress.setVisibility(View.GONE);
                    qrSave.setEnabled(true);
                });
            }

            @Override
            public void onHint(String hint) {
                runOnUiThread(() -> {
                    if (qrSession != session || qrBitmap != null) {
                        return;
                    }
                    qrHint.setText(hint);
                });
            }

            @Override
            public void onDone(boolean ok, String message) {
                runOnUiThread(() -> {
                    if (qrSession != session) {
                        return;
                    }
                    qrProgress.setVisibility(View.GONE);
                    if (ok) {
                        Session.onLoggedIn(LoginActivity.this, Session.QR, null);
                        Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                        finish();
                    } else {
                        showError(message);
                        qrHint.setText("点击下方「刷新二维码」重试");
                        qrHint.setVisibility(View.VISIBLE);
                    }
                });
            }
        });
    }

    private void stopQr() {
        if (qrSession != null) {
            qrSession.stop();
            qrSession = null;
        }
    }

    private void saveQrToGallery() {
        final Bitmap bmp = qrBitmap;
        if (bmp == null) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(this, R.string.login_qr_save_unsupported, Toast.LENGTH_LONG).show();
            return;
        }
        // 写相册属于磁盘 + MediaProvider 操作，不能放在界面线程
        new Thread(() -> {
            String msg;
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, "jiangxiaoke_qr_" + System.currentTimeMillis() + ".png");
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/江小科");
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) {
                    msg = "保存失败，请用截屏代替";
                } else {
                    OutputStream os = getContentResolver().openOutputStream(uri);
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                    if (os != null) {
                        os.close();
                    }
                    msg = getString(R.string.login_qr_saved);
                }
            } catch (Exception e) {
                msg = "保存失败，请用截屏代替";
            }
            final String fm = msg;
            runOnUiThread(() -> Toast.makeText(this, fm, Toast.LENGTH_SHORT).show());
        }, "qr-save").start();
    }

    // ================= 通用 =================

    private static final int REQ_WEB = 1001;

    /**
     * 逃生口：三种原生通道都基于门户现有接口，一旦学校改版或接口异常，
     * 用户仍然能通过网页版登录并把会话带回来，不至于被堵死在登录页。
     *
     * 带一眼「手机号登录」：网页版默认停在扫码页，直接扔给用户会让人以为走错了地方。
     */
    private void openWebLogin() {
        Intent i = new Intent(this, WebActivity.class);
        i.putExtra(WebActivity.EXTRA_URL, Jxut.SSO_AUTH);
        i.putExtra(WebActivity.EXTRA_TITLE, "网页版登录");
        String tel = compact(phoneInput.getText().toString());
        // 网页版默认停在「微信扫码」。以前只有填了手机号才注入 JS，
        // 走账号密码的人（手机号框是空的）拿到的是一个干净的扫码页——
        // 用户只想输学号密码，却看到二维码，自然以为 App 在逼他微信认证。
        // 所以无论哪条通道都要先切到表单模式，有号码时再往下切到手机号页签。
        String js = webFormJs();
        if (isPhone(tel)) {
            js = webSmsJs(tel); // webSmsJs 里已经含 formModeJs，不必重复拼
        }
        i.putExtra(WebActivity.EXTRA_JS, js);
        startActivityForResult(i, REQ_WEB);
    }

    /** 网页版兜底：只把页面从扫码切到账号密码表单，不替用户选页签 */
    static String webFormJs() {
        return "javascript:(function(){" + formModeJs() + "})()";
    }

    /** 网页版兜底用：切到表单模式 + 手机号页签，并把号码填好，用户只需点「发送验证码」 */
    static String webSmsJs(String tel) {
        return "javascript:(function(){" + smsPanelJs()
                + "var t=document.getElementById('usertel_text');if(t){t.value=" + jsStr(compact(tel)) + ";}"
                + "})()";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_WEB) {
            return;
        }
        // 这里以前判的是 Jxut.isLoggedIn()。v2.8.2 起软失效不再摘登录标志，
        // 这个标志长期为真 —— 于是「从网页登录页直接按返回」也会被当成登录成功，
        // 把登录页关掉，用户回到首页看到一个假的「已登录」。
        // 只有真的探到会话，才认这次网页登录成功。
        new Thread(() -> {
            boolean ok;
            try {
                Jxut.syncWebCookies();
                Jxut.Probe p = Jxut.probe();
                ok = p.ok;
                if (ok) {
                    Jxut.saveSession(p.sid, p.name);
                } else {
                    // 明确失败还是没法判断，都不关登录页：这里关掉只会留个假登录态。
                    Log.i(TAG, "web login returned without session, known=" + p.known
                            + " url=" + p.url);
                }
            } catch (Exception e) {
                ok = false;
                Log.w(TAG, "web login result check failed: " + e);
            }
            if (ok) {
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        finish();
                    }
                });
            }
        }, "web-login-result").start();
    }

    private void fillNameAsync() {
        new Thread(() -> {
            String[] id = Jxut.identify();
            if (id[1] != null && !id[1].isEmpty()) {
                Jxut.saveSession(id[1], id[0]);
            }
        }).start();
    }

    private void setBusy(boolean b, MaterialButton button, String text) {
        busy = b;
        button.setEnabled(!b);
        button.setText(text);
    }

    private void showError(String msg) {
        errorText.setText(msg);
        errorText.setVisibility(View.VISIBLE);
    }

    private void hideError() {
        errorText.setVisibility(View.GONE);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View focus = getCurrentFocus();
        if (imm != null && focus != null) {
            imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacksAndMessages(null);
        stopQr();
        if (smsWeb != null) {
            smsHolder.removeView(smsWeb);
            smsWeb.destroy();
            smsWeb = null;
        }
    }
}
