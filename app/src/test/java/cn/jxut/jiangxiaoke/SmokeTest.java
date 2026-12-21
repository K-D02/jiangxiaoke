package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import cn.jxut.jiangxiaoke.widget.ChartView;
import cn.jxut.jiangxiaoke.widget.TimetableView;

/**
 * 启动冒烟测试：在真实 Android 运行时中装载 MainActivity，逐个切换 5 个页面，
 * 用于捕获布局加载 / 空指针 / 自定义控件构造等启动期崩溃。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SmokeTest {

    @Test
    public void appLaunchesAndSwitchesAllTabs() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertNotNull(activity);

        FrameLayout content = activity.findViewById(R.id.content);
        assertNotNull(content);

        com.google.android.material.bottomnavigation.BottomNavigationView nav =
                activity.findViewById(R.id.nav);
        assertNotNull(nav);

        int[] tabs = {
                R.id.tab_schedule, R.id.tab_power, R.id.tab_express,
                R.id.tab_profile, R.id.tab_home
        };
        for (int id : tabs) {
            nav.setSelectedItemId(id);
            assertTrue("切换页面后应至少有一个子 View", content.getChildCount() > 0);
        }

        // 课表控件应能正常测量与绘制
        TimetableView timetable = activity.findViewById(R.id.timetable);
        if (timetable != null) {
            timetable.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            assertTrue(timetable.getMeasuredHeight() > 0);
        }

        // 电费图表应能正常测量
        ChartView chart = activity.findViewById(R.id.powerChart);
        if (chart != null) {
            chart.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(450, View.MeasureSpec.EXACTLY));
            assertTrue(chart.getMeasuredHeight() > 0);
        }
    }

    @Test
    public void loginActivityInflates() {
        AppCompatActivity login = Robolectric.buildActivity(LoginActivity.class).setup().get();
        assertNotNull(login.findViewById(R.id.loginSid));
        assertNotNull(login.findViewById(R.id.loginCaptchaImage));
        assertNotNull(login.findViewById(R.id.loginButton));
    }

    @Test
    public void courseWeekMatching() {
        Course c = new Course();
        c.name = "高等数学";
        c.day = 1;
        c.start = 1;
        c.end = 2;
        c.weeks = "1-8,10-16";
        assertTrue(c.activeIn(1));
        assertTrue(c.activeIn(8));
        assertTrue(!c.activeIn(9));
        assertTrue(c.activeIn(16));
        assertTrue(!c.activeIn(17));

        Course every = new Course();
        every.weeks = "";
        assertTrue(every.activeIn(5));
    }

    @Test
    public void expressCompanyDetection() {
        assertTrue("shunfeng".equals(Express.detect("SF1234567890")));
        assertTrue("jtexpress".equals(Express.detect("JT000123456789")));
        assertTrue("jd".equals(Express.detect("JDV12345678901")));
        assertTrue(Express.detect("").isEmpty());
    }

    @Test
    public void passwordHashMatchesPlatformRule() {
        // 平台规则：password = SHA256( Base64(明文) )
        String b64 = android.util.Base64.encodeToString(
                "test123".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP);
        String h = Jxut.sha256(b64);
        assertNotNull(h);
        assertTrue(h.length() == 64);
    }
}
