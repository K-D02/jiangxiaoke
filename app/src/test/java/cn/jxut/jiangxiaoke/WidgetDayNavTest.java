package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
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
 * 桌面小组件的「前后几天」。
 *
 * 小组件没有 Activity，点了箭头只能靠 RemoteViews 里的文案验证，
 * 所以这里把偏移写进 Store 后直接 build 一次，看标题和课程行是不是那一天。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class WidgetDayNavTest {

    private Context app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        Store.init(app);
        Store.remove("widget_day_offset", "schedule_sync_at", "schedule_cache_tag", "courses");
        Timetable.setTermMonday("2026-09-07");
        Timetable.setTotalWeeks(17);
    }

    /** RemoteViews 没有公开的取值接口，套到真实视图上再看文字 */
    private View inflate(RemoteViews rv) {
        return rv.apply(app, null);
    }

    private static String text(View root, int id) {
        TextView t = root.findViewById(id);
        return t == null || t.getText() == null ? "" : t.getText().toString();
    }

    /** 造一门只在这一周上的课，避免别的周的课混进来 */
    private static Course courseAt(Calendar day, String name) {
        Course c = new Course();
        c.name = name;
        c.day = Timetable.dayOfWeekOf(day);
        c.start = 1;
        c.end = 2;
        c.weeks = String.valueOf(Timetable.weekOf(day));
        c.room = "J10-101";
        return c;
    }

    @Test
    public void nextDayShowsThatDaysCourse() {
        Calendar tomorrow = Calendar.getInstance();
        tomorrow.add(Calendar.DAY_OF_MONTH, 1);
        List<Course> list = new ArrayList<>();
        list.add(courseAt(tomorrow, "明天的课"));
        Timetable.save(list);

        Store.putInt("widget_day_offset", 1);
        View root = inflate(TodayWidget.build(app));

        // 标题含「周几 日期 · 15周」
        String title = text(root, R.id.widgetTitle);
        assertTrue("标题要含周几、日期与周次：" + title,
                title.startsWith("周") && title.contains("/") && title.contains("周"));
        assertEquals("明天 · 第 " + Timetable.weekOf(tomorrow) + " 周 · 1 节课",
                text(root, R.id.widgetSub));
        // 课程行改由集合 widget（ListView）提供，内容从 Factory 取
        assertTrue("课程行应该是明天那门课", firstItemText().contains("明天的课"));
    }

    /** 三个组件都翻到 ±30 天边界：不能越界、不能崩、文案要说明是学期外 */
    @Test
    public void allVariantsAtBoundaryDayDoNotCrash() {
        Timetable.save(new ArrayList<Course>());
        for (int off : new int[]{WidgetData.MAX_DAY_OFFSET, -WidgetData.MAX_DAY_OFFSET}) {
            Store.putInt("widget_day_offset", off);
            View a = inflate(TodayWidget.build(app));
            View b = inflate(CompactWidget.build(app, -1));
            View c = inflate(WideWidget.build(app, -1));
            // 边界日可能落在学期内（只是没课），也可能在学期外；两种都不能崩，
            // 且三个组件的「有没有课 / 是否在学期内」说法要一致
            String sub = text(a, R.id.widgetSub);
            String cmp = text(b, R.id.cmpEmpty);
            String wide = text(c, R.id.wideEmpty);
            assertTrue("标准版边界文案：" + sub, sub.contains("天前") || sub.contains("天后"));
            assertTrue("紧凑版边界文案非空：" + cmp, !cmp.isEmpty());
            assertTrue("宽版边界文案非空：" + wide, !wide.isEmpty());
        }
    }

    /** 三个组件的翻页偏移共用同一份，写一次三个都读到 */
    @Test
    public void offsetIsSharedAcrossAllThree() {
        Store.putInt("widget_day_offset", 2);
        assertEquals(2, Widgets.dayOffset(app));
        View a = inflate(TodayWidget.build(app));
        View b = inflate(CompactWidget.build(app, -1));
        assertTrue(text(a, R.id.widgetSub).contains("2 天后"));
        assertTrue(text(b, R.id.cmpTitle).contains("2 天后"));
    }

    /**
     * 魅族真机上「列表翻页变了、日期标题却不动」的根因回归：
     * 外层 RemoteViews 的标题/副标题必须随偏移重建，不能停在 offset=0 的旧值。
     * 数据本身由 build() 生成，这里断言它确实跟着翻页走。
     */
    @Test
    public void outerTitleAndSubtitleFollowDayOffset() {
        Timetable.save(new ArrayList<Course>());
        Store.putInt("widget_day_offset", 0);
        View today = inflate(TodayWidget.build(app));
        String todayTitle = text(today, R.id.widgetTitle);
        String todaySub = text(today, R.id.widgetSub);
        assertTrue("今天副标题应是「今天」开头：" + todaySub, todaySub.startsWith("今天"));

        Store.putInt("widget_day_offset", 3);
        View later = inflate(TodayWidget.build(app));
        assertTrue("翻页后副标题要以「3 天后」开头：" + text(later, R.id.widgetSub),
                text(later, R.id.widgetSub).startsWith("3 天后"));
        assertFalse("标题不能停在翻页前的旧日期",
                todayTitle.equals(text(later, R.id.widgetTitle)));
    }

    /**
     * 同一组件、同一版式，翻到不同日期时 adapter intent 必须保持稳定（filterEquals 相同）。
     *
     * 日期偏移绝不能编进 data URI：filterEquals 只看 data，偏移一变桌面就判定换了数据源，
     * 销毁并重建整个 RemoteViewsAdapter（跨进程 bind Service + 重新 inflate 每行）。
     * 翻页于是慢半拍（延迟），且和外层重绘抢时序、连点堆积多个重建请求（数据不准）。
     * 列表数据改由 Factory.reload() 每次从 Store 读新偏移，notify 通知重读即可，
     * adapter intent 稳定才能又快又准。
     */
    @Test
    public void adapterIntentStaysStableAcrossDayOffset() {
        Store.putInt("widget_day_offset", 0);
        Intent a = Widgets.adapterIntent(app, 11, ScheduleWidgetService.STYLE_DETAIL);
        Store.putInt("widget_day_offset", 1);
        Intent b = Widgets.adapterIntent(app, 11, ScheduleWidgetService.STYLE_DETAIL);
        assertTrue("翻页后同一组件的 adapter intent 必须保持稳定，避免重建造成延迟/错乱",
                a.filterEquals(b));
    }

    /** 跨 10 个节次的课要铺满 10 个节位的槽，一节都不能丢 */
    @Test
    public void factoryReturnsEveryCourse() {
        List<Course> many = new ArrayList<>();
        for (int s = 1; s <= 9; s += 2) {
            Course c = new Course();
            c.name = "课" + s;
            c.day = Timetable.dayOfWeekOf(Calendar.getInstance());
            c.start = s;
            c.end = s + 1;
            c.weeks = String.valueOf(Timetable.weekOf(Calendar.getInstance()));
            many.add(c);
        }
        Timetable.save(many);
        for (int style : new int[]{ScheduleWidgetService.STYLE_DETAIL,
                ScheduleWidgetService.STYLE_COMPACT, ScheduleWidgetService.STYLE_GRID}) {
            ScheduleWidgetService.CourseFactory f =
                    new ScheduleWidgetService.CourseFactory(app, style);
            f.onCreate();
            assertEquals("样式 " + style + " 应覆盖 1-10 节的 5 个槽", 5, f.getCount());
            assertEquals("view type 数要覆盖三种课程布局 + 空节次布局", 4, f.getViewTypeCount());
        }
    }

    /**
     * 中间没课的节次要留空行：1-2 有课、5-6 有课，中间的 3-4 要是一个 null 槽。
     * 一天没课时不能有空槽（保持原来的空态）。
     */
    @Test
    public void emptyPeriodKeepsBlankSlot() {
        List<Course> two = new ArrayList<>();
        Course a = new Course();
        a.name = "第一节"; a.day = 1; a.start = 1; a.end = 2; a.weeks = "";
        Course b = new Course();
        b.name = "第三节"; b.day = 1; b.start = 5; b.end = 6; b.weeks = "";
        two.add(a);
        two.add(b);
        List<Course> slots = ScheduleWidgetService.CourseFactory.buildSlots(two);
        assertEquals("小组件只列 1-10 节，共 5 个槽", 5, slots.size());
        assertEquals("1-2 有课", "第一节", slots.get(0).name);
        assertNull("3-4 没课要留空槽", slots.get(1));
        assertEquals("5-6 有课", "第三节", slots.get(2).name);
        assertNull("7-8 没课", slots.get(3));
        assertNull("9-10 晚自习没课", slots.get(4));

        assertTrue("整天没课不造空槽",
                ScheduleWidgetService.CourseFactory.buildSlots(new ArrayList<Course>()).isEmpty());

        List<Course> evening = new ArrayList<>();
        Course night = new Course();
        night.name = "晚自习课"; night.day = 1; night.start = 9; night.end = 10; night.weeks = "";
        evening.add(night);
        List<Course> eveningSlots = ScheduleWidgetService.CourseFactory.buildSlots(evening);
        assertEquals("晚自习仍占第 5 个槽", 5, eveningSlots.size());
        assertEquals("晚自习课", eveningSlots.get(4).name);

        List<Course> lateOnly = new ArrayList<>();
        Course late = new Course();
        late.name = "深夜课"; late.day = 1; late.start = 11; late.end = 12; late.weeks = "";
        lateOnly.add(late);
        assertTrue("纯 11-12 节不造槽",
                ScheduleWidgetService.CourseFactory.buildSlots(lateOnly).isEmpty());
    }

    /** 空节次行必须把节次文字留在左列，不能只剩一条线 */
    @Test
    public void blankSlotKeepsPeriodLabel() {
        List<Course> one = new ArrayList<>();
        Course c = new Course();
        c.name = "第一节";
        c.day = Timetable.dayOfWeekOf(Calendar.getInstance());
        c.start = 1;
        c.end = 2;
        c.weeks = String.valueOf(Timetable.weekOf(Calendar.getInstance()));
        one.add(c);
        Timetable.save(one);

        ScheduleWidgetService.CourseFactory f =
                new ScheduleWidgetService.CourseFactory(app, ScheduleWidgetService.STYLE_DETAIL);
        f.onCreate();
        assertEquals(5, f.getCount());

        View occupied = inflate(f.getViewAt(0));
        View blank = inflate(f.getViewAt(1));
        View evening = inflate(f.getViewAt(4));
        assertEquals("有课的节次在左列", "1-2节", text(occupied, R.id.itemPeriod));
        assertEquals("没课的节次仍在左列", "3-4节", text(blank, R.id.emptyPeriod));
        assertEquals("9-10 节空槽显示晚自习", "晚自习", text(evening, R.id.emptyPeriod));
    }

    /** 9-10 节有课时，左列也写「晚自习」，不再写 9-10节 */
    @Test
    public void eveningStudyLabelReplacesNinthTenthPeriod() {
        List<Course> one = new ArrayList<>();
        Course c = new Course();
        c.name = "晚自习";
        c.day = Timetable.dayOfWeekOf(Calendar.getInstance());
        c.start = 9;
        c.end = 10;
        c.weeks = String.valueOf(Timetable.weekOf(Calendar.getInstance()));
        one.add(c);
        Timetable.save(one);

        ScheduleWidgetService.CourseFactory f =
                new ScheduleWidgetService.CourseFactory(app, ScheduleWidgetService.STYLE_DETAIL);
        f.onCreate();
        assertEquals(5, f.getCount());
        View item = inflate(f.getViewAt(4));
        assertEquals("晚自习", text(item, R.id.itemPeriod));
        assertEquals("晚自习", text(item, R.id.itemTitle));
    }

    /** 跨多节的课（1-4）要在它占用的每个槽都出现 */
    @Test
    public void longCourseFillsEverySlot() {
        List<Course> one = new ArrayList<>();
        Course c = new Course();
        c.name = "连堂"; c.day = 1; c.start = 1; c.end = 4; c.weeks = "";
        one.add(c);
        List<Course> slots = ScheduleWidgetService.CourseFactory.buildSlots(one);
        assertEquals("小组件只列 1-10 节，共 5 个槽", 5, slots.size());
        assertEquals("连堂", slots.get(0).name);
        assertEquals("连堂", slots.get(1).name);
        assertNull("后面的槽空着", slots.get(2));
    }

    /** 三种样式的空槽都要 inflate 出节次文字，不能只是透明占位 */
    @Test
    public void blankSlotHasVisibleHeight() {
        int today = Timetable.dayOfWeekOf(Calendar.getInstance());
        String thisWeek = String.valueOf(Timetable.weekOf(Calendar.getInstance()));
        List<Course> two = new ArrayList<>();
        Course a = new Course();
        a.name = "A"; a.day = today; a.start = 1; a.end = 2; a.weeks = thisWeek;
        Course b = new Course();
        b.name = "B"; b.day = today; b.start = 5; b.end = 6; b.weeks = thisWeek;
        two.add(a); two.add(b);
        for (int style : new int[]{ScheduleWidgetService.STYLE_DETAIL,
                ScheduleWidgetService.STYLE_COMPACT, ScheduleWidgetService.STYLE_GRID}) {
            ScheduleWidgetService.CourseFactory f =
                    new ScheduleWidgetService.CourseFactory(app, style);
            Timetable.save(two);
            f.onCreate();
            assertEquals("样式 " + style + " 应有 5 个槽", 5, f.getCount());
            View blank = inflate(f.getViewAt(1));
            assertEquals("空行必须保留 3-4 节文字", "3-4节",
                    text(blank, R.id.emptyPeriod));
        }
    }

    /** 走一遍列表数据源，返回第一行的「课名 | 教室·老师」 */
    private String firstItemText() {
        ScheduleWidgetService.CourseFactory f = new ScheduleWidgetService.CourseFactory(app);
        f.onCreate();
        if (f.getCount() == 0) {
            return "";
        }
        View item = f.getViewAt(0).apply(app, null);
        return text(item, R.id.itemTitle) + " | " + text(item, R.id.itemMeta);
    }

    @Test
    public void dayWithNoCourseSaysSo() {
        Timetable.save(new ArrayList<>());
        Calendar tomorrow = Calendar.getInstance();
        tomorrow.add(Calendar.DAY_OF_MONTH, 1);
        Store.putInt("widget_day_offset", 1);
        View root = inflate(TodayWidget.build(app));

        assertEquals("这一天没有课", text(root, R.id.widgetEmpty));
        assertEquals("点上方日期回到今天", text(root, R.id.widgetNext));
    }

    @Test
    public void prevBroadcastMovesOffsetBack() {
        Store.putInt("widget_day_offset", 0);
        TodayWidget widget = new TodayWidget();
        widget.onReceive(app, new Intent(TodayWidget.ACTION_PREV)
                .setClass(app, TodayWidget.class));
        assertEquals(-1, Store.getInt("widget_day_offset", 99));

        widget.onReceive(app, new Intent(TodayWidget.ACTION_TODAY)
                .setClass(app, TodayWidget.class));
        assertEquals("点日期该回到今天", 0, Store.getInt("widget_day_offset", 99));
    }

    /**
     * 手动翻页的三个 action 必须在 manifest 注册。
     * ColorOS/EMUI 只放行注册过的广播，漏掉的话模拟器（显式广播）照样通过，
     * 但真机上点箭头完全没反应——这正是本 bug 的根因，用测试钉死。
     */
    @Test
    public void navActionsAreDeclaredInManifest() {
        android.content.pm.PackageManager pm = app.getPackageManager();
        String[] actions = {TodayWidget.ACTION_PREV, TodayWidget.ACTION_NEXT,
                TodayWidget.ACTION_TODAY};
        for (String action : actions) {
            Intent implicit = new Intent(action);
            boolean found = !pm.queryBroadcastReceivers(implicit, 0).isEmpty();
            assertTrue("manifest 必须注册 " + action + "，否则 OPPO 上点箭头无效", found);
        }
    }

    /** 翻页广播必须钉死包名，避免国产 ROM 的跨进程隐式广播解析失败 */
    @Test
    public void navPendingIntentsArePackageScoped() {
        // 通过反射拿到 build 出来的 RemoteViews 里的 PendingIntent 不可行，
        // 这里退而验证：显式广播 intent 带 action 且 target 是组件类时能正常改 offset
        Store.putInt("widget_day_offset", 0);
        TodayWidget widget = new TodayWidget();
        Intent next = new Intent(TodayWidget.ACTION_NEXT).setClass(app, TodayWidget.class);
        next.setPackage(app.getPackageName());
        widget.onReceive(app, next);
        assertEquals("带包名的翻页广播同样要能改偏移", 1,
                Store.getInt("widget_day_offset", 0));
        assertFalse("偏移不应停留在 0", Store.getInt("widget_day_offset", 0) == 0);
    }

    /**
     * 三个组件的 adapter Intent 必须靠 data URI 区分。
     * Intent.filterEquals 忽略 extras，只比 data —— 若三个组件只有 EXTRA_STYLE
     * 不同，桌面（尤其魅族/OPPO）会复用同一个 RemoteViewsAdapter 而串台，
     * 表现是标准版却显示宽版的「课名上、老师下」布局。
     */
    @Test
    public void adapterIntentsDifferByStyleSoListsDoNotMix() {
        Intent a = Widgets.adapterIntent(app, 11, ScheduleWidgetService.STYLE_DETAIL);
        Intent b = Widgets.adapterIntent(app, 11, ScheduleWidgetService.STYLE_COMPACT);
        Intent c = Widgets.adapterIntent(app, 11, ScheduleWidgetService.STYLE_GRID);
        assertFalse("标准版与紧凑版的数据源不能被当成同一个",
                a.filterEquals(b));
        assertFalse("标准版与宽版的数据源不能被当成同一个",
                a.filterEquals(c));
        assertFalse("紧凑版与宽版的数据源不能被当成同一个",
                b.filterEquals(c));
        // 同种版式、不同实例也要分开，避免桌面放两个同类组件串台
        Intent a2 = Widgets.adapterIntent(app, 12, ScheduleWidgetService.STYLE_DETAIL);
        assertFalse("同版式不同实例也不能共用数据源", a.filterEquals(a2));
        // 三个都要带上 style，Factory 才不会读错版式
        assertEquals(ScheduleWidgetService.STYLE_DETAIL,
                a.getIntExtra(ScheduleWidgetService.EXTRA_STYLE, -1));
        assertEquals(ScheduleWidgetService.STYLE_COMPACT,
                b.getIntExtra(ScheduleWidgetService.EXTRA_STYLE, -1));
        assertEquals(ScheduleWidgetService.STYLE_GRID,
                c.getIntExtra(ScheduleWidgetService.EXTRA_STYLE, -1));
    }

    /** 标准版课程行必须是横排：节次 | 课名 | 教室·老师，老师不能被挤到下一行 */
    @Test
    public void detailItemKeepsMetaOnSameRow() {
        List<Course> one = new ArrayList<>();
        Course c = new Course();
        c.name = "机械设计实验";
        c.day = Timetable.dayOfWeekOf(Calendar.getInstance());
        c.start = 1; c.end = 2;
        c.weeks = String.valueOf(Timetable.weekOf(Calendar.getInstance()));
        c.room = "S2-204"; c.teacher = "郑小玲";
        one.add(c);
        Timetable.save(one);

        ScheduleWidgetService.CourseFactory f =
                new ScheduleWidgetService.CourseFactory(app, ScheduleWidgetService.STYLE_DETAIL);
        f.onCreate();
        View item = inflate(f.getViewAt(0));
        assertEquals("课名", "机械设计实验", text(item, R.id.itemTitle));
        assertEquals("教室·老师应在同一行的独立列", "S2-204 · 郑小玲",
                text(item, R.id.itemMeta));
        // 三个 view 必须都在水平根布局下（同一行），而不是嵌套的上下两行结构
        View title = item.findViewById(R.id.itemTitle);
        View meta = item.findViewById(R.id.itemMeta);
        assertTrue("课名与教室老师应同属一个父容器（同一行）",
                title.getParent() == meta.getParent());
    }

    /** OPPO 上靠亮屏/解锁兜底刷新，但不能把用户翻到的日子重置掉 */
    @Test
    public void screenOnRefreshKeepsDayOffset() {
        Store.putInt("widget_day_offset", 2);
        TodayWidget widget = new TodayWidget();
        widget.onReceive(app, new Intent(Intent.ACTION_SCREEN_ON)
                .setClass(app, TodayWidget.class));
        assertEquals(2, Store.getInt("widget_day_offset", 0));
        widget.onReceive(app, new Intent(Intent.ACTION_USER_PRESENT)
                .setClass(app, TodayWidget.class));
        assertEquals(2, Store.getInt("widget_day_offset", 0));
    }

    @Test
    public void offsetStopsAtThirtyDays() {
        Store.putInt("widget_day_offset", 30);
        TodayWidget widget = new TodayWidget();
        widget.onReceive(app, new Intent(TodayWidget.ACTION_NEXT)
                .setClass(app, TodayWidget.class));
        assertEquals(30, Store.getInt("widget_day_offset", 0));

        Store.putInt("widget_day_offset", -30);
        widget.onReceive(app, new Intent(TodayWidget.ACTION_PREV)
                .setClass(app, TodayWidget.class));
        assertEquals(-30, Store.getInt("widget_day_offset", 0));
    }
}
