package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Cookie 按域名隔离的回归测试。
 *
 * 门户和正方都有 JSESSIONID 这类同名 Cookie，混在一个表里会互相覆盖——
 * 上一版就是这么把正方课表页打成「请先登录」的。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CookiesScopeTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Cookies.clear();
    }

    /** 门户的 Cookie 不能漏到正方去，反之亦然 */
    @Test
    public void hostsAreIsolated() {
        Cookies.putFor("jxut.educationgroup.cn", "Auth-Token", "portal");
        Cookies.putFor("jw.educationgroup.cn", "JSESSIONID", "zf");

        assertTrue(Cookies.allFor("jw.educationgroup.cn").keySet().stream()
                .noneMatch(k -> k.equals("Auth-Token")));
        assertEquals("zf", Cookies.getFor("jw.educationgroup.cn", "JSESSIONID"));
        // 同名 Cookie 两边各存各的，互不覆盖
        Cookies.putFor("jw.educationgroup.cn", "sid", "3");
        assertEquals("3", Cookies.getFor("jw.educationgroup.cn", "sid"));
        assertTrue(!Cookies.getFor("jxut.educationgroup.cn", "sid").equals("3"));
    }

    /** 传整条 URL 也要能取到对应域名的 Cookie（WebView 注入那里就这么传） */
    @Test
    public void acceptsFullUrl() {
        Cookies.putFor("jw.educationgroup.cn", "JSESSIONID", "zf");
        assertEquals("zf", Cookies.getFor(
                "https://jw.educationgroup.cn/jxkjxy_jsxsd/xskb/xskb_list.do", "JSESSIONID"));
        assertEquals("zf", Cookies.allFor(
                "https://jw.educationgroup.cn/jxkjxy_jsxsd/xskb/xskb_list.do").get("JSESSIONID"));
    }

    @Test
    public void primaryHostIsRecognized() {
        assertTrue(Cookies.isPrimaryHost("jxut.educationgroup.cn"));
        assertTrue(!Cookies.isPrimaryHost("jw.educationgroup.cn"));
        assertTrue(!Cookies.isPrimaryHost(""));
    }

    /**
     * 请假域（泛微 eteams）必须和门户分开存。
     *
     * 以前 isPrimaryHost 只排除 jw，jk 被当成门户主站，eteams 的 19 个 Cookie
     * 写进全局表、把门户同名 JSESSIONID 覆盖掉。表现就是「点过请假，再点门户
     * 里的其它链接就开始掉登录」。这条必须锁死。
     */
    @Test
    public void leaveHostIsNotPrimary() {
        assertTrue(!Cookies.isPrimaryHost("jk.educationgroup.cn"));

        // eteams 的 token 不能进全局表（也就是门户那一份）
        Cookies.putFor("jk.educationgroup.cn", "access_token", "eteams");
        Cookies.putFor("jk.educationgroup.cn", "ETEAMSID", "e1");
        assertTrue("eteams 的 token 绝不能出现在门户 Cookie 里",
                !Cookies.all().containsKey("access_token"));
        assertTrue(!Cookies.all().containsKey("ETEAMSID"));

        // 反面：门户的身份 Cookie 也不能漏到请假域去
        Cookies.putFor("jxut.educationgroup.cn", "sid", "portal");
        assertTrue(!Cookies.allFor("jk.educationgroup.cn").containsKey("sid"));
        assertEquals("eteams", Cookies.getFor("jk.educationgroup.cn", "access_token"));
    }

    /** 历史污染清理：全局表里混进的 eteams Cookie 要能被识别并摘掉 */
    @Test
    public void pollutedGlobalIsCleanedOnUpgrade() {
        java.util.Map<String, String> global = new java.util.LinkedHashMap<>();
        global.put("access_token", "eteams");
        global.put("ETEAMSID", "e1");
        global.put("token", "eteams-token");
        global.put("JSESSIONID", "maybe-eteams");
        global.put("sid", "portal");
        global.put("Auth-Token", "jwt");
        global.put("auth_code", "code");

        assertTrue("识别到 eteams 痕迹必须报告改动", Cookies.cleanPolluted(global));

        assertTrue(!global.containsKey("access_token"));
        assertTrue(!global.containsKey("ETEAMSID"));
        assertTrue(!global.containsKey("token"));
        assertTrue("同名 JSESSIONID 分不清归属，删掉让 prepare 重建", !global.containsKey("JSESSIONID"));
        // 门户自己的三枚身份 Cookie 一个都不能动，否则等于把用户踢下线
        assertEquals("portal", global.get("sid"));
        assertEquals("jwt", global.get("Auth-Token"));
        assertEquals("code", global.get("auth_code"));
    }

    /** 干净的全局表不能被误伤 */
    @Test
    public void cleanGlobalIsLeftAlone() {
        java.util.Map<String, String> global = new java.util.LinkedHashMap<>();
        global.put("sid", "portal");
        global.put("Auth-Token", "jwt");
        assertTrue(!Cookies.cleanPolluted(global));
        assertEquals("portal", global.get("sid"));
        assertEquals("jwt", global.get("Auth-Token"));
    }

    /** 退出登录要把两边的 Cookie 都清掉，不能留一半 */
    @Test
    public void clearRemovesEverything() {
        Cookies.putFor("jxut.educationgroup.cn", "Auth-Token", "portal");
        Cookies.putFor("jw.educationgroup.cn", "JSESSIONID", "zf");
        Cookies.clear();
        assertTrue(Cookies.isEmpty());
        assertEquals("", Cookies.getFor("jw.educationgroup.cn", "JSESSIONID"));
    }

    /**
     * 父域回写的污染必须被拦住。
     *
     * jk 下发的 Cookie 带 Domain=.educationgroup.cn，WebView 里按 jxut 也能读到，
     * 实测日志里门户表就被塞进了 oaaddress / csrfToken / ETEAMSID 这些。
     * putFor 现在按名字归属过滤，不管调用方传的是哪个域。
     */
    @Test
    public void eteamsNamesRejectedEvenWhenTargetIsPortal() {
        Cookies.putFor("jxut.educationgroup.cn", "oaaddress", "https%3A%2F%2Fjk...");
        Cookies.putFor("jxut.educationgroup.cn", "csrfToken", "8fe4cebb");
        Cookies.putFor("jxut.educationgroup.cn", "serviceUrl", "https...");
        Cookies.putFor("jxut.educationgroup.cn", "auth_type", "oauth2");

        assertTrue(Cookies.all().isEmpty());
        // jk 自己的域不受这条规则影响，该收的照收
        Cookies.putFor("jk.educationgroup.cn", "csrfToken", "8fe4cebb");
        assertEquals("8fe4cebb", Cookies.getFor("jk.educationgroup.cn", "csrfToken"));
    }

    /** 门户自己的 Cookie（含同名 JSESSIONID）不能被过滤规则误伤 */
    @Test
    public void portalOwnCookiesStillAccepted() {
        Cookies.putFor("jxut.educationgroup.cn", "sid", "3");
        Cookies.putFor("jxut.educationgroup.cn", "Auth-Token", "jwt");
        Cookies.putFor("jxut.educationgroup.cn", "auth_code", "c0de");
        Cookies.putFor("jxut.educationgroup.cn", "JSESSIONID", "portal-js");

        assertEquals("3", Cookies.all().get("sid"));
        assertEquals("jwt", Cookies.all().get("Auth-Token"));
        assertEquals("c0de", Cookies.all().get("auth_code"));
        assertEquals("portal-js", Cookies.all().get("JSESSIONID"));
    }

    /** 归属判断是纯函数，直接锁行为 */
    @Test
    public void foreignRuleIsNameBased() {
        assertTrue(Cookies.isForeignForHost("jxut.educationgroup.cn", "ETEAMSID"));
        assertTrue(Cookies.isForeignForHost("jw.educationgroup.cn", "access_token"));
        assertTrue(!Cookies.isForeignForHost("jk.educationgroup.cn", "ETEAMSID"));
        assertTrue(!Cookies.isForeignForHost("jxut.educationgroup.cn", "sid"));
        assertTrue(!Cookies.isForeignForHost("jxut.educationgroup.cn", "JSESSIONID"));
        assertTrue(!Cookies.isForeignForHost(null, "sid"));
    }
}
