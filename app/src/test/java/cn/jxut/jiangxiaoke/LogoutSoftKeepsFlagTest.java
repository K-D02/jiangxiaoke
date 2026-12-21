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
}
