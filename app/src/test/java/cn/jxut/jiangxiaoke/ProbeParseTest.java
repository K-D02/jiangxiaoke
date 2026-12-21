package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 会话探测器的页面判定。
 *
 *  regressions：/app/1 变 404 以后，探测必须改看 /sso/auth 的内容，
 *  且「拿不到明确结论」绝不能当成掉登录——那正是首页乱跳「会话已过期」的来源。
 */
public class ProbeParseTest {

    private static Jxut.Probe classify(int code, String body, String localSid) {
        Jxut.Probe p = new Jxut.Probe();
        p.code = code;
        Jxut.classify(p, body, localSid);
        return p;
    }

    @Test
    public void successPageMeansLoggedIn() {
        Jxut.Probe p = classify(200,
                "<html><body>登录成功<br>林小北，欢迎登录</body></html>", "202600010001");
        assertTrue(p.ok);
        assertTrue(p.known);
        assertEquals("林小北", p.name);
        assertEquals("202600010001", p.sid);
    }

    @Test
    public void oldStyleSuccessPageSuppliesSid() {
        Jxut.Probe p = classify(200,
                "<html><body>欢迎 林小北(202600010001) 回来</body></html>", "");
        assertTrue(p.ok);
        assertEquals("林小北", p.name);
        assertEquals("202600010001", p.sid);
    }

    @Test
    public void loginFormMeansLoggedOut() {
        Jxut.Probe p = classify(200,
                "<html><body><form id='fm1'><input name='loginType'>请输入验证码</form></body></html>",
                "202600010001");
        assertFalse("登录表单必须判成未登录", p.ok);
        assertTrue("这是明确结论", p.known);
    }

    @Test
    public void errorPageIsKnownLoggedOut() {
        Jxut.Probe p = classify(404, "<html>HTTP状态 404 - 未找到</html>", "202600010001");
        assertFalse(p.ok);
        assertTrue(p.known);
        assertFalse("404 不是登录表单，不能拿来否决一次刚成功的登录", p.form);
    }

    /**
     * form 标记专门给「手动登录后核验」用：只有真的又看到登录表单才算失败。
     * 404 / 中转页 / 空白页都不该把用户刚登录成功的状态否掉。
     */
    @Test
    public void onlyRealLoginFormRaisesFormFlag() {
        assertTrue(classify(200, "<form id='fm1'></form>", "202600010001").form);
        assertTrue(classify(200, "var formMode='account'", "202600010001").form);
        assertFalse(classify(200, "<div>林小北，欢迎登录</div>", "202600010001").form);
        assertFalse(classify(200, "redirecting...", "202600010001").form);
        assertFalse(classify(0, "", "202600010001").form);
    }

    @Test
    public void oauthRelayPageIsInconclusiveNotLoggedOut() {
        // 401 字节的 OAuth 中转壳：既没有成功文案也没有表单，不能据此摘登录标志
        Jxut.Probe p = classify(200, "<html><body>redirecting...</body></html>", "202600010001");
        assertFalse(p.ok);
        assertFalse("中转页不该被当成明确掉登录", p.known);
    }

    @Test
    public void emptyBodyFromNetworkGlitchIsInconclusive() {
        Jxut.Probe p = classify(0, "", "202600010001");
        assertFalse(p.ok);
        assertFalse(p.known);
    }

    @Test
    public void successTextInsideLoginFormDoesNotFoolUs() {
        // 登录页脚本里可能有「登录成功后跳转」这类文案，不能只凭四个字认领
        Jxut.Probe p = classify(200,
                "<html><script>提示登录成功后跳转</script><body>林小北，欢迎登录"
                        + "<form id='fm1'></form></body></html>", "202600010001");
        assertFalse(p.ok);
        assertTrue(p.known);
    }

    @Test
    public void loginFormDetectionCoversAllMarkers() {
        assertTrue(Jxut.hasLoginForm("<div id='fm1'></div>"));
        assertTrue(Jxut.hasLoginForm("var formMode = 1"));
        assertTrue(Jxut.hasLoginForm("请输入验证码"));
        assertFalse(Jxut.hasLoginForm("林小北，欢迎登录"));
    }
}
