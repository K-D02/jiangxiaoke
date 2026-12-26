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
 * 「划掉后台就掉登录」的回归闸门。
 *
 * 根因链条：探测失败 → logoutSoft() 摘掉 logged_in → KeepAliveReceiver 开头直接 return
 * → 保活闹钟永久停摆 → 用户再也回不到登录态。
 * 所以 logoutSoft() 现在只记 stale，绝不碰登录标志；只有用户主动退出才清。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class LogoutSoftKeepsFlagTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Store.remove("logged_in", "sid", "name", "session_stale_at", "keepalive_at");
    }

    @Test
    public void softLogoutKeepsTheLoginFlag() {
        Jxut.saveSession("20230001", "林小北");
        assertTrue(Jxut.isLoggedIn());

        Jxut.logoutSoft();

        assertTrue("探测失败绝不能摘登录标志，否则保活闹钟会跟着停摆", Jxut.isLoggedIn());
        assertEquals("学号要留着，下次续期还要用", "20230001", Jxut.studentId());
        assertEquals("姓名也要留着，首页探测期间仍显示上次是谁", "林小北", Jxut.name());
    }

    @Test
    public void softLogoutMarksStaleAndClearStaleWipesIt() {
        Jxut.saveSession("20230001", "林小北");
        assertFalse(Jxut.sessionStale());

        Jxut.logoutSoft();
        assertTrue("要留个标记给诊断，但不能动登录标志", Jxut.sessionStale());
        assertTrue(Store.getLong("session_stale_at", 0) > 0);

        Jxut.clearStale();
        assertFalse(Jxut.sessionStale());
        assertTrue(Jxut.isLoggedIn());
    }

    @Test
    public void successfulReloginWipesStale() {
        Jxut.saveSession("20230001", "林小北");
        Jxut.logoutSoft();
        assertTrue(Jxut.sessionStale());

        Jxut.saveSession("20230001", "林小北");
        assertFalse("续期成功后 stale 必须清掉", Jxut.sessionStale());
        assertTrue(Jxut.isLoggedIn());
    }

    @Test
    public void explicitLogoutStillClearsEverything() {
        Jxut.saveSession("20230001", "林小北");
        Jxut.logoutSoft();
        Jxut.logout();

        assertFalse("用户主动退出才真正摘标志", Jxut.isLoggedIn());
        assertFalse(Jxut.sessionStale());
        assertEquals("", Jxut.studentId());
        assertEquals("", Jxut.name());
    }

    @Test
    public void keepAliveCanContinueAfterSoftLogout() {
        // 直接模拟 KeepAliveReceiver 开头的那道门：
        // 软失效后这道门必须还能通过，否则闹钟等于白装
        Jxut.saveSession("20230001", "林小北");
        Jxut.logoutSoft();
        assertTrue("KeepAliveReceiver 不能因为软失效就直接 return", Jxut.isLoggedIn());
    }

    // ==================== 界面不能把「已失效」显示成「已登录」 ====================

    @Test
    public void sessionValidOnlyWhenFresh() {
        assertFalse("没登录过 → 会话不可用", Jxut.sessionValid());
        Jxut.saveSession("20230001", "林小北");
        assertTrue("刚登录/探测通过 → 会话可用", Jxut.sessionValid());
        Jxut.logoutSoft();
        assertFalse("判过期后 sessionValid 必须为 false", Jxut.sessionValid());
        assertTrue("但 logged_in 仍保留给保活链路用", Jxut.isLoggedIn());
        Jxut.clearStale();
        assertTrue("续期成功后恢复可用", Jxut.sessionValid());
    }

    @Test
    public void homeStatusNeverClaimsLoggedInWhenStale() {
        // 真有效才显示「已登录 · 姓名」
        assertEquals("已登录 · 林小北",
                MainActivity.homeStatusLine(true, false, "林小北", Session.RESUME_QR, false, false, true));

        // 扫码过期：不能出现「已登录」，要说清过期与恢复方式
        String qr = MainActivity.homeStatusLine(true, true, "林小北", Session.RESUME_QR, false, false, true);
        assertTrue(qr.startsWith("登录已过期"));
        assertFalse(qr.contains("已登录"));
        assertTrue(qr.contains("扫码"));

        // 密码登录即将自动恢复：显示「正在自动恢复」，而不是「已登录」
        String auto = MainActivity.homeStatusLine(true, true, "林小北", Session.RESUME_AUTO, true, false, true);
        assertEquals("正在自动恢复登录…", auto);
        assertFalse(auto.contains("已登录"));

        // 自动重登被学校人脸拦截 / 短信通道
        assertTrue(MainActivity.homeStatusLine(true, true, "林小北", Session.RESUME_QR, false, true, true)
                .contains("登录已过期"));
        assertTrue(MainActivity.homeStatusLine(true, true, "林小北", Session.RESUME_SMS, false, false, true)
                .contains("验证码"));

        // 彻底没登录
        assertEquals("未登录 · 点此登录",
                MainActivity.homeStatusLine(false, false, "", Session.RESUME_NONE, false, false, false));
        assertTrue(MainActivity.homeStatusLine(false, false, "", Session.RESUME_NONE, false, false, true)
                .contains("同步登录"));
    }

    @Test
    public void profileHeaderShowsExpiredInsteadOfLoggedIn() {
        // 有效：姓名 + 学号
        String[] ok = MainActivity.profileHeader(true, false, "林小北", "20230001", Session.RESUME_QR, false);
        assertEquals("林小北", ok[0]);
        assertEquals("学号 20230001", ok[1]);

        // 过期：标题必须是「登录已过期」，不能再显示姓名当已登录
        String[] expired = MainActivity.profileHeader(true, true, "林小北", "20230001", Session.RESUME_QR, false);
        assertEquals("登录已过期", expired[0]);
        assertFalse(expired[0].contains("已登录"));
        assertTrue("要说明上次是谁", expired[1].contains("林小北"));
        assertTrue("要给出恢复入口", expired[1].contains("微信扫码"));
        assertFalse("副标题不能写成已登录状态", expired[1].contains("已登录"));

        // 短信 / 人脸 / 普通过期
        assertTrue(MainActivity.profileHeader(true, true, "林小北", "", Session.RESUME_SMS, false)[1]
                .contains("验证码"));
        assertTrue(MainActivity.profileHeader(true, true, "林小北", "", Session.RESUME_NONE, true)[1]
                .contains("人脸"));
        assertTrue(MainActivity.profileHeader(true, true, "林小北", "", Session.RESUME_NONE, false)[1]
                .contains("重新登录"));

        // 没登录过
        assertEquals("未登录", MainActivity.profileHeader(false, false, "", "", Session.RESUME_NONE, false)[0]);
    }
}
