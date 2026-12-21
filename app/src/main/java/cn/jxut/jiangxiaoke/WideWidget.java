package cn.jxut.jiangxiaoke;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * 宽版小组件：给 4x2 及更大的格子用。
 *
 * 当天的课分两列排开（最多 6 门），每条带教室和老师。横向空间够的时候，
 * 一眼看全比上下翻更实用；标准版把老师放不下，这里能放。
 */
public class WideWidget extends AppWidgetProvider {

    private static final String TAG = "JXK-WIDGET-W";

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
            Widgets.apply(manager, id, build(context, id), R.id.wideGrid);
        }
        // 只装宽版、没装标准版时，跨零点刷新也得有闹钟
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
            Widgets.apply(manager, id, build(context, id), R.id.wideGrid);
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
            int[] ids = m.getAppWidgetIds(new ComponentName(context, WideWidget.class));
            if (ids.length == 0) {
                return;
            }
            android.util.Log.i(TAG, "refresh ids=" + ids.length);
            for (int id : ids) {
                Widgets.apply(m, id, build(context, id), R.id.wideGrid);
            }
        } catch (Exception ignored) {
        }
    }

    static RemoteViews build(Context context, int appWidgetId) {
        Widgets.Day d = Widgets.load(context);
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_wide);

        Widgets.bindOpen(v, context);
        Widgets.bindNav(v, context, WideWidget.class,
                R.id.widePrev, R.id.wideTitle, R.id.wideNextDay, R.id.wideRefresh);

        String title = WidgetData.dayTitle(d.target);
        if (d.inTerm) {
            title = title + " · 第 " + d.week + " 周";
        }
        v.setTextViewText(R.id.wideTitle, title);

        // 两列网格 + 可下滑：课多时不用再写「还有 N 节」，直接滚下去
        Intent svc = Widgets.adapterIntent(context, appWidgetId,
                ScheduleWidgetService.STYLE_GRID);
        v.setRemoteAdapter(R.id.wideGrid, svc);
        v.setEmptyView(R.id.wideGrid, R.id.wideEmpty);
        v.setPendingIntentTemplate(R.id.wideGrid,
                PendingIntent.getActivity(context, Widgets.REQ_OPEN,
                        new Intent(context, MainActivity.class)
                                .putExtra(MainActivity.EXTRA_TAB, R.id.tab_schedule)
                                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                                        | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        Widgets.piFlags()));

        v.setTextViewText(R.id.wideEmpty, !d.inTerm ? "这一天不在本学期内"
                : d.offset == 0 ? "今天没有课" : "这一天没有课");
        // 两列三行大约同时能看到 6 门；与标准版一致给出「下一节」/「共 N 节」
        v.setTextViewText(R.id.wideFooter,
                Widgets.footerText(d.all, d.list, d.offset, d.ignoreWeeks, 6));
        return v;
    }
}
