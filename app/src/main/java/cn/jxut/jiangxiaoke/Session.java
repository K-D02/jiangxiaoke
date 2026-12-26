package cn.jxut.jiangxiaoke;

import android.content.Context;

/**
 * 登录通道的收尾与「下次怎么回来」。
 *
 * 三条通道的长期登录能力天生不同，这里把差别讲清楚，也把能做的都做了：
 *
 * - 账号密码：本机留一份加密凭据，会话过期时**静默**换新会话（{@link AutoLogin}），用户无感；
 * - 手机号：短信码是一次性的，机器没法替人再签一次名，所以只能记住号码——
 *   会话过期后自动切到手机号页签、预填号码、自动发一条新码，用户只需填 6 位数字；
 * - 微信扫码：扫码必须本人在微信里点确认，连号码都没有可记的，
 *   所以过期后直接把二维码摆出来，扫一下就回到登录态。
 *
 * 三条通道共享同一个后台续期闹钟（{@link KeepAlive}），只要别长期不用，会话就一直滑下去；
 * 想连「长期不用」也不掉，只有绑定一次学号密码这一条路（{@link #resumeMode} 里的 auto）。
 */
public final class Session {

    public static final String PWD = "pwd";
    public static final String SMS = "sms";
    public static final String QR = "qr";

    /** 失效后的处置方式 */
    public static final String RESUME_AUTO = "auto";
    public static final String RESUME_SMS = "sms";
    public static final String RESUME_QR = "qr";
    public static final String RESUME_NONE = "none";

    private static final String KEY_CHANNEL = "login_channel";
    private static final String KEY_TEL = "login_tel";
    /** 学校要求“微信扫码+人脸实名验证”后才能登录，静默重登过不去，别再每 15 分钟白试 */
    private static final String KEY_AUTO_FACE = "auto_login_face_required";

    private Session() {
    }

    /**
     * 登录成功统一收尾：记通道、记手机号、装续期闹钟，并把登录时刻落库。
     *
     * 以前只有账号密码这条路做了这些事，手机号和扫码登录后既没记通道也没装闹钟，
     * 于是「保持登录」对它们形同虚设。
     */
    public static void onLoggedIn(Context ctx, String channel, String tel) {
        Store.putLong("login_at", System.currentTimeMillis());
        if (channel != null && !channel.isEmpty()) {
            Store.put(KEY_CHANNEL, channel);
        }
        if (tel != null && !tel.isEmpty() && Credential.enabled()) {
            // 号码本身不算机密（学号也是明文存的），真正要加密的是密码
            Store.put(KEY_TEL, tel);
            Store.put("last_phone", tel);
        }
        KeepAlive.schedule(ctx);
    }

    public static String channel() {
        return Store.get(KEY_CHANNEL, "");
    }

    public static String phone() {
        return Store.get(KEY_TEL, "");
    }

    public static boolean hasPhone() {
        String t = phone();
        return t.matches("^1\\d{10}$");
    }

    public static String channelName() {
        return channelName(channel());
    }

    public static String channelName(String channel) {
        if (PWD.equals(channel)) {
            return "账号密码";
        }
        if (SMS.equals(channel)) {
            return "手机号动态码";
        }
        if (QR.equals(channel)) {
            return "微信扫码";
        }
        return "";
    }

    /** 138****5678：登录页要说「发给谁了」，又不能把号码摊在屏幕上 */
    public static String maskPhone(String tel) {
        if (tel == null || tel.length() != 11) {
            return "";
        }
        return tel.substring(0, 3) + "****" + tel.substring(7);
    }

    /**
     * 会话彻底失效后怎么把用户带回来。
     *
     * 判断顺序就是「省事程度」：能静默就静默，其次少填一个码，最后才让用户从头来。
     * 抽成纯函数是为了能直接测——这段逻辑出错的表现是「登录页停在错误的页签」，
     * 在真机上反倒不容易一眼看出来。
     */
    public static String resumeMode(String channel, boolean hasPassword, boolean hasPhone) {
        if (hasPassword) {
            return RESUME_AUTO;
        }
        if (SMS.equals(channel) && hasPhone) {
            return RESUME_SMS;
        }
        if (QR.equals(channel)) {
            return RESUME_QR;
        }
        return RESUME_NONE;
    }

    public static boolean autoLoginNeedsFace() {
        return Store.getBool(KEY_AUTO_FACE, false);
    }

    public static void markAutoLoginNeedsFace() {
        Store.putBool(KEY_AUTO_FACE, true);
    }

    public static void clearAutoLoginNeedsFace() {
        Store.remove(KEY_AUTO_FACE);
    }

    /** 本机当前该走哪条：开关关掉就一律不替用户做主 */
    public static String resumeMode() {
        if (!Credential.enabled()) {
            return RESUME_NONE;
        }
        boolean pwd = Credential.has() && !autoLoginNeedsFace();
        String mode = resumeMode(channel(), pwd, hasPhone());
        if (autoLoginNeedsFace() && RESUME_AUTO.equals(mode)) {
            // 密码自动重登会被学校的人脸验证拦住，退回扫码页——公众号已绑定时扫码只需点确认
            return RESUME_QR;
        }
        return mode;
    }

    /** 主动退出登录：这些都该跟着一起消失，否则「退出」只是把首页的标志摘掉 */
    public static void forget() {
        Store.remove(KEY_CHANNEL, KEY_TEL);
    }
}
