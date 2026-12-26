package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.NumberPicker;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowNotificationManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 多主题、作息时刻、通知调度与图书馆座位记录的回归测试。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ThemeNotifyTest {

    private Context app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        Store.init(app);
        // 每个用例从干净偏好开始，避免互相影响
        Store.putInt(ThemeKit.KEY, ThemeKit.DEFAULT_ID);
        Store.putBool(NotifyPrefs.KEY_CLASS, true);
        Store.putBool(NotifyPrefs.KEY_DAILY, true);
        Store.putBool(NotifyPrefs.KEY_INFO, true);
        Store.putBool(NotifyPrefs.KEY_SEAT, true);
        Store.putBool(NotifyPrefs.KEY_ISLAND, false);
        Store.put("notify_class_done", "");
        Store.put("seat_reminders", "");
        ClassTime.clearFetched();
    }

    // ==================== 主题 ====================

    @Test
    public void sixThemesWithDistinctStyles() {
        ThemeKit.Spec[] specs = ThemeKit.specs();
        assertEquals(6, specs.length);
        Set<Integer> styles = new HashSet<>();
        for (ThemeKit.Spec s : specs) {
            assertTrue(s.styleRes != 0);
            styles.add(s.styleRes);
            assertNotNull(s.name);
            assertFalse(s.name.isEmpty());
        }
        assertEquals("每套主题应有独立 style", 6, styles.size());
        assertTrue(ThemeKit.spec(5).dark);
        assertFalse(ThemeKit.spec(0).dark);
    }

    @Test
    public void themeSelectionPersistsAndClamps() {
        assertEquals(ThemeKit.DEFAULT_ID, ThemeKit.current(app));
        ThemeKit.select(app, 3);
        assertEquals(3, ThemeKit.current(app));
        assertEquals(R.style.Theme_JiangXiaoKe_Sakura, ThemeKit.styleRes(3));
        // 非法 id 回落到默认
        ThemeKit.select(app, 99);
        assertEquals(ThemeKit.DEFAULT_ID, ThemeKit.current(app));
        Store.putInt(ThemeKit.KEY, -3);
        assertEquals(ThemeKit.DEFAULT_ID, ThemeKit.current(app));
    }

    @Test
    public void themeAttrsResolvePerTheme() {
        Context dark = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe_Dark);
        Context forest = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe_Forest);
        Context blue = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe);

        assertEquals(0xFFE9EDF4, ThemeKit.color(dark, R.color.text_primary));
        assertEquals(0xFF101828, ThemeKit.color(blue, R.color.text_primary));
        assertEquals(0xFF171D27, ThemeKit.color(dark, R.color.card));
        // 绿色主题的 brand 应随配色变，而不是固定蓝
        assertEquals(0xFF1F8A62, ThemeKit.color(forest, R.color.brand));
        assertNotEquals(ThemeKit.color(blue, R.color.brand), ThemeKit.color(forest, R.color.brand));
        // 不属于主题色板的白/黑保持固定
        assertEquals(0xFFFFFFFF, ThemeKit.color(dark, R.color.white));
    }

    @Test
    public void darkThemeIsActuallyDark() {
        Context dark = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe_Dark);
        int page = ThemeKit.attrColor(dark, R.attr.jx_page);
        int text = ThemeKit.attrColor(dark, R.attr.jx_text_primary);
        // 深色主题背景比文字暗
        assertTrue("深色主题背景应明显更暗", (page & 0xFFFFFF) < (text & 0xFFFFFF));
        assertTrue(ThemeKit.isDark(5));
        assertFalse(ThemeKit.isDark(1));
    }

    // ==================== 作息时刻 ====================

    @Test
    public void fallbackClassTimesWhenNothingFetched() {
        assertFalse(ClassTime.hasFetched());
        assertEquals("08:00", ClassTime.startText(1));
        assertEquals("09:50", ClassTime.rangeText(1, 2).substring(6));
        assertEquals("08:00-09:50", ClassTime.rangeText(1, 2));
        // 内置兜底固定一套（下午 14:00 起，已移除夏/冬切换）
        assertEquals("14:00", ClassTime.startText(5));
        assertEquals("16:55", ClassTime.startText(8));
        assertEquals("19:30", ClassTime.startText(9));
        assertEquals("21:00", ClassTime.fmt(ClassTime.endMinute(10)));
        // 越界节次不抛异常
        assertEquals("", ClassTime.startText(11));
        assertEquals(-1, ClassTime.startMinute(0));
        assertEquals(-1, ClassTime.startMinute(11));
    }

    @Test
    public void fetchedPeriodTimesOverrideBuiltIn() {
        ClassTime.PeriodTable pt = new ClassTime.PeriodTable();
        pt.fill(1, 2, 8 * 60 + 20, 9 * 60 + 50);
        pt.fill(3, 4, 10 * 60 + 10, 11 * 60 + 40);
        pt.fill(5, 6, 14 * 60, 15 * 60 + 30);
        pt.fill(7, 8, 15 * 60 + 50, 17 * 60 + 20);
        pt.fill(9, 10, 19 * 60, 20 * 60 + 30);
        pt.fill(11, 12, 12 * 60 + 20, 14 * 60);
        ClassTime.saveFetched(pt);
        assertTrue(ClassTime.hasFetched());
        // 教务真实时间优先，夏/冬参数不再影响
        assertEquals("08:20", ClassTime.startText(1));
        assertEquals("08:20-09:50", ClassTime.rangeText(1, 2));
        assertEquals("14:00", ClassTime.startText(5));
        assertEquals("15:30", ClassTime.fmt(ClassTime.endMinute(6)));
        assertEquals("19:00", ClassTime.startText(9));
        assertEquals("20:30", ClassTime.fmt(ClassTime.endMinute(10)));
        assertEquals("12:20", ClassTime.startText(11));
        assertTrue(ClassTime.fetchedSummary().startsWith("08:20 / 10:10 / 14:00 / 15:50 / 19:00"));
        // 清除后回到固定内置兜底作息
        ClassTime.clearFetched();
        assertFalse(ClassTime.hasFetched());
        assertEquals("08:00", ClassTime.startText(1));
        assertEquals("14:00", ClassTime.startText(5));
    }

    @Test
    public void fetchedTimesDriveClassReminder() {
        ClassTime.PeriodTable pt = new ClassTime.PeriodTable();
        pt.fill(1, 2, 8 * 60 + 20, 9 * 60 + 50);
        pt.fill(5, 6, 14 * 60, 15 * 60 + 30);
        ClassTime.saveFetched(pt);
        try {
            Calendar mon = at(2026, 12, 21, 0, 0);
            List<Course> courses = Arrays.asList(course("高等数学", 1, 1, 2, "1-16"));
            long now = at(2026, 12, 21, 7, 0).getTimeInMillis();
            NotifyScheduler.ClassTrigger tr = NotifyScheduler.nextClassTrigger(now, 30, courses, mon.getTimeInMillis(), 16, null, false);
            assertNotNull(tr);
            // 抓到的是 08:20 开始 → 07:50 提醒，而不是内置 08:00 的 07:30
            assertEquals(at(2026, 12, 21, 7, 50).getTimeInMillis(), tr.at);
            assertEquals(at(2026, 12, 21, 8, 20).getTimeInMillis(), tr.startAt);
            assertEquals("08:20-09:50", ClassTime.rangeText(tr.course.start, tr.course.end));
        } finally {
            ClassTime.clearFetched();
        }
    }

    @Test
    public void defaultThemeNavGlassIsTranslucent() {
        Context blue = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe);
        int glass = ThemeKit.attrColor(blue, R.attr.jx_glass);
        int stroke = ThemeKit.attrColor(blue, R.attr.jx_glass_stroke);
        // 磨砂液态玻璃：约 78% 白玻璃底 + 80% 白亮边，高光/折射亮环在顶层罩面
        assertEquals(0xC7FFFFFF, glass);
        assertTrue("默认主题导航玻璃应半透明", (glass >>> 24) < 0xFF);
        assertEquals(0xCCFFFFFF, stroke);
        // 深色主题同步磨砂：约 72% 深灰 + 50% 白亮边
        Context dark = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe_Dark);
        assertEquals(0xB81A212D, ThemeKit.attrColor(dark, R.attr.jx_glass));
        assertEquals(0x80FFFFFF, ThemeKit.attrColor(dark, R.attr.jx_glass_stroke));
        // 选中胶囊是清透玻璃泡：底色只留 8% 中性色（深色 13% 白），质感来自自身高光与亮白边
        assertEquals(0x140F172A, ThemeKit.attrColor(blue, R.attr.jx_nav_indicator));
        assertEquals(0x21FFFFFF, ThemeKit.attrColor(dark, R.attr.jx_nav_indicator));
    }

    @Test
    public void homeHasLibraryEntryAndSeatReminder() {
        Context themed = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe);
        View home = LayoutInflater.from(themed).inflate(R.layout.view_home, null);
        assertNotNull("首页应有图书馆入口", home.findViewById(R.id.homeLibraryHead));
        assertNotNull(home.findViewById(R.id.homeLibraryOpen));
        assertNotNull("首页应有图书馆座位到期记录列表", home.findViewById(R.id.homeSeatList));
        assertNotNull("首页应有添加座位到期时间按钮", home.findViewById(R.id.homeBtnAddSeat));
        // 设置页只保留座位提醒开关，记录列表已搬到首页
        View settings = LayoutInflater.from(themed).inflate(R.layout.activity_settings, null);
        assertNotNull(settings.findViewById(R.id.switchSeat));
    }

    @Test
    public void seatReminderSheetUsesUnifiedStyle() {
        Context themed = new ContextThemeWrapper(app, R.style.Theme_JiangXiaoKe_Dark);
        View sheet = LayoutInflater.from(themed).inflate(R.layout.sheet_seat, null);
        // 统一底部弹层：双滚轮选时间 + 快捷胶囊容器 + 位置输入 + 预览与确认
        assertTrue(sheet.findViewById(R.id.seatHour) instanceof NumberPicker);
        assertTrue(sheet.findViewById(R.id.seatMinute) instanceof NumberPicker);
        assertNotNull(sheet.findViewById(R.id.seatPresets));
        assertNotNull(sheet.findViewById(R.id.seatPlace));
        assertNotNull(sheet.findViewById(R.id.seatWhen));
        assertNotNull(sheet.findViewById(R.id.seatSummary));
        assertNotNull(sheet.findViewById(R.id.seatCancel));
        assertNotNull(sheet.findViewById(R.id.seatSave));
        // 弹层背景与快捷胶囊都走主题属性，深色主题下跟着变
        assertNotNull(themed.getDrawable(R.drawable.bg_sheet));
        assertNotNull(themed.getDrawable(R.drawable.bg_chip_brand));
        assertNotEquals(0, ThemeKit.attrColor(themed, R.attr.jx_card));
        assertNotEquals(0, ThemeKit.attrColor(themed, R.attr.jx_brand_light));
    }

    @Test
    public void seatExpireTimeRollsOverToTomorrowWhenPassed() {
        Calendar now = at(2026, 12, 26, 21, 30);
        // 今天 22:30 还没到 → 今天
        Calendar later = MainActivity.seatExpireAt(22, 30, now);
        assertEquals(26, later.get(Calendar.DAY_OF_MONTH));
        assertEquals(22, later.get(Calendar.HOUR_OF_DAY));
        assertEquals(30, later.get(Calendar.MINUTE));
        // 今天 20:05 已过 → 按明天记录
        Calendar passed = MainActivity.seatExpireAt(20, 5, now);
        assertEquals(27, passed.get(Calendar.DAY_OF_MONTH));
        assertEquals(20, passed.get(Calendar.HOUR_OF_DAY));
        // 正好等于当前分钟也算已过，顺延到明天
        Calendar equal = MainActivity.seatExpireAt(21, 30, now);
        assertEquals(27, equal.get(Calendar.DAY_OF_MONTH));
        // 跨年/跨月边界
        Calendar newYearEve = at(2026, 12, 31, 23, 50);
        Calendar nextYear = MainActivity.seatExpireAt(0, 10, newYearEve);
        assertEquals(2027, nextYear.get(Calendar.YEAR));
        assertEquals(1, nextYear.get(Calendar.DAY_OF_MONTH));
    }

    // ==================== 通知调度纯逻辑 ====================

    private static Calendar at(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.set(year, month - 1, day, hour, minute, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    private static Course course(String name, int day, int start, int end, String weeks) {
        Course c = new Course();
        c.name = name;
        c.day = day;
        c.start = start;
        c.end = end;
        c.weeks = weeks;
        c.room = "J1-101";
        c.teacher = "张老师";
        return c;
    }

    @Test
    public void nextClassTriggerFires30MinutesBefore() {
        // 2026-12-21 是周一
        Calendar mon = at(2026, 12, 21, 0, 0);
        long term = mon.getTimeInMillis();
        List<Course> courses = Arrays.asList(course("高等数学", 1, 1, 2, "1-16"));

        // 当天 07:00：距 08:00 还有 60 分钟，触发点 07:30 还没到
        long now = at(2026, 12, 21, 7, 0).getTimeInMillis();
        NotifyScheduler.ClassTrigger tr = NotifyScheduler.nextClassTrigger(now, 30, courses, term, 16, null, false);
        assertNotNull(tr);
        assertEquals(at(2026, 12, 21, 7, 30).getTimeInMillis(), tr.at);
        assertEquals(at(2026, 12, 21, 8, 0).getTimeInMillis(), tr.startAt);
        assertEquals("高等数学", tr.course.name);
        assertEquals(tr.at + "|" + tr.course.key(), tr.doneKey);

        // 07:31：今天的已过，滚到下周同一时刻
        long late = at(2026, 12, 21, 7, 31).getTimeInMillis();
        NotifyScheduler.ClassTrigger next = NotifyScheduler.nextClassTrigger(late, 30, courses, term, 16, null, false);
        assertNotNull(next);
        assertEquals(at(2026, 12, 28, 7, 30).getTimeInMillis(), next.at);
    }

    @Test
    public void nextClassTriggerHonorsWeeksDoneAndOrder() {
        Calendar mon = at(2026, 12, 21, 0, 0);
        long term = mon.getTimeInMillis();
        // 第 2 周才有的课（第一周不出现） + 下午课（内置兜底 14:00 上课）
        List<Course> courses = new ArrayList<>();
        courses.add(course("每周一早课", 1, 1, 2, "1-16"));
        courses.add(course("第二周专题", 1, 1, 2, "2-16"));
        courses.add(course("下午实验", 1, 5, 6, "1-16"));
        long now = at(2026, 12, 21, 6, 0).getTimeInMillis();

        // 第一周：第二周专题不该出现；最近是早课 07:30
        NotifyScheduler.ClassTrigger first = NotifyScheduler.nextClassTrigger(
                now, 30, courses, term, 16, null, false);
        assertNotNull(first);
        assertEquals("每周一早课", first.course.name);

        // 把早课标记已提醒后：第一周的下午课 14:00 上课 → 13:30 触发
        NotifyScheduler.ClassTrigger second = NotifyScheduler.nextClassTrigger(
                now, 30, courses, term, 16,
                new HashSet<>(Arrays.asList(first.doneKey)), false);
        assertNotNull(second);
        assertEquals("下午实验", second.course.name);
        assertEquals(at(2026, 12, 21, 13, 30).getTimeInMillis(), second.at);

        // ignoreWeeks=true：第一周也展示「第二周专题」，同刻按课程顺序仍取先出现的课
        NotifyScheduler.ClassTrigger ignore = NotifyScheduler.nextClassTrigger(
                now, 30, courses, term, 16, null, true);
        assertNotNull(ignore);
        assertEquals(at(2026, 12, 21, 7, 30).getTimeInMillis(), ignore.at);

        // 超出学期周数：没有任何触发
        NotifyScheduler.ClassTrigger out = NotifyScheduler.nextClassTrigger(
                now, 30, courses, term, 0, null, false);
        assertNull(out);
    }

    @Test
    public void weeklyReminderRollsOverWeekendToMonday() {
        Calendar mon = at(2026, 12, 21, 0, 0);
        long term = mon.getTimeInMillis();
        List<Course> courses = Arrays.asList(course("周一早课", 1, 1, 2, "1-16"));
        // 2026-12-27 周日 20:00：下周一的 07:30 在 8 天窗口内
        long sundayEvening = at(2026, 12, 27, 20, 0).getTimeInMillis();
        NotifyScheduler.ClassTrigger tr = NotifyScheduler.nextClassTrigger(sundayEvening, 30, courses, term, 16, null, false);
        assertNotNull(tr);
        assertEquals(at(2026, 12, 28, 7, 30).getTimeInMillis(), tr.at);
    }

    @Test
    public void nextDailyAtSevenOClock() {
        long before = at(2026, 12, 26, 6, 30).getTimeInMillis();
        assertEquals(at(2026, 12, 26, 7, 0).getTimeInMillis(), NotifyScheduler.nextDailyAt(before));
        long after = at(2026, 12, 26, 7, 1).getTimeInMillis();
        assertEquals(at(2026, 12, 27, 7, 0).getTimeInMillis(), NotifyScheduler.nextDailyAt(after));
        // 正好 07:00 整点已过，排明天
        long exact = at(2026, 12, 26, 7, 0).getTimeInMillis();
        assertEquals(at(2026, 12, 27, 7, 0).getTimeInMillis(), NotifyScheduler.nextDailyAt(exact));
    }

    @Test
    public void seatTriggerFifteenMinutesBeforeExpiry() {
        long now = at(2026, 12, 26, 10, 0).getTimeInMillis();
        long expiry = at(2026, 12, 26, 12, 0).getTimeInMillis();
        // 12:00 到期 → 11:45 提醒
        assertEquals(at(2026, 12, 26, 11, 45).getTimeInMillis(),
                NotifyScheduler.seatTrigger(expiry, now));
        // 只剩 5 分钟：立即补一次
        long soon = now + 5 * 60_000L;
        assertEquals(now + 2000L, NotifyScheduler.seatTrigger(soon, now));
        // 已过期：不提醒
        assertEquals(-1, NotifyScheduler.seatTrigger(now - 1, now));
    }

    @Test
    public void notifyPrefsDefaultsAndDoneKeys() {
        assertTrue(NotifyPrefs.isClassEnabled(app));
        assertTrue(NotifyPrefs.isDailyEnabled(app));
        assertTrue(NotifyPrefs.isInfoEnabled(app));
        assertTrue(NotifyPrefs.isSeatEnabled(app));
        assertFalse(NotifyPrefs.isIslandEnabled(app));
        assertEquals(30, NotifyPrefs.CLASS_LEAD_MINUTES);
        assertEquals(15, NotifyPrefs.SEAT_LEAD_MINUTES);

        NotifyPrefs.markClassDone("k1");
        NotifyPrefs.markClassDone("k2");
        assertTrue(NotifyPrefs.classDone().contains("k1"));
        assertTrue(NotifyPrefs.classDone().contains("k2"));

        NotifyPrefs.setIslandEnabled(app, true);
        assertTrue(NotifyPrefs.isIslandEnabled(app));
    }

    @Test
    public void seatStoreAddRemoveAndCount() {
        long now = 1_800_000_000_000L;
        SeatStore.Seat a = SeatStore.add(app, "", now + 30 * 60_000L);
        assertEquals("图书馆座位", a.place);
        SeatStore.Seat b = SeatStore.add(app, " 三楼 A12 ", now + 60 * 60_000L);
        assertEquals("三楼 A12", b.place);
        assertNotEquals(a.id, b.id);
        assertEquals(2, SeatStore.load().size());
        assertEquals(2, SeatStore.pendingCount(app, now));

        assertTrue(SeatStore.remove(app, a.id));
        assertEquals(1, SeatStore.load().size());
        assertFalse(SeatStore.remove(app, a.id));

        // 已过期的座位不计入待提醒
        assertEquals(0, SeatStore.pendingCount(app, now + 2 * 60 * 60_000L));
    }

    @Test
    public void expiredSeatRecordsArePrunedAndCleanupAlarmScheduled() {
        long now = System.currentTimeMillis();
        SeatStore.add(app, "已过期", now - 1000);
        SeatStore.add(app, "正好到期", now);
        SeatStore.add(app, "还在用", now + 60 * 60_000L);
        // 到期的（含正好到期）自动删，未到期的保留
        assertEquals(2, SeatStore.pruneExpired(now));
        assertEquals(1, SeatStore.load().size());
        assertEquals("还在用", SeatStore.load().get(0).place);
        assertEquals(0, SeatStore.pruneExpired(now));

        // 排程：到期清理闹钟排在到期时刻后 1 秒，同时照排到期前 15 分钟提醒
        NotifyScheduler.rescheduleAll(app);
        ShadowAlarmManager sam = Shadows.shadowOf((AlarmManager) app.getSystemService(Context.ALARM_SERVICE));
        boolean clean = false;
        boolean remind = false;
        long expectCleanAt = now + 60 * 60_000L + 1000L;
        for (ShadowAlarmManager.ScheduledAlarm a : sam.getScheduledAlarms()) {
            if (a.operation == null) {
                continue;
            }
            Intent saved = Shadows.shadowOf(a.operation).getSavedIntent();
            if (saved == null) {
                continue;
            }
            if (NotifyScheduler.ACTION_SEAT_CLEAN.equals(saved.getAction())) {
                clean = true;
                assertTrue("清理闹钟应在到期后触发，实际差 " + (a.triggerAtTime - expectCleanAt),
                        Math.abs(a.triggerAtTime - expectCleanAt) < 2000L);
            }
            if (NotifyScheduler.ACTION_SEAT.equals(saved.getAction())) {
                remind = true;
            }
        }
        assertTrue("应排到期清理闹钟", clean);
        assertTrue("应排到期前 15 分钟提醒闹钟", remind);

        // 清理闹钟触发：删掉到期记录，保留未到期的，并排下一条
        SeatStore.add(app, "刚到期", now - 5000);
        new NotifyReceiver().onReceive(app, new Intent(app, NotifyReceiver.class)
                .setAction(NotifyScheduler.ACTION_SEAT_CLEAN));
        assertEquals(1, SeatStore.load().size());
        assertEquals("还在用", SeatStore.load().get(0).place);

        // 关了座位提醒开关，到期记录仍然自动清理，只是不再排提醒
        NotifyPrefs.setSeatEnabled(app, false);
        NotifyScheduler.rescheduleAll(app);
        boolean cleanOff = false;
        boolean remindOff = false;
        for (ShadowAlarmManager.ScheduledAlarm a : sam.getScheduledAlarms()) {
            if (a.operation == null) {
                continue;
            }
            Intent saved = Shadows.shadowOf(a.operation).getSavedIntent();
            if (saved == null) {
                continue;
            }
            if (NotifyScheduler.ACTION_SEAT_CLEAN.equals(saved.getAction())) {
                cleanOff = true;
            }
            if (NotifyScheduler.ACTION_SEAT.equals(saved.getAction())) {
                remindOff = true;
            }
        }
        assertTrue("关闭提醒开关也要排清理闹钟", cleanOff);
        assertFalse("关闭提醒后不再排座位提醒", remindOff);
    }

    // ==================== 通知实际发送（Receiver） ====================

    private NotificationManager nm() {
        return (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    @Test
    public void receiverPostsClassReminderAndMarksDone() {
        Shadows.shadowOf((android.app.Application) app)
                .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        // 不要跨午夜取「20 分钟后」的星期：23:40 之后会跑到明天，和「今天仍有这门课」校验对不上
        Calendar now = Calendar.getInstance();
        Course c = course("测试课程", Timetable.dayOfWeekOf(now), 1, 2, "");
        Timetable.save(new ArrayList<>(Arrays.asList(c)));

        Intent i = new Intent(app, NotifyReceiver.class)
                .setAction(NotifyScheduler.ACTION_CLASS)
                .putExtra(NotifyScheduler.EXTRA_AT, System.currentTimeMillis())
                .putExtra(NotifyScheduler.EXTRA_START_AT, 0L)
                .putExtra(NotifyScheduler.EXTRA_DONE_KEY, "done-key-1")
                .putExtra(NotifyScheduler.EXTRA_NAME, "测试课程")
                .putExtra(NotifyScheduler.EXTRA_ROOM, "J1-101")
                .putExtra(NotifyScheduler.EXTRA_TEACHER, "李老师")
                .putExtra(NotifyScheduler.EXTRA_TIME_TEXT, "08:00-09:50");
        new NotifyReceiver().onReceive(app, i);

        ShadowNotificationManager sm = Shadows.shadowOf(nm());
        assertEquals(1, sm.size());
        Notification n = sm.getNotification(NotifyHelper.ID_COURSE);
        assertNotNull(n);
        assertEquals("30 分钟后上课 · 测试课程", String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE)));
        assertTrue(String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT)).contains("J1-101"));
        assertEquals(NotifyHelper.CH_COURSE, n.getChannelId());
        // 可见性设为公开，锁屏上才能看到内容
        assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility);
        assertTrue(NotifyPrefs.classDone().contains("done-key-1"));
    }

    @Test
    public void receiverPostsDailySummaryWithLockScreenVisibility() {
        Shadows.shadowOf((android.app.Application) app)
                .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        // 课表里放一节今天一定生效的课（周次留空 = 每周）
        int dow = Timetable.dayOfWeekOf(Calendar.getInstance());
        Course c = course("今日测试课", dow, 1, 2, "");
        Timetable.save(new ArrayList<>(Arrays.asList(c)));
        Timetable.setTermMonday(Timetable.termMondayText());

        Intent i = new Intent(app, NotifyReceiver.class)
                .setAction(NotifyScheduler.ACTION_DAILY)
                .putExtra(NotifyScheduler.EXTRA_DAY, NotifyScheduler.startOfDay(System.currentTimeMillis()));
        new NotifyReceiver().onReceive(app, i);

        ShadowNotificationManager sm = Shadows.shadowOf(nm());
        Notification n = sm.getNotification(NotifyHelper.ID_DAILY);
        assertNotNull(n);
        assertTrue(String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE)).contains("今日课程"));
        assertTrue(String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE)).contains("1 门"));
        assertEquals(NotifyHelper.CH_DAILY, n.getChannelId());
        assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility);
        CharSequence[] lines = n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        assertNotNull("今日课程应使用 InboxStyle 展开多行", lines);
        assertEquals(1, lines.length);
        assertTrue(String.valueOf(lines[0]).contains("今日测试课"));

        // 被拖到第二天才触发的昨日闹钟不补发
        new NotifyReceiver().onReceive(app, new Intent(app, NotifyReceiver.class)
                .setAction(NotifyScheduler.ACTION_DAILY)
                .putExtra(NotifyScheduler.EXTRA_DAY, NotifyScheduler.startOfDay(System.currentTimeMillis()) - 86_400_000L));
        assertEquals(1, sm.size());
    }

    @Test
    public void receiverPostsSeatReminderOnce() {
        Shadows.shadowOf((android.app.Application) app)
                .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        long now = System.currentTimeMillis();
        SeatStore.add(app, "三楼 A12", now + 10 * 60_000L);

        Intent i = new Intent(app, NotifyReceiver.class).setAction(NotifyScheduler.ACTION_SEAT);
        new NotifyReceiver().onReceive(app, i);

        ShadowNotificationManager sm = Shadows.shadowOf(nm());
        Notification n = sm.getNotification(NotifyHelper.ID_SEAT);
        assertNotNull(n);
        assertTrue(String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE)).contains("图书馆座位"));
        assertTrue(String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT)).contains("三楼 A12"));
        assertTrue(SeatStore.load().get(0).reminded);
    }

    @Test
    public void receiverSkipsNotificationsWhenSwitchOff() {
        Shadows.shadowOf((android.app.Application) app)
                .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        long now = System.currentTimeMillis();
        SeatStore.add(app, "三楼", now + 10 * 60_000L);
        NotifyPrefs.setSeatEnabled(app, false);
        new NotifyReceiver().onReceive(app, new Intent(app, NotifyReceiver.class)
                .setAction(NotifyScheduler.ACTION_SEAT));
        assertEquals(0, Shadows.shadowOf(nm()).size());
        assertFalse(SeatStore.load().get(0).reminded);
    }

    @Test
    public void highRefreshOptionPersistsPicksFastestModeAndHasSettingsSwitch() {
        ThemeKit.select(app, 0);
        HighRefresh.setEnabled(false);
        assertFalse(HighRefresh.enabled());
        SettingsActivity act = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        View sw = act.getWindow().getDecorView().findViewById(R.id.switchRefresh);
        assertNotNull("设置页应有高刷新率开关", sw);
        assertFalse(((android.widget.CompoundButton) sw).isChecked());
        ((android.widget.CompoundButton) sw).setChecked(true);
        assertTrue("打开后应持久化为开启", HighRefresh.enabled());
        ((android.widget.CompoundButton) sw).setChecked(false);
        assertFalse("关闭后应持久化为关闭", HighRefresh.enabled());
        // 最高刷新率模式挑选：120 > 90 > 60；空列表返回 -1
        assertEquals(1, HighRefresh.indexOfFastest(new float[]{60f, 120f, 90f}));
        assertEquals(2, HighRefresh.indexOfFastest(new float[]{30f, 48f, 60f}));
        assertEquals(-1, HighRefresh.indexOfFastest(new float[0]));
        act.finish();
    }

    @Test
    public void settingsPageStartsUnderAllThemes() {
        for (ThemeKit.Spec spec : ThemeKit.specs()) {
            ThemeKit.select(app, spec.id);
            SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class)
                    .create().start().resume().get();
            assertNotNull(activity);
            activity.finish();
        }
    }
}
