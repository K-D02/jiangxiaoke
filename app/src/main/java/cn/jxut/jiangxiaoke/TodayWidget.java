package cn.jxut.jiangxiaoke;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 桌面小组件：某一天几节课 + 下一节。
 *
 * 只读本地课表，不联网、不看登录态——退出登录、断网也照样能看。
 * 同步完成或课程增删改后由 {@link #refresh(Context)} 主动推一次。
 *
 * 标题行是日期导航：‹ 前一天、› 后一天，点中间的日期回到今天。
 * 偏移量存在本地（不随小组件实例走），所以桌面多份小组件看到的是同一天。
 */
public final class TodayWidget extends AppWidgetProvider {

    public static final String ACTION_REFRESH = "cn.jxut.jiangxiaoke.WIDGET_REFRESH";
    public static final String ACTION_PREV = "cn.jxut.jiangxiaoke.WIDGET_PREV";
    public static final String ACTION_NEXT = "cn.jxut.jiangxiaoke.WIDGET_NEXT";
    public static final String ACTION_TODAY = "cn.jxut.jiangxiaoke.WIDGET_TODAY";

    /** 小组件当前看的是「今天 ± N 天」 */
    private static final String KEY_DAY_OFFSET = "widget_day_offset";

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (ACTION_PREV.equals(action)) {
            android.util.Log.i("JXK-WIDGET", "nav PREV");
            Widgets.shift(context, -1);
        } else if (ACTION_NEXT.equals(action)) {
            android.util.Log.i("JXK-WIDGET", "nav NEXT");
            Widgets.shift(context, 1);
        } else if (ACTION_TODAY.equals(action)) {
            android.util.Log.i("JXK-WIDGET", "nav TODAY");
            Widgets.resetToday(context);
        } else if (ACTION_REFRESH.equals(action)
                || Intent.ACTION_DATE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_SCREEN_ON.equals(action)
                || Intent.ACTION_USER_PRESENT.equals(action)
                || Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // 跨零点后「今天」变了，不重绘的话小组件会停在前一天的课上。
            // OPPO/ColorOS 会推迟闹钟，所以亮屏/解锁/开机也各刷一次：
            // 哪条先到就用哪条，用户看到桌面时日期一定是新的。
            Widgets.refreshAll(context);
            // 这次刷新可能来自闹钟或开机，顺手把下一次排上。
            WidgetTick.schedule(context);
        }
    }

    @Override
    public void onEnabled(Context context) {
        super.onEnabled(context);
        refresh(context);
        // 第一次添加到桌面就把零点闹钟排上，别等用户打开 App
        WidgetTick.schedule(context);
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        Store.init(context);
        android.util.Log.i("JXK-WIDGET", "onUpdate ids=" + appWidgetIds.length);
        for (int id : appWidgetIds) {
            // 先通知列表、最后整体重绘，避免魅族桌面用旧快照覆盖新标题
            Widgets.apply(manager, id, build(context, id), R.id.widgetList);
        }
        // 系统周期更新会走到这里；重启/覆盖安装后闹钟会丢，这里补排一次
        WidgetTick.schedule(context);
    }

    /**
     * 桌面网格/图标大小一改，系统就会重新分配格子尺寸并回调这里。
     *
     * 以前没实现这个方法，尺寸变了也不会重绘，内容还是按老尺寸排的——
     * 于是被裁掉最后一行、甚至裁掉「下一节」。现在按新高度重新算一遍。
     */
    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                          int appWidgetId, android.os.Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions);
        try {
            Store.init(context);
            Widgets.apply(manager, appWidgetId, build(context, appWidgetId), R.id.widgetList);
        } catch (Exception ignored) {
        }
    }

    /** 数据变了就推一次，不必等系统 30 分钟的周期 */
    public static void refresh(Context context) {
        if (context == null) {
            return;
        }
        try {
            Store.init(context);
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            int[] ids = manager.getAppWidgetIds(new ComponentName(context, TodayWidget.class));
            android.util.Log.i("JXK-WIDGET", "refresh ids=" + ids.length);
            if (ids.length == 0) {
                return;
            }
            // 每个实例的尺寸可能不同（桌面网格改了、用户手动拉伸过），必须逐个按尺寸构建
            for (int id : ids) {
                Widgets.apply(manager, id, build(context, id), R.id.widgetList);
            }
        } catch (Exception ignored) {
            // 桌面没有这个小组件时 getInstance 可能抛异常，不能影响课表保存
        }
    }

    /** 显示计划：能用多少高度换多少内容 */
    static final class Plan {
        int rows;      // 最多显示几条课程
        boolean sub;   // 是否显示「今天第 N 周 · N 节课」
        boolean next;  // 是否显示底部「下一节」
    }

    /**
     * 按可用高度（dp）决定显示多少内容。
     *
     * 各项实测高度：根内边距 20、标题行 36、每条课程 20（两行模式 34）、
     * 副标题 17、分隔线 5、底部提示 19。优先保行数，其次副标题，最后底部提示——
     * 课表是主体，被裁掉一门课比少一行说明难受得多。
     */
    static Plan planFor(int heightDp) {
        return planFor(heightDp, false);
    }

    /**
     * @param twoLine 每条课程是否占两行（课名 + 教室/老师）。两行模式下一门课要 34dp，
     *                能显示的课数自然变少——这是「要显示老师」的必然代价。
     */
    static Plan planFor(int heightDp, boolean twoLine) {
        Plan p = new Plan();
        if (heightDp <= 0) {
            p.rows = 3;
            p.sub = true;
            p.next = true;
            return p;
        }
        final int base = 20 + 36 + 5;
        final int rowH = twoLine ? 34 : 20;
        final int subH = 17;
        final int nextH = 19;
        for (int rows = 3; rows >= 1; rows--) {
            int core = base + rows * rowH;
            if (core + subH + nextH <= heightDp) {
                p.rows = rows;
                p.sub = true;
                p.next = true;
                return p;
            }
            if (core + subH <= heightDp) {
                p.rows = rows;
                p.sub = true;
                p.next = false;
                return p;
            }
            if (core + nextH <= heightDp) {
                p.rows = rows;
                p.sub = false;
                p.next = true;
                return p;
            }
            if (core <= heightDp) {
                p.rows = rows;
                p.sub = false;
                p.next = false;
                return p;
            }
        }
        // 连一行都放不下：只留标题和一句统计，绝不撑破格子
        p.rows = 0;
        p.sub = false;
        p.next = false;
        return p;
    }

    /** 取该实例在当前方向下的可用高度（dp）；拿不到就给个中性值 */
    static int heightOf(Context context, int appWidgetId) {
        // 没有真实实例（预览、单测、还没绑定）时不猜尺寸，交给 planFor(0) 走完整布局，
        // 否则会按一个凭空的 150dp 把底部提示砍掉。
        if (appWidgetId < 0) {
            return 0;
        }
        try {
            android.os.Bundle o = AppWidgetManager.getInstance(context)
                    .getAppWidgetOptions(appWidgetId);
            if (o == null) {
                return 150;
            }
            int minH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
            int maxH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
            if (minH <= 0 && maxH <= 0) {
                return 150;
            }
            boolean portrait = context.getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_PORTRAIT;
            int v = portrait ? minH : maxH;
            if (v <= 0) {
                v = Math.max(minH, maxH);
            }
            return v;
        } catch (Exception e) {
            return 150;
        }
    }

    static RemoteViews build(Context context) {
        return build(context, -1);
    }

    static RemoteViews build(Context context, int appWidgetId) {
        int h = heightOf(context, appWidgetId);
        int w = Widgets.widthOf(context, appWidgetId);
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_today);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        Intent open = new Intent(context, MainActivity.class)
                .putExtra(MainActivity.EXTRA_TAB, R.id.tab_schedule)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        v.setOnClickPendingIntent(R.id.widgetRoot,
                PendingIntent.getActivity(context, 11, open, flags));
        v.setOnClickPendingIntent(R.id.widgetRefresh, broadcast(context, ACTION_REFRESH, 12, flags));
        v.setOnClickPendingIntent(R.id.widgetPrev, broadcast(context, ACTION_PREV, 13, flags));
        v.setOnClickPendingIntent(R.id.widgetNextDay, broadcast(context, ACTION_NEXT, 14, flags));
        // 点中间的日期回今天：翻远了之后不用一格一格按回来
        v.setOnClickPendingIntent(R.id.widgetTitle, broadcast(context, ACTION_TODAY, 15, flags));

        int offset = WidgetData.clampDayOffset(Store.getInt(KEY_DAY_OFFSET, 0));
        Calendar target = Calendar.getInstance();
        target.add(Calendar.DAY_OF_MONTH, offset);
        int week = Timetable.weekOf(target);
        int day = Timetable.dayOfWeekOf(target);
        boolean inTerm = week >= 1 && week <= Timetable.totalWeeks();
        boolean ignoreWeeks = Store.getBool("ignore_weeks", false);
        List<Course> all = Widgets.widgetCourses(Timetable.load());
        List<Course> list = inTerm
                ? WidgetData.lessonsOn(all, week, day, ignoreWeeks) : new ArrayList<>();

        android.util.Log.i("JXK-WIDGET", "build id=" + appWidgetId + " " + h + "x" + w
                + "dp courses=" + list.size());

        // 标题行带「周几 + 日期 + 周数」。左右箭头缩窄到 36dp、字号 12sp 后，
        // 2x2 窄组件也能放下「周五 12/11 · 15周」；用空格代替「·」再省两个字宽。
        String title = WidgetData.dayTitle(target);
        title = title.replace(" · ", " ");
        if (inTerm) {
            title = title + " · " + week + "周";
        }
        v.setTextViewText(R.id.widgetTitle, title);
        // 副标题（含第几周、几节课）与底部提示都要常显：
        // 列表是 ListView，会自动挤掉自己的高度让位，不需要按高度把它们砍掉。
        // 之前按 plan 隐藏，格子一缩到 134dp 就同时没了周数和「点上方日期回到今天」。
        v.setTextViewText(R.id.widgetSub, WidgetData.daySubtitle(offset, week, list.size(), inTerm));
        v.setViewVisibility(R.id.widgetSub, android.view.View.VISIBLE);

        // 课程走集合 widget：ListView 自己会滚动，课再多也能下滑看全，
        // 不再由我们按高度算「能放几行」。
        Intent svc = Widgets.adapterIntent(context, appWidgetId,
                ScheduleWidgetService.STYLE_DETAIL);
        v.setRemoteAdapter(R.id.widgetList, svc);
        v.setEmptyView(R.id.widgetList, R.id.widgetEmpty);
        // ListView 的点击必须用 template + fillInIntent，单独给行设 PendingIntent 会被忽略
        v.setPendingIntentTemplate(R.id.widgetList,
                PendingIntent.getActivity(context, 11, open, flags));

        v.setTextViewText(R.id.widgetEmpty, !inTerm ? "这一天不在本学期内"
                : offset == 0 ? "今天没有课" : "这一天没有课");

        v.setTextViewText(R.id.widgetNext,
                Widgets.footerText(all, list, offset, ignoreWeeks, 3));
        v.setViewVisibility(R.id.widgetNext, android.view.View.VISIBLE);
        return v;
    }

    /**
     * 组件级广播：显式指定 component + package。
     * 以前注释写「不依赖 manifest 的 intent-filter」，在原生系统上没错，
     * 但 ColorOS/EMUI 会拦掉没在 manifest 注册、又没指定包的自定义广播，
     * 结果就是「刷新按钮能用，前后天箭头点不动」。现在两处都补齐。
     */
    private static PendingIntent broadcast(Context context, String action, int code, int flags) {
        Intent i = new Intent(context, TodayWidget.class).setAction(action);
        i.setPackage(context.getPackageName());
        return PendingIntent.getBroadcast(context, code, i, flags);
    }

    private static String line(Course c) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.start).append('-').append(c.end).append(" 节  ").append(c.name);
        if (c.room != null && !c.room.isEmpty()) {
            sb.append("  @").append(c.room);
        }
        return sb.toString();
    }
}
