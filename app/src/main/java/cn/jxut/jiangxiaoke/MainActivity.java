package cn.jxut.jiangxiaoke;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Log;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import cn.jxut.jiangxiaoke.widget.ChartView;
import cn.jxut.jiangxiaoke.widget.Code128View;
import cn.jxut.jiangxiaoke.widget.TimetableView;

public class MainActivity extends BaseActivity {

    /** 其他页面可以指定打开后落在哪个 tab（例如校园服务里的「我的课表」回到原生课表） */
    public static final String EXTRA_TAB = "extra_tab";

    private FrameLayout content;
    private BottomNavigationView nav;
    /** 底部导航选中滑块（在玻璃底与图标之间滑动） */
    private View navIndicator;
    /** 液态玻璃透镜板（API 33+）：实时折射底下的页面内容 */
    private NavGlassBackdropView navBackdrop;
    /** 胶囊滑块的果冻弹性：横移弹簧 + 拉长/压扁回弹弹簧 */
    private SpringAnimation navSlideSpring;
    private SpringAnimation navJellyX;
    private SpringAnimation navJellyY;

    private View homeView;
    private View scheduleView;
    private View powerView;
    private View expressView;
    private View profileView;

    /** 首页座位列表：到点自动刷新，把刚过期的记录从界面上拿掉（落盘删除由清理闹钟负责） */
    private final android.os.Handler seatUiHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable seatExpiryTick = () -> {
        if (homeView != null) {
            refreshHome();
        }
    };

    private int week;
    private TimetableView timetable;
    private List<Course> scheduleList = new ArrayList<>();
    /** 首页「今日课程」看的是哪一天：0=今天，-1=昨天，+1=明天 */
    private int homeDayOffset = 0;

    /** 课表页的单日视图：点表头日期打开，两侧箭头翻前后一天 */
    private BottomSheetDialog daySheet;
    private View daySheetView;
    private final Calendar dayCursor = Calendar.getInstance();

    /** 自动同步失败后的冷静期：这段时间内不再自动重试，重试留给人点 ↻ */
    private static final long AUTO_SYNC_RETRY_COOL = 30 * 60 * 1000L;

    private boolean syncingSchedule;
    /** 自动同步失败后，在这之前不再自动重试（重试留给人点 ↻），避免反复打教务接口 */
    private long autoSyncRetryAfter;
    /** 课表页顶部那行小字：同步中 / 已同步 xxx / 失败原因 */
    private String scheduleNote = "";

    /** 用户点了教务系统但还没登录：登录成功后自动把浏览器拉起来 */
    private long pendingJwAt;

    /** 同上，请假入口 */
    private long pendingLeaveAt;

    private String expressCompany = "";
    private boolean expressBusy = false;

    /** 图片导入课表回来后刷新课表与首页 */
    private final androidx.activity.result.ActivityResultLauncher<Intent> importLauncher =
            registerForActivityResult(
                    new androidx.activity.result.contract.ActivityResultContracts
                            .StartActivityForResult(),
                    r -> {
                        if (r.getResultCode() == RESULT_OK) {
                            refreshSchedule();
                            refreshHome();
                        }
                    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        setContentView(R.layout.activity_main);

        content = findViewById(R.id.content);
        nav = findViewById(R.id.nav);
        navIndicator = findViewById(R.id.navIndicator);
        navBackdrop = findViewById(R.id.navBackdrop);
        week = Timetable.currentWeek();

        nav.setOnItemSelectedListener(item -> {
            showTab(item.getItemId());
            // 底栏选中滑块横滑到新页签
            moveNavIndicator(navIndexOf(item.getItemId()), true);
            return true;
        });
        // 重建（换主题、切深色等）时回到原来的页签，不要每次都弹回首页
        int restoreTab = savedInstanceState != null
                ? savedInstanceState.getInt(STATE_TAB, R.id.tab_home) : R.id.tab_home;
        nav.setSelectedItemId(restoreTab);
        compactNavItems();
        setupLiquidGlass();
        handleTabIntent(getIntent());
        // 首次布局拿到宽度才能算出各页签中心：直接落位，不做入场滑动
        nav.post(() -> moveNavIndicator(navIndexOf(nav.getSelectedItemId()), false));
        nav.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, or, ob) -> {
            if ((r - l) != (or - ol)) {
                moveNavIndicator(navIndexOf(nav.getSelectedItemId()), false);
            }
        });
        // 通知/小组件入口：把悬浮导航下的留白与课表提醒调度一起接上
        NotifyScheduler.onAppOpen(this);
        // 后台续期闹钟：装一次就够，重复调用只是覆盖同一个 PendingIntent
        KeepAlive.schedule(this);
        // 有些桌面在添加微件时不会主动发 UPDATE，进 App 时兜底推一次
        Widgets.refreshAll(this);
        if (!Jxut.isLoggedIn() && AutoLogin.allowed()) {
            // 上次会话过期被摘了登录标志，但本机还有凭据：
            // 启动时就把它补回来，用户不必自己发现「怎么没登录了」
            silentRelogin();
        } else {
            validateSession();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // CLEAR_TOP 复用已有实例时走这里，不重建界面
        setIntent(intent);
        handleTabIntent(intent);
    }

    private void handleTabIntent(Intent intent) {
        if (intent == null || nav == null) {
            return;
        }
        int tab = intent.getIntExtra(EXTRA_TAB, 0);
        if (tab != 0) {
            nav.setSelectedItemId(tab);
        }
    }

    /**
     * 启动时核验会话。
     *
     * 用户从最近任务划掉应用后进程被杀，下次冷启动走这里。
     * 全程遵守一条铁律：**探测失败绝不摘登录标志**。
     * 摘了标志，保活闹钟就停，之后连自动恢复的机会都没有——这才是「划掉就永久掉登录」的根因。
     */
    private void validateSession() {
        if (!Jxut.isLoggedIn()) {
            return;
        }
        new Thread(() -> {
            // 原生 cookie 表可能落后于 WebView：长时间不用时门户会轮换 Auth-Token，
            // 网页拿到新的、原生还留着旧的，直接探必然失败。先把 WebView 那份收回来。
            Jxut.syncWebCookies();
            Jxut.Probe p = Jxut.probe();
            Log.i("JXK", "validate: first probe ok=" + p.ok + " known=" + p.known
                    + " code=" + p.code + " url=" + p.url);

            if (!p.ok) {
                // 还不行就重走一遍 OAuth 登记——服务端有时要重新下发 auth_code 才认会话
                try {
                    Jxut.prepare();
                    p = Jxut.probe();
                    Log.i("JXK", "validate: probe after OAuth ok=" + p.ok + " url=" + p.url);
                } catch (Exception e) {
                    Log.i("JXK", "validate: prepare failed " + e);
                }
            }

            if (p.ok) {
                // 无条件落一次：saveSession 对空的学号/姓名会保留原值，同时清掉 stale。
                // 旧写法用「sid 非空」当条件，sid 取不到时 stale 永远清不掉，
                // 之后每次打开网页都会被当成「需要重新核实」，白跑一遍探测。
                Jxut.saveSession(p.sid, p.name);
                runOnUiThread(() -> {
                    showTab(nav.getSelectedItemId());
                    // 会话确认有效，顺手把课表补上：等用户切到课表页时已经是现成的
                    autoSyncSchedule();
                });
                return;
            }

            // 到这里会话确实没恢复。只记 stale、不摘标志：
            // 保活闹钟继续跑，下次 tick 或下次进前台还有机会把它找回来。
            Log.i("JXK", "validate: session not recovered, keep login flag; known="
                    + p.known + " url=" + p.url);
            Jxut.logoutSoft();
            if (p.known) {
                NotifyHelper.notifyLoginExpired(getApplicationContext());
            }
            runOnUiThread(() -> showTab(nav.getSelectedItemId()));
            if (AutoLogin.allowed()) {
                silentRelogin();
            }
        }).start();
    }

    /**
     * 会话失效后的最后一道防线：用本机加密保存的学号密码静默重登。
     *
     * 失败也不摘登录标志，只记 stale。用户这边始终看到已登录，
     * 后台闹钟会在下一个周期继续尝试续期，体感就是「一直没掉线」。
     */
    private void silentRelogin() {
        if (!AutoLogin.allowed()) {
            Jxut.logoutSoft();
            runOnUiThread(() -> showTab(nav.getSelectedItemId()));
            return;
        }
        AutoLogin.runAsync((ok, msg) -> runOnUiThread(() -> {
            // 自动重登可能跑上一分钟，期间用户完全可能退出应用
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (ok) {
                showTab(nav.getSelectedItemId());
                autoSyncSchedule();
                toast("登录状态已自动续期");
            } else {
                // 关键：这里再也不能 logoutSoft 摘标志了，保活链要留着
                Jxut.logoutSoft();
                NotifyHelper.notifyLoginExpired(getApplicationContext());
                showTab(nav.getSelectedItemId());
            }
        }));
    }

    /**
     * 前台续期。会话是滑动过期的，隔一段时间访问一次就能把它续上。
     *
     * 之前这里只调 prepare()——它只走一遍 OAuth，不发请求验证，也不刷新
     * Auth-Token。于是「前台用了半小时后突然要重新登录」：令牌到点过期，
     * 而没有任何一次真实请求去换新的。现在直接复用后台那套 tick()：
     * probe → prepare → probe → 实在不行静默重登，前台后台一条链路。
     */
    private void keepAlive() {
        if (!Jxut.isLoggedIn()) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = Store.getLong("keepalive_at", 0);
        if (now - last < 4 * 60 * 1000L) {
            return;
        }
        Store.putLong("keepalive_at", now);
        new Thread(() -> {
            // tick 里探测确认失效时会记 stale 并回调；自动重登结束时再回调一次。
            // 每次状态变化都刷新当前页，界面上的「已登录 / 登录已过期」不会落后于真实状态。
            KeepAliveReceiver.tick(() -> runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                // 过期后别继续装作没事：把状态刷成「已过期」，让用户一眼看到
                // 并有一条可点的恢复路径，而不是用着用着突然被弹到登录页。
                if (Jxut.sessionStale()) {
                    NotifyHelper.notifyLoginExpired(getApplicationContext());
                }
                showTab(nav.getSelectedItemId());
            }));
        }, "keepalive").start();
    }

    /**
     * 前台续期定时器。
     *
     * 之前只在 onResume 调一次 keepAlive()，意味着「App 一直开着不动」时
     * 一次都不会续期——而 Auth-Token 只有约 30 分钟。用户看会儿课表再点别的，
     * 就正好撞上过期。现在前台每 5 分钟自己 tick 一次，离开前台就停。
     */
    private final android.os.Handler keepHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable keepTick = new Runnable() {
        @Override
        public void run() {
            keepAlive();
            keepHandler.postDelayed(this, 5 * 60 * 1000L);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        // OPPO 等 ROM 可能把零点闹钟压后；只要用户进了 App，
        // 就借这次前台机会把三个组件的日期/课表对齐到今天。
        Widgets.refreshAll(this);
        if (nav != null) {
            showTab(nav.getSelectedItemId());
        }
        keepAlive();
        // 在前台就每 5 分钟续一次；只是进前台那一下不够
        keepHandler.removeCallbacks(keepTick);
        keepHandler.postDelayed(keepTick, 5 * 60 * 1000L);
        // 刚登录回来（login_at 是这 30 秒内写的）：新账号本地课表基本是空的，
        // 趁用户还在首页就把它补上，别等他切到课表页再干等。
        // 其余情况不在这里同步——onResume 可能早于会话校验完成，那时打接口大概率失败。
        long loginAt = Store.getLong("login_at", 0);
        if (loginAt > 0 && System.currentTimeMillis() - loginAt < 30_000L) {
            autoSyncSchedule();
        }
        // 刚才点教务系统被挡去登录：登录成功就接着把教务打开，别让用户再点一次。
        // 三分钟内没登录上就作废，免得几天后一进前台突然弹出浏览器。
        if (pendingJwAt > 0) {
            if (Jxut.sessionValid()) {
                pendingJwAt = 0;
                openJw();
            } else if (System.currentTimeMillis() - pendingJwAt > 3 * 60 * 1000L) {
                pendingJwAt = 0;
            }
        }
        if (pendingLeaveAt > 0) {
            if (Jxut.sessionValid()) {
                pendingLeaveAt = 0;
                openLeave();
            } else if (System.currentTimeMillis() - pendingLeaveAt > 3 * 60 * 1000L) {
                pendingLeaveAt = 0;
            }
        }
    }

    @Override
    protected void onPause() {
        // 离开前台就停掉定时器，后台交给 KeepAlive 的闹钟，别让两条链路同时跑
        keepHandler.removeCallbacks(keepTick);
        seatUiHandler.removeCallbacks(seatExpiryTick);
        super.onPause();
    }

    // ================= 导航 =================

    private long lastBackAt = 0;

    /**
     * 返回键统一规则：非首页先回首页，首页再按一次才退出。
     *
     * 以前没重写这个方法，Android 默认行为是「按返回直接关掉 Activity」——
     * 在课表 / 电费 / 快递页按一下返回，整个应用就没了，用户会以为崩溃。
     */
    @Override
    public void onBackPressed() {
        if (nav != null && nav.getSelectedItemId() != R.id.tab_home) {
            nav.setSelectedItemId(R.id.tab_home);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackAt < 2000L) {
            super.onBackPressed();
            return;
        }
        lastBackAt = now;
        toast("再按一次返回退出");
    }

    /**
     * 液态玻璃（API 33+）：底栏整块玻璃与选中胶囊各自挂 AGSL 透镜 RenderEffect，
     * 实时采样后面的页面内容做磨砂模糊 + 边缘折射 + RGB 色散 + 菲涅尔亮边；低版本沿用 XML 静态玻璃底。
     */
    private void setupLiquidGlass() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return;
        }
        View root = findViewById(R.id.mainRoot);
        boolean dark = ThemeKit.isDark(ThemeKit.current(this));
        if (navBackdrop != null) {
            // 底栏玻璃板：强磨砂 11dp 把背后文字化成柔和光斑，65% 白/深色染色压住对比干扰，
            // 仍保留 16dp 斜面与边缘折射/色散（可读性优先，玻璃质感不退）
            navBackdrop.configure(11f, 16f, 10f, 0.5f, 1.0f, dark ? 1.3f : 1.42f,
                    dark ? 0xA6101722 : 0xA6FFFFFF);
            navBackdrop.setSheen(0f);
            boolean ok = navBackdrop.enable(root, content, 0);
            navBackdrop.setVisibility(ok ? View.VISIBLE : View.GONE);
        }
        if (navIndicator instanceof NavGlassBackdropView) {
            NavGlassBackdropView cap = (NavGlassBackdropView) navIndicator;
            // 选中胶囊：更清透的冷灰蓝玻璃泡（浅色 20% 灰蓝 / 深色 40% 蓝灰），
            // 内部加斜向镜面辉光（sheen）与强边缘折射/色散/亮边，自身就像一块凸起的液态玻璃
            cap.configure(11f, 15f, 14f, 0.7f, 2.1f, dark ? 1.35f : 1.5f,
                    dark ? 0x66324766 : 0x33596982);
            cap.setSheen(dark ? 0.34f : 0.46f);
            cap.enable(root, content, R.drawable.bg_nav_indicator);
        }
        // 页面滚动时实时重采样玻璃下的内容
        content.getViewTreeObserver().addOnScrollChangedListener(this::invalidateLiquidGlass);
        invalidateLiquidGlass();
    }

    /** 内容动了（滚动/切页/切页淡入）就让两块玻璃重新采样 */
    private void invalidateLiquidGlass() {
        if (navBackdrop != null && navBackdrop.getVisibility() == View.VISIBLE) {
            navBackdrop.invalidate();
        }
        if (navIndicator != null) {
            navIndicator.invalidate();
        }
    }

    /** 底栏收紧：Material 的标签组默认贴着胶囊底边，给每个页签加底部内边距把文字上提、贴近图标 */
    private void compactNavItems() {
        if (nav == null) {
            return;
        }
        int pad = dp(4);
        for (int i = 0; i < nav.getMenu().size(); i++) {
            View item = nav.findViewById(nav.getMenu().getItem(i).getItemId());
            if (item != null) {
                item.setPadding(item.getPaddingLeft(), item.getPaddingTop(),
                        item.getPaddingRight(), pad);
            }
        }
    }

    /** 底部导航页签序号（0 起）；找不到返回 0 */
    private int navIndexOf(int itemId) {
        if (nav == null) {
            return 0;
        }
        for (int i = 0; i < nav.getMenu().size(); i++) {
            if (nav.getMenu().getItem(i).getItemId() == itemId) {
                return i;
            }
        }
        return 0;
    }

    /**
     * 移动底栏选中滑块到目标页签中心。
     * 首次布局/尺寸变化直接落位；左右切换页签时做短促缓停的横滑动画。
     */
    private void moveNavIndicator(int index, boolean animate) {
        if (nav == null || navIndicator == null) {
            return;
        }
        int w = nav.getWidth();
        int count = nav.getMenu().size();
        if (w <= 0 || count <= 0) {
            return;
        }
        // 选中胶囊像参考样式那样裹住整个页签（图标 + 文字）：宽度 = 每格宽 - 两侧各 5dp，高 44dp
        int iw = Math.max(dp(40), w / count - dp(10));
        ViewGroup.LayoutParams lp = navIndicator.getLayoutParams();
        if (lp.width != iw || lp.height != dp(44)) {
            lp.width = iw;
            lp.height = dp(44);
            navIndicator.setLayoutParams(lp);
        }
        float target = w * (index + 0.5f) / count - iw / 2f;
        cancelNavSprings();
        if (!animate) {
            // 首次落位/尺寸变化直接放好，并清掉上一次残留的果冻形变
            navIndicator.setTranslationX(target);
            navIndicator.setScaleX(1f);
            navIndicator.setScaleY(1f);
            return;
        }
        // 横移：阻尼偏低，到位时明显冲过头再回弹一次
        navSlideSpring = new SpringAnimation(navIndicator, DynamicAnimation.TRANSLATION_X, target);
        navSlideSpring.setSpring(new SpringForce(target)
                .setStiffness(500f)
                .setDampingRatio(0.5f));
        navSlideSpring.setMinimumVisibleChange(DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS);
        navSlideSpring.start();
        // 果冻形变第一波：起步时横向拉长、纵向压扁，低阻尼弹簧带回弹地弹回原形
        navIndicator.setScaleX(1.2f);
        navIndicator.setScaleY(0.86f);
        navJellyX = new SpringAnimation(navIndicator, DynamicAnimation.SCALE_X, 1f);
        navJellyX.setSpring(new SpringForce(1f)
                .setStiffness(300f)
                .setDampingRatio(0.3f));
        navJellyX.start();
        navJellyY = new SpringAnimation(navIndicator, DynamicAnimation.SCALE_Y, 1f);
        navJellyY.setSpring(new SpringForce(1f)
                .setStiffness(320f)
                .setDampingRatio(0.32f));
        navJellyY.start();
        // 到位后再弹一次：落稳前轻轻压扁拉长，二次回弹收尾
        navIndicator.removeCallbacks(navJellyAgain);
        navIndicator.postDelayed(navJellyAgain, 210L);
    }

    /** 落位后的第二波果冻：幅度比第一波小，负责「再弹一次」 */
    private final Runnable navJellyAgain = () -> {
        if (nav == null || navIndicator == null) {
            return;
        }
        // 上一波可能还没完全衰减，先停掉再从新起点弹
        if (navJellyX != null) {
            navJellyX.cancel();
            navJellyX = null;
        }
        if (navJellyY != null) {
            navJellyY.cancel();
            navJellyY = null;
        }
        navIndicator.setScaleX(1.09f);
        navIndicator.setScaleY(0.93f);
        navJellyX = new SpringAnimation(navIndicator, DynamicAnimation.SCALE_X, 1f);
        navJellyX.setSpring(new SpringForce(1f)
                .setStiffness(420f)
                .setDampingRatio(0.3f));
        navJellyX.start();
        navJellyY = new SpringAnimation(navIndicator, DynamicAnimation.SCALE_Y, 1f);
        navJellyY.setSpring(new SpringForce(1f)
                .setStiffness(440f)
                .setDampingRatio(0.32f));
        navJellyY.start();
    };

    /** 连点/重建时先停掉还在跑的弹簧与待触发的二次弹跳，从当前位置接着弹 */
    private void cancelNavSprings() {
        if (navIndicator != null) {
            navIndicator.removeCallbacks(navJellyAgain);
        }
        if (navSlideSpring != null) {
            navSlideSpring.cancel();
            navSlideSpring = null;
        }
        if (navJellyX != null) {
            navJellyX.cancel();
            navJellyX = null;
        }
        if (navJellyY != null) {
            navJellyY.cancel();
            navJellyY = null;
        }
    }

    private void showTab(int id) {
        View target;
        if (id == R.id.tab_schedule) {
            if (scheduleView == null) {
                scheduleView = LayoutInflater.from(this).inflate(R.layout.view_schedule, content, false);
                applyFloatingNavInset(scheduleView);
                bindSchedule(scheduleView);
            }
            target = scheduleView;
            refreshSchedule();
            // 每次进课表页都问一句「要不要同步」，一天内已同步过就直接返回
            autoSyncSchedule();
        } else if (id == R.id.tab_power) {
            if (powerView == null) {
                powerView = LayoutInflater.from(this).inflate(R.layout.view_power, content, false);
                applyFloatingNavInset(powerView);
                bindPower(powerView);
            }
            target = powerView;
            refreshPower();
        } else if (id == R.id.tab_express) {
            if (expressView == null) {
                expressView = LayoutInflater.from(this).inflate(R.layout.view_express, content, false);
                applyFloatingNavInset(expressView);
                bindExpress(expressView);
            }
            target = expressView;
            refreshExpress();
        } else if (id == R.id.tab_profile) {
            if (profileView == null) {
                profileView = LayoutInflater.from(this).inflate(R.layout.view_profile, content, false);
                applyFloatingNavInset(profileView);
                bindProfile(profileView);
            }
            target = profileView;
            refreshProfile();
        } else {
            if (homeView == null) {
                homeView = LayoutInflater.from(this).inflate(R.layout.view_home, content, false);
                applyFloatingNavInset(homeView);
                bindHome(homeView);
            }
            target = homeView;
            refreshHome();
        }
        boolean switching = content.getChildCount() > 0 && content.getChildAt(0) != target;
        content.removeAllViews();
        content.addView(target, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (switching) {
            // 悬浮导航切页：内容轻微上浮淡入，像在玻璃岛后面换了一层
            target.setAlpha(0f);
            target.setTranslationY(dp(10));
            target.animate().alpha(1f).translationY(0f)
                    .setDuration(190).setInterpolator(new DecelerateInterpolator())
                    .setUpdateListener(a -> invalidateLiquidGlass()).start();
        } else {
            target.setAlpha(1f);
            target.setTranslationY(0f);
        }
        invalidateLiquidGlass();
    }

    private static final String STATE_TAB = "jx_selected_tab";
    /** 悬浮导航（58dp 高 + 20dp 底距 + 阴影）覆盖的高度，滚动内容底部要留出来 */
    private static final int FLOATING_NAV_INSET_DP = 90;

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (nav != null) {
            outState.putInt(STATE_TAB, nav.getSelectedItemId());
        }
    }

    /**
     * 悬浮导航浮在内容之上，滚动容器底部得补一段留白，
     * 否则最后一行会被玻璃盖住、也能透出内容做毛玻璃的观感。
     */
    private void applyFloatingNavInset(View root) {
        int extra = dp(FLOATING_NAV_INSET_DP);
        ScrollView scroll = findScrollView(root);
        View padTarget = scroll != null ? scroll : root;
        padTarget.setPadding(padTarget.getPaddingLeft(), padTarget.getPaddingTop(),
                padTarget.getPaddingRight(), padTarget.getPaddingBottom() + extra);
        if (scroll != null) {
            scroll.setClipToPadding(false);
        }
    }

    private ScrollView findScrollView(View v) {
        if (v instanceof ScrollView) {
            return (ScrollView) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView s = findScrollView(g.getChildAt(i));
                if (s != null) {
                    return s;
                }
            }
        }
        return null;
    }

    // ================= 首页 =================

    private void bindHome(View v) {
        v.findViewById(R.id.homeStatus).setOnClickListener(x -> {
            if (Jxut.sessionValid()) {
                nav.setSelectedItemId(R.id.tab_profile);
            } else if (Jxut.isLoggedIn()) {
                // 已过期：先试着静默续一次；续不上再走登录页，别让用户在两处瞎点
                toast("正在恢复登录状态…");
                new Thread(() -> {
                    boolean ok = false;
                    try {
                        Jxut.prepare();
                        ok = Jxut.probe().ok;
                    } catch (Exception ignored) {
                    }
                    final boolean recovered = ok;
                    runOnUiThread(() -> {
                        if (recovered) {
                            Jxut.clearStale();
                            refreshHome();
                            toast("登录状态已恢复");
                        } else {
                            startActivity(new Intent(this, LoginActivity.class));
                        }
                    });
                }, "status-recover").start();
            } else {
                startActivity(new Intent(this, LoginActivity.class));
            }
        });
        v.findViewById(R.id.cardHeader).setOnClickListener(x -> {
            if (!Jxut.sessionValid()) {
                startActivity(new Intent(this, LoginActivity.class));
            }
        });
        v.findViewById(R.id.cardSchedule).setOnClickListener(x -> nav.setSelectedItemId(R.id.tab_schedule));
        v.findViewById(R.id.cardPower).setOnClickListener(x -> nav.setSelectedItemId(R.id.tab_power));
        v.findViewById(R.id.cardExpress).setOnClickListener(x -> nav.setSelectedItemId(R.id.tab_express));
        v.findViewById(R.id.cardPortal).setOnClickListener(x -> openService());
        v.findViewById(R.id.cardLeave).setOnClickListener(x -> openLeave());
        v.findViewById(R.id.homeLibraryHead).setOnClickListener(x -> openLibrary());
        v.findViewById(R.id.homeBtnAddSeat).setOnClickListener(x -> pickSeatTime());

        // 首页只看「今天」太窄了：往前翻能对账「昨天上过什么」，往后翻能安排明天带哪本书
        v.findViewById(R.id.homePrevDay).setOnClickListener(x -> shiftHomeDay(-1));
        v.findViewById(R.id.homeNextDay).setOnClickListener(x -> shiftHomeDay(1));
        v.findViewById(R.id.homeDateLabel).setOnClickListener(x -> {
            if (homeDayOffset != 0) {
                homeDayOffset = 0;
                refreshHome();
            }
        });
    }

    /** 首页查看的日期前后移动；±30 天足够覆盖「查昨天/看下周」这类需求，也挡住无意义的长翻 */
    private void shiftHomeDay(int delta) {
        int next = homeDayOffset + delta;
        if (next < -30 || next > 30) {
            return;
        }
        homeDayOffset = next;
        refreshHome();
    }

    /**
     * 首页状态胶囊的文案。
     *
     * 「已登录」只会在会话真正有效（已登录且没有被判过期 stale）时出现；
     * 过期后必须明确写「登录已过期」，并说清楚点一下能怎么恢复。
     */
    static String homeStatusLine(boolean loggedIn, boolean stale, String who,
                                 String resumeMode, boolean autoAllowed,
                                 boolean faceNeeded, boolean hasCookies) {
        if (loggedIn && !stale) {
            return "已登录 · " + (who == null || who.isEmpty() ? "校内账号" : who);
        }
        if (loggedIn) {
            if (Session.RESUME_QR.equals(resumeMode)) {
                return "登录已过期 · 扫码无法自动续期，点此重新扫码";
            }
            if (Session.RESUME_SMS.equals(resumeMode)) {
                return "登录已过期 · 点此填验证码继续";
            }
            if (faceNeeded) {
                return "登录已过期 · 学校要求扫码+人脸，点此重新扫码";
            }
            if (autoAllowed) {
                return "正在自动恢复登录…";
            }
            return "登录已过期 · 点此恢复（" + (who == null ? "" : who) + "）";
        }
        // 短信/扫码用户没有密码可存，过期后要说清楚「点一下还能少填点东西」
        if (Session.RESUME_SMS.equals(resumeMode)) {
            return "会话已过期 · 点此填验证码继续";
        }
        if (Session.RESUME_QR.equals(resumeMode)) {
            return "会话已过期 · 点此扫码继续";
        }
        if (faceNeeded) {
            return "会话已过期 · 学校要求扫码+人脸，点此重新扫码";
        }
        if (hasCookies) {
            // 有 Cookie 但原生探针未通过：多半是校方令牌随门户刷新而轮换，进一次门户即可认领
            return "点此进入门户同步登录";
        }
        return "未登录 · 点此登录";
    }

    /**
     * 「我的」页头部两行（标题 / 副标题）。
     *
     * 会话过期（loggedIn=true 且 stale）时绝不能再顶着姓名显示已登录，
     * 否则首页说「登录已过期」、这里说「学号 xxx 已登录」，用户不知道该信哪个。
     */
    static String[] profileHeader(boolean loggedIn, boolean stale, String name, String sid,
                                  String resumeMode, boolean faceNeeded) {
        if (loggedIn && !stale) {
            String title = name == null || name.isEmpty() ? "已登录" : name;
            String who = sid == null || sid.isEmpty() ? "校内账号已登录" : "学号 " + sid;
            return new String[]{title, who};
        }
        if (loggedIn) {
            String who = name == null || name.isEmpty()
                    ? (sid == null || sid.isEmpty() ? "校内账号" : sid) : name;
            String hint;
            if (Session.RESUME_QR.equals(resumeMode)) {
                hint = "上次登录：" + who + " · 点下方「微信扫码授权登录」重新授权";
            } else if (Session.RESUME_SMS.equals(resumeMode)) {
                hint = "上次登录：" + who + " · 点下方「校园账号登录」填验证码继续";
            } else if (faceNeeded) {
                hint = "上次登录：" + who + " · 学校要求扫码+人脸，点下方重新扫码";
            } else {
                hint = "上次登录：" + who + " · 点下方入口重新登录";
            }
            return new String[]{"登录已过期", hint};
        }
        return new String[]{"未登录", "登录后可访问教务、电费等校内系统"};
    }

    private void refreshHome() {
        if (homeView == null) {
            return;
        }
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String greet = hour < 6 ? "夜深了" : hour < 11 ? "早上好" : hour < 14 ? "中午好"
                : hour < 18 ? "下午好" : "晚上好";
        TextView greeting = homeView.findViewById(R.id.homeGreeting);
        greeting.setText(greet + "，欢迎回来");

        TextView status = homeView.findViewById(R.id.homeStatus);
        String who = Jxut.name().isEmpty() ? Jxut.studentId() : Jxut.name();
        status.setText(homeStatusLine(Jxut.isLoggedIn(), Jxut.sessionStale(), who,
                Session.resumeMode(), AutoLogin.allowed(), Session.autoLoginNeedsFace(),
                !Cookies.all().isEmpty()));

        int cw = Timetable.currentWeek();
        ((TextView) homeView.findViewById(R.id.homeWeek)).setText("第 " + cw + " 周");

        // 课表读的是本地缓存，不看登录态：退出登录、断网、教务挂了都还能查
        Calendar target = Calendar.getInstance();
        target.add(Calendar.DAY_OF_MONTH, homeDayOffset);
        int today = Timetable.dayOfWeekOf(target);
        int targetWeek = Timetable.weekOf(target);
        boolean inTerm = targetWeek >= 1 && targetWeek <= Timetable.totalWeeks();
        List<Course> todayCourses = inTerm
                ? Timetable.ofDay(today, targetWeek) : new ArrayList<>();

        String title;
        if (homeDayOffset == 0) {
            title = "今日课程";
        } else if (homeDayOffset == -1) {
            title = "昨天的课";
        } else if (homeDayOffset == 1) {
            title = "明天的课";
        } else {
            title = (homeDayOffset < 0 ? "往前 " : "往后 ") + Math.abs(homeDayOffset) + " 天";
        }
        ((TextView) homeView.findViewById(R.id.homeTodayTitle)).setText(title);

        String countText;
        if (!inTerm) {
            countText = "不在本学期内";
        } else if (todayCourses.isEmpty()) {
            countText = homeDayOffset == 0 ? "查看本周课表" : "这一天没课";
        } else {
            countText = (homeDayOffset == 0 ? "今天 " : "") + todayCourses.size() + " 节课";
        }
        ((TextView) homeView.findViewById(R.id.homeTodayCount)).setText(countText);

        TextView dateLabel = homeView.findViewById(R.id.homeDateLabel);
        dateLabel.setText("周" + Course.dayName(today) + " · " + new SimpleDateFormat("M月d日", Locale.CHINA)
                .format(target.getTime()));

        LinearLayout list = homeView.findViewById(R.id.homeTodayList);
        list.removeAllViews();
        if (todayCourses.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(!inTerm ? "这一天不在本学期内"
                    : homeDayOffset == 0 ? "今天没有课，可以安排自习或休息" : "这一天没有课");
            empty.setTextSize(13);
            empty.setTextColor(color(R.color.text_hint));
            empty.setPadding(0, dp(6), 0, dp(4));
            list.addView(empty);
        } else {
            for (Course c : todayCourses) {
                list.addView(courseRow(c));
            }
        }

        Power.Rec latest = Power.latest();
        TextView powerHint = homeView.findViewById(R.id.homePowerHint);
        powerHint.setText(latest == null ? "记一次余额即可估算"
                : String.format(Locale.CHINA, "余额 ¥%.2f", latest.v));

        TextView expressHint = homeView.findViewById(R.id.homeExpressHint);
        int historyCount = Express.history().size();
        int identityCount = Identity.list().size();
        if (historyCount > 0) {
            expressHint.setText(historyCount + " 个单号可追踪");
        } else if (identityCount > 0) {
            expressHint.setText(identityCount + " 个取件码已存");
        } else {
            expressHint.setText("手机号 · 取件码");
        }

        LinearLayout entries = homeView.findViewById(R.id.homeEntryList);
        entries.removeAllViews();
        addEntry(entries, "校园服务", "学籍 · 缴费 · 借阅 · 全部门户应用",
                R.drawable.ic_tab_home, true, this::openService);
        // 门户和教务是两个系统：门户（/wx/app/1）是那张九宫格自助平台，
        // 教务（/ksgl/*）才是课表成绩所在的子系统。之前这里取不到配置就退回门户首页，
        // 于是「教务系统」点开和「校园门户」长得一模一样。
        addEntry(entries, "教务系统", "课表 · 成绩 · 考试（浏览器打开，长按应用内看）",
                R.drawable.ic_tab_schedule, true, this::openJw, this::openJwInApp);
        addEntry(entries, "校园门户", "微信端自助平台的完整网页版", R.drawable.ic_link, true,
                () -> openWeb(APP_URL_STORE("url_portal"), "校园门户"));
        addEntry(entries, "电费缴费", "微信小程序「华勤微金」", R.drawable.ic_tab_power, true,
                this::showPayGuide);
        addEntry(entries, "统一身份认证", Jxut.sessionValid() ? "已登录，可管理账号"
                        : Jxut.isLoggedIn() ? "登录已过期，点此重新登录" : "尚未登录",
                R.drawable.ic_tab_profile, false,
                () -> startActivity(new Intent(this, LoginActivity.class)));

        // 图书馆座位到期记录放首页：随时能看一眼、顺手加一条
        bindHomeSeats();
    }

    /** 图书馆座位预约（门户独立 H5，WebView 会复用已登录的 Cookie） */
    private void openLibrary() {
        openWeb(PortalApi.url("/tsg/homeWx/1"), "图书馆预约");
    }

    /** 首页图书馆卡片里的座位到期记录列表（已到期的记录自动删除，不再显示「已过期」） */
    private void bindHomeSeats() {
        if (homeView == null) {
            return;
        }
        SeatStore.pruneExpired(System.currentTimeMillis());
        LinearLayout seatList = homeView.findViewById(R.id.homeSeatList);
        if (seatList == null) {
            return;
        }
        seatList.removeAllViews();
        seatUiHandler.removeCallbacks(seatExpiryTick);
        List<SeatStore.Seat> all = SeatStore.load();
        long now = System.currentTimeMillis();
        // 记下最近一条到期时刻：到点时首页自己刷一次，过期的记录立刻从列表消失
        long nextExpire = -1;
        for (SeatStore.Seat s : all) {
            if (s.expireAt > now && (nextExpire < 0 || s.expireAt < nextExpire)) {
                nextExpire = s.expireAt;
            }
        }
        if (nextExpire > 0) {
            seatUiHandler.postDelayed(seatExpiryTick, Math.max(100L, nextExpire - now + 300L));
        }
        float d = getResources().getDisplayMetrics().density;
        if (all.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有记录座位到期时间，预约后点下方按钮记一笔");
            empty.setTextSize(12);
            empty.setTextColor(color(R.color.text_hint));
            empty.setPadding(0, dp(4), 0, dp(6));
            seatList.addView(empty);
            return;
        }
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.CHINA);
        SimpleDateFormat mdhm = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA);
        SimpleDateFormat md = new SimpleDateFormat("yyyyMMdd", Locale.CHINA);
        for (final SeatStore.Seat s : all) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(color(R.color.surface));
            bg.setCornerRadius(16 * d);
            bg.setStroke(Math.round(d), color(R.color.line));
            row.setBackground(bg);
            int p = Math.round(13 * d);
            row.setPadding(p, Math.round(10 * d), Math.round(8 * d), Math.round(10 * d));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Math.round(8 * d);
            row.setLayoutParams(rlp);

            boolean today = md.format(new Date(s.expireAt)).equals(md.format(new Date(now)));
            String when = today ? hm.format(new Date(s.expireAt)) : mdhm.format(new Date(s.expireAt));
            String state;
            if (!NotifyPrefs.isSeatEnabled(this)) {
                state = "座位提醒已关闭";
            } else if (s.expireAt <= now) {
                state = "已过期";
            } else if (s.reminded) {
                state = "已提醒";
            } else {
                state = "到期前 15 分钟提醒";
            }

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView place = new TextView(this);
            place.setText(s.place.isEmpty() ? "图书馆座位" : s.place);
            place.setTextSize(14);
            place.setTextColor(color(R.color.text_primary));
            mid.addView(place);
            TextView meta = new TextView(this);
            meta.setText(when + " 到期 · " + state);
            meta.setTextSize(11);
            meta.setTextColor(color(R.color.text_hint));
            meta.setPadding(0, Math.round(3 * d), 0, 0);
            mid.addView(meta);
            row.addView(mid);

            TextView del = new TextView(this);
            del.setText("删除");
            del.setTextSize(13);
            del.setTextColor(color(R.color.brand));
            int dpad = Math.round(9 * d);
            del.setPadding(dpad, dpad, dpad, dpad);
            del.setClickable(true);
            del.setOnClickListener(v -> {
                SeatStore.remove(this, s.id);
                NotifyScheduler.rescheduleAll(this);
                refreshHome();
            });
            row.addView(del);
            seatList.addView(row);
        }
    }

    /**
     * 选座位到期时间 → 填位置 → 记到首页并排提醒。
     * 走应用内统一样式的底部弹层（双滚轮 + 快捷时间胶囊 + 位置输入），
     * 不再弹系统时钟对话框和第二个系统样式输入框。
     */
    private void pickSeatTime() {
        final View sheet = LayoutInflater.from(this).inflate(R.layout.sheet_seat, null, false);
        final BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(sheet);

        final NumberPicker hourPick = sheet.findViewById(R.id.seatHour);
        final NumberPicker minutePick = sheet.findViewById(R.id.seatMinute);
        final TextView when = sheet.findViewById(R.id.seatWhen);
        final TextView summary = sheet.findViewById(R.id.seatSummary);
        final EditText place = sheet.findViewById(R.id.seatPlace);
        final LinearLayout presets = sheet.findViewById(R.id.seatPresets);

        setupSeatPicker(hourPick, 0, 23);
        setupSeatPicker(minutePick, 0, 59);
        Calendar def = Calendar.getInstance();
        def.add(Calendar.HOUR_OF_DAY, 1);
        hourPick.setValue(def.get(Calendar.HOUR_OF_DAY));
        minutePick.setValue(def.get(Calendar.MINUTE));

        final Runnable refresh = () -> refreshSeatPreview(hourPick, minutePick, when, summary);
        NumberPicker.OnValueChangeListener onChange = (p, oldVal, newVal) -> refresh.run();
        hourPick.setOnValueChangedListener(onChange);
        minutePick.setOnValueChangedListener(onChange);
        refresh.run();

        // 快捷胶囊：按当前时间往后推，点一下直接落到滚轮上
        final int[] offsets = {30, 60, 120};
        final String[] labels = {"30 分钟后", "1 小时后", "2 小时后"};
        TypedValue ripple = new TypedValue();
        boolean hasRipple = getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true) && ripple.resourceId != 0;
        for (int i = 0; i < offsets.length; i++) {
            final int offset = offsets[i];
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(12);
            chip.setTextColor(color(R.color.brand));
            chip.setBackgroundResource(R.drawable.bg_chip_brand);
            int hp = dp(12);
            int vp = dp(7);
            chip.setPadding(hp, vp, hp, vp);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                lp.leftMargin = dp(8);
            }
            chip.setLayoutParams(lp);
            chip.setClickable(true);
            chip.setFocusable(true);
            if (hasRipple) {
                chip.setForeground(ContextCompat.getDrawable(this, ripple.resourceId));
            }
            chip.setOnClickListener(v -> {
                Calendar c = Calendar.getInstance();
                c.add(Calendar.MINUTE, offset);
                hourPick.setValue(c.get(Calendar.HOUR_OF_DAY));
                minutePick.setValue(c.get(Calendar.MINUTE));
                // NumberPicker.setValue 不会回调 OnValueChangeListener，这里补一次刷新
                refresh.run();
            });
            presets.addView(chip);
        }

        sheet.findViewById(R.id.seatSheetClose).setOnClickListener(v -> dialog.dismiss());
        sheet.findViewById(R.id.seatCancel).setOnClickListener(v -> dialog.dismiss());
        sheet.findViewById(R.id.seatSave).setOnClickListener(v -> {
            Calendar expire = seatExpireAt(hourPick.getValue(), minutePick.getValue(), Calendar.getInstance());
            SeatStore.add(this, place.getText().toString(), expire.getTimeInMillis());
            NotifyScheduler.rescheduleAll(this);
            refreshHome();
            toast("已记录，到期前 15 分钟提醒");
            dialog.dismiss();
        });
        dialog.show();
    }

    private void setupSeatPicker(NumberPicker picker, int min, int max) {
        picker.setMinValue(min);
        picker.setMaxValue(max);
        picker.setFormatter(v -> String.format(Locale.CHINA, "%02d", v));
        picker.setWrapSelectorWheel(true);
        // 不让滚轮里的数字框弹出键盘，统一用上下滑动选择
        picker.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
    }

    /** 把「时:分」落成最近一个还没到的时刻：今天已过就按明天算 */
    static Calendar seatExpireAt(int hour, int minute, Calendar now) {
        Calendar expire = Calendar.getInstance();
        expire.setTimeInMillis(now.getTimeInMillis());
        expire.set(Calendar.HOUR_OF_DAY, hour);
        expire.set(Calendar.MINUTE, minute);
        expire.set(Calendar.SECOND, 0);
        expire.set(Calendar.MILLISECOND, 0);
        if (expire.getTimeInMillis() <= now.getTimeInMillis()) {
            expire.add(Calendar.DAY_OF_MONTH, 1);
        }
        return expire;
    }

    /** 滚轮一动就刷新「今天/明天 HH:mm 到期」和提醒时间预览 */
    private void refreshSeatPreview(NumberPicker hourPick, NumberPicker minutePick,
                                    TextView when, TextView summary) {
        Calendar now = Calendar.getInstance();
        Calendar expire = seatExpireAt(hourPick.getValue(), minutePick.getValue(), now);
        String day = sameDay(expire, now) ? "今天" : "明天";
        String hhmm = String.format(Locale.CHINA, "%02d:%02d",
                expire.get(Calendar.HOUR_OF_DAY), expire.get(Calendar.MINUTE));
        when.setText(day + " " + hhmm + " 到期");

        long remindAt = expire.getTimeInMillis() - NotifyPrefs.SEAT_LEAD_MINUTES * 60000L;
        if (remindAt <= now.getTimeInMillis()) {
            summary.setText("距到期不足 15 分钟，保存后会立即提醒");
        } else {
            Calendar rc = Calendar.getInstance();
            rc.setTimeInMillis(remindAt);
            summary.setText(String.format(Locale.CHINA, "%s %02d:%02d 提醒你（到期前 %d 分钟）",
                    sameDay(rc, now) ? "今天" : "明天",
                    rc.get(Calendar.HOUR_OF_DAY), rc.get(Calendar.MINUTE),
                    NotifyPrefs.SEAT_LEAD_MINUTES));
        }
    }

    private View courseRow(Course c) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(9));

        TextView time = new TextView(this);
        time.setText("第" + c.start + "-" + c.end + "节");
        time.setTextSize(11);
        time.setGravity(Gravity.CENTER);
        time.setTextColor(color(R.color.brand));
        time.setBackgroundResource(R.drawable.bg_chip);
        time.setPadding(dp(8), dp(4), dp(8), dp(4));
        row.addView(time);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(12);
        mid.setLayoutParams(lp);

        TextView name = new TextView(this);
        name.setText(c.name);
        name.setTextSize(14);
        name.setTextColor(color(R.color.text_primary));
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
        mid.addView(name);

        // 教室和老师并成一行：课表卡片本身不宽，单独再起一行会把卡片撑高、
        // 一屏能看的课就少一门。有哪个显示哪个。
        StringBuilder meta = new StringBuilder();
        if (!c.room.isEmpty()) {
            meta.append(c.room);
        }
        if (!c.teacher.isEmpty()) {
            if (meta.length() > 0) {
                meta.append(" · ");
            }
            meta.append(c.teacher);
        }
        if (meta.length() > 0) {
            TextView sub = new TextView(this);
            sub.setText(meta.toString());
            sub.setTextSize(11);
            sub.setTextColor(color(R.color.text_hint));
            sub.setPadding(0, dp(2), 0, 0);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(sub);
        }
        row.addView(mid);
        return row;
    }

    private void addEntry(LinearLayout parent, String title, String sub, int icon, boolean divider, Runnable action) {
        addEntry(parent, title, sub, icon, divider, action, null);
    }

    /**
     * 带长按的入口。
     *
     * 教务系统这种老 JSP 站，在 WebView 里再怎么补也补不干净：页面里大量
     * <b>表单 POST</b>（查询成绩、选课、评价）拿不到请求体，没法用原生会话代取，
     * 而有些机型的 WebView 又不带 Cookie 出去，服务端就回「请先登录」。
     * 所以点一下默认丢给系统浏览器（那里有完整 Cookie 和正常的表单提交），
     * 想快速扫一眼课表再长按进应用内。
     */
    private void addEntry(LinearLayout parent, String title, String sub, int icon, boolean divider,
                          Runnable action, Runnable longAction) {
        if (divider && parent.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(color(R.color.border));
            parent.addView(line, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        row.setClickable(true);
        row.setBackgroundResource(selectableBackground());
        row.setOnClickListener(x -> action.run());
        if (longAction != null) {
            row.setOnLongClickListener(x -> {
                longAction.run();
                return true;
            });
        }

        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setColorFilter(color(R.color.text_secondary));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iv.setLayoutParams(ilp);
        row.addView(iv);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        texts.setLayoutParams(tlp);

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextSize(14);
        t1.setTextColor(color(R.color.text_primary));
        texts.addView(t1);

        TextView t2 = new TextView(this);
        t2.setText(sub);
        t2.setTextSize(11);
        t2.setTextColor(color(R.color.text_hint));
        t2.setPadding(0, dp(2), 0, 0);
        texts.addView(t2);
        row.addView(texts);

        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_arrow_right);
        arrow.setColorFilter(color(R.color.text_hint));
        arrow.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(16)));
        row.addView(arrow);

        parent.addView(row);
    }

    // ================= 课表 =================

    /** 同步诊断：把每周抓到几门、上次什么时候同步、本地有几门课摊开给用户看 */
    private void showSyncDiagnostics() {
        String detail = Store.get("schedule_sync_detail", "还没有同步记录");
        long at = Timetable.lastSyncAt();
        String when = at > 0 ? Timetable.syncAgoText(at) : "从未同步";
        int cw = Timetable.currentWeek();
        int next = Math.min(Timetable.totalWeeks(), cw + 1);
        String source = Store.get("schedule_source", "");
        StringBuilder msg = new StringBuilder();
        msg.append("上次同步：").append(when)
                .append("\n本地课程：").append(Timetable.load().size()).append(" 门")
                .append("\n当前：第 ").append(cw).append(" 周 / 共 ")
                .append(Timetable.totalWeeks()).append(" 周\n")
                .append(source.isEmpty() ? "" : "数据源：" + source + "\n")
                .append("\n抓取明细：\n").append(detail);

        // 服务端每周都返回同一份课表时，缺课只可能出在「周次表达式」这一层。
        // 把第 next 周会显示什么、谁被挡掉直接列出来，不用再来回猜。
        msg.append("\n\n第 ").append(next).append(" 周实际显示：\n");
        int shown = 0, blocked = 0;
        for (Course c : Timetable.load()) {
            if (c.activeIn(next)) {
                msg.append("周").append(Course.dayName(c.day)).append(" ")
                        .append(c.start).append("-").append(c.end).append(" ")
                        .append(c.name).append(" [").append(c.weeks).append("]\n");
                shown++;
            } else {
                blocked++;
            }
        }
        msg.append("共 ").append(shown).append(" 门，被周次挡掉 ").append(blocked).append(" 门");

        final int targetWeek = next;
        final boolean ignoreNow = Store.getBool("ignore_weeks", false);
        msg.append(ignoreNow
                ? "\n\n【当前】整学期课程每周都列出（与教务网页一致）"
                : "\n\n【当前】按周次精确显示（单双周、1-4 周这种只在本周出现）");

        new MaterialAlertDialogBuilder(this)
                .setTitle("课表同步诊断")
                .setMessage(msg.toString())
                // 一键切换两种显示口径：精确（默认）或跟教务网页一样全列出
                .setPositiveButton(ignoreNow ? "恢复按周次显示" : "显示所有周的课程", (d, w) -> {
                    Store.putBool("ignore_weeks", !ignoreNow);
                    refreshSchedule();
                    refreshHome();
                    Widgets.refreshAll(this);
                    toast(ignoreNow ? "已恢复按周次显示" : "已显示所有课程，不再按周次隐藏");
                })
                .setNegativeButton("关闭", null)
                .setNeutralButton("打开教务网页", (d, w) -> openJw())
                .show();
    }

    /**
     * 从教务系统原生抓取整学期课表并落库，替代「打开网页自己看」。
     *
     * silent 为 true 时是自动同步：不弹「正在同步」，成功后也不打断操作，
     * 只在课表页顶部那行小字里留个同步时间；失败时若本地已有课表就完全不吭声。
     */
    private void syncSchedule() {
        syncSchedule(false);
    }

    private void syncSchedule(final boolean silent) {
        if (!Jxut.sessionValid()) {
            if (!silent) {
                toast(Jxut.isLoggedIn() ? "登录已过期，请先重新登录" : "请先在「校园门户」登录");
            }
            return;
        }
        if (syncingSchedule) {
            if (!silent) {
                toast("正在同步，稍等一下…");
            }
            return;
        }
        syncingSchedule = true;
        scheduleNote = "正在同步教务课表…";
        refreshScheduleNote();
        if (!silent) {
            toast("正在同步课表…");
        }
        new Thread(() -> {
            try {
                ScheduleSync.Result report = ScheduleSync.sync();
                List<Course> list = report.courses;
                if (list.isEmpty()) {
                    runOnUiThread(() -> {
                        syncingSchedule = false;
                        autoSyncRetryAfter = System.currentTimeMillis() + AUTO_SYNC_RETRY_COOL;
                        scheduleNote = report.failures > 0
                                ? "教务连接失败 " + report.failures + " 周 · 长按 ↻ 看诊断"
                                : "教务系统没返回课程 · 长按 ↻ 看诊断";
                        refreshScheduleNote();
                        if (!silent) {
                            toast(report.failures > 0
                                    ? "同步失败：请先确认门户登录还有效"
                                    : "没有解析到课程，长按 ↻ 看逐周诊断");
                        }
                    });
                    return;
                }
                // 学期周数设小了，第 16 周的课就永远翻不到；按教务数据自动调大
                int maxWeek = 0;
                for (Course c : list) {
                    maxWeek = Math.max(maxWeek, Timetable.maxWeekOf(c.weeks));
                }
                if (maxWeek > Timetable.totalWeeks() && maxWeek <= 30) {
                    Timetable.setTotalWeeks(maxWeek);
                    week = Timetable.currentWeek();
                }
                // 有周次抓取失败就不删旧课：网络抖动不能变成「越同步越少」
                Timetable.MergeResult mr = Timetable.mergeWithServer(list, report.complete);
                Timetable.save(mr.list);
                Timetable.markSynced();
                runOnUiThread(() -> {
                    syncingSchedule = false;
                    scheduleNote = "";
                    // 课表页也带回了教务的真实节次时间：立刻重排课前提醒
                    NotifyScheduler.rescheduleAll(this);
                    refreshSchedule();
                    refreshHome();
                    if (!silent) {
                        StringBuilder sb = new StringBuilder();
                        sb.append("已同步 ").append(list.size()).append(" 门课（")
                                .append(report.source).append("）");
                        if (mr.keptLocal > 0) {
                            sb.append("，保留你补的 ").append(mr.keptLocal).append(" 门");
                        }
                        if (mr.keptStale > 0) {
                            sb.append("，另有 ").append(mr.keptStale).append(" 门未删");
                        }
                        toast(sb.toString());
                    }
                });
            } catch (Exception e) {
                Log.w("JXK", "syncSchedule failed: " + e);
                runOnUiThread(() -> {
                    syncingSchedule = false;
                    autoSyncRetryAfter = System.currentTimeMillis() + AUTO_SYNC_RETRY_COOL;
                    boolean empty = Timetable.load().isEmpty();
                    scheduleNote = empty
                            ? "同步失败：" + e.getClass().getSimpleName() + " · 点 ↻ 重试" : "";
                    refreshScheduleNote();
                    // 自动同步且本地有课表时不打扰；本地空着就得说一声，否则用户面对空表格
                    if (!silent || empty) {
                        toast("同步失败：" + e.getClass().getSimpleName());
                    }
                });
            }
        }).start();
    }

    /**
     * 课表自动同步。
     *
     * 只在「本地没有课表」或「本地那份属于别的学期 / 别的账号」时才真的发请求：
     * 第一次登录把课表拉下来存到本地，之后就只看本地缓存，什么时候更新由用户点 ↻ 决定。
     * 这样每天开十次应用也只打一次教务接口，断网、教务挂了都不影响看课表。
     */
    private void autoSyncSchedule() {
        if (syncingSchedule || !Jxut.sessionValid()) {
            return;
        }
        boolean empty = Timetable.load().isEmpty();
        if (!Timetable.shouldAutoSync(!empty, Timetable.cacheMatchesCurrent(),
                autoSyncRetryAfter, System.currentTimeMillis())) {
            return;
        }
        syncSchedule(true);
    }

    /** 课表页周次下方那行小字：同步中 / 已同步 12 门 · 17:20 / 失败原因 */
    private void refreshScheduleNote() {
        if (scheduleView == null) {
            return;
        }
        TextView note = scheduleView.findViewById(R.id.scheduleSyncNote);
        if (note == null) {
            return;
        }
        String text;
        if (!scheduleNote.isEmpty()) {
            text = scheduleNote;
        } else if (!Jxut.sessionValid()) {
            // 退出登录/会话失效都不该把课表一起关掉：课程本来就存在这台手机上，
            // 这里明确说一句「还能看」，用户才不会以为数据被清了。
            int n = Timetable.load().size();
            if (Jxut.isLoggedIn()) {
                text = n == 0 ? "登录已过期 · 重新登录后可同步教务课表"
                        : "本地缓存 " + n + " 门 · 登录已过期，重新登录后可同步";
            } else {
                text = n == 0 ? "未登录时也能手动添加课程，登录后可同步教务课表"
                        : "本地缓存 " + n + " 门 · 退出登录仍可查看";
            }
        } else if (Timetable.lastSyncAt() > 0) {
            int total = Timetable.load().size();
            // 课表是本地缓存，只有用户点 ↻ 才更新——这行字就是它的「保鲜期标签」，
            // 不写清楚的话，用户会以为应用还在后台偷偷同步。
            if (!Timetable.cacheMatchesCurrent()) {
                text = "本地课表 " + total + " 门 · 学期或账号已变更，点 ↻ 同步";
            } else {
                text = "本地课表 " + total + " 门";
                // 精确模式下每周门数会少于总门数，写出来用户才不会以为同步丢了课。
                // 跟着当前查看的周走，翻到第 16 周时说的就是第 16 周，别拿「本周」硬套。
                if (!Store.getBool("ignore_weeks", false)) {
                    int cw = Timetable.currentWeek();
                    int cur = Timetable.ofWeek(week, false).size();
                    if (cur != total) {
                        text += week == cw ? " · 本周 " + cur + " 门"
                                : " · 第 " + week + " 周 " + cur + " 门";
                    }
                }
                text += " · 同步于 " + Timetable.syncAgoText(Timetable.lastSyncAt());
            }
        } else {
            text = "尚未同步过，点 ↻ 立即同步";
        }
        note.setText(text);
        note.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void bindSchedule(View v) {
        timetable = v.findViewById(R.id.timetable);
        timetable.setListener(this::showCourseSheet);
        // 课表能看之前和之后：左右滑动切周，比只点两个小箭头自然得多
        timetable.setOnWeekSwipe(this::shiftWeek);
        // 点表头日期看这一天：格子太窄，课程名只能显示两行，单日视图里才读得全
        timetable.setOnDayTap(this::openDaySheet);

        v.findViewById(R.id.weekPrev).setOnClickListener(x -> shiftWeek(-1));
        v.findViewById(R.id.weekNext).setOnClickListener(x -> shiftWeek(1));
        v.findViewById(R.id.scheduleAdd).setOnClickListener(x -> showCourseDialog(null));
        v.findViewById(R.id.scheduleImport).setOnClickListener(x ->
                importLauncher.launch(new Intent(this, ImportActivity.class)));
        v.findViewById(R.id.scheduleRefresh).setOnClickListener(x -> syncSchedule());
        // 长按看诊断：每周抓到几门一目了然，排「下周满课却没同步」这种问题最有用
        v.findViewById(R.id.scheduleRefresh).setOnLongClickListener(x -> {
            showSyncDiagnostics();
            return true;
        });
        // 单击周次：不在本周就回到本周；本来就在本周，单击才去设置学期
        v.findViewById(R.id.weekLabel).setOnClickListener(x -> backToThisWeek());
        v.findViewById(R.id.weekLabel).setOnLongClickListener(x -> {
            showTermDialog();
            return true;
        });
        // 按钮文案写着「从教务系统同步」，以前点开却是一个网页，用户还得自己在网页里找课表。
        // 同步本来就是原生抓的，这里直接做，网页只在长按刷新时作为兜底出现。
        v.findViewById(R.id.scheduleEmptySync).setOnClickListener(x -> syncSchedule());
        v.findViewById(R.id.scheduleEmptyImport).setOnClickListener(x ->
                importLauncher.launch(new Intent(this, ImportActivity.class)));
        v.findViewById(R.id.weekRange).setOnClickListener(x -> backToThisWeek());
        v.findViewById(R.id.weekRange).setOnLongClickListener(x -> {
            showTermDialog();
            return true;
        });
    }

    /** 切到相邻的一周；越过学期边界时给一句话，而不是让按钮毫无反应 */
    private void shiftWeek(int delta) {
        int target = week + delta;
        if (target < 1) {
            toast("已经是第 1 周");
            return;
        }
        if (target > Timetable.totalWeeks()) {
            toast("已经是第 " + Timetable.totalWeeks() + " 周，可在学期设置里调总周数");
            return;
        }
        week = target;
        refreshSchedule();
    }

    private void backToThisWeek() {
        int cw = Timetable.currentWeek();
        if (week != cw) {
            week = cw;
            refreshSchedule();
            return;
        }
        showTermDialog();
    }

    // ============ 单日视图（点课表表头日期） ============

    /** 点某一列的表头：算出那一天，打开单日视图 */
    private void openDaySheet(int day) {
        dayCursor.setTimeInMillis(Timetable.dayDate(week, day).getTimeInMillis());
        showDaySheet();
    }

    private void showDaySheet() {
        if (daySheet == null) {
            daySheetView = LayoutInflater.from(this).inflate(R.layout.sheet_day, null, false);
            daySheetView.findViewById(R.id.dayPrev).setOnClickListener(x -> shiftSheetDay(-1));
            daySheetView.findViewById(R.id.dayNext).setOnClickListener(x -> shiftSheetDay(1));
            daySheetView.findViewById(R.id.daySheetHead).setOnClickListener(x -> jumpToTodayInSheet());
            daySheet = new BottomSheetDialog(this);
            daySheet.setContentView(daySheetView);
            // 关掉弹层就把高亮撤掉，否则离开时那一列还亮着，看着像没关干净
            daySheet.setOnDismissListener(d -> {
                if (timetable != null) {
                    timetable.setSelectedDay(0);
                }
            });
        }
        refreshDaySheet();
        if (!daySheet.isShowing()) {
            daySheet.show();
        }
        syncGridToDay();
    }

    /** 前后翻一天；翻过周日/周一自然跨到相邻一周，到学期边界就停手并说明原因 */
    private void shiftSheetDay(int delta) {
        if (!Timetable.shiftDay(dayCursor, delta)) {
            toast(delta < 0
                    ? "已经到学期第一天，可在学期设置里改开学日期"
                    : "已经到第 " + Timetable.totalWeeks() + " 周，可在学期设置里调总周数");
            return;
        }
        refreshDaySheet();
        syncGridToDay();
    }

    /** 点日期回到今天：从别的周翻回来时最省事 */
    private void jumpToTodayInSheet() {
        Calendar now = Calendar.getInstance();
        int w = Timetable.weekOf(now);
        if (w < 1 || w > Timetable.totalWeeks()) {
            toast("今天不在本学期内，可在学期设置里改开学日期");
            return;
        }
        dayCursor.setTimeInMillis(now.getTimeInMillis());
        refreshDaySheet();
        syncGridToDay();
    }

    /** 单日视图翻到别的周时，背后那张周课表也跟着翻过去，两边不会各说各话 */
    private void syncGridToDay() {
        int w = Timetable.weekOf(dayCursor);
        if (w >= 1 && w <= Timetable.totalWeeks() && w != week) {
            week = w;
            refreshSchedule();
        }
        if (timetable != null) {
            timetable.setSelectedDay(Timetable.dayOfWeekOf(dayCursor));
        }
    }

    private void refreshDaySheet() {
        if (daySheetView == null) {
            return;
        }
        int day = Timetable.dayOfWeekOf(dayCursor);
        int w = Timetable.weekOf(dayCursor);
        boolean inTerm = w >= 1 && w <= Timetable.totalWeeks();
        List<Course> list = inTerm ? Timetable.ofDay(day, w) : new ArrayList<>();
        boolean isToday = sameDay(dayCursor, Calendar.getInstance());

        ((TextView) daySheetView.findViewById(R.id.daySheetTitle)).setText(Timetable.dayTitle(dayCursor));
        ((TextView) daySheetView.findViewById(R.id.daySheetSub))
                .setText(Timetable.daySubtitle(w, list.size(), isToday, inTerm));

        LinearLayout box = daySheetView.findViewById(R.id.daySheetList);
        box.removeAllViews();
        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(isToday ? "今天没有课，可以安排自习或休息" : "这一天没有课");
            empty.setTextSize(13);
            empty.setTextColor(color(R.color.text_hint));
            empty.setPadding(0, dp(14), 0, dp(10));
            box.addView(empty);
        } else {
            for (Course c : list) {
                View row = courseRow(c);
                row.setBackgroundResource(selectableBackground());
                row.setOnClickListener(x -> {
                    daySheet.dismiss();
                    showCourseSheet(c);
                });
                box.addView(row);
                if (c != list.get(list.size() - 1)) {
                    View line = new View(this);
                    line.setBackgroundColor(color(R.color.border));
                    box.addView(line, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
                }
            }
        }
        clampSheetHeight();
    }

    /** 一天的课最多 12 节，弹层不能顶到天花板；超过半屏就内部滚动 */
    private void clampSheetHeight() {
        final View scroll = daySheetView.findViewById(R.id.daySheetScroll);
        final View list = daySheetView.findViewById(R.id.daySheetList);
        scroll.post(() -> {
            int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.5f);
            int target = Math.min(list.getHeight(), max);
            ViewGroup.LayoutParams lp = scroll.getLayoutParams();
            if (lp.height != target) {
                lp.height = target;
                scroll.setLayoutParams(lp);
            }
        });
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    private void refreshSchedule() {
        if (scheduleView == null) {
            return;
        }
        int cw = Timetable.currentWeek();
        week = Math.max(1, Math.min(Timetable.totalWeeks(), week));

        String label;
        if (week == cw) {
            label = "第 " + week + " 周 · 本周";
        } else if (week < cw) {
            label = "第 " + week + " 周 · 已过 " + (cw - week) + " 周";
        } else {
            label = "第 " + week + " 周 · 还有 " + (week - cw) + " 周";
        }
        ((TextView) scheduleView.findViewById(R.id.weekLabel)).setText(label);
        // 提示随状态变：在本周时告诉用户可以滑、可以点日期；滑走了就告诉用户怎么回来
        String tip = week == cw ? " · 左右滑切周 · 点日期看当天" : " · 点这里回本周";
        ((TextView) scheduleView.findViewById(R.id.weekRange))
                .setText(Timetable.rangeText(week) + tip);

        scheduleList = Timetable.load();
        List<Course> list = new ArrayList<>();
        // 默认按周次精确显示：单周课和双周课本来就是同一个课位轮着上，
        // 全列出来会让两门互相冲突的课叠在一格里（那才是用户眼里的 bug）。
        // 想跟教务网页一样「整学期一律列出」，可在长按 ↻ 的诊断里切到全显示。
        boolean ignoreWeeks = Store.getBool("ignore_weeks", false);
        for (Course c : scheduleList) {
            if (ignoreWeeks || c.activeIn(week)) {
                list.add(c);
            }
        }
        timetable.setData(week, week == cw, list);
        scheduleView.findViewById(R.id.scheduleEmpty).setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        refreshScheduleNote();
        // 同步刚好在单日视图打开时完成的话，弹层里的列表也得跟着换
        if (daySheet != null && daySheet.isShowing()) {
            refreshDaySheet();
        }
    }

    private void showCourseSheet(Course c) {
        String[] items = {"查看课程详情", "删除这门课"};
        new MaterialAlertDialogBuilder(this)
                .setTitle(c.name)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        StringBuilder sb = new StringBuilder();
                        sb.append(c.timeText());
                        if (!c.detail().isEmpty()) {
                            sb.append('\n').append(c.detail());
                        }
                        new MaterialAlertDialogBuilder(this)
                                .setTitle(c.name)
                                .setMessage(sb.toString())
                                .setPositiveButton("编辑", (dd, w) -> showCourseDialog(c))
                                .setNegativeButton("关闭", null)
                                .show();
                    } else {
                        new MaterialAlertDialogBuilder(this)
                                .setTitle("删除课程")
                                .setMessage("确认删除「" + c.name + "」？")
                                .setNegativeButton("取消", null)
                                .setPositiveButton("删除", (dd, w) -> {
                                    Timetable.remove(c);
                                    refreshSchedule();
                                    refreshHome();
                                })
                                .show();
                    }
                })
                .show();
    }

    private void showCourseDialog(Course edit) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        EditText name = field("课程名称", edit == null ? "" : edit.name, InputType.TYPE_CLASS_TEXT, box);
        EditText room = field("上课地点（可选）", edit == null ? "" : edit.room, InputType.TYPE_CLASS_TEXT, box);
        EditText teacher = field("任课教师（可选）", edit == null ? "" : edit.teacher, InputType.TYPE_CLASS_TEXT, box);
        EditText weeks = field("周次，如 1-16 或 1,3,5（留空=每周）",
                edit == null ? "" : edit.weeks, InputType.TYPE_CLASS_TEXT, box);

        TextView dLabel = label("星期");
        box.addView(dLabel);
        String[] days = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
        Spinner daySpinner = spinner(days, edit == null ? 0 : edit.day - 1);
        box.addView(daySpinner);

        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.setPadding(0, dp(10), 0, 0);

        String[] sections = new String[12];
        for (int i = 0; i < 12; i++) {
            sections[i] = "第 " + (i + 1) + " 节";
        }
        LinearLayout startBox = new LinearLayout(this);
        startBox.setOrientation(LinearLayout.VERTICAL);
        startBox.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        startBox.addView(label("开始节次"));
        Spinner startSpinner = spinner(sections, edit == null ? 0 : edit.start - 1);
        startBox.addView(startSpinner);

        LinearLayout endBox = new LinearLayout(this);
        endBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        elp.leftMargin = dp(10);
        endBox.setLayoutParams(elp);
        endBox.addView(label("结束节次"));
        Spinner endSpinner = spinner(sections, edit == null ? 1 : edit.end - 1);
        endBox.addView(endSpinner);

        secRow.addView(startBox);
        secRow.addView(endBox);
        box.addView(secRow);

        ScrollView sc = new ScrollView(this);
        sc.addView(box);

        new MaterialAlertDialogBuilder(this)
                .setTitle(edit == null ? "添加课程" : "编辑课程")
                .setView(sc)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    String nm = name.getText().toString().trim();
                    if (nm.isEmpty()) {
                        toast("课程名称不能为空");
                        return;
                    }
                    Course c = edit == null ? new Course() : edit;
                    c.name = nm;
                    c.room = room.getText().toString().trim();
                    c.teacher = teacher.getText().toString().trim();
                    c.weeks = weeks.getText().toString().trim();
                    c.day = daySpinner.getSelectedItemPosition() + 1;
                    c.start = startSpinner.getSelectedItemPosition() + 1;
                    c.end = endSpinner.getSelectedItemPosition() + 1;
                    if (c.end < c.start) {
                        c.end = c.start;
                    }
                    if (edit == null) {
                        c.color = (int) (Math.random() * 6);
                        // 手动补的课，教务同步不会覆盖
                        Timetable.addManual(c);
                    } else {
                        Timetable.save(scheduleList);
                    }
                    refreshSchedule();
                    refreshHome();
                    toast("已保存");
                })
                .show();
    }

    private void showTermDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        EditText date = field("第一周周一，格式 2026-09-01", Timetable.termMondayText(),
                InputType.TYPE_CLASS_TEXT, box);
        EditText total = field("学期总周数", String.valueOf(Timetable.totalWeeks()),
                InputType.TYPE_CLASS_NUMBER, box);

        // 学期是课表的坐标系：周次、日期、单双周全由它推。保存前先把当前状态写清楚，
        // 用户才知道改完会发生什么（会按新学期再同步一次，而不是把旧课表硬套过来）。
        final String before = Timetable.termMondayText();
        int cached = Timetable.load().size();
        String state = cached == 0 ? "本地还没有课表"
                : "本地已有 " + cached + " 门课 · 同步于 " + Timetable.syncAgoText(Timetable.lastSyncAt());
        String msg = "第一周周一决定整张表的周次和日期，保存后会落到本地。\n\n"
                + state + "\n\n改开学日期会按新学期同步一次；之后课表只存在本地，"
                + "要更新时点课表页右上角的 ↻。";

        new MaterialAlertDialogBuilder(this)
                .setTitle("学期设置")
                .setMessage(msg)
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    String ds = date.getText().toString().trim();
                    if (ds.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) {
                        Timetable.setTermMonday(ds);
                    }
                    try {
                        Timetable.setTotalWeeks(Integer.parseInt(total.getText().toString().trim()));
                    } catch (Exception ignored) {
                    }
                    week = Timetable.currentWeek();
                    refreshSchedule();
                    refreshHome();
                    Widgets.refreshAll(this);
                    boolean termChanged = !before.equals(Timetable.termMondayText());
                    if (termChanged && Jxut.sessionValid()) {
                        toast("学期已保存，正在同步新学期课表…");
                        autoSyncSchedule();
                    } else {
                        toast("学期设置已保存，课表按新学期显示");
                    }
                })
                .show();
    }

    // ================= 电费 =================

    private void bindPower(View v) {
        v.findViewById(R.id.powerRefresh).setOnClickListener(x -> showPayGuide());
        v.findViewById(R.id.powerPay).setOnClickListener(x -> showPowerDialog());
    }

    /** 学校电费只能在微信小程序缴，这里给出准确路径而不是假装能查 */
    private void showPayGuide() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("宿舍电费怎么缴")
                .setMessage("学校宿舍水电费由「华勤微金」微信小程序收取，电价 0.62 元/度。\n\n"
                        + "路径：微信 → 搜索小程序「华勤微金」→ 绑定楼栋房间 → 一键缴费。\n\n"
                        + "微信小程序依赖微信登录态，没有对外接口，第三方应用无法代查余额，"
                        + "所以本页改为手动记账：查到余额后记一次，两次以上就能算出日均消耗和可用天数。")
                .setPositiveButton("复制小程序名", (d, w) -> {
                    android.text.ClipboardManager cm =
                            (android.text.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setText("华勤微金");
                    Toast.makeText(this, "已复制「华勤微金」，去微信搜索即可", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("知道了", null)
                .show();
    }

    private void refreshPower() {
        if (powerView == null) {
            return;
        }
        Power.Rec latest = Power.latest();
        TextView balance = powerView.findViewById(R.id.powerBalance);
        TextView updated = powerView.findViewById(R.id.powerUpdated);
        if (latest == null) {
            balance.setText("¥ --");
            updated.setText("尚未记录，点「记录余额」填入当前余额");
        } else {
            balance.setText(String.format(Locale.CHINA, "¥ %.2f", latest.v));
            updated.setText("更新于 " + new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
                    .format(new Date(latest.t)));
        }

        List<Power.Rec> recs = Power.load();
        ((ChartView) powerView.findViewById(R.id.powerChart)).setData(recs);

        TextView estimate = powerView.findViewById(R.id.powerEstimate);
        double days = Power.daysLeft();
        if (days > 0) {
            estimate.setText(String.format(Locale.CHINA,
                    "按最近记录估算，当前余额约可用 %.0f 天（约 %.2f 元/天）",
                    days, burnPerDay()));
        } else if (recs.size() < 2) {
            estimate.setText("记录两次以上余额即可估算可用天数");
        } else {
            estimate.setText("两次记录间隔太短，隔一天再记一次即可估算可用天数");
        }

        LinearLayout list = powerView.findViewById(R.id.powerList);
        list.removeAllViews();
        if (recs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有余额记录");
            empty.setTextSize(13);
            empty.setTextColor(color(R.color.text_hint));
            empty.setPadding(0, dp(16), 0, dp(16));
            list.addView(empty);
            return;
        }
        int from = Math.max(0, recs.size() - 6);
        for (int i = recs.size() - 1; i >= from; i--) {
            Power.Rec r = recs.get(i);
            if (list.getChildCount() > 0) {
                View line = new View(this);
                line.setBackgroundColor(color(R.color.border));
                list.addView(line, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(12), 0, dp(12));

            TextView t = new TextView(this);
            t.setText(new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(r.t)));
            t.setTextSize(13);
            t.setTextColor(color(R.color.text_secondary));
            t.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(t);

            TextView val = new TextView(this);
            val.setText(String.format(Locale.CHINA, "¥ %.2f", r.v));
            val.setTextSize(14);
            val.setTypeface(Typeface.DEFAULT_BOLD);
            val.setTextColor(color(R.color.text_primary));
            row.addView(val);

            list.addView(row);
        }
    }

    private double burnPerDay() {
        List<Power.Rec> all = Power.load();
        if (all.size() < 2) {
            return 0;
        }
        Power.Rec a = all.get(Math.max(0, all.size() - 8));
        Power.Rec b = all.get(all.size() - 1);
        double days = (b.t - a.t) / (1000d * 3600 * 24);
        if (days < 0.2) {
            return 0;
        }
        return Math.max(0, (a.v - b.v) / days);
    }

    private void showPowerDialog() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint("例如 32.50");
        input.setTextSize(16);
        input.setBackgroundResource(R.drawable.bg_input);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), dp(4));
        wrap.addView(input);

        Power.Rec latest = Power.latest();
        if (latest != null) {
            input.setText(String.format(Locale.CHINA, "%.2f", latest.v));
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("记录电费余额")
                .setMessage("输入宿舍电费当前余额，应用会记录趋势并估算可用天数")
                .setView(wrap)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    try {
                        double v = Double.parseDouble(input.getText().toString().trim());
                        Power.add(v);
                        NotifyHelper.notifyLowPower(getApplicationContext(), v);
                        refreshPower();
                        refreshHome();
                        toast("已记录余额");
                    } catch (Exception e) {
                        toast("请输入正确的金额");
                    }
                })
                .show();
    }

    // ================= 快递 =================

    private void bindExpress(View v) {
        EditText input = v.findViewById(R.id.expressInput);
        v.findViewById(R.id.expressSearch).setOnClickListener(x -> doExpressQuery(input.getText().toString()));
        input.setOnEditorActionListener((tv, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (ev != null && ev.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)) {
                doExpressQuery(input.getText().toString());
                return true;
            }
            return false;
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                String nu = s.toString().trim();
                if (expressCompany.isEmpty() && !nu.isEmpty()) {
                    String det = Express.detect(nu);
                    TextView hint = expressView.findViewById(R.id.expressAutoHint);
                    hint.setText(det.isEmpty() ? "未能识别快递公司，可手动选择" : "已识别：" + Express.nameOf(det));
                }
            }
        });
        v.findViewById(R.id.expressCompany).setOnClickListener(x -> showCompanyDialog());
        v.findViewById(R.id.expressPhoneChip).setOnClickListener(x -> showPhoneSheet());
        v.findViewById(R.id.expressCodeChip).setOnClickListener(x -> showIdentitySheet());
    }

    private void refreshExpress() {
        if (expressView == null) {
            return;
        }
        TextView chip = expressView.findViewById(R.id.expressCompany);
        chip.setText(expressCompany.isEmpty() ? "选择公司" : Express.nameOf(expressCompany));

        Phone.Item def = Phone.def();
        TextView phoneChip = expressView.findViewById(R.id.expressPhoneChip);
        phoneChip.setText(def == null ? "绑定手机号" : Phone.mask(def.number));

        int codes = Identity.list().size();
        TextView codeChip = expressView.findViewById(R.id.expressCodeChip);
        codeChip.setText(codes == 0 ? "身份码" : "身份码 " + codes);

        renderExpressHome();
    }

    /** 取件身份码清单：平台直达 + 本地存的码 + 新建 */
    private void showIdentitySheet() {
        final List<Pickup.Entry> direct = Pickup.direct();
        final List<Identity.Item> items = Identity.list();
        String[] names = new String[direct.size() + items.size() + 1];
        int k = 0;
        for (Pickup.Entry e : direct) {
            names[k++] = e.label + " · 实时码";
        }
        for (Identity.Item it : items) {
            names[k++] = Identity.platformName(it.platform) + " · " + it.code + " · 本地码";
        }
        names[k] = "添加本地身份码";
        new MaterialAlertDialogBuilder(this)
                .setTitle("取件身份码")
                .setItems(names, (d, which) -> {
                    if (which < direct.size()) {
                        openPickup(direct.get(which));
                    } else if (which == direct.size() + items.size()) {
                        showAddIdentityDialog();
                    } else {
                        showIdentityFull(items.get(which - direct.size()));
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showCompanyDialog() {
        String[] names = new String[Express.COMPANIES.length + 1];
        names[0] = "自动识别";
        for (int i = 0; i < Express.COMPANIES.length; i++) {
            names[i + 1] = Express.COMPANIES[i][1];
        }
        int checked = 0;
        for (int i = 0; i < Express.COMPANIES.length; i++) {
            if (Express.COMPANIES[i][0].equals(expressCompany)) {
                checked = i + 1;
                break;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("选择快递公司")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    expressCompany = which == 0 ? "" : Express.COMPANIES[which - 1][0];
                    refreshExpress();
                    d.dismiss();
                })
                .show();
    }

    private void doExpressQuery(String raw) {
        final String nu = raw == null ? "" : raw.trim().replace(" ", "");
        if (nu.length() < 6) {
            toast("请输入完整的快递单号");
            return;
        }
        if (expressBusy) {
            return;
        }
        expressBusy = true;
        renderExpressLoading(nu);

        new Thread(() -> {
            String company = expressCompany;
            Phone.Item def = Phone.def();
            String phone = def == null ? "" : def.number;
            Express.Result result = null;
            String error = null;
            try {
                result = Express.query(nu, company, phone);
            } catch (Exception e) {
                error = e.getMessage() == null ? "网络异常" : e.getMessage();
            }
            final Express.Result fr = result;
            final String fe = error;
            runOnUiThread(() -> {
                expressBusy = false;
                if (fr == null) {
                    renderExpressError(nu, "查询失败：" + fe);
                } else if (!fr.ok) {
                    renderExpressError(nu, fr.message);
                } else {
                    Express.addHistory(nu, fr.company);
                    renderExpressResult(nu, fr);
                    refreshHome();
                }
            });
        }).start();
    }

    private void renderExpressHome() {
        if (expressView == null) {
            return;
        }
        LinearLayout box = expressView.findViewById(R.id.expressContent);
        box.removeAllViews();

        List<Express.Item> history = Express.history();
        if (history.isEmpty()) {
            box.addView(hintCard("输入快递单号即可查询物流进度",
                    "支持顺丰、中通、圆通、申通、韵达、极兔、京东、EMS 等主流快递"));
        } else {
            box.addView(sectionTitle("历史单号"));
            box.addView(historyCard(history));
        }
        box.addView(withTop(pickupCard(), 14));
        box.addView(withTop(phoneCard(), 14));
        box.addView(withTop(identityCard(), 14));
    }

    private View historyCard(List<Express.Item> history) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(16), dp(4), dp(16), dp(4));

        for (int i = 0; i < history.size(); i++) {
            Express.Item item = history.get(i);
            if (i > 0) {
                View line = new View(this);
                line.setBackgroundColor(color(R.color.border));
                card.addView(line, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(12), 0, dp(12));
            row.setBackgroundResource(selectableBackground());
            row.setClickable(true);
            row.setOnClickListener(x -> {
                ((EditText) expressView.findViewById(R.id.expressInput)).setText(item.nu);
                doExpressQuery(item.nu);
            });

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView t1 = new TextView(this);
            t1.setText(item.nu);
            t1.setTextSize(14);
            t1.setTextColor(color(R.color.text_primary));
            texts.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText(Express.nameOf(item.company) + " · "
                    + new SimpleDateFormat("M月d日", Locale.CHINA).format(new Date(item.t)));
            t2.setTextSize(11);
            t2.setTextColor(color(R.color.text_hint));
            t2.setPadding(0, dp(2), 0, 0);
            texts.addView(t2);
            row.addView(texts);

            ImageView arrow = new ImageView(this);
            arrow.setImageResource(R.drawable.ic_arrow_right);
            arrow.setColorFilter(color(R.color.text_hint));
            arrow.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(16)));
            row.addView(arrow);

            card.addView(row);
        }
        return card;
    }

    // ---------- 收件手机号 ----------

    /** 手机号卡：绑定后查询顺丰、京东这类需要归属校验的单号才查得出来 */
    private View phoneCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setClickable(true);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("收件手机号");
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(color(R.color.text_primary));
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);

        Phone.Item def = Phone.def();
        TextView action = new TextView(this);
        action.setText(def == null ? "去绑定" : "管理");
        action.setTextSize(12);
        action.setTextColor(color(R.color.brand));
        head.addView(action);
        card.addView(head);

        TextView value = new TextView(this);
        if (def == null) {
            value.setText("尚未绑定。顺丰、京东等公司在查询时会核对收件人手机后四位，"
                    + "绑定后这几个单号才查得出轨迹。号码只存在本机。");
            value.setTextSize(12);
            value.setTextColor(color(R.color.text_hint));
            value.setLineSpacing(dp(3), 1f);
        } else {
            value.setText(Phone.mask(def.number)
                    + (def.label.isEmpty() ? "" : " · " + def.label)
                    + "\n查询时自动带上后四位 " + Phone.last4(def.number));
            value.setTextSize(12);
            value.setTextColor(color(R.color.text_secondary));
            value.setLineSpacing(dp(3), 1f);
        }
        value.setPadding(0, dp(6), 0, 0);
        card.addView(value);

        card.setOnClickListener(x -> showPhoneSheet());
        return card;
    }

    private void showPhoneSheet() {
        List<Phone.Item> items = Phone.list();
        List<String> labels = new ArrayList<>();
        labels.add("绑定新手机号");
        for (Phone.Item it : items) {
            labels.add(Phone.mask(it.number) + (it.def ? "（默认）" : "")
                    + (it.label.isEmpty() ? "" : " · " + it.label));
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("收件手机号")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        showAddPhoneDialog();
                    } else {
                        showPhoneActions(items.get(which - 1));
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showAddPhoneDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        EditText number = field("手机号", "", InputType.TYPE_CLASS_PHONE, box);
        EditText label = field("备注（可选），如「宿舍」「家里」",
                "", InputType.TYPE_CLASS_TEXT, box);

        new MaterialAlertDialogBuilder(this)
                .setTitle("绑定收件手机号")
                .setMessage("号码仅保存在本机，用于查询时核对归属，不会上传到任何服务器。")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    String num = number.getText().toString().trim();
                    if (!Phone.valid(num)) {
                        toast("请输入 11 位手机号");
                        return;
                    }
                    Phone.add(num, label.getText().toString().trim());
                    refreshExpress();
                    toast("已绑定 " + Phone.mask(num));
                })
                .show();
    }

    private void showPhoneActions(Phone.Item item) {
        String[] actions = {"设为默认", "删除"};
        new MaterialAlertDialogBuilder(this)
                .setTitle(Phone.mask(item.number))
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        Phone.setDefault(item.number);
                        toast("已设为默认手机号");
                    } else {
                        Phone.remove(item.number);
                        toast("已删除");
                    }
                    refreshExpress();
                })
                .show();
    }

    // ---------- 平台身份码直达 ----------

    /**
     * 平台自己的身份码页面入口。
     * 身份码是平台账号实时生成的动态码，搬不过来，但可以把你直接送到那一页，
     * 登录态在平台 App 里，点开就是此刻有效的码。
     */
    private View pickupCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(16), dp(14), dp(16), dp(10));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("平台身份码");
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(color(R.color.text_primary));
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);

        TextView more = new TextView(this);
        more.setText("全部入口");
        more.setTextSize(12);
        more.setTextColor(color(R.color.brand));
        more.setPadding(dp(8), dp(2), 0, dp(2));
        more.setClickable(true);
        more.setOnClickListener(x -> showPickupSheet());
        head.addView(more);
        card.addView(head);

        for (Pickup.Entry e : Pickup.direct()) {
            card.addView(pickupRow(e));
        }

        TextView tip = new TextView(this);
        tip.setText("身份码由平台账号实时生成、几分钟就换一次，本应用搬不过来，"
                + "只负责把你送到那一页；不保存任何账号信息。");
        tip.setTextSize(11);
        tip.setTextColor(color(R.color.text_hint));
        tip.setLineSpacing(dp(2), 1f);
        tip.setPadding(0, dp(8), 0, 0);
        card.addView(tip);
        return card;
    }

    private View pickupRow(Pickup.Entry e) {
        boolean hasApp = Pickup.installed(this, e.pkg);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        row.setBackgroundResource(selectableBackground());
        row.setClickable(true);
        row.setOnClickListener(x -> openPickup(e));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView label = new TextView(this);
        label.setText(e.label);
        label.setTextSize(13);
        label.setTextColor(color(R.color.text_primary));
        texts.addView(label);

        TextView path = new TextView(this);
        path.setText(e.path);
        path.setTextSize(11);
        path.setTextColor(color(R.color.text_hint));
        path.setPadding(0, dp(2), dp(6), 0);
        texts.addView(path);
        row.addView(texts);

        TextView chip = new TextView(this);
        chip.setText(hasApp ? "App 内打开" : "浏览器");
        chip.setTextSize(11);
        chip.setTextColor(hasApp ? color(R.color.brand) : color(R.color.text_hint));
        chip.setBackgroundResource(R.drawable.bg_chip);
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        row.addView(chip);
        return row;
    }

    private void openPickup(Pickup.Entry e) {
        boolean hasApp = e.pkg != null && !e.pkg.isEmpty() && Pickup.installed(this, e.pkg);
        // 身份码页要靠平台账号登录才渲染，浏览器里没登录态就是一片空白，先讲清楚再开
        if (e.direct && !hasApp) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(e.label)
                    .setMessage("这台设备没装" + Pickup.appName(e.pkg) + "。"
                            + "这个页面靠平台账号登录才会显示码，浏览器打开需要先登录；"
                            + "装上" + Pickup.appName(e.pkg) + "后点这里会直接在 App 内打开，码是现成的。")
                    .setNeutralButton("复制链接", (d, w) -> {
                        copyPickupLink(e);
                        toast("链接已复制");
                    })
                    .setNegativeButton("取消", null)
                    .setPositiveButton("仍用浏览器", (d, w) -> doOpenPickup(e))
                    .show();
            return;
        }
        doOpenPickup(e);
    }

    private void doOpenPickup(Pickup.Entry e) {
        int r = Pickup.open(this, e);
        if (r == Pickup.R_APP) {
            toast("已打开" + e.label);
        } else if (r == Pickup.R_WEB) {
            toast("已用浏览器打开，登录平台账号后就能看到身份码");
        } else {
            copyPickupLink(e);
            toast("这台设备没有可用的打开方式，链接已复制");
        }
    }

    private void copyPickupLink(Pickup.Entry e) {
        android.text.ClipboardManager cm =
                (android.text.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setText(e.url);
        }
    }

    private void showPickupSheet() {
        String[] names = new String[Pickup.ENTRIES.length];
        for (int i = 0; i < Pickup.ENTRIES.length; i++) {
            Pickup.Entry e = Pickup.ENTRIES[i];
            names[i] = e.label + (e.direct ? " · 直达身份码" : " · 取件入口");
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("取件入口")
                .setItems(names, (d, which) -> openPickup(Pickup.ENTRIES[which]))
                .setNegativeButton("关闭", null)
                .show();
    }

    // ---------- 取件身份码 ----------

    private View identityCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(16), dp(14), dp(16), dp(10));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("取件身份码");
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(color(R.color.text_primary));
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);

        TextView add = new TextView(this);
        add.setText("添加");
        add.setTextSize(12);
        add.setTextColor(color(R.color.brand));
        add.setPadding(dp(8), dp(2), 0, dp(2));
        add.setClickable(true);
        add.setOnClickListener(x -> showAddIdentityDialog());
        head.addView(add);
        card.addView(head);

        List<Identity.Item> items = Identity.list();
        if (items.isEmpty()) {
            TextView hint = new TextView(this);
            hint.setText("这里的码是常驻备份：上面的平台入口能直接跳到实时身份码；"
                    + "想留一条不用联网、不用登录也能晃给驿站的码，就存在这里。");
            hint.setTextSize(12);
            hint.setTextColor(color(R.color.text_hint));
            hint.setLineSpacing(dp(3), 1f);
            hint.setPadding(0, dp(6), 0, dp(6));
            card.addView(hint);
            return card;
        }

        for (Identity.Item it : items) {
            final Pickup.Entry link = Pickup.of(it.platform);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(10), 0, dp(10));
            row.setBackgroundResource(selectableBackground());
            row.setClickable(true);
            row.setOnClickListener(x -> {
                if (link != null) {
                    openPickup(link);
                } else {
                    showIdentityFull(it);
                }
            });

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView plat = new TextView(this);
            plat.setText(Identity.platformName(it.platform)
                    + (it.note.isEmpty() ? "" : " · " + it.note));
            plat.setTextSize(13);
            plat.setTextColor(color(R.color.text_primary));
            texts.addView(plat);

            TextView code = new TextView(this);
            code.setText(it.code);
            code.setTextSize(12);
            code.setTextColor(color(R.color.text_hint));
            code.setPadding(0, dp(2), 0, 0);
            texts.addView(code);
            row.addView(texts);

            TextView show = new TextView(this);
            show.setText("本地码");
            show.setTextSize(12);
            show.setTextColor(color(R.color.brand));
            show.setBackgroundResource(R.drawable.bg_chip);
            show.setPadding(dp(10), dp(4), dp(10), dp(4));
            show.setClickable(true);
            show.setOnClickListener(x -> showIdentityFull(it));
            row.addView(show);

            card.addView(row);
        }
        TextView tip = new TextView(this);
        tip.setText("点一行去平台看实时身份码；点右侧「本地码」把存下的码全屏放大、调最亮");
        tip.setTextSize(11);
        tip.setTextColor(color(R.color.text_hint));
        tip.setPadding(0, dp(4), 0, 0);
        card.addView(tip);
        return card;
    }

    private void showAddIdentityDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        TextView platLabel = label("平台");
        box.addView(platLabel);
        String[] names = new String[Identity.PLATFORMS.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = Identity.PLATFORMS[i][1];
        }
        Spinner spinner = spinner(names, 0);
        box.addView(spinner);

        EditText code = field("取件码 / 身份码，如 8-3-2019 或 1234567890",
                "", InputType.TYPE_CLASS_TEXT, box);
        EditText note = field("备注（可选），如「菜鸟 3 号柜」",
                "", InputType.TYPE_CLASS_TEXT, box);

        new MaterialAlertDialogBuilder(this)
                .setTitle("添加身份码")
                .setMessage("平台身份码是动态的，几分钟就换一次，第三方应用拿不到。"
                        + "要看实时码，用上面「平台身份码」直达对应页面更快；"
                        + "这里存的是一条常驻备份，只存在本机，供没网或登录失效时应急。")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    String c = code.getText().toString().trim();
                    if (c.isEmpty()) {
                        toast("请填写码值");
                        return;
                    }
                    Identity.Item item = new Identity.Item();
                    item.platform = Identity.PLATFORMS[spinner.getSelectedItemPosition()][0];
                    item.code = c;
                    item.note = note.getText().toString().trim();
                    Phone.Item def = Phone.def();
                    item.phone = def == null ? "" : def.number;
                    Identity.add(item);
                    refreshExpress();
                    toast("已保存");
                })
                .show();
    }

    /** 全屏亮码：白底黑条 + 屏幕最亮，驿站扫描枪直接读 */
    private void showIdentityFull(Identity.Item item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.WHITE);
        box.setPadding(dp(18), dp(22), dp(18), dp(18));
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView plat = new TextView(this);
        plat.setText(Identity.platformName(item.platform)
                + (item.note.isEmpty() ? "" : " · " + item.note));
        plat.setTextSize(15);
        plat.setTypeface(Typeface.DEFAULT_BOLD);
        plat.setTextColor(0xFF1A202C);
        box.addView(plat);

        Code128View barcode = new Code128View(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(170));
        blp.topMargin = dp(18);
        barcode.setLayoutParams(blp);
        barcode.setCode(item.code);
        box.addView(barcode);

        if (!barcode.drawable()) {
            TextView plain = new TextView(this);
            plain.setText(item.code);
            plain.setTextSize(30);
            plain.setTypeface(Typeface.DEFAULT_BOLD);
            plain.setTextColor(0xFF1A202C);
            plain.setGravity(Gravity.CENTER);
            plain.setPadding(0, dp(20), 0, dp(20));
            box.addView(plain);
        }

        TextView tip = new TextView(this);
        tip.setText("把这一屏对着驿站的扫码枪或人工窗口即可，屏幕已调到最亮");
        tip.setTextSize(12);
        tip.setTextColor(0xFF8A94A6);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(10), 0, 0);
        box.addView(tip);

        com.google.android.material.button.MaterialButton copy =
                new com.google.android.material.button.MaterialButton(this, null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
        copy.setText("复制码值");
        copy.setAllCaps(false);
        copy.setTextSize(13);
        // 白底弹窗固定用深蓝字，避免深色主题下描边按钮变成浅蓝看不清
        copy.setTextColor(0xFF2757C4);
        copy.setOnClickListener(x -> {
            android.text.ClipboardManager cm =
                    (android.text.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setText(item.code);
            toast("已复制");
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        clp.topMargin = dp(14);
        copy.setLayoutParams(clp);
        box.addView(copy);

        TextView remove = new TextView(this);
        remove.setText("删除这条身份码");
        remove.setTextSize(12);
        remove.setTextColor(0xFFC53030);
        remove.setGravity(Gravity.CENTER);
        remove.setPadding(0, dp(14), 0, 0);
        box.addView(remove);

        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(box);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.white);
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            android.view.WindowManager.LayoutParams lp = window.getAttributes();
            lp.screenBrightness = 1f;
            window.setAttributes(lp);
        }
        remove.setOnClickListener(x -> {
            Identity.remove(item.platform, item.code);
            dialog.dismiss();
            refreshExpress();
            toast("已删除");
        });
        dialog.show();
    }

    private View withTop(View v, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        v.setLayoutParams(lp);
        return v;
    }

    private void renderExpressLoading(String nu) {
        LinearLayout box = expressView.findViewById(R.id.expressContent);
        box.removeAllViews();
        box.addView(hintCard("正在查询 " + nu, "稍等片刻，正在向快递服务获取物流轨迹"));
    }

    private void renderExpressError(final String nu, String message) {
        LinearLayout box = expressView.findViewById(R.id.expressContent);
        box.removeAllViews();
        box.addView(hintCard(message,
                "单号：" + nu + "\n微信 / 快递公司官网通常能查到，这里给两条出口"));

        // 快递100 的免费接口对相当一部分单号没有轨迹（未揽收、非合作快递、
        // 顺丰/京东需手机号校验）。与其让用户以为「这个 App 查不了」，
        // 不如给一条立刻能看到结果的出口——网页版走的是它自己的数据通道。
        TextView web = new TextView(this);
        web.setText("在浏览器查看完整物流 ›");
        web.setTextColor(color(R.color.brand));
        web.setTextSize(13);
        web.setPadding(dp(4), dp(14), dp(4), dp(10));
        web.setOnClickListener(x -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://m.kuaidi100.com/result.jsp?nu=" + Uri.encode(nu))));
            } catch (Exception e) {
                toast("没有可用的浏览器");
            }
        });
        box.addView(web);

        TextView copy = new TextView(this);
        copy.setText("跳转微信「搜一搜」查（自动复制单号）");
        copy.setTextColor(color(R.color.brand));
        copy.setTextSize(13);
        copy.setPadding(dp(4), dp(2), dp(4), dp(14));
        copy.setOnClickListener(x -> openWeChatWithNumber(nu));
        box.addView(copy);
    }

    /**
     * 复制单号并拉起微信，让用户在「搜一搜」里粘贴。
     *
     * 为什么不是直达某个小程序：微信不允许第三方 App 拉起别人的小程序，
     * URL Scheme / Link 必须由该小程序的所属账号在开放平台生成，我们拿不到。
     * 好在微信「搜一搜」本身就能查单号——顶部搜索框粘贴后直接出物流卡片，
     * 比进某个小程序再输一遍更省事，也不用绑定具体快递公司。
     */
    private void openWeChatWithNumber(String nu) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("快递单号", nu));
        }
        Intent wechat;
        try {
            wechat = getPackageManager().getLaunchIntentForPackage("com.tencent.mm");
        } catch (Exception e) {
            wechat = null;
        }
        if (wechat == null) {
            toast("未安装微信 · 单号已复制，可粘贴到浏览器或任意查询工具");
            return;
        }
        toast("单号已复制 · 在微信顶部搜索框粘贴，即可看到物流");
        try {
            startActivity(wechat);
        } catch (Exception e) {
            toast("打开微信失败，单号已复制");
        }
    }

    private void renderExpressResult(String nu, Express.Result r) {
        LinearLayout box = expressView.findViewById(R.id.expressContent);
        box.removeAllViews();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundResource(R.drawable.bg_header);
        head.setPadding(dp(18), dp(16), dp(18), dp(16));

        TextView state = new TextView(this);
        state.setText(r.stateText);
        state.setTextColor(Color.WHITE);
        state.setTextSize(19);
        state.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(state);

        TextView meta = new TextView(this);
        meta.setText(Express.nameOf(r.company) + " · " + nu);
        meta.setTextColor(0xCCFFFFFF);
        meta.setTextSize(12);
        meta.setPadding(0, dp(4), 0, 0);
        head.addView(meta);
        box.addView(head);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(16), dp(16), dp(16), dp(10));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(12);
        card.setLayoutParams(clp);

        for (int i = 0; i < r.steps.size(); i++) {
            Express.Step s = r.steps.get(i);
            boolean newest = i == 0;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout rail = new LinearLayout(this);
            rail.setOrientation(LinearLayout.VERTICAL);
            rail.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(18),
                    LinearLayout.LayoutParams.MATCH_PARENT);
            rail.setLayoutParams(rlp);

            View dot = new View(this);
            int size = newest ? 10 : 7;
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(size), dp(size));
            dlp.topMargin = dp(newest ? 5 : 7);
            dot.setLayoutParams(dlp);
            dot.setBackgroundColor(newest ? color(R.color.brand) : color(R.color.border));
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                dot.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_dot));
                dot.getBackground().setTint(newest ? color(R.color.brand) : color(R.color.text_hint));
            }
            rail.addView(dot);

            if (i < r.steps.size() - 1) {
                View line = new View(this);
                line.setBackgroundColor(color(R.color.border));
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                        Math.max(1, dp(1)), 0, 1f);
                vlp.topMargin = dp(3);
                line.setLayoutParams(vlp);
                rail.addView(line);
            }
            row.addView(rail);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = dp(10);
            texts.setLayoutParams(tlp);

            TextView ctx = new TextView(this);
            ctx.setText(s.context);
            ctx.setTextSize(13.5f);
            ctx.setTextColor(color(newest ? R.color.text_primary : R.color.text_secondary));
            if (newest) {
                ctx.setTypeface(Typeface.DEFAULT_BOLD);
            }
            texts.addView(ctx);

            TextView time = new TextView(this);
            time.setText(s.time);
            time.setTextSize(11);
            time.setTextColor(color(R.color.text_hint));
            time.setPadding(0, dp(3), 0, dp(newest ? 14 : 10));
            texts.addView(time);

            row.addView(texts);
            card.addView(row);
        }
        box.addView(card);

        MaterialButton again = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        again.setText("重新查询");
        again.setTextSize(13);
        again.setAllCaps(false);
        again.setOnClickListener(x -> doExpressQuery(nu));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        alp.topMargin = dp(12);
        again.setLayoutParams(alp);
        box.addView(again);
    }

    private TextView sectionTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(color(R.color.text_primary));
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private View hintCard(String title, String sub) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(18), dp(20), dp(18), dp(20));

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextSize(14);
        t1.setTextColor(color(R.color.text_primary));
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(t1);

        TextView t2 = new TextView(this);
        t2.setText(sub);
        t2.setTextSize(12);
        t2.setTextColor(color(R.color.text_hint));
        t2.setPadding(0, dp(6), 0, 0);
        t2.setLineSpacing(dp(3), 1f);
        card.addView(t2);
        return card;
    }

    // ================= 我的 =================

    /** 是否已被系统放行、不再受电池优化冻结 */
    private boolean ignoringBattery() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
            return true;
        }
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestIgnoreBattery() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
            toast("当前系统无需设置");
            return;
        }
        if (ignoringBattery()) {
            toast("已经在后台运行白名单里了");
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                toast("请到系统设置 → 电池 → 应用耗电管理，允许本应用后台运行");
            }
        }
    }

    /**
     * 跳各家的「自启动 / 后台运行」管辖页。
     *
     * 国产 ROM 的冻结比 AOSP 更狠：小米的「自启动」、华为的「应用启动管理」、
     * OPPO/vivo 的「后台冻结」都会在熄屏后掐掉闹钟，光申请电池优化白名单不够。
     * 这些页面没有统一入口，只能按包名逐个试，全失败就退回应用详情页让用户自己找。
     */
    private void openAutoStart() {
        String[][] targets = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"},
                {"com.samsung.android.sm", "com.samsung.android.sm.app.dashboard.SmartManagerDashBoardActivity"},
        };
        for (String[] t : targets) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(t[0], t[1]));
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
            toast("在「权限 / 电池」里允许后台运行与自启动");
        } catch (Exception e) {
            toast("请到系统设置里找到「江小科」，允许自启动与后台运行");
        }
    }

    private void showBackgroundHelp() {
        boolean ok = ignoringBattery();
        new MaterialAlertDialogBuilder(this)
                .setTitle("后台保活")
                .setMessage("系统为省电会冻结后台应用。冻结期间会话无法续期，回到前台就会出现「用着用着要重新登录」。\n\n建议两件事都做：\n1. 允许后台运行（关掉电池优化）\n2. 打开自启动 / 后台运行权限\n\n当前状态：" + (ok ? "已允许后台运行" : "仍受电池优化限制，建议点下面第一项"))
                .setNegativeButton("关闭", null)
                .setNeutralButton("自启动设置", (d, w) -> openAutoStart())
                .setPositiveButton("允许后台运行", (d, w) -> requestIgnoreBattery())
                .show();
    }

    private void bindProfile(View v) {
        com.google.android.material.switchmaterial.SwitchMaterial sw =
                v.findViewById(R.id.switchKeepLogin);
        sw.setChecked(Credential.enabled());
        sw.setOnCheckedChangeListener((b, on) -> {
            Credential.setEnabled(on);
            if (on) {
                KeepAlive.schedule(this);
            } else {
                // 关掉就不再后台续期；已经拿到的 Cookie 仍留着，本次会话照常用。
                // 记住的手机号也一起忘掉——「保持登录」关着却还留着号码，等于半个开关。
                KeepAlive.cancel(this);
                Session.forget();
            }
            refreshProfile();
            toast(on ? "已开启：会话过期后自动续期" : "已关闭：本机不再保存密码与手机号");
        });
        v.findViewById(R.id.btnLogin).setOnClickListener(x ->
                startActivity(new Intent(this, LoginActivity.class)));
        // 学校 2026-07 起密码登录要微信扫码+人脸实名：这里不再引导绑定密码，
        // 改为打开登录页（默认就是「微信扫码」页签）
        v.findViewById(R.id.btnBindPwd).setOnClickListener(x ->
                startActivity(new Intent(this, LoginActivity.class)));
        v.findViewById(R.id.btnLogout).setOnClickListener(x -> {
            if (!Jxut.isLoggedIn()) {
                toast("当前未登录");
                return;
            }
            new MaterialAlertDialogBuilder(this)
                    .setTitle("退出登录")
                    .setMessage("退出后需要重新输入学号密码与验证码。本机保存的凭据也会一并删除，之后不再自动续期。课表等本地数据会保留。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("退出", (d, w) -> {
                        Jxut.logout();
                        refreshProfile();
                        refreshHome();
                        toast("已退出登录");
                    })
                    .show();
        });
        v.findViewById(R.id.btnFeedback).setOnClickListener(x -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Bug反馈QQ群", FEEDBACK_QQ));
            }
            toast("QQ群 " + FEEDBACK_QQ + " 已复制，去 QQ 搜索加入");
        });
        v.findViewById(R.id.btnBackground).setOnClickListener(x -> showBackgroundHelp());
        v.findViewById(R.id.rowTheme).setOnClickListener(x -> openSettings());
        v.findViewById(R.id.rowNotify).setOnClickListener(x -> openSettings());
        v.findViewById(R.id.btnClear).setOnClickListener(x ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle("清除本地数据")
                        .setMessage("将删除本机保存的课表、电费记录、快递历史与登录状态，操作不可恢复。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清除", (d, w) -> {
                            Jxut.logout();
                            Store.remove("courses", "power_records", "express_history",
                                    "term_monday", "total_weeks", "url_schedule", "url_power", "url_portal",
                                    "phones", "identities", "cookies");
                            refreshProfile();
                            refreshHome();
                            toast("已清除本地数据");
                        })
                        .show());
    }

    /** Bug 反馈 QQ 群。点击这一行复制群号，不拉起 QQ —— 避免跳转失败时什么也不发生 */
    static final String FEEDBACK_QQ = "1121717044";

    private void refreshProfile() {
        if (profileView == null) {
            return;
        }
        TextView name = profileView.findViewById(R.id.profName);
        TextView sid = profileView.findViewById(R.id.profSid);
        String[] head = profileHeader(Jxut.isLoggedIn(), Jxut.sessionStale(),
                Jxut.name(), Jxut.studentId(), Session.resumeMode(), Session.autoLoginNeedsFace());
        name.setText(head[0]);
        String sidText = head[1];
        if (Jxut.sessionValid()) {
            long at = Store.getLong("login_at", 0);
            if (at > 0) {
                sidText += " · " + new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(at));
            }
        }
        sid.setText(sidText);
        TextView keepSub = profileView.findViewById(R.id.keepLoginSub);
        TextView bgSub = profileView.findViewById(R.id.backgroundSub);
        if (bgSub != null) {
            bgSub.setText(ignoringBattery()
                    ? "已允许后台运行 · 若熄屏后仍被冻结，点这里开自启动权限"
                    : "受限电池优化，可能被系统冻结后掉登录 · 点这里设置");
        }
        View bind = profileView.findViewById(R.id.btnBindPwd);
        View bindDivider = profileView.findViewById(R.id.bindPwdDivider);
        String ch = Session.channel();
        if (!Credential.enabled()) {
            keepSub.setText("已关闭 · 本机不保存密码，也不会记住手机号");
            bind.setVisibility(View.GONE);
            bindDivider.setVisibility(View.GONE);
        } else if (Credential.has()) {
            keepSub.setText(Session.autoLoginNeedsFace()
                    ? "已保存学号密码（系统密钥库加密）· 学校新规需微信扫码+人脸，自动重登已暂停"
                    : "已保存学号密码（系统密钥库加密）· 密码登录需按学校要求扫码+人脸验证");
            bind.setVisibility(View.GONE);
            bindDivider.setVisibility(View.GONE);
        } else {
            // 学校新规：密码/短信登录要扫码+人脸；扫码登录在公众号已绑定时只需确认授权
            if (Session.SMS.equals(ch) && Session.hasPhone()) {
                keepSub.setText("已记住手机号 " + Session.maskPhone(Session.phone())
                        + " · 会话过期后自动发码（学校新规可能需微信扫脸）");
            } else if (Session.QR.equals(ch)) {
                keepSub.setText("微信扫码登录 · 「江科」公众号已绑定并实人认证后，过期再扫一次点确认即可");
            } else {
                keepSub.setText("学校已启用微信扫码+人脸实名验证 · 推荐用微信扫码登录");
            }
            bind.setVisibility(View.VISIBLE);
            bindDivider.setVisibility(View.VISIBLE);
            TextView bindSub = profileView.findViewById(R.id.bindPwdSub);
            bindSub.setText(Session.QR.equals(ch)
                    ? "过期时打开「微信扫码」，扫一下点「确认授权」即可"
                    : "点这里打开「微信扫码」授权登录，无需每次刷脸");
        }
        TextView themeSub = profileView.findViewById(R.id.themeSub);
        if (themeSub != null) {
            themeSub.setText("当前：" + ThemeKit.spec(ThemeKit.current(this)).name
                    + " · 共 " + ThemeKit.specs().length + " 套配色");
        }
        TextView notifySub = profileView.findViewById(R.id.notifySub);
        if (notifySub != null) {
            int n = 0;
            if (NotifyPrefs.isClassEnabled(this)) n++;
            if (NotifyPrefs.isDailyEnabled(this)) n++;
            if (NotifyPrefs.isInfoEnabled(this)) n++;
            if (NotifyPrefs.isSeatEnabled(this)) n++;
            String s = "已开启 " + n + " 类提醒";
            if (NotifyPrefs.isIslandEnabled(this) && IslandOverlay.canShow(this)) {
                s += " · 灵动岛开";
            }
            int seats = SeatStore.pendingCount(this, System.currentTimeMillis());
            if (seats > 0) {
                s += " · 座位 " + seats + " 个";
            }
            notifySub.setText(s);
        }
        TextView ver = profileView.findViewById(R.id.aboutVersion);
        ver.setText("v" + versionName());
    }

    // ================= 通用 =================

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void openWeb(String url, String title) {
        openWeb(url, title, null);
    }

    /** after：登录回调落地后再往前一步，用于「换完票直接落到待办」这类场景 */
    private void openWeb(String url, String title, String after) {
        Intent i = new Intent(this, WebActivity.class);
        i.putExtra(WebActivity.EXTRA_URL, url);
        i.putExtra(WebActivity.EXTRA_TITLE, title);
        if (after != null) {
            i.putExtra(WebActivity.EXTRA_AFTER, after);
        }
        startActivity(i);
    }

    /** 校园服务大厅：学籍、缴费、借阅、成绩由原生接口渲染，其余模块一键直达 */
    private void openService() {
        startActivity(new Intent(this, ServiceActivity.class));
    }

    /**
     * 教务系统入口。
     *
     * 学校在微信端并没有给教务一个独立首页，课表页（/ksgl/stdSchedule/{周}）就是教务
     * 子系统的主界面，成绩、评教都是从这一页再往里走。所以这里用当前周直接打开它，
     * 而不是像以前那样在没有配置时退回门户首页——那会让「教务系统」和「校园门户」
     * 变成同一个页面。
     */
    private void openJw() {
        String custom = Store.get("url_schedule", "");
        if (custom != null && !custom.trim().isEmpty()) {
            openExternal(APP_URL_STORE("url_schedule"));
            return;
        }
        // 没登录就没法换票，浏览器只会被教务一路踢到门户首页（/portal/home），
        // 用户看到的是一个「登录超时」的壳。这里先把人送去登录，登录完自动接着打开。
        if (!Jxut.sessionValid() && !ZhengfangApi.hasSession()) {
            pendingJwAt = System.currentTimeMillis();
            toast("先登录校内账号，登录后会自动打开教务系统");
            startActivity(new Intent(this, LoginActivity.class));
            return;
        }
        // 浏览器和我们不共享 Cookie，把首页直接丢过去就是个登录页。
        // 先用门户登录态现换一个 code，把带 code 的地址交给浏览器 —— 它自己完成换票，
        // 用户落地就是已登录的教务系统，不用再扫一次码。
        toast("正在获取教务登录态…");
        new Thread(() -> {
            String launch = ZhengfangApi.browserLaunchUrl();
            // 换票链路被踢回门户首页 = 门户会话过期。这时开浏览器只会落到登录页，
            // 不如当场提示重新登录，登录完再走一次换票。
            if (ZhengfangApi.isPortalLogin(launch)) {
                runOnUiThread(() -> {
                    pendingJwAt = System.currentTimeMillis();
                    toast("门户登录已过期，重新登录后会自动打开教务系统");
                    startActivity(new Intent(this, LoginActivity.class));
                });
                return;
            }
            runOnUiThread(() -> openExternal(launch != null ? launch : ZhengfangApi.MAIN));
        }, "jw-launch").start();
    }

    /** 丢给系统浏览器：老 JSP 站的表单 POST 只有在真浏览器里才靠得住 */
    private void openExternal(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Log.w("JXK", "openExternal failed: " + e);
            toast("没找到可用的浏览器，长按入口可以在应用内打开");
        }
    }

    /** 长按走这条：应用内打开，适合快速扫一眼课表，不跳出 App */
    /**
     * 请假 / 审批入口。
     *
     * 这套系统（泛微 eteams）用 token 而不是门户 Cookie，直接把地址丢给 WebView 会看到
     * 统一认证登录页。所以先用门户登录态换一个带 code 的回调地址再打开 —— WebView 自己
     * 完成最后一步换票，落地就是已登录的待办列表。
     *
     * 换不到票（门户会话过期）时退回原始地址：页面会自己跳统一认证页，用户能在那儿
     * 用账号密码登录，总比什么都不发生强。
     */
    private void openLeave() {
        if (!Jxut.sessionValid()) {
            pendingLeaveAt = System.currentTimeMillis();
            toast(Jxut.isLoggedIn() ? "登录已过期，登录后会自动打开请假系统" : "先登录校内账号，登录后会自动打开请假系统");
            startActivity(new Intent(this, LoginActivity.class));
            return;
        }
        toast("正在打开请假系统…");
        new Thread(() -> {
            String launch = LeaveApi.launchUrl();
            if (launch == null) {
                // 换票失败常是「令牌刚轮换、这一刻对不上」，未必真过期。
                // 先补走一遍 OAuth 再换一次，能救回来的就不打扰用户。
                try {
                    Jxut.prepare();
                } catch (Exception ignored) {
                }
                launch = LeaveApi.launchUrl();
            }
            Log.i("JXK", "leave launch=" + (launch == null ? "null(未换到票)" : "ok"));
            final String target = launch;
            runOnUiThread(() -> {
                if (target != null) {
                    // 换完票 eteams 默认落在它的「应用」首页，用户点的是请假，
                    // 想看的是待办，所以补一步直接进待办列表。
                    openWeb(target, "请假", LeaveApi.TODO);
                    return;
                }
                // 以前这里无条件送登录页：如果用户其实「标志是已登录、服务端不认」，
                // 就会在「点请假 → 登录页 → 回来 → 点请假」之间来回打转，
                // 观感就是「一直让我登录，还退不出去」。
                // 改成给选择，用户随时能取消；只有他点了重新登录才记住待办。
                new MaterialAlertDialogBuilder(this)
                        .setTitle("请假系统暂时打不开")
                        .setMessage("门户没给出有效的免登录票据，通常是登录状态在服务端已失效。\n\n可以重新登录一次再进；也可以先取消，等会儿再试。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("重新登录", (d, w) -> {
                            pendingLeaveAt = System.currentTimeMillis();
                            toast("登录后会自动打开请假系统");
                            startActivity(new Intent(this, LoginActivity.class));
                        })
                        .show();
            });
        }, "leave-launch").start();
    }

    private void openJwInApp() {
        String custom = Store.get("url_schedule", "");
        if (custom != null && !custom.trim().isEmpty()) {
            openWeb(APP_URL_STORE("url_schedule"), "教务系统");
            return;
        }
        // 门户会话过期不代表教务进不去：正方有自己的 JSESSIONID，
        // 只要它还在就直接打开课表页，让正方自己管自己的登录态。
        // 以前这里只看门户登录标记，结果同步能拿到 19 门课、点入口却被赶去登录页。
        if (!Jxut.sessionValid() && !ZhengfangApi.hasSession()) {
            toast("请先登录校内账号");
            startActivity(new Intent(this, LoginActivity.class));
            return;
        }
        // 开正方的框架页而不是内嵌的 xskb_list.do：后者在浏览器式直连时会被判
        // 「登录超时」（原生 HttpClient 反而能过），而框架页在同样 Cookie 下能正常返回，
        // 由正方自己的页面去加载课表，入口就不会是一片 JSON。
        openWeb(ZhengfangApi.MAIN, "教务系统");
    }

    private String APP_URL_STORE(String key) {
        String s = Store.get(key, "");
        if (s == null || s.trim().isEmpty()) {
            return Jxut.APP_URL;
        }
        if (!s.startsWith("http")) {
            s = Jxut.BASE + (s.startsWith("/") ? "" : "/") + s;
        }
        return s;
    }

    private void editUrl(String key, String title, String defUrl) {
        EditText input = new EditText(this);
        input.setTextSize(13);
        input.setBackgroundResource(R.drawable.bg_input);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setText(Store.get(key, ""));
        input.setHint(defUrl);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), dp(4));
        wrap.addView(input);

        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage("默认打开校园应用首页。若已知学校该功能的直达地址，可在此固定下来，方便一键进入。")
                .setView(wrap)
                .setNegativeButton("取消", null)
                .setNeutralButton("恢复默认", (d, w) -> {
                    Store.remove(key);
                    toast("已恢复默认");
                })
                .setPositiveButton("保存", (d, w) -> {
                    String s = input.getText().toString().trim();
                    if (s.isEmpty()) {
                        Store.remove(key);
                    } else {
                        Store.put(key, s);
                    }
                    toast("已保存");
                })
                .show();
    }

    private EditText field(String hint, String value, int inputType, LinearLayout parent) {
        parent.addView(label(hint));
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(inputType);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setBackgroundResource(R.drawable.bg_input);
        e.setPadding(dp(14), dp(11), dp(14), dp(11));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(2);
        e.setLayoutParams(lp);
        parent.addView(e);
        return e;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(color(R.color.text_hint));
        t.setPadding(0, dp(10), 0, 0);
        return t;
    }

    private Spinner spinner(String[] items, int selected) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        if (selected >= 0 && selected < items.length) {
            sp.setSelection(selected);
        }
        return sp;
    }

    private int color(int res) {
        return ThemeKit.color(this, res);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private int selectableBackground() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.0.0";
        }
    }
}
