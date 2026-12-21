package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * 真实网络联调测试（需要外网）：
 * 验证「打开校园应用 → 302 跳转到统一认证 → 抓取验证码」这条链路在设备上能跑通。
 * 这一步通过即说明接入层（Cookie 会话 / 302 跟随 / 验证码图片）实现正确，
 * 剩下的只有账号密码与验证码本身。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NetworkSmokeTest {

    @Test
    public void ssoSessionAndCaptchaAreReachable() throws Exception {
        Store.init(RuntimeEnvironment.getApplication());

        Jxut.prepare();
        assertTrue("建立会话后应拿到 JSESSIONID 等 Cookie", !Cookies.isEmpty());

        byte[] img = Jxut.captcha();
        assertNotNull(img);
        assertTrue("验证码图片应大于 100 字节，实际=" + img.length, img.length > 100);

        boolean jpeg = (img[0] & 0xFF) == 0xFF && (img[1] & 0xFF) == 0xD8;
        boolean png = (img[0] & 0xFF) == 0x89 && img[1] == 'P';
        assertTrue("验证码应为 JPEG 或 PNG 图片", jpeg || png);
    }

    @Test
    public void expressQueryIsReachable() throws Exception {
        Store.init(RuntimeEnvironment.getApplication());
        // 用一个格式合法但大概率查无结果的单号，验证接口连通性与解析容错
        Express.Result r = Express.query("75312345678901", "zhongtong");
        assertNotNull(r);
        // 接口可用即可：无论有无轨迹都应返回结构化结果而不是抛异常
        assertTrue(r.ok || r.message != null);
    }
}
