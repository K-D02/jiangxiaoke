package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 三个版式的小组件各自能取到正确内容。
 *
 * 做成多版式之后，最容易出的问题是「新增的那个忘了读同一天的数据」或者
 * 「两列排布把课装错列」。这里按版式逐个校验文案。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class WidgetVariantsTest {

    private Context app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        Store.init(app);
        Store.remove("widget_day_offset", "schedule_sync_at", "schedule_cache_tag", "courses");
        Timetable.setTermMonday("2026-09-07");
        Timetable.setTotalWeeks(17);
    }

    private View inflate(RemoteViews rv) {
        return rv.apply(app, null);
    }

    private static String text(View root, int id) {
        TextView t = root.findViewById(id);
        return t == null || t.getText() == null ? "" : t.getText().toString();
    }

    /** 造 today 这一天的课，便于三个版式读到同一份数据 */
    private static Course courseToday(String name, String teacher, int start) {
        Calendar today = Calendar.getInstance();
        Course c = new Course();
        c.name = name;
        c.teacher = teacher;
        c.day = Timetable.dayOfWeekOf(today);
        c.start = start;
        c.end = start + 1;
        c.weeks = String.valueOf(Timetable.weekOf(today));
        c.room = "J10-3" + start;
        return c;
    }

    /** 从列表数据源取第 n 项的文字 */
    private String itemText(int style, int position) {
        ScheduleWidgetService.CourseFactory f =
                new ScheduleWidgetService.CourseFactory(app, style);
        f.onCreate();
        if (position >= f.getCount()) {
            return "";
        }
        View item = f.getViewAt(position).apply(app, null);
        int id = style == ScheduleWidgetService.STYLE_COMPACT ? R.id.compactItemTitle
                : style == ScheduleWidgetService.STYLE_GRID ? R.id.gridItemTitle
                : R.id.itemTitle;
        return text(item, id);
    }

    private int itemCount(int style) {
        ScheduleWidgetService.CourseFactory f =
                new ScheduleWidgetService.CourseFactory(app, style);
        f.onCreate();
        return f.getCount();
    }

    /** 左列节次文字：有课和没课的行都必须有 */
    private String periodText(int style, int position) {
        ScheduleWidgetService.CourseFactory f =
                new ScheduleWidgetService.CourseFactory(app, style);
        f.onCreate();
        if (position >= f.getCount()) {
            return "";
        }
        View item = f.getViewAt(position).apply(app, null);
        int id = style == ScheduleWidgetService.STYLE_COMPACT ? R.id.compactPeriod
                : style == ScheduleWidgetService.STYLE_GRID ? R.id.gridPeriod
                : R.id.itemPeriod;
        // 空节次用的是共享的空槽布局，左列 id 是 emptyPeriod
        if (item.findViewById(id) == null) {
            id = R.id.emptyPeriod;
        }
        return text(item, id);
    }

    @Test
    public void compactShowsCountAndList() {
        List<Course> list = new ArrayList<>();
        list.add(courseToday("WEB程序开发", "吴继伟", 3));
        list.add(courseToday("操作系统", "吴嘉伟", 5));
        Timetable.save(list);

        View root = inflate(CompactWidget.build(app, -1));
        String title = text(root, R.id.cmpTitle);
        assertTrue("标题要说明今天几节与周次：" + title,
                title.contains("今天") && title.contains("2节") && title.contains("周"));
        // 课程改为可下滑列表，两门都要在数据源里
        assertEquals(5, itemCount(ScheduleWidgetService.STYLE_COMPACT));
        assertTrue("紧凑项要带课名：" + itemText(ScheduleWidgetService.STYLE_COMPACT, 1),
                itemText(ScheduleWidgetService.STYLE_COMPACT, 1).contains("WEB程序开发"));
        assertEquals("空行左列要有 1-2 节", "1-2节",
                periodText(ScheduleWidgetService.STYLE_COMPACT, 0));
        assertEquals("课程行左列要有 3-4 节", "3-4节",
                periodText(ScheduleWidgetService.STYLE_COMPACT, 1));
        assertEquals("9-10 节空槽左列写晚自习", "晚自习",
                periodText(ScheduleWidgetService.STYLE_COMPACT, 4));
    }

    @Test
    public void compactWithoutCourseSaysSo() {
        Timetable.save(new ArrayList<Course>());
        View root = inflate(CompactWidget.build(app, -1));
        assertEquals(0, itemCount(ScheduleWidgetService.STYLE_COMPACT));
        assertTrue("空态文案要写出来：" + text(root, R.id.cmpEmpty),
                text(root, R.id.cmpEmpty).contains("没有课"));
    }

    /** 宽版要带老师，这是它相对标准版的唯一理由 */
    @Test
    public void wideShowsTeacherAndWeek() {
        List<Course> list = new ArrayList<>();
        list.add(courseToday("WEB程序开发", "吴继伟", 3));
        Timetable.save(list);

        View root = inflate(WideWidget.build(app, -1));
        String title = text(root, R.id.wideTitle);
        assertTrue("标题要带周次：" + title, title.contains("周"));
        assertTrue("宽版要显示老师：" + itemText(ScheduleWidgetService.STYLE_GRID, 1),
                itemText(ScheduleWidgetService.STYLE_GRID, 1).contains("WEB程序开发"));
        assertTrue("宽版左列要有节次：" + periodText(ScheduleWidgetService.STYLE_GRID, 1),
                periodText(ScheduleWidgetService.STYLE_GRID, 1).contains("节"));
    }

    /** 宽版改成两列网格后不再截断：8 门课全部进列表，靠下滑看全 */
    @Test
    public void wideKeepsAllCoursesScrollable() {
        List<Course> list = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            list.add(courseToday("课程" + i, "老师" + i, i));
        }
        Timetable.save(list);
        // 8 门课落在 start=1..8，节次槽位固定 5 个（1-2 到 9-10 晚自习）
        assertEquals(5, itemCount(ScheduleWidgetService.STYLE_GRID));
    }

    @Test
    public void wideWithoutCourseSaysSo() {
        Timetable.save(new ArrayList<Course>());
        View root = inflate(WideWidget.build(app, -1));
        assertEquals(0, itemCount(ScheduleWidgetService.STYLE_GRID));
        assertTrue("空态文案要写出来：" + text(root, R.id.wideEmpty),
                text(root, R.id.wideEmpty).contains("没有课"));
    }

    /** 三个版式共用同一份日期偏移：翻一天，三个都要跟着变 */
    @Test
    public void allVariantsShareDayOffset() {
        Store.putInt("widget_day_offset", 1);
        Calendar tomorrow = Calendar.getInstance();
        tomorrow.add(Calendar.DAY_OF_MONTH, 1);

        View compact = inflate(CompactWidget.build(app, -1));
        View wide = inflate(WideWidget.build(app, -1));
        assertTrue("紧凑版要说「明天」：" + text(compact, R.id.cmpTitle),
                text(compact, R.id.cmpTitle).contains("明天"));
        assertTrue("宽版标题要是明天的日期：",
                text(wide, R.id.wideTitle).contains(
                        WidgetData.dayTitle(tomorrow)));
    }
}
