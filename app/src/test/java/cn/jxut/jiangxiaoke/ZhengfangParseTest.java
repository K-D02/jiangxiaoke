package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 正方教务课表解析的回归测试。
 *
 * 样本是真实抓下来的 xskb_list.do 页面（已脱敏为真实结构：一格多课、单双周、
 * 隐藏块带老师和 [01-02节]）。解析一旦改坏，这里会直接报出少了哪几门。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ZhengfangParseTest {

    private List<Course> list;

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        list = ZhengfangApi.parse(resource("zf_timetable.html"));
    }

    private String resource(String name) {
        try {
            InputStream is = getClass().getClassLoader().getResourceAsStream(name);
            assertNotNull("缺少测试样本 " + name, is);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            is.close();
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Course find(String name, int day, int start) {
        for (Course c : list) {
            if (c.name.equals(name) && c.day == day && c.start == start) {
                return c;
            }
        }
        return null;
    }

    /** 真实页面一共 19 个课程块；少一个就说明有课被吞了 */
    @Test
    public void periodTimesFromRealPage() {
        ClassTime.PeriodTable pt = ZhengfangApi.parsePeriodTimes(resource("zf_timetable.html"));
        assertTrue(pt.hasAny());
        // 样本页每一行行首写着真实节次时间：08:20-09:50 / 10:10-11:40 / 14:00-15:30 / 15:50-17:20 / 19:00-20:30
        assertEquals(8 * 60 + 20, pt.start[1]);
        assertEquals(9 * 60 + 50, pt.end[2]);
        assertEquals(10 * 60 + 10, pt.start[3]);
        assertEquals(11 * 60 + 40, pt.end[4]);
        assertEquals(14 * 60, pt.start[5]);
        assertEquals(15 * 60 + 30, pt.end[6]);
        assertEquals(15 * 60 + 50, pt.start[7]);
        assertEquals(17 * 60 + 20, pt.end[8]);
        assertEquals(19 * 60, pt.start[9]);
        assertEquals(20 * 60 + 30, pt.end[10]);
        assertEquals(12 * 60 + 20, pt.start[11]);
        assertEquals(14 * 60, pt.end[12]);
    }

    @Test
    public void periodRangeReadsChineseSectionNames() {
        assertArrayEquals(new int[]{1, 2}, ZhengfangApi.periodRange("第一二节 <br/> 08:20-09:50"));
        assertArrayEquals(new int[]{3, 4}, ZhengfangApi.periodRange("第三四节 10:10-11:40"));
        assertArrayEquals(new int[]{5, 6}, ZhengfangApi.periodRange("第五六节 14:00-15:30"));
        assertArrayEquals(new int[]{9, 10}, ZhengfangApi.periodRange("第九十节 19:00-20:30"));
        assertArrayEquals(new int[]{11, 12}, ZhengfangApi.periodRange("中午第十一十二节 12:20-14:00"));
        assertNull(ZhengfangApi.periodRange("星期一"));
    }

    @Test
    public void parsesEveryBlock() {
        assertEquals(19, list.size());
    }

    @Test
    public void readsNameRoomTeacher() {
        Course c = find("操作系统", 1, 1);
        assertNotNull(c);
        assertEquals(2, c.end);
        assertEquals("J10-313", c.room);
        assertEquals("吴嘉伟", c.teacher);
        assertEquals("1-17", c.weeks);
    }

    /** 一格塞两门课（单周一门、双周另一门）必须拆成两条，不能只留一条 */
    @Test
    public void splitsTwoCoursesInOneCell() {
        Course odd = find("数据库系统原理与应用", 2, 1);
        Course even = find("前端技术", 2, 1);
        assertNotNull(odd);
        assertNotNull(even);
        assertEquals("1,3,5,7,9,11,13,15,17单", odd.weeks);
        assertEquals("2,4,6,8,10,12,14,16双", even.weeks);
        assertEquals("J10-303", odd.room);
        assertEquals("S1-401", even.room);
        assertEquals("曾历", odd.teacher);
        assertEquals("钟实", even.teacher);
        assertTrue(odd.activeIn(15));
        assertTrue(!odd.activeIn(16));
        assertTrue(even.activeIn(16));
        assertTrue(!even.activeIn(15));
    }

    /** 同一门课出现在不同大节，应是两条（各自有独立课位），且节次来自隐藏块的 [xx-xx节] */
    @Test
    public void periodComesFromHiddenBlock() {
        Course c = find("WEB程序开发", 3, 1);
        assertNotNull(c);
        assertEquals(2, c.end);
        assertEquals("5-17", c.weeks);

        Course c2 = find("WEB程序开发", 5, 3);
        assertNotNull(c2);
        assertEquals(4, c2.end);
        assertEquals("J10-314", c2.room);
    }

    @Test
    public void everyCourseHasValidSlot() {
        for (Course c : list) {
            assertTrue(c.name, c.day >= 1 && c.day <= 7);
            assertTrue(c.name, c.start >= 1 && c.start <= 12);
            assertTrue(c.name, c.end >= c.start);
            assertTrue(c.name, !c.name.contains("-"));
        }
    }

    @Test
    public void normalizeWeeksHandlesRealForms() {
        assertEquals("1-17", ZhengfangApi.normalizeWeeks("1-17(周)"));
        assertEquals("1,3,5,7,9,11,13,15,17单",
                ZhengfangApi.normalizeWeeks("1,3,5,7,9,11,13,15,17(单周)"));
        assertEquals("2,4,6,8,10,12,14,16双",
                ZhengfangApi.normalizeWeeks("2,4,6,8,10,12,14,16(双周)"));
        // 带 [01-02节] 的也不能把节次混进周次
        assertEquals("1-17", ZhengfangApi.normalizeWeeks("1-17(周)[01-02节]"));
        assertEquals("", ZhengfangApi.normalizeWeeks(""));
    }

    @Test
    public void periodsBracketReadsSection() {
        int[] p = ZhengfangApi.periodsBracket("1-17(周)[01-02节]");
        assertNotNull(p);
        assertEquals(1, p[0]);
        assertEquals(2, p[1]);
        int[] q = ZhengfangApi.periodsBracket("1-17(周)[09-10节]");
        assertEquals(9, q[0]);
        assertEquals(10, q[1]);
        assertNull(ZhengfangApi.periodsBracket("1-17(周)"));
    }

    /** SSO 那条链是 meta refresh 跳转，302 跟随抓不到，必须能解析出来 */
    @Test
    public void metaRefreshResolvesAgainstBase() {
        // 真实链路：sso/api 在 jxut 域名下吐回这个 meta，相对地址按它自己的 origin 解析
        String api = "https://jxut.educationgroup.cn/sso/api?client_id=A0024&response_type=code";
        String html = "<html><head><meta http-equiv=\"refresh\" "
                + "content=\"0; url=/sso/auth?redirect=%2Fapi%3Fclient_id%3DA0024\"></head></html>";
        String next = ZhengfangApi.metaRefresh(html, api);
        assertEquals("https://jxut.educationgroup.cn/sso/auth?redirect=%2Fapi%3Fclient_id%3DA0024", next);
        assertNull(ZhengfangApi.metaRefresh("<html></html>", api));
    }

    @Test
    public void loginPageIsDetected() {
        assertTrue(ZhengfangApi.isLoginPage("<input id=\"userPassword\">", "https://jw/x"));
        assertTrue(ZhengfangApi.isLoginPage("x", "https://jxut.educationgroup.cn/sso/auth"));
        assertTrue(!ZhengfangApi.isLoginPage("<table id=\"kbtable\">", "https://jw/x"));
    }

    @Test
    public void portalHomeMeansNeedLogin() {
        // 未登录 / 门户会话过期时，换票链路最后都停在这个地址；识别不出来就会把用户
        // 丢进浏览器里的门户首页，看到的还是「登录」两个字
        assertTrue(ZhengfangApi.isPortalLogin("https://jxut.educationgroup.cn/portal/home"));
        assertTrue(ZhengfangApi.isPortalLogin(
                "https://jxut.educationgroup.cn/portal/home?redirect=%2Fsso"));
        assertTrue(!ZhengfangApi.isPortalLogin(
                "https://jw.educationgroup.cn/jxkjxy_jsxsd/xskb/xskb_list.do"));
        assertTrue(!ZhengfangApi.isPortalLogin(null));
    }

    @Test
    public void ssoAuthLoginPageAlsoMeansNeedLogin() {
        // 门户会话过期时换票会停在 /sso/auth?redirect=/api?client_id=A0024...，
        // 不是 /portal/home。以前只认后者，浏览器被丢到登录页，用户看到的就是
        // 「教务系统又要重新登录」。
        assertTrue(ZhengfangApi.isPortalLogin(
                "https://jxut.educationgroup.cn/sso/auth?redirect=%2Fapi%3Fclient_id%3DA0024"));
        // 正常换票中转：带 code 的回调不能被当成未登录
        assertTrue(!ZhengfangApi.isPortalLogin(
                "https://jw.educationgroup.cn/jxkjxy/Logon.do?method=logonByZJ&code=abc123"));
        // 纯净的 /sso/auth 同样是登录页
        assertTrue(ZhengfangApi.isPortalLogin(
                "https://jxut.educationgroup.cn/sso/auth"));
    }
}