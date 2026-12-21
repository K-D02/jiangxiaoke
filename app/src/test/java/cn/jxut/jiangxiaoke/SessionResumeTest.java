package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * 三条登录通道「失效后怎么办」的判定。
 *
 * 这段逻辑最容易出的错不是崩溃，而是「登录页停在错误的页签」——
 * 在真机上要等会话真的过期才看得见，所以把它抽成纯函数直接测。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SessionResumeTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Session.forget();
        Credential.setEnabled(true);
    }

    @Test
    public void passwordCredentialAlwaysWins() {
        assertEquals(Session.RESUME_AUTO, Session.resumeMode(Session.PWD, true, false));
        // 存着密码时，即使上次是扫码登录，也直接静默重登，不给用户看登录页
        assertEquals(Session.RESUME_AUTO, Session.resumeMode(Session.QR, true, false));
    }

    @Test
    public void smsChannelNeedsARememberedPhone() {
        assertEquals(Session.RESUME_SMS, Session.resumeMode(Session.SMS, false, true));
        assertEquals(Session.RESUME_NONE, Session.resumeMode(Session.SMS, false, false));
    }

    @Test
    public void qrChannelCanShowItsCodeAgain() {
        assertEquals(Session.RESUME_QR, Session.resumeMode(Session.QR, false, false));
        // 扫码没有号码可记，这是它和手机号通道的关键差别
        assertEquals(Session.RESUME_QR, Session.resumeMode(Session.QR, false, true));
    }

    @Test
    public void unknownChannelFallsBackToPlainLogin() {
        assertEquals(Session.RESUME_NONE, Session.resumeMode("", false, true));
        assertEquals(Session.RESUME_NONE, Session.resumeMode(null, false, false));
    }

    @Test
    public void channelAndPhoneSurviveRelogin() {
        Session.onLoggedIn(RuntimeEnvironment.getApplication(), Session.SMS, "13812345678");
        assertEquals(Session.SMS, Session.channel());
        assertEquals("手机号动态码", Session.channelName());
        assertEquals("138****5678", Session.maskPhone(Session.phone()));
        assertTrue(Session.hasPhone());
        assertTrue(Store.getLong("login_at", 0) > 0);
    }

    @Test
    public void logoutForgetsChannelAndPhone() {
        Session.onLoggedIn(RuntimeEnvironment.getApplication(), Session.SMS, "13812345678");
        Session.forget();
        assertEquals("", Session.channel());
        assertFalse(Session.hasPhone());
        assertEquals(Session.RESUME_NONE, Session.resumeMode());
    }

    @Test
    public void switchingKeepLoginOffStopsResuming() {
        Session.onLoggedIn(RuntimeEnvironment.getApplication(), Session.SMS, "13812345678");
        Credential.setEnabled(false);
        assertEquals(Session.RESUME_NONE, Session.resumeMode());
    }

    @Test
    public void maskPhoneLeavesShortNumbersAlone() {
        assertEquals("", Session.maskPhone("123"));
        assertEquals("", Session.maskPhone(null));
    }
}
