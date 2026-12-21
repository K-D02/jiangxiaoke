package cn.jxut.jiangxiaoke;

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

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 桌面小组件的数据：今天几节、下一节是哪天 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class WidgetDataTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Timetable.setTermMonday("2026-09-07");
        Timetable.setTotalWeeks(17);
    }

    private static Course course(String name, int day, int start, String weeks) {
        Course c = new Course();
        c.name = name;
        c.day = day;
        c.start = start;
        c.end = start + 1;
        c.weeks = weeks;
        c.room = "J10-101";
        return c;
    }

    private static Calendar date(int y, int m, int d) {
        Calendar c = Calendar.getInstance();
        c.set(y, m - 1, d, 8, 0, 0);
        return c;
    }

    @Test
    public void todayOnlyIncludesActiveCourses() {
        List<Course> all = new ArrayList<>();
        all.add(course("高数", 1, 1, "1,3,5"));
        all.add(course("英语", 1, 3, "2,4,6"));
        assertEquals(1, WidgetData.lessonsOn(all, 1, 1).size());
        assertEquals("高数", WidgetData.lessonsOn(all, 1, 1).get(0).name);
        assertEquals("英语", WidgetData.lessonsOn(all, 2, 1).get(0).name);
        assertEquals("高数", WidgetData.lessonsOn(all, 3, 1).get(0).name);
    }

    @Test
    public void oddAndEvenWeekExpressions() {
        Course odd = course("单周课", 1, 1, "单周");
        Course even = course("双周课", 1, 3, "双周");
        org.junit.Assert.assertTrue(odd.activeIn(3));
        org.junit.Assert.assertFalse(odd.activeIn(4));
        org.junit.Assert.assertTrue(even.activeIn(4));
        org.junit.Assert.assertFalse(even.activeIn(3));
    }

    @Test
    public void sortedByPeriod() {
        List<Course> all = new ArrayList<>();
        all.add(course("晚课", 1, 7, ""));
        all.add(course("早课", 1, 1, ""));
        List<Course> today = WidgetData.lessonsOn(all, 1, 1);
        assertEquals("早课", today.get(0).name);
        assertEquals("晚课", today.get(1).name);
    }

    @Test
    public void nextLessonLooksIntoFollowingDays() {
        List<Course> all = new ArrayList<>();
        all.add(course("周三的课", 3, 3, ""));
        // 2026-09-08 是周二，下一节在 9/9（周三），相差 1 天
        WidgetData.Next next = WidgetData.findNext(all, date(2026, 9, 8), 7);
        assertNotNull(next.course);
        assertEquals(1, next.days);
        assertEquals("周三的课", next.course.name);
    }

    @Test
    public void nextLabelReadsNaturally() {
        Course c = course("操作系统", 1, 1, "");
        assertEquals("今天 · 第 1-2 节 · 操作系统",
                WidgetData.nextLabel(date(2026, 9, 7), 0, c));
        assertEquals("明天 · 第 1-2 节 · 操作系统",
                WidgetData.nextLabel(date(2026, 9, 7), 1, c));
        assertEquals("接下来没有课", WidgetData.nextLabel(date(2026, 9, 7), -1, null));
    }

    @Test
    public void noLessonWithinWindowReturnsNull() {
        List<Course> all = new ArrayList<>();
        all.add(course("很远的课", 1, 1, "17"));
        assertNull(WidgetData.findNext(all, date(2026, 9, 8), 3).course);
    }

    @Test
    public void offsetLabelSpeaksHuman() {
        assertEquals("今天", WidgetData.offsetLabel(0));
        assertEquals("昨天", WidgetData.offsetLabel(-1));
        assertEquals("明天", WidgetData.offsetLabel(1));
        assertEquals("3 天前", WidgetData.offsetLabel(-3));
        assertEquals("5 天后", WidgetData.offsetLabel(5));
    }

    @Test
    public void offsetIsClampedToThirtyDays() {
        // 连点箭头不能把偏移刷到几百天——那既没意义，也会算出离谱的周次
        assertEquals(30, WidgetData.clampDayOffset(31));
        assertEquals(-30, WidgetData.clampDayOffset(-31));
        assertEquals(7, WidgetData.clampDayOffset(7));
    }

    @Test
    public void daySubtitleLeadsWithWhichDay() {
        assertEquals("今天 · 第 15 周 · 4 节课", WidgetData.daySubtitle(0, 15, 4, true));
        assertEquals("昨天 · 第 15 周 · 没课", WidgetData.daySubtitle(-1, 15, 0, true));
        assertEquals("2 天后 · 第 16 周 · 3 节课", WidgetData.daySubtitle(2, 16, 3, true));
        assertEquals("不在本学期内", WidgetData.daySubtitle(0, 18, 0, false));
        assertTrue(WidgetData.daySubtitle(3, 18, 0, false).contains("不在本学期内"));
    }

    @Test
    public void dayTitleIsCompactEnoughForHomeScreen() {
        // 桌面宽度有限，日期用 MM/dd，避免「12月9日」把标题挤成省略号
        assertEquals("周三 · 09/09", WidgetData.dayTitle(date(2026, 9, 9)));
        assertEquals("周一 · 09/07", WidgetData.dayTitle(date(2026, 9, 7)));
    }

    @Test
    public void widgetDayLandsOnRequestedDate() {
        List<Course> all = new ArrayList<>();
        all.add(course("周一的课", 1, 1, ""));
        all.add(course("周三的课", 3, 3, ""));
        // 2026-09-11 是周五：翻到这天应该没课；翻回 9/7 周一则看得到周一的课
        Calendar fri = date(2026, 9, 11);
        assertEquals(0, WidgetData.lessonsOn(all, Timetable.weekOf(fri),
                Timetable.dayOfWeekOf(fri)).size());
        Calendar mon = date(2026, 9, 7);
        assertEquals("周一的课", WidgetData.lessonsOn(all, Timetable.weekOf(mon),
                Timetable.dayOfWeekOf(mon)).get(0).name);
    }
}
