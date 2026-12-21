package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * WebView 注入策略的纯函数部分。
 *
 * 「有的链接掉登录、有的不掉」这类问题很难在真机上一眼看出原因，
 * 但它的判定逻辑就两句话：哪些算身份 Cookie、Cookie 头里已有哪些名字。
 * 抽出来直接测，比事后翻 logcat 快得多。
 */
public class WebInjectRuleTest {

    @Test
    public void authCookiesAreRecognized() {
        assertTrue(WebActivity.isAuthCookie("sid"));
        assertTrue(WebActivity.isAuthCookie("Auth-Token"));
        assertTrue(WebActivity.isAuthCookie("auth_code"));
        // 网关/环境类 Cookie 不该被当成身份，否则每次都会覆盖网页里的新值
        assertFalse(WebActivity.isAuthCookie("HWWAFSESID"));
        assertFalse(WebActivity.isAuthCookie("JSESSIONID"));
        assertFalse(WebActivity.isAuthCookie(""));
        assertFalse(WebActivity.isAuthCookie(null));
    }

    @Test
    public void cookieHeaderIsParsedByName() {
        java.util.Set<String> names =
                WebActivity.cookieNames("sid=abc; Auth-Token=xyz; bad; =empty");
        assertEquals(2, names.size());
        assertTrue(names.contains("sid"));
        assertTrue(names.contains("Auth-Token"));
        assertFalse(names.contains("bad"));
    }

    @Test
    public void emptyHeaderMeansNothingPresent() {
        assertTrue(WebActivity.cookieNames(null).isEmpty());
        assertTrue(WebActivity.cookieNames("").isEmpty());
    }

    /**
     * 覆盖规则：会话处于 stale 时，原生那几枚身份 Cookie 可能已经过期/被轮换，
     * 再强行覆盖 WebView 里还能用的新值，就等于「刚在网页里登好，下一条链接又要登录」。
     * 这时只补缺失、不覆盖；正常登录态下才以 App 为准强制覆盖。
     */
    @Test
    public void authCookiesAreForcedOnlyWhenSessionFresh() {
        assertTrue(WebActivity.forceAuthCookies(true, false, "sid"));
        assertTrue(WebActivity.forceAuthCookies(true, false, "Auth-Token"));
        assertFalse("stale 时不能覆盖网页里的新令牌", WebActivity.forceAuthCookies(true, true, "sid"));
        assertFalse("stale 时不能覆盖网页里的新令牌",
                WebActivity.forceAuthCookies(true, true, "auth_code"));
        assertFalse("非门户域的 Cookie 一律不覆盖", WebActivity.forceAuthCookies(false, false, "sid"));
        assertFalse("非身份 Cookie 不强制覆盖", WebActivity.forceAuthCookies(true, false, "JSESSIONID"));
    }

    /**
     * 是否需要再核实一次会话。写反的后果非常隐蔽：
     * 标志长期为真（v2.8.2 起软失效不再摘），却因此永远不核实，
     * 于是「网页明明登着、App 说没登录」的认领逻辑再也不跑。
     */
    @Test
    public void sessionCheckIsNeededUnlessFreshAndLoggedIn() {
        assertTrue("从没登录过 → 要核实", Jxut.needsSessionCheck(false, false));
        assertTrue("登录过但探测失败过 → 要核实", Jxut.needsSessionCheck(true, true));
        assertTrue("没登录且 stale → 更要核实", Jxut.needsSessionCheck(false, true));
        assertFalse("已登录且没 stale → 不必每次核实", Jxut.needsSessionCheck(true, false));
    }
}
