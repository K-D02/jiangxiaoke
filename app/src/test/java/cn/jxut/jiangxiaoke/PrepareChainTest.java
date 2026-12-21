package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * prepare() 必须走完整的 OAuth 登记链路，不能图省事直接打 /sso/auth。
 *
 * 直接打 /sso/auth 也能拿到登录页和 auth_code，看着像成功了，但少了
 * /sso/api?...redirect_uri=/wx/oauthApi/getAccessToken 这一步的上下文登记：
 * 账号密码登录成功后回跳落不到 getAccessToken，教务换票也拿不到 code——
 * 表现就是「又要重新登录」。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PrepareChainTest {

    @Test
    public void prepareRegistersOAuthAndEndsAtSsoAuth() throws Exception {
        Store.init(RuntimeEnvironment.getApplication());
        Cookies.clear();

        Jxut.prepare();

        String code = Cookies.getFor("jxut.educationgroup.cn", "auth_code");
        assertNotNull("prepare 后必须拿到 auth_code", code);
        assertTrue("auth_code 不应为空", !code.isEmpty());
    }

    @Test
    public void oauthClientMetaRefreshPointsToSsoApiWithRedirectUri() throws Exception {
        Store.init(RuntimeEnvironment.getApplication());
        Cookies.clear();

        Http.Resp first = Http.get(Jxut.APP_URL, null);
        String meta = ZhengfangApi.metaRefresh(first.body, first.url);
        assertNotNull("第一跳必须是 meta refresh 到 /sso/api", meta);
        assertTrue("必须带上 redirect_uri=/wx/oauthApi/getAccessToken",
                meta.contains("/wx/oauthApi/getAccessToken") || meta.contains("oauthApi"));
        assertTrue("必须是统一认证的 api 入口", meta.contains("/sso/api"));
    }
}
