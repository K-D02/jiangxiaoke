package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 平台身份码入口表的回归测试。
 * 这些地址是手工核对过的真实页面，改动时必须让测试提醒你。
 */
public class PickupTest {

    @Test
    public void everyPlatformExceptOtherHasAnEntry() {
        for (String[] p : Identity.PLATFORMS) {
            String code = p[0];
            if ("other".equals(code)) {
                continue;
            }
            assertNotNull("平台 " + code + " 缺少取件入口", Pickup.of(code));
        }
    }

    @Test
    public void allUrlsAreHttpsAndLookupTable() {
        for (Pickup.Entry e : Pickup.ENTRIES) {
            assertTrue(e.label + " 的地址必须是 https", e.url.startsWith("https://"));
            assertFalse(e.label + " 的地址不能为空", e.url.trim().isEmpty());
            assertEquals(e, Pickup.of(e.platform));
            assertEquals(e.label, Pickup.of(e.platform).label);
        }
    }

    @Test
    public void directEntriesAreTheThreeVerifiedOnes() {
        List<String> got = new ArrayList<>();
        for (Pickup.Entry e : Pickup.direct()) {
            got.add(e.platform);
            assertTrue(e.platform + " 标注为直达就必须有平台 App 包名", 
                    e.pkg != null && !e.pkg.isEmpty());
        }
        assertEquals(3, got.size());
        assertEquals("taobao", got.get(0));
        assertEquals("cainiao", got.get(1));
        assertEquals("pdd", got.get(2));
    }

    @Test
    public void taobaoEntryTargetsIdentityCodePage() {
        Pickup.Entry e = Pickup.of("taobao");
        assertNotNull(e);
        assertTrue(e.direct);
        assertTrue("应落在淘宝末端取件的身份码页",
                e.url.contains("pages-fast.m.taobao.com"));
        assertTrue("路径需包含 m-end-identity-code",
                e.url.contains("m-end-identity-code"));
        assertEquals("com.taobao.taobao", e.pkg);
        assertTrue("淘宝 scheme 需带 h5Url 占位",
                e.scheme.contains("h5Url=%s"));
    }

    @Test
    public void cainiaoEntryTargetsMyIdentityCodeAuthPage() {
        Pickup.Entry e = Pickup.of("cainiao");
        assertNotNull(e);
        assertTrue(e.direct);
        assertTrue(e.url.startsWith("https://market.m.taobao.com/app/cn-yz/"));
        assertTrue("需带 bizEntry 参数，否则拿不到出库码",
                e.url.contains("bizEntry=ALIPAY_GUOGUO"));
    }

    @Test
    public void pinduoduoEntryTargetsPackagePageAndKeepsScheme() {
        Pickup.Entry e = Pickup.of("pdd");
        assertNotNull(e);
        assertTrue(e.direct);
        assertEquals("https://mdkd.pinduoduo.com/weixin/package", e.url);
        assertEquals("com.xunmeng.pinduoduo", e.pkg);
        assertTrue(e.scheme.startsWith("pinduoduo://com.xunmeng.pinduoduo/"));
        assertTrue(e.scheme.contains("url=%s"));
    }

    @Test
    public void appSchemeAlwaysHasUrlPlaceholderAndPackage() {
        for (Pickup.Entry e : Pickup.ENTRIES) {
            if (e.scheme == null) {
                continue;
            }
            assertTrue(e.label + " 的 scheme 必须留一个 %s 放地址",
                    e.scheme.contains("%s"));
            assertTrue(e.label + " 有 scheme 就必须有包名，否则 setPackage 无从判断",
                    e.pkg != null && !e.pkg.isEmpty());
        }
    }

    @Test
    public void appNameIsKnownForEveryDirectEntry() {
        for (Pickup.Entry e : Pickup.direct()) {
            String name = Pickup.appName(e.pkg);
            assertFalse(e.platform + " 的 App 名不应落到兜底文案",
                    "平台 App".equals(name));
        }
        assertEquals("淘宝", Pickup.appName("com.taobao.taobao"));
        assertEquals("拼多多", Pickup.appName("com.xunmeng.pinduoduo"));
        assertEquals("京东", Pickup.appName("com.jingdong.app.mall"));
        assertEquals("抖音", Pickup.appName("com.ss.android.ugc.aweme"));
        assertEquals("平台 App", Pickup.appName(null));
    }

    @Test
    public void unknownPlatformReturnsNull() {
        assertNull(Pickup.of(null));
        assertNull(Pickup.of(""));
        assertNull(Pickup.of("other"));
        assertNull(Pickup.of("meituan"));
    }

    @Test
    public void uninstalledPackageIsReportedAsAbsent() {
        // 纯 JVM 下没有 PackageManager，传空包名必须安全返回 false
        assertFalse(Pickup.installed(null, "com.taobao.taobao"));
        assertFalse(Pickup.installed(null, null));
    }
}
