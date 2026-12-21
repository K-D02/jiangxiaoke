package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 同步缺课的回归测试：抓几周、怎么去重、抓不全时怎么保住老数据 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ScheduleSyncTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Store.remove("courses");
        Timetable.setTermMonday("2026-09-07");
        Timetable.setTotalWeeks(17);
    }

    private static String cell(String id, String name, String jc, String zc, String room, int xq) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("kcmc", name);
            o.put("jc", jc);
            o.put("zc", zc);
            o.put("jsmc", room);
            o.put("xm", "老师");
            o.put("xq", String.valueOf(xq));
        } catch (Exception ignored) {
        }
        return JSONObject.quote(o.toString());
    }

    private static String html(String[][] cells) {
        StringBuilder sb = new StringBuilder("var course = [");
        for (int d = 0; d < cells.length; d++) {
            if (d > 0) {
                sb.append(',');
            }
            sb.append('[');
            for (int p = 0; p < cells[d].length; p++) {
                if (p > 0) {
                    sb.append(',');
                }
                sb.append(cells[d][p] == null ? "\"\"" : cells[d][p]);
            }
            sb.append(']');
        }
        return sb.append("];").toString();
    }

    private static String[][] blank() {
        String[][] g = new String[7][10];
        for (String[] row : g) {
            Arrays.fill(row, "");
        }
        return g;
    }

    @Test
    public void sampleWeeksCoverEverySingleWeek() {
        int[] weeks = ScheduleApi.sampleWeeks(15, 17);
        assertEquals("必须逐周抓，采样会漏掉用户要看的那一周", 17, weeks.length);
        assertEquals(1, weeks[0]);
        assertEquals(17, weeks[weeks.length - 1]);
        boolean has16 = false;
        for (int w : weeks) {
            if (w == 15) {
                has16 = true;
            }
        }
        assertTrue("当前周必须在内", has16);
        // 关键回归：当前第 15 周时，旧的 8 点采样恰好漏掉第 16 周
        assertEquals(16, weeks[15]);
    }

    @Test
    public void mergeKeepsEveryWeekOfSameCourse() {
        Course a = new Course();
        a.serverId = "ID-1";
        a.name = "满课";
        a.day = 1;
        a.start = 1;
        a.end = 2;
        a.weeks = "15";
        Course b = new Course();
        b.serverId = "ID-1";
        b.name = "满课";
        b.day = 1;
        b.start = 1;
        b.end = 2;
        b.weeks = "16-17";
        ScheduleApi.SyncReport report = new ScheduleApi.SyncReport(new int[]{15, 16});
        ScheduleApi.mergeInto(report, a);
        ScheduleApi.mergeInto(report, b);
        assertEquals("同一门课在多周出现只留一条", 1, report.courses.size());
        assertEquals("但周次要并起来，不能只剩第 15 周", "15-17", report.courses.get(0).weeks);
        org.junit.Assert.assertTrue(report.courses.get(0).activeIn(16));
    }

    @Test
    public void ofDayFollowsIgnoreWeeksSwitch() {
        // 课程设计只在第15周（zc=,15,），第16周教务网页仍显示它
        Course c = new Course();
        c.name = "单片机原理及应用课程设计";
        c.day = 2;
        c.start = 3;
        c.end = 4;
        c.weeks = ",15,";
        List<Course> all = new ArrayList<>();
        all.add(c);
        Timetable.save(all);

        assertEquals("精确模式：第16周不显示这门", 0, Timetable.ofDay(2, 16, false).size());
        assertEquals("与教务网页一致模式：第16周也显示", 1, Timetable.ofDay(2, 16, true).size());
        assertEquals("第15周两种模式都显示", 1, Timetable.ofDay(2, 15, false).size());
    }

    @Test
    public void maxWeekDetectsTermLengthFromServerData() {
        assertEquals(17, Timetable.maxWeekOf("1-17"));
        assertEquals(17, Timetable.maxWeekOf("1,3,5,7,9,11,13,15,17"));
        assertEquals(0, Timetable.maxWeekOf(""));
    }

    @Test
    public void unionWeeksCompressesRanges() {
        assertEquals("1-17", ScheduleApi.unionWeeks("1-15", "16-17"));
        assertEquals("1,3,5,7", ScheduleApi.unionWeeks("1,3", "5,7"));
        assertEquals("", ScheduleApi.unionWeeks("", "1-17"));
    }

    @Test
    public void sampleWeeksStayInsideTerm() {
        int[] weeks = ScheduleApi.sampleWeeks(20, 5);
        for (int w : weeks) {
            assertTrue(w >= 1 && w <= 5);
        }
    }

    @Test
    public void periodsUnderstandBothFormats() {
        assertArrayEquals(new int[]{1, 2}, ScheduleApi.periods("0102", 9));
        assertArrayEquals(new int[]{3, 3}, ScheduleApi.periods("03", 9));
        assertArrayEquals(new int[]{5, 6}, ScheduleApi.periods("5-6", 9));
        assertArrayEquals(new int[]{11, 12}, ScheduleApi.periods("1112", 9));
        assertArrayEquals(new int[]{9, 9}, ScheduleApi.periods("", 9));
    }

    private static void assertArrayEquals(int[] a, int[] b) {
        assertEquals(a[0], b[0]);
        assertEquals(a[1], b[1]);
    }

    @Test
    public void normalizeWeeksFallsBackToExactList() {
        assertEquals("1-17", ScheduleApi.normalizeWeeks("1-17周", ",1,2,3,"));
        assertEquals("1,3,5", ScheduleApi.normalizeWeeks("奇怪的写法", ",1,3,5,"));
    }

    @Test
    public void sameIdCanOccupyTwoSlotsInOneDay() {
        String[][] g = blank();
        g[0][0] = cell("SAME", "高等数学", "0102", "1-17", "A101", 1);
        g[0][1] = g[0][0];
        g[0][4] = cell("SAME", "高等数学", "0910", "1-17", "B205", 1);
        g[0][5] = g[0][4];
        List<Course> list = ScheduleApi.parse(html(g));
        assertEquals("同一 id 上午和晚上各一次，不能吞掉一节", 2, list.size());
        assertEquals(1, list.get(0).start);
        assertEquals(9, list.get(1).start);
    }

    @Test
    public void sameNameDifferentRoomAndWeeksAreDifferentCourses() {
        String[][] g = blank();
        g[1][0] = cell("A", "数据库", "0102", "1,3,5", "A101", 2);
        g[1][4] = cell("B", "数据库", "0102", "2,4,6", "B202", 2);
        List<Course> list = ScheduleApi.parse(html(g));
        assertEquals(2, list.size());
    }

    @Test
    public void realTermPageParsesAllTwelveCourses() throws Exception {
        InputStream in = getClass().getClassLoader().getResourceAsStream("schedule_sample.html");
        assertTrue("测试样本没打进包", in != null);
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) {
            sb.append(line).append('\n');
        }
        r.close();
        List<Course> list = ScheduleApi.parse(sb.toString());
        assertEquals("教务页面里有 12 个不同课位，一个都不能少", 12, list.size());
        for (Course c : list) {
            assertFalse(c.name.isEmpty());
            assertTrue(c.start >= 1 && c.end <= 12);
            assertFalse(c.weeks.isEmpty());
        }
    }

    @Test
    public void incompleteFetchKeepsOldCourses() {
        Course a = new Course();
        a.name = "操作系统";
        a.day = 1;
        a.start = 1;
        a.end = 2;
        a.weeks = "1-17";
        Course b = new Course();
        b.name = "数据库";
        b.day = 2;
        b.start = 3;
        b.end = 4;
        b.weeks = "1-17";
        List<Course> old = new ArrayList<>();
        old.add(a);
        old.add(b);
        Timetable.save(old);

        List<Course> partial = new ArrayList<>();
        Course a2 = new Course();
        a2.name = "操作系统";
        a2.day = 1;
        a2.start = 1;
        a2.end = 2;
        a2.weeks = "1-17";
        partial.add(a2);

        Timetable.MergeResult kept = Timetable.mergeWithServer(partial, false);
        assertEquals("抓取不完整时旧课必须留着", 2, kept.list.size());
        assertEquals(1, kept.keptStale);

        Timetable.MergeResult fresh = Timetable.mergeWithServer(partial, true);
        assertEquals("抓取完整时才允许删掉教务已移除的课", 1, fresh.list.size());
    }

    @Test
    public void courseKeyDistinguishesRoomAndWeeks() {
        Course a = new Course();
        a.name = "英语";
        a.day = 1;
        a.start = 1;
        a.end = 2;
        a.room = "A101";
        Course b = new Course();
        b.name = "英语";
        b.day = 1;
        b.start = 1;
        b.end = 2;
        b.room = "B202";
        assertFalse("单双周换教室是两门，不能并掉", a.key().equals(b.key()));
        b.room = "A101";
        b.weeks = "1,3,5";
        a.weeks = "2,4,6";
        assertFalse("周次不同也不能并", a.key().equals(b.key()));
    }
}
