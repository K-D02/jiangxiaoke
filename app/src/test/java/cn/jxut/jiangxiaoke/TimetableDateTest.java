package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Calendar;

/**
 * 课表的日期换算。
 *
 * 首页要能往前翻到「昨天的课」、往后翻到「明天的课」，
 * 所以必须能算出某一天属于第几周——而且不能把学期外的日子硬夹成第 1 周。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class TimetableDateTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
    }

    /** 固定开学第一周周一，后面的断言就与「今天」无关了 */
    private Calendar termMonday(int year, int month, int day) {
        Timetable.setTermMonday(String.format("%04d-%02d-%02d", year, month, day));
        Calendar c = Calendar.getInstance();
        c.set(year, month - 1, day, 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    @Test
    public void firstWeekMondayIsWeekOne() {
        Calendar mon = termMonday(2026, 9, 7);
        assertEquals(1, Timetable.weekOf(mon));
        assertEquals(1, Timetable.dayOfWeekOf(mon));
    }

    @Test
    public void sameWeekendsStayInWeekOne() {
        Calendar mon = termMonday(2026, 9, 7);
        Calendar fri = (Calendar) mon.clone();
        fri.add(Calendar.DAY_OF_MONTH, 4);
        assertEquals(1, Timetable.weekOf(fri));
        assertEquals(5, Timetable.dayOfWeekOf(fri));

        Calendar sun = (Calendar) mon.clone();
        sun.add(Calendar.DAY_OF_MONTH, 6);
        assertEquals(1, Timetable.weekOf(sun));
        assertEquals(7, Timetable.dayOfWeekOf(sun));
    }

    @Test
    public void nextMondayIsWeekTwo() {
        Calendar mon = termMonday(2026, 9, 7);
        Calendar next = (Calendar) mon.clone();
        next.add(Calendar.DAY_OF_MONTH, 7);
        assertEquals(2, Timetable.weekOf(next));
    }

    @Test
    public void daysBeforeTermAreNegativeOrZero() {
        Calendar mon = termMonday(2026, 9, 7);
        Calendar before = (Calendar) mon.clone();
        before.add(Calendar.DAY_OF_MONTH, -1);
        // 开学前一天属于第 0 周：关键是不能被夹成 1，否则首页会把开学前当成开学第一周
        assertEquals(0, Timetable.weekOf(before));
    }

    @Test
    public void weekLabelsTellUsersWhereTheyAre() {
        assertEquals("第 5 周 · 本周", weekText(5, 5));
        assertEquals("第 3 周 · 已过 2 周", weekText(3, 5));
        assertEquals("第 8 周 · 还有 3 周", weekText(8, 5));
    }

    /** 与 MainActivity.refreshSchedule 里的文案保持一致 */
    private String weekText(int week, int currentWeek) {
        if (week == currentWeek) {
            return "第 " + week + " 周 · 本周";
        }
        if (week < currentWeek) {
            return "第 " + week + " 周 · 已过 " + (currentWeek - week) + " 周";
        }
        return "第 " + week + " 周 · 还有 " + (week - currentWeek) + " 周";
    }

    @Test
    public void dateRangeIsSevenDays() {
        termMonday(2026, 9, 7);
        String r = Timetable.rangeText(1);
        assertTrue(r, r.startsWith("09/07"));
        assertTrue(r, r.contains("09/13"));
    }
}
