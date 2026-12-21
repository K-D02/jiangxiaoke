package cn.jxut.jiangxiaoke;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * 紧凑版小组件：给 1x1 / 2x1 这种小格子用。
 *
 * 只放「今天 · 3 节」和第一门课。1 格宽 1 格高的格子放不下课程表，
 * 与其把标准版压成一堆省略号，不如只回答两个问题：今天几节、第一节是什么。
 */
public class CompactWidget extends AppWidgetProvider {

    private static final String TAG = "JXK-WIDGET-C";

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null) {
            return;
        }
        String a = intent.getAction();
        if (TodayWidget.ACTION_PREV.equals(a)) {
            Widgets.shift(context, -1);
        } else if (TodayWidget.ACTION_NEXT.equals(a)) {
            Widgets.shift(context, 1);
        } else if (TodayWidget.ACTION_TODAY.equals(a)) {
            Widgets.resetToday(context);
        } else if (TodayWidget.ACTION_REFRESH.equals(a)
                || Intent.ACTION_DATE_CHANGED.equals(a)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(a)) {
            refresh(context);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        Store.init(context);
        for (int id : ids) {
            Widgets.apply(manager, id, build(context, id), R.id.cmpList);
        }
        // 只装紧凑版、没装标准版时，跨零点刷新也得有闹钟
        WidgetTick.schedule(context);
    }

    @Override
    public void onEnabled(Context context) {
        super.onEnabled(context);
        refresh(context);
        WidgetTick.schedule(context);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                          int id, android.os.Bundle opts) {
        super.onAppWidgetOptionsChanged(context, manager, id, opts);
        try {
            Store.init(context);
            Widgets.apply(manager, id, build(context, id), R.id.cmpList);
        } catch (Exception ignored) {
        }
    }

    public static void refresh(Context context) {
        if (context == null) {
            return;
        }
        try {
            Store.init(context);
            AppWidgetManager m = AppWidgetManager.getInstance(context);
            int[] ids = m.getAppWidgetIds(new ComponentName(context, CompactWidget.class));
            if (ids.length == 0) {
                return;
            }
            android.util.Log.i(TAG, "refresh ids=" + ids.length);
            for (int id : ids) {
                Widgets.apply(m, id, build(context, id), R.id.cmpList);
            }
        } catch (Exception ignored) {
        }
    }

    static RemoteViews build(Context context, int appWidgetId) {
        Widgets.Day d = Widgets.load(context);
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_compact);

        Widgets.bindOpen(v, context);
        Widgets.bindNav(v, context, CompactWidget.class,
                R.id.cmpPrev, R.id.cmpTitle, R.id.cmpNext, 0);

        // 标题里明确带周数：之前紧凑版只有「今天 · N 节」，是三个组件里唯一
        // 看不到第几周的。1x1 很窄，所以用「15周」而不是「第 15 周」。
        if (!d.inTerm) {
            v.setTextViewText(R.id.cmpTitle, WidgetData.offsetLabel(d.offset) + " · 无课");
        } else {
            v.setTextViewText(R.id.cmpTitle, WidgetData.offsetLabel(d.offset)
                    + " · " + d.week + "周 · " + d.list.size() + "节");
        }

        // 网格再小也走列表：1x1 能显示两行，拉到 2x1 就更多，课多时还能下滑
        Intent svc = Widgets.adapterIntent(context, appWidgetId,
                ScheduleWidgetService.STYLE_COMPACT);
        v.setRemoteAdapter(R.id.cmpList, svc);
        v.setEmptyView(R.id.cmpList, R.id.cmpEmpty);
        v.setPendingIntentTemplate(R.id.cmpList,
                PendingIntent.getActivity(context, Widgets.REQ_OPEN,
                        openSchedule(context), Widgets.piFlags()));

        v.setTextViewText(R.id.cmpEmpty, !d.inTerm ? "不在本学期内"
                : d.offset == 0 ? "今天没有课" : "这一天没有课");
        // 与标准版同一行提示：下一节是哪门课 / 课多时提示可上滑
        v.setTextViewText(R.id.cmpFooter,
                Widgets.footerText(d.all, d.list, d.offset, d.ignoreWeeks, 2));
        return v;
    }

    /** 点组件或某一行都进课表 */
    private static Intent openSchedule(Context context) {
        return new Intent(context, MainActivity.class)
                .putExtra(MainActivity.EXTRA_TAB, R.id.tab_schedule)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }
}
