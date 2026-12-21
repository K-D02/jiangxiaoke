package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 请假系统换票链路上的几个纯函数。真正联网那段只能靠实机，这里保证「认得出哪个是
 * 换好票的地址、哪个是登录页」——判断错了就会把用户丢进登录页或者把 code 丢掉。
 */
public class LeaveApiTest {

    @Test
    public void authCallbackNeedsBothPathAndCode() {
        assertTrue(LeaveApi.isAuthCallback(
                "https://jk.educationgroup.cn/papi/iaauthclient/oauth/login"
                        + "?tk=c0c63872769f6c16201fe80a00244431&code=abc123&state=1"));
        // 只有 code 没有回调路径：可能是别的系统的回调，别当成本系统的
        assertFalse(LeaveApi.isAuthCallback("https://jk.educationgroup.cn/other?code=abc"));
        // 只有路径没有 code：票没换到，打开就是登录页
        assertFalse(LeaveApi.isAuthCallback(
                "https://jk.educationgroup.cn/papi/iaauthclient/oauth/login?tk=c0c6"));
        assertFalse(LeaveApi.isAuthCallback(null));
    }

    @Test
    public void ssoAuthPageMeansNeedLogin() {
        assertTrue(LeaveApi.isLoginPage(
                "https://jxut.educationgroup.cn/sso/auth?redirect=%2Fapi%3Fscope%3Dbase"
                        + "%26client_id%3DA9901"));
        assertFalse(LeaveApi.isLoginPage(
                "https://jk.educationgroup.cn/mobile/workflow/index/list/todo"));
        assertFalse(LeaveApi.isLoginPage(null));
    }

    @Test
    public void readsRedirectUrlFromCheckResponse() {
        // 这是 checkIntunifyauthByDomain 的真实返回（脱敏前后结构一致）
        String json = "{\"code\":200,\"msg\":\"接口返回成功\",\"status\":true,\"data\":"
                + "{\"redirectUrl\":\"https://jk.educationgroup.cn/papi/iaauthclient/oauth/login"
                + "?tk=c0c63872769f6c16201fe80a00244431\","
                + "\"relativeUrl\":\"/papi/iaauthclient/oauth/login?tk=c0c63872769f6c16201fe80a00244431\"},"
                + "\"fail\":false}";
        assertEquals("https://jk.educationgroup.cn/papi/iaauthclient/oauth/login"
                        + "?tk=c0c63872769f6c16201fe80a00244431",
                LeaveApi.jsonString(json, "redirectUrl"));
    }

    @Test
    public void missingKeyIsNull() {
        assertNull(LeaveApi.jsonString("{\"a\":1}", "redirectUrl"));
        assertNull(LeaveApi.jsonString(null, "redirectUrl"));
    }

    @Test
    public void escapesUnicodeInJson() {
        // 服务端偶尔把中文转义成 \\uXXXX，不还原就会变成一串字面量
        assertEquals("请假", LeaveApi.jsonString("{\"t\":\"\\u8bf7\\u5047\"}", "t"));
    }

    @Test
    public void fallsBackToFirstAbsoluteUrl() {
        String html = "<html><script>location.href='https://jxut.educationgroup.cn/sso/api?client_id=A9901';"
                + "</script></html>";
        assertEquals("https://jxut.educationgroup.cn/sso/api?client_id=A9901",
                LeaveApi.firstUrl(html));
        assertNull(LeaveApi.firstUrl("<html>nothing</html>"));
        assertNull(LeaveApi.firstUrl(null));
    }
}
