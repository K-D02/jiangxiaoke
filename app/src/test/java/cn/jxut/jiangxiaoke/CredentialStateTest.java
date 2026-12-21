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
 * 「保持登录」的保险丝。
 *
 * 会话过期后自动重登很好用，但如果密码被改了而本机还存着旧的，
 * 一直自动重试会把学校账号试锁——这里验证连续失败到上限就停手。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CredentialStateTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Store.remove("cred_sid", "cred_pwd", "cred_fails", "keep_login");
        Store.putBool("keep_login", true);
    }

    @Test
    public void keepLoginIsOnByDefault() {
        assertTrue(Credential.enabled());
        // 没存过密码时，不能因为「开关开着」就以为能自动登录
        assertFalse(Credential.has());
        assertFalse(Credential.autoLoginAllowed());
    }

    @Test
    public void storedCredentialAllowsAutoLogin() {
        Store.put("cred_pwd", "fake-cipher");
        assertTrue(Credential.has());
        assertTrue(Credential.autoLoginAllowed());
    }

    @Test
    public void fuseBlowsAfterThreeFailures() {
        Store.put("cred_pwd", "fake-cipher");
        assertEquals(0, Credential.failCount());
        Credential.noteFailure();
        Credential.noteFailure();
        assertTrue(Credential.autoLoginAllowed());
        Credential.noteFailure();
        assertFalse("连续失败 3 次后必须停手，否则会试锁账号", Credential.autoLoginAllowed());
        // 继续加也不会越界到负数或溢出
        Credential.noteFailure();
        assertEquals(4, Credential.failCount());
    }

    @Test
    public void successResetsTheFuse() {
        Store.put("cred_pwd", "fake-cipher");
        Credential.noteFailure();
        Credential.noteFailure();
        Credential.noteFailure();
        assertFalse(Credential.autoLoginAllowed());
        Credential.resetFailures();
        assertTrue(Credential.autoLoginAllowed());
    }

    @Test
    public void turningItOffWipesTheStoredSecret() {
        Store.put("cred_pwd", "fake-cipher");
        Credential.setEnabled(false);
        assertFalse(Credential.enabled());
        assertFalse("关掉开关必须把已存的密码删掉", Credential.has());
        assertEquals("", Store.get("cred_pwd", ""));
    }

    @Test
    public void clearingKeepsTheSwitchPosition() {
        Store.put("cred_pwd", "fake-cipher");
        Credential.clear();
        assertFalse(Credential.has());
        // 清凭据不等于关功能：用户下次登录仍然会自动续期
        assertTrue(Credential.enabled());
    }
}
