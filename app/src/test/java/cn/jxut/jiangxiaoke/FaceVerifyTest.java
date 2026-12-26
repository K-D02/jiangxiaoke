package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

/**
 * 学校 2026-07 统一身份认证新规：账号密码 / 手机号登录提交后会弹“微信扫码+人脸实名验证”。
 *
 * 这条规则让旧的“绑定学号密码 → 过期时 OCR 静默重登”整条路失效。这里钉住四件事：
 * 1. 认得学校的人脸核验页，但不把普通登录页/密码错误页误判；
 * 2. 撞到人脸要求后不再让 AutoLogin 每个保活周期白跑 OCR；
 * 3. 失效后回退到不需要每次刷脸的「微信扫码」页签；
 * 4. 解锁广播要能触发一次补续期。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class FaceVerifyTest {

    private Context app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        Store.init(app);
        Store.remove("cred_pwd", "cred_sid", "cred_fails", "keep_login",
                "login_channel", "login_tel", "auto_login_face_required", "logged_in");
        Store.putBool("keep_login", true);
    }

    @Test
    public void facePageTextIsRecognised() {
        assertTrue(Jxut.needsFaceVerify("https://jxut.educationgroup.cn/sso/face",
                "<div>请使用微信扫一扫完成人脸实名验证</div>"));
        assertTrue(Jxut.needsFaceVerify("", "实名认证"));
        assertTrue(Jxut.needsFaceVerify("https://jxut.educationgroup.cn/sso/other",
                "<p>打开微信扫一扫</p>"));
        // 普通登录页里本来就有“微信扫一扫/扫码登录”字样，不能误判
        assertFalse(Jxut.needsFaceVerify("https://jxut.educationgroup.cn/sso/auth",
                "扫码登录 打开微信扫一扫，扫描二维码快速授权登录"));
        // 验证码/密码错误页不是人脸页
        assertFalse(Jxut.needsFaceVerify("https://jxut.educationgroup.cn/sso/auth",
                "<div id=\"errorBanner\">学号或密码错误</div>"));
    }

    @Test
    public void faceRequirementStopsAutoLoginAndFallsBackToQr() {
        Store.put("cred_pwd", "fake-cipher");
        Store.put("login_channel", Session.QR);
        assertTrue("有凭据时先允许自动重登", AutoLogin.allowed());
        assertEquals(Session.RESUME_AUTO, Session.resumeMode());

        Session.markAutoLoginNeedsFace();
        assertTrue(Session.autoLoginNeedsFace());
        assertFalse("人脸要求下不能让保活闹钟隔 15 分钟白试一次 OCR", AutoLogin.allowed());
        assertEquals("密码自动重登被拦时改走扫码页", Session.RESUME_QR, Session.resumeMode());

        Session.clearAutoLoginNeedsFace();
        assertTrue(AutoLogin.allowed());
        assertEquals(Session.RESUME_AUTO, Session.resumeMode());
    }

    @Test
    public void faceFailureIsTransient() {
        assertTrue(AutoLogin.isTransient("学校已启用微信扫码+人脸实名验证，无法自动登录，请用「微信扫码」登录"));
        assertFalse(AutoLogin.isTransient("学号或密码错误"));
    }

    @Test
    public void unlockBroadcastCanRenewSession() {
        List<ResolveInfo> rs = app.getPackageManager()
                .queryBroadcastReceivers(new Intent(Intent.ACTION_USER_PRESENT), 0);
        assertFalse("解锁广播要能唤醒 KeepAliveReceiver 补一次续期", rs.isEmpty());
    }

    @Test
    public void loginDefaultsToQrTab() {
        AppCompatActivity login = Robolectric.buildActivity(LoginActivity.class).setup().get();
        assertEquals("登录页默认停在最省事的「微信扫码」页签",
                View.VISIBLE, login.findViewById(R.id.panelQr).getVisibility());
        assertEquals(View.GONE, login.findViewById(R.id.panelAccount).getVisibility());
    }
}
