package cn.jxut.jiangxiaoke;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.util.ArrayList;
import java.util.List;

/**
 * 三个课表小组件共用的课程列表数据源。
 *
 * <p>为什么非要用 Service：RemoteViews 的白名单里没有 ScrollView，
 * 想在桌面上「课多时下滑看全」，只有官方集合 widget 这一条路——
 * ListView / GridView + RemoteViewsService + RemoteViewsFactory。</p>
 *
 * <p>三种版式共用一个 Service，靠 {@link #EXTRA_STYLE} 决定列表项的排布：
 * 标准版横排一行、紧凑版只放课名、宽版每格上下两行。</p>
 */
public class ScheduleWidgetService extends RemoteViewsService {

    /** 列表项样式：0 标准（课名 + 右侧教室老师），1 紧凑（只有课名），2 网格（上下两行） */
    public static final String EXTRA_STYLE = "widget_item_style";
    public static final int STYLE_DETAIL = 0;
    public static final int STYLE_COMPACT = 1;
    public static final int STYLE_GRID = 2;

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        int style = intent == null ? STYLE_DETAIL : intent.getIntExtra(EXTRA_STYLE, STYLE_DETAIL);
        return new CourseFactory(getApplicationContext(), style);
    }

    /** 每一行一门课。数据每次绑定时从本地课表重读，保证翻页/跨零点后都是新的 */
    static final class CourseFactory implements RemoteViewsFactory {

        private final Context ctx;
        private final int style;
        private List<Course> list = new ArrayList<>();
        /** 按节次排好的槽位：null 表示这节没课，留空行占位 */
        private List<Course> slots = new ArrayList<>();

        CourseFactory(Context c) {
            this(c, STYLE_DETAIL);
        }

        CourseFactory(Context c, int style) {
            this.ctx = c;
            this.style = style;
        }

        @Override
        public void onCreate() {
            reload();
        }

        @Override
        public void onDataSetChanged() {
            reload();
        }

        private void reload() {
            Store.init(ctx);
            Widgets.Day d = Widgets.load(ctx);
            list = d.list;
            slots = buildSlots(list);
            android.util.Log.i("JXK-WIDGET-SLOT", "style=" + style + " courses=" + list.size()
                    + " slots=" + slots.size() + " blanks=" + countBlanks(slots));
        }

        private static int countBlanks(List<Course> slots) {
            int n = 0;
            for (Course c : slots) {
                if (c == null) {
                    n++;
                }
            }
            return n;
        }

        /**
         * 把当天的课按「节次槽位」摊开：小组件只列 1-10 节 → 5 个槽
         * （1-2 / 3-4 / 5-6 / 7-8 / 9-10）。用户明确不要 11-12 节那一行。
         * 有课的槽放那门课，没课的槽放 null（渲染成空行占位），课表的每一行都留在它原本的节次位置。
         *
         * <p>整天没课（list 为空）时保持原样：不造空槽，仍走 ListView 的空态。</p>
         */
        static final int PERIODS_PER_DAY = Widgets.MAX_WIDGET_PERIOD;

        static List<Course> buildSlots(List<Course> courses) {
            List<Course> out = new ArrayList<>();
            // 11-12 节整体不要：跨到 11-12 的课只在 9-10（晚自习）槽里出现，
            // 纯 11-12 的课不造槽（否则会出现 5 行全空、底部却写「1 节课」）。
            List<Course> visible = Widgets.widgetCourses(courses);
            if (visible.isEmpty()) {
                return out;
            }
            // 5 个槽全列出来，没课的就是 null 空行；课不会挤到一块
            for (int s = 1; s <= PERIODS_PER_DAY; s += 2) {
                Course hit = null;
                for (Course c : visible) {
                    if (c.start <= s + 1 && c.end >= s) {
                        hit = c;
                        break;
                    }
                }
                out.add(hit);
            }
            return out;
        }

        @Override
        public int getCount() {
            return slots.size();
        }

        /** 没课的节次也得有节次文字：1-2 有课、3-4 没课时，3-4 这行不能消失 */
        private RemoteViews blankView(int position) {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_empty_slot);
            int start = position * 2 + 1;
            v.setTextViewText(R.id.emptyPeriod, Widgets.periodLabel(start, start + 1));
            return v;
        }

        @Override
        public RemoteViews getViewAt(int position) {
            if (position < 0 || position >= slots.size()) {
                return null;
            }
            Course c = slots.get(position);
            if (c == null) {
                return blankView(position);
            }
            String meta = Widgets.courseMeta(c);

            if (style == STYLE_COMPACT) {
                // 1x1 / 2x1：左列是节次，右边只留课名，教室老师不再挤压
                RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_compact_item);
                v.setTextViewText(R.id.compactPeriod, Widgets.periodLabel(c));
                v.setTextViewText(R.id.compactItemTitle, Widgets.courseName(c));
                v.setOnClickFillInIntent(R.id.compactItemRoot, new Intent());
                return v;
            }
            if (style == STYLE_GRID) {
                // 宽版仍是单列：节次在左，课名与教室老师上下两行
                RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_grid_item);
                v.setTextViewText(R.id.gridPeriod, Widgets.periodLabel(c));
                v.setTextViewText(R.id.gridItemTitle, Widgets.courseName(c));
                if (meta.isEmpty()) {
                    v.setViewVisibility(R.id.gridItemMeta, View.GONE);
                } else {
                    v.setViewVisibility(R.id.gridItemMeta, View.VISIBLE);
                    v.setTextViewText(R.id.gridItemMeta, meta);
                }
                v.setOnClickFillInIntent(R.id.gridItemRoot, new Intent());
                return v;
            }

            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_course_item);
            v.setTextViewText(R.id.itemPeriod, Widgets.periodLabel(c));
            v.setTextViewText(R.id.itemTitle, Widgets.courseName(c));
            if (meta.isEmpty()) {
                v.setViewVisibility(R.id.itemMeta, View.GONE);
            } else {
                v.setViewVisibility(R.id.itemMeta, View.VISIBLE);
                v.setTextViewText(R.id.itemMeta, meta);
            }
            // 点某一行直接进课表；具体打开哪个页面由它的 PendingIntent template 决定
            v.setOnClickFillInIntent(R.id.itemRoot, new Intent());
            return v;
        }

        @Override
        public RemoteViews getLoadingView() {
            return null;
        }

        @Override
        public int getViewTypeCount() {
            // 三种课程布局（标准/紧凑/宽版）+ 一种空节次布局。
            // 桌面（Launcher）按 layoutId 区分 view type，空槽布局加入后必须声明 4，
            // 否则一旦真的出现没课的节次，桌面就会报
            // "returns more view types than indicated by getViewTypeCount()" 并让组件崩溃。
            return 4;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean hasStableIds() {
            return false;
        }

        @Override
        public void onDestroy() {
            list = new ArrayList<>();
        }
    }
}
