package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Calendar;

/**
 * 课表页的「单日视图」。
 *
 * 点表头日期能看这一天，两侧箭头能翻前一天/后一天——翻过周日要自然落到下一周周一，
 * 翻到学期边上要停住而不是算出一个不存在的日子。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DaySheetNavTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Timetable.setTermMonday("2026-09-07");
        Timetable.setTotalWeeks(4);
    }

    private static String ymd(Calendar c) {
        return String.format("%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    @Test
    public void dayDateStartsAtTermMonday() {
        assertEquals("2026-09-07", ymd(Timetable.dayDate(1, 1)));
        assertEquals("2026-09-13", ymd(Timetable.dayDate(1, 7)));
        assertEquals("2026-09-14", ymd(Timetable.dayDate(2, 1)));
    }

    @Test
    public void dateOfMatchesDayDate() {
        assertEquals("09/07", Timetable.dateOf(1, 1));
        assertEquals("12/31", Timetable.dateOf(17, 4));
    }

    @Test
    public void sundayForwardLandsOnNextMonday() {
        Calendar cursor = Timetable.dayDate(1, 7);
        assertTrue(Timetable.shiftDay(cursor, 1));
        assertEquals(2, Timetable.weekOf(cursor));
        assertEquals(1, Timetable.dayOfWeekOf(cursor));
    }

    @Test
    public void mondayBackLandsOnPreviousSunday() {
        Calendar cursor = Timetable.dayDate(2, 1);
        assertTrue(Timetable.shiftDay(cursor, -1));
        assertEquals(1, Timetable.weekOf(cursor));
        assertEquals(7, Timetable.dayOfWeekOf(cursor));
    }

    @Test
    public void cannotWalkOutOfTerm() {
        Calendar beforeTerm = Timetable.dayDate(1, 1);
        assertFalse(Timetable.shiftDay(beforeTerm, -1));
        assertEquals("2026-09-07", ymd(beforeTerm));

        Calendar afterTerm = Timetable.dayDate(4, 7);
        assertFalse(Timetable.shiftDay(afterTerm, 1));
        assertEquals("2026-10-04", ymd(afterTerm));
    }

    @Test
    public void titleShowsWeekdayAndDate() {
        assertEquals("周一 · 9月7日", Timetable.dayTitle(Timetable.dayDate(1, 1)));
        assertEquals("周日 · 9月13日", Timetable.dayTitle(Timetable.dayDate(1, 7)));
    }

    /** 开学日不是周一时要归到那一周的周一，否则整张表的日期会错位一天 */
    @Test
    public void termDateOnTuesdayIsNormalizedToMonday() {
        Timetable.setTermMonday("2026-09-01");
        assertEquals("2026-08-31", Timetable.termMondayText());
        assertEquals("08/31", Timetable.dateOf(1, 1));

        Calendar tue = Calendar.getInstance();
        tue.set(2026, Calendar.SEPTEMBER, 1, 12, 0, 0);
        assertEquals(1, Timetable.weekOf(tue));
        assertEquals(2, Timetable.dayOfWeekOf(tue));
    }

    /** 表头写的日期必须就是那一天本身，不然「今天」的高亮会和日期打架 */
    @Test
    public void gridDateMatchesTheRealToday() {
        Calendar now = Calendar.getInstance();
        Timetable.setTermMonday(new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                .format(Timetable.mondayOf(now).getTime()));
        Timetable.setTotalWeeks(20);

        String today = new java.text.SimpleDateFormat("MM/dd", java.util.Locale.CHINA)
                .format(now.getTime());
        assertEquals(today, Timetable.dateOf(Timetable.currentWeek(), Timetable.todayDayOfWeek()));
    }

    @Test
    public void subtitleReadsLikeASentence() {
        assertEquals("第 2 周 · 3 节课", Timetable.daySubtitle(2, 3, false, true));
        assertEquals("今天 · 第 2 周 · 3 节课", Timetable.daySubtitle(2, 3, true, true));
        assertEquals("今天 · 第 2 周 · 没课", Timetable.daySubtitle(2, 0, true, true));
        assertEquals("不在本学期内", Timetable.daySubtitle(-1, 0, false, false));
    }
}
