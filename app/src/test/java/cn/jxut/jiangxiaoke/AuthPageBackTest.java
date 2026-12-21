package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 网页层返回逻辑的回归：掉登录落到统一认证页时必须能退出去。
 *
 * 请假系统被踢回登录页后，那个页面自己会做 appid/redirect 重定向，
 * WebView 的 history 一直涨、canGoBack 永远为真。旧逻辑无条件 goBack()，
 * 用户按十几次返回都出不去，只能杀应用。
 */
public class AuthPageBackTest {

    @Test
    public void ssoAuthPageIsRecognized() {
        assertTrue(WebActivity.isAuthPage("https://jxut.educationgroup.cn/sso/auth"));
        assertTrue(WebActivity.isAuthPage(
                "https://jxut.educationgroup.cn/sso/auth?redirect=/api/x&client_id=A9901"));
    }

    @Test
    public void leavePassportLoginIsRecognized() {
        assertTrue(WebActivity.isAuthPage(
                "https://jk.educationgroup.cn/passport/login?redirect=%2Fmobile"));
        assertTrue(WebActivity.isAuthPage("https://jk.educationgroup.cn/login.jsp"));
    }

    /** 正常的业务页不能被误判，否则用户按返回会直接退出整个网页 */
    @Test
    public void businessPagesAreNotAuthPages() {
        assertFalse(WebActivity.isAuthPage(LeaveApi.TODO));
        assertFalse(WebActivity.isAuthPage("https://jk.educationgroup.cn/mobile/"));
        // 换票回调带 code，是登录成功路上的中转，不属于登录页
        assertFalse(WebActivity.isAuthPage(
                "https://jk.educationgroup.cn/papi/iaauthclient/oauth/login?tk=x&code=y&state=1"));
        assertFalse(WebActivity.isAuthPage(null));
        assertFalse(WebActivity.isAuthPage(""));
    }
}
