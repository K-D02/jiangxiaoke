package cn.jxut.jiangxiaoke;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

/**
 * 平台取件身份码直达。
 *
 * 身份码由各平台的账号实时生成（动态刷新、有时效），第三方应用拿不到码本身，
 * 但可以把你直接送到平台自己的身份码页面：登录态在平台 App 里，码当场就出来。
 * 所以这里存的只是「页面地址」，不碰任何账号信息。
 *
 * 三条已实测能直接落在身份码页的地址（页面标题就是「身份码」「我的身份码」）：
 * 淘宝、菜鸟出库码、拼多多。其余平台没有公开的身份码页，只送到 App 或官网，路径写在 path 里。
 */
public final class Pickup {

    /** 在平台 App 内打开 */
    public static final int R_APP = 1;
    /** 交给浏览器打开 */
    public static final int R_WEB = 2;
    /** 没有可用的打开方式 */
    public static final int R_NONE = 3;

    public static final class Entry {
        /** 与 {@link Identity#PLATFORMS} 的平台编码一致 */
        public final String platform;
        public final String label;
        /** 页面地址，https */
        public final String url;
        /** 平台 App 包名，用于判断是否已安装；未知则留空 */
        public final String pkg;
        /** App 内打开用的 scheme，含一个 %s 占位（放 urlencode 后的 url） */
        public final String scheme;
        /** true 表示地址直接落在身份码页；false 表示只到取件入口 */
        public final boolean direct;
        /** App 内手动路径，界面上直接写出来 */
        public final String path;

        Entry(String platform, String label, String url, String pkg, String scheme,
              boolean direct, String path) {
            this.platform = platform;
            this.label = label;
            this.url = url;
            this.pkg = pkg;
            this.scheme = scheme;
            this.direct = direct;
            this.path = path;
        }
    }

    private static final String TAOBAO_PKG = "com.taobao.taobao";
    private static final String TAOBAO_SCHEME =
            "taobao://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=%s";

    public static final Entry[] ENTRIES = {
            new Entry("taobao", "淘宝身份码",
                    "https://pages-fast.m.taobao.com/wow/z/uniapp/1100410"
                            + "/last-mile-fe/m-end-identity-code/home",
                    TAOBAO_PKG, TAOBAO_SCHEME, true,
                    "淘宝 · 我的淘宝 · 我的快递 · 身份码"),
            new Entry("cainiao", "菜鸟出库码",
                    "https://market.m.taobao.com/app/cn-yz/multi-activity"
                            + "/authCode.html?bizEntry=ALIPAY_GUOGUO",
                    TAOBAO_PKG, TAOBAO_SCHEME, true,
                    "菜鸟 App 取件功能已并入淘宝，用淘宝账号登录即可出码"),
            new Entry("pdd", "拼多多身份码",
                    "https://mdkd.pinduoduo.com/weixin/package",
                    "com.xunmeng.pinduoduo",
                    "pinduoduo://com.xunmeng.pinduoduo/web?url=%s", true,
                    "拼多多 · 我的 · 交易物流 · 待收货"),
            new Entry("jd", "京东取件码",
                    "https://m.jd.com/",
                    "com.jingdong.app.mall", null, false,
                    "京东 · 我的 · 寄件服务 · 查快递 · 收"),
            new Entry("douyin", "抖音订单物流",
                    "https://www.douyin.com/",
                    "com.ss.android.ugc.aweme", null, false,
                    "抖音 · 我 · 订单 · 查看物流；隐私号会挡住取件码，需先在设置里关掉订单号码保护"),
            new Entry("sf", "顺丰速运",
                    "https://www.sf-express.com/", null, null, false,
                    "顺丰速运 App · 查件 · 取件码"),
            new Entry("yuantong", "圆通速递",
                    "https://www.yto.net.cn/", null, null, false,
                    "圆通速递 App · 我的 · 我的订单"),
    };

    private Pickup() {
    }

    /** 包名对应的 App 中文名，用于界面上说清「没装哪个应用」 */
    public static String appName(String pkg) {
        if ("com.taobao.taobao".equals(pkg)) {
            return "淘宝";
        }
        if ("com.xunmeng.pinduoduo".equals(pkg)) {
            return "拼多多";
        }
        if ("com.jingdong.app.mall".equals(pkg)) {
            return "京东";
        }
        if ("com.ss.android.ugc.aweme".equals(pkg)) {
            return "抖音";
        }
        return "平台 App";
    }

    public static Entry of(String platform) {
        if (platform == null) {
            return null;
        }
        for (Entry e : ENTRIES) {
            if (e.platform.equals(platform)) {
                return e;
            }
        }
        return null;
    }

    /** 只返回能直接落在身份码页的入口 */
    public static java.util.List<Entry> direct() {
        java.util.List<Entry> out = new java.util.ArrayList<>();
        for (Entry e : ENTRIES) {
            if (e.direct) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * 平台 App 是否已安装。
     * 需要 AndroidManifest 里的 &lt;queries&gt; 声明，否则 Android 11 起查不到别的应用。
     */
    public static boolean installed(Context c, String pkg) {
        if (c == null || pkg == null || pkg.isEmpty()) {
            return false;
        }
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 打开入口。安装在平台 App 时优先在 App 内打开（登录态现成），否则交给浏览器。
     */
    public static int open(Context c, Entry e) {
        if (c == null || e == null || e.url == null || e.url.isEmpty()) {
            return R_NONE;
        }
        boolean hasApp = installed(c, e.pkg);

        if (hasApp) {
            if (e.scheme != null && e.scheme.contains("%s")) {
                String wrapped = String.format(e.scheme, Uri.encode(e.url));
                if (launch(c, wrapped, e.pkg)) {
                    return R_APP;
                }
            }
            if (launch(c, e.url, e.pkg)) {
                return R_APP;
            }
        }
        if (launch(c, e.url, null)) {
            return hasApp ? R_APP : R_WEB;
        }
        return R_NONE;
    }

    private static boolean launch(Context c, String uri, String pkg) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            if (pkg != null && !pkg.isEmpty()) {
                i.setPackage(pkg);
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            c.startActivity(i);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }
}
