package cn.jxut.jiangxiaoke;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 三个课表小组件共用的取数、翻页与刷新。
 *
 * 为什么要多个小组件而不是一个自适应：桌面网格差异太大（4x6 / 5x6 / 5x7，
 * 还有平板），一套版式硬塞进所有格子，不是太空就是被裁。做成三个固定版式，
 * 用户在选组件时按自己的网格挑，比猜高度可靠得多。
 *
 * 三个组件共享同一份「看哪一天」的偏移量，所以桌面上放几个都会同步翻页。
 */
final class Widgets {

    static final String KEY_DAY_OFFSET = "widget_day_offset";

    /** 小组件只列到 10 节；11-12 节不要，9-10 节改叫「晚自习」 */
    static final int MAX_WIDGET_PERIOD = 10;

    static final int REQ_OPEN = 11;
    static final int REQ_REFRESH = 12;
    static final int REQ_PREV = 13;
    static final int REQ_NEXT = 14;
    static final int REQ_TODAY = 15;

    private Widgets() {
    }

    static int dayOffset(Context c) {
        Store.init(c);
        return WidgetData.clampDayOffset(Store.getInt(KEY_DAY_OFFSET, 0));
    }

    static void shift(Context c, int delta) {
        Store.init(c);
        Store.putInt(KEY_DAY_OFFSET, WidgetData.clampDayOffset(dayOffset(c) + delta));
        refreshAll(c);
    }

    static void resetToday(Context c) {
        Store.init(c);
        Store.putInt(KEY_DAY_OFFSET, 0);
        refreshAll(c);
    }

    /** 某一天要显示的课程，三个组件共用 */
    static final class Day {
        int offset;
        Calendar target;
        int week;
        int day;
        boolean inTerm;
        boolean ignoreWeeks;
        List<Course> all = new ArrayList<>();
        List<Course> list = new ArrayList<>();
    }

    static Day load(Context c) {
        Store.init(c);
        Day d = new Day();
        d.offset = dayOffset(c);
        d.target = Calendar.getInstance();
        d.target.add(Calendar.DAY_OF_MONTH, d.offset);
        d.week = Timetable.weekOf(d.target);
        d.day = Timetable.dayOfWeekOf(d.target);
        d.inTerm = d.week >= 1 && d.week <= Timetable.totalWeeks();
        d.ignoreWeeks = Store.getBool("ignore_weeks", false);
        d.all = widgetCourses(Timetable.load());
        d.list = d.inTerm
                ? WidgetData.lessonsOn(d.all, d.week, d.day, d.ignoreWeeks)
                : new ArrayList<>();
        return d;
    }

    /** 小组件不显示 11-12 节的课：计数、下一节提示、列表数据都按这一份来 */
    static List<Course> widgetCourses(List<Course> courses) {
        List<Course> out = new ArrayList<>();
        if (courses == null) {
            return out;
        }
        for (Course c : courses) {
            if (c != null && c.start <= MAX_WIDGET_PERIOD) {
                out.add(c);
            }
        }
        return out;
    }

    /** 该实例在当前方向下的可用宽度（dp）；拿不到返回 0（当作「窄」，走纵向版） */
    static int widthOf(Context context, int appWidgetId) {
        if (appWidgetId < 0) {
            return 0;
        }
        try {
            android.os.Bundle o = android.appwidget.AppWidgetManager.getInstance(context)
                    .getAppWidgetOptions(appWidgetId);
            if (o == null) {
                return 0;
            }
            int minW = o.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
            int maxW = o.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0);
            if (minW <= 0 && maxW <= 0) {
                return 0;
            }
            boolean portrait = context.getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_PORTRAIT;
            int v = portrait ? minW : maxW;
            return v > 0 ? v : Math.max(minW, maxW);
        } catch (Exception e) {
            return 0;
        }
    }

    static int piFlags() {        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            f |= PendingIntent.FLAG_IMMUTABLE;
        }
        return f;
    }

    private static PendingIntent broadcast(Context c, Class<?> target, String action, int code) {
        Intent i = new Intent(c, target).setAction(action);
        // ColorOS/EMUI 对跨进程、无包名的自定义广播会拦：显式钉死包名才送得到
        i.setPackage(c.getPackageName());
        return PendingIntent.getBroadcast(c, code, i, piFlags());
    }

    /** 点整个组件进课表页 */
    static void bindOpen(RemoteViews v, Context c) {
        Intent open = new Intent(c, MainActivity.class)
                .putExtra(MainActivity.EXTRA_TAB, R.id.tab_schedule)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        v.setOnClickPendingIntent(R.id.widgetRoot,
                PendingIntent.getActivity(c, REQ_OPEN, open, piFlags()));
    }

    /**
     * 绑定标题行的三个按键。各组件布局里的控件 id 是同一套命名，
     * 所以这里传进来的就是自己的 target，广播只会回到自己。
     */
    static void bindNav(RemoteViews v, Context c, Class<?> target,
                        int prevId, int titleId, int nextId, int refreshId) {
        if (prevId != 0) {
            v.setOnClickPendingIntent(prevId,
                    broadcast(c, target, TodayWidget.ACTION_PREV, REQ_PREV));
        }
        if (nextId != 0) {
            v.setOnClickPendingIntent(nextId,
                    broadcast(c, target, TodayWidget.ACTION_NEXT, REQ_NEXT));
        }
        if (titleId != 0) {
            v.setOnClickPendingIntent(titleId,
                    broadcast(c, target, TodayWidget.ACTION_TODAY, REQ_TODAY));
        }
        if (refreshId != 0) {
            v.setOnClickPendingIntent(refreshId,
                    broadcast(c, target, TodayWidget.ACTION_REFRESH, REQ_REFRESH - 1));
        }
    }

    /**
     * 构造集合 widget 的 adapter Intent —— 必须给每个组件/每种版式一个唯一的 data URI。
     *
     * RemoteViewsAdapter 用 Intent.filterEquals 判断「是不是同一个数据源」，而
     * filterEquals 只比 component/action/data/type/categories，**忽略 extras**。
     * 三个组件都指向同一个 ScheduleWidgetService，仅靠 EXTRA_STYLE 区分，桌面会
     * 把它们当成同一个 adapter，复用/串台别人的列表项 —— 表现就是魅族/OPPO 上
     * 标准版却显示成宽版的「课名上、老师下」布局。把 style + widgetId 编进 data
     * URI，filterEquals 就能区分开，每个组件拿到自己版式的 item。
     */
    static Intent adapterIntent(Context c, int appWidgetId, int style) {
        Intent svc = new Intent(c, ScheduleWidgetService.class);
        svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId);
        svc.putExtra(ScheduleWidgetService.EXTRA_STYLE, style);
        // data 只用来区分「组件实例 + 版式」，避免多组件串台；绝不能带日期偏移。
        // filterEquals 只看 data：偏移一变，桌面会判定换了数据源，销毁并重建整个
        // RemoteViewsAdapter —— 跨进程重新 bind Service、重新 inflate 每一行。翻页时
        // 表现为列表慢半拍（延迟）、并且和外层重绘抢时序导致数据显示错乱（不准）。
        // 「看哪一天」由 Factory.reload() 每次从 Store 读，靠 notify 通知重读即可，
        // adapter intent 必须保持稳定，翻页才快且准。
        svc.setData(Uri.parse("jxk-widget://schedule/" + style + "/" + appWidgetId));
        return svc;
    }

    /** 一行课：`3-4 节  WEB程序开发 @J10-314` */
    static String line(Course c) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.start).append('-').append(c.end).append(" 节  ").append(c.name);
        if (c.room != null && !c.room.isEmpty()) {
            sb.append("  @").append(c.room);
        }
        return sb.toString();
    }

    /** 标准版第一行：`3-4 节  WEB程序开发` —— 教室老师另起一行，别把课名挤掉 */
    static String courseTitle(Course c) {
        return c.start + "-" + c.end + " 节  " + c.name;
    }

    /** 左侧固定节次列：`1-2节`；9-10 节按用户要求写成「晚自习」。 */
    static String periodLabel(int start, int end) {
        if (start >= 9) {
            return "晚自习";
        }
        return start + "-" + end + "节";
    }

    static String periodLabel(Course c) {
        return c == null ? "" : periodLabel(c.start, c.end);
    }

    /** 课名单独放右列，节次由上面的 periodLabel() 负责 */
    static String courseName(Course c) {
        return c == null || c.name == null ? "" : c.name;
    }

    /** 标准版第二行：`J10-314 · 吴继伟`；两者都没有时返回空串 */
    static String courseMeta(Course c) {
        StringBuilder sb = new StringBuilder();
        if (c.room != null && !c.room.isEmpty()) {
            sb.append(c.room);
        }
        if (c.teacher != null && !c.teacher.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(c.teacher);
        }
        return sb.toString();
    }

    /** 一行课带老师：宽版用，横向空间够 */
    static String lineWithTeacher(Course c) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.start).append('-').append(c.end).append(" 节 ").append(c.name);
        if (c.room != null && !c.room.isEmpty()) {
            sb.append(" @").append(c.room);
        }
        if (c.teacher != null && !c.teacher.isEmpty()) {
            sb.append(" ").append(c.teacher);
        }
        return sb.toString();
    }

    /**
     * 底部那行提示，三个组件共用一套逻辑，避免各写各的导致有的有、有的没有。
     *
     * @param visible 这个组件大概能同时看到几门课；课比它多时改说「共 N 节」
     */
    static String footerText(List<Course> all, List<Course> list, int offset,
                             boolean ignoreWeeks, int visible) {
        // 翻到别的日子时，最重要的事是「怎么回今天」，其它提示都往后排。
        if (offset != 0) {
            return "点上方日期回到今天";
        }
        if (list.size() > visible) {
            return "共 " + list.size() + " 节 · 上滑看全，或点开课表";
        }
        Calendar now = Calendar.getInstance();
        // 下一节提示也不能落到 11-12 节那几天，否则底部和列表对不上
        WidgetData.Next next = WidgetData.findNextWith(widgetCourses(all), now, 7, ignoreWeeks);
        return WidgetData.nextLabel(now, next.days, next.course);
    }

    /**
     * 刷新一个组件实例：先通知列表重读，最后才整体重绘外层。
     *
     * <p>顺序是关键，不能反过来。魅族 Flyme（也可能其它国产 ROM）的桌面在收到
     * {@code notifyAppWidgetViewDataChanged} 时，会用自己缓存的旧 RemoteViews 快照
     * 做局部重绘——只换列表数据，却把紧邻其前 {@code updateAppWidget} 刚写进去的
     * 标题/副标题还原成旧值。表现就是：翻页时课程列表变了，日期标题却纹丝不动，
     * 连空态都还写着「今天没有课」（offset==0 时的文案）。</p>
     *
     * <p>把 update 放在最后，无论桌面怎么处理 notify，最后一次完整重绘用的都是
     * 最新 RemoteViews，标题和列表就一致了。原生系统对两种顺序都正常，无副作用。</p>
     */
    static void apply(AppWidgetManager manager, int id, RemoteViews views, int listId) {
        manager.notifyAppWidgetViewDataChanged(id, listId);
        manager.updateAppWidget(id, views);
    }

    /** 三个组件一起刷：课表一变，桌面上不管放了几种都得同步 */
    static void refreshAll(Context c) {
        TodayWidget.refresh(c);
        CompactWidget.refresh(c);
        WideWidget.refresh(c);
    }
}
