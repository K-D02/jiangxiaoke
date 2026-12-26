package cn.jxut.jiangxiaoke;

import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;

import androidx.core.content.ContextCompat;

/**
 * 多主题配色。
 *
 * 界面里所有颜色都已改成主题属性（?attr/jx_*），这里负责三件事：
 *   1. 读/存当前选中的主题；
 *   2. 给 Activity 套上对应主题 style（BaseActivity 调用）；
 *   3. 把 Java 里按 R.color.xxx 取色的旧代码翻译成当前主题下的实际颜色，
 *      这样动态创建的视图也能跟着换肤，而不必满项目改颜色常量。
 */
public final class ThemeKit {

    public static final String KEY = "theme_id";
    public static final int DEFAULT_ID = 0;

    /** 一套主题的元信息：设置页色板与重建时都用它 */
    public static final class Spec {
        public final int id;
        public final String key;
        public final String name;
        public final int styleRes;
        public final int swatch;
        public final int swatch2;
        public final boolean dark;

        Spec(int id, String key, String name, int styleRes, int swatch, int swatch2, boolean dark) {
            this.id = id;
            this.key = key;
            this.name = name;
            this.styleRes = styleRes;
            this.swatch = swatch;
            this.swatch2 = swatch2;
            this.dark = dark;
        }
    }

    private static final Spec[] SPECS = {
            new Spec(0, "blue", "晴空蓝", R.style.Theme_JiangXiaoKe,
                    Color.parseColor("#FF2757C4"), Color.parseColor("#FFE8EFFD"), false),
            new Spec(1, "forest", "森野绿", R.style.Theme_JiangXiaoKe_Forest,
                    Color.parseColor("#FF1F8A62"), Color.parseColor("#FFE1F4EB"), false),
            new Spec(2, "sunset", "落日橙", R.style.Theme_JiangXiaoKe_Sunset,
                    Color.parseColor("#FFD4612A"), Color.parseColor("#FFFCEBDD"), false),
            new Spec(3, "sakura", "樱花粉", R.style.Theme_JiangXiaoKe_Sakura,
                    Color.parseColor("#FFC64A7B"), Color.parseColor("#FFFCE8F0"), false),
            new Spec(4, "teal", "深海青", R.style.Theme_JiangXiaoKe_Teal,
                    Color.parseColor("#FF0E7A84"), Color.parseColor("#FFDFF3F4"), false),
            new Spec(5, "dark", "曜石黑", R.style.Theme_JiangXiaoKe_Dark,
                    Color.parseColor("#FF3F63C7"), Color.parseColor("#FF131C2E"), true),
    };

    private ThemeKit() {
    }

    public static Spec[] specs() {
        return SPECS;
    }

    public static Spec spec(int id) {
        for (Spec s : SPECS) {
            if (s.id == id) {
                return s;
            }
        }
        return SPECS[DEFAULT_ID];
    }

    /** 当前选中的主题 id；越界或读不到时回落到默认蓝 */
    public static int current(Context ctx) {
        if (ctx != null) {
            Store.init(ctx);
        }
        int id = Store.getInt(KEY, DEFAULT_ID);
        return (id >= 0 && id < SPECS.length) ? id : DEFAULT_ID;
    }

    public static void select(Context ctx, int id) {
        if (ctx != null) {
            Store.init(ctx);
        }
        Store.putInt(KEY, (id >= 0 && id < SPECS.length) ? id : DEFAULT_ID);
    }

    public static int styleRes(int id) {
        return spec(id).styleRes;
    }

    public static boolean isDark(int id) {
        return spec(id).dark;
    }

    /** 取当前主题下的属性色值；解析不到时返回原色兜底 */
    public static int attrColor(Context ctx, int attrRes) {
        TypedValue tv = new TypedValue();
        if (ctx != null && ctx.getTheme() != null
                && ctx.getTheme().resolveAttribute(attrRes, tv, true)) {
            if (tv.resourceId != 0) {
                return ContextCompat.getColor(ctx, tv.resourceId);
            }
            return tv.data;
        }
        return 0xFF101828;
    }

    /** R.color.xxx → 对应的主题属性；不属于主题色板的颜色交给系统取色 */
    private static int attrFor(int colorRes) {
        if (colorRes == R.color.page) return R.attr.jx_page;
        if (colorRes == R.color.bg) return R.attr.jx_bg;
        if (colorRes == R.color.card) return R.attr.jx_card;
        if (colorRes == R.color.card_soft) return R.attr.jx_card_soft;
        if (colorRes == R.color.surface) return R.attr.jx_surface;
        if (colorRes == R.color.surface_sunken) return R.attr.jx_surface_sunken;
        if (colorRes == R.color.line) return R.attr.jx_line;
        if (colorRes == R.color.line_soft) return R.attr.jx_line_soft;
        if (colorRes == R.color.divider) return R.attr.jx_divider;
        if (colorRes == R.color.border) return R.attr.jx_border;
        if (colorRes == R.color.tile_bg) return R.attr.jx_tile_bg;
        if (colorRes == R.color.text_primary) return R.attr.jx_text_primary;
        if (colorRes == R.color.text_secondary) return R.attr.jx_text_secondary;
        if (colorRes == R.color.text_hint) return R.attr.jx_text_hint;
        if (colorRes == R.color.brand) return R.attr.jx_brand;
        if (colorRes == R.color.brand_dark) return R.attr.jx_brand_dark;
        if (colorRes == R.color.brand_mid) return R.attr.jx_brand_mid;
        if (colorRes == R.color.brand_light) return R.attr.jx_brand_light;
        if (colorRes == R.color.brand_light2) return R.attr.jx_brand_light2;
        if (colorRes == R.color.power) return R.attr.jx_power;
        if (colorRes == R.color.power_light) return R.attr.jx_power_light;
        if (colorRes == R.color.express) return R.attr.jx_express;
        if (colorRes == R.color.express_light) return R.attr.jx_express_light;
        if (colorRes == R.color.schedule) return R.attr.jx_schedule;
        if (colorRes == R.color.schedule_light) return R.attr.jx_schedule_light;
        if (colorRes == R.color.success) return R.attr.jx_success;
        if (colorRes == R.color.success_light) return R.attr.jx_success_light;
        if (colorRes == R.color.danger) return R.attr.jx_danger;
        if (colorRes == R.color.danger_light) return R.attr.jx_danger_light;
        if (colorRes == R.color.course_0_fill) return R.attr.jx_course_0_fill;
        if (colorRes == R.color.course_0_bar) return R.attr.jx_course_0_bar;
        if (colorRes == R.color.course_1_fill) return R.attr.jx_course_1_fill;
        if (colorRes == R.color.course_1_bar) return R.attr.jx_course_1_bar;
        if (colorRes == R.color.course_2_fill) return R.attr.jx_course_2_fill;
        if (colorRes == R.color.course_2_bar) return R.attr.jx_course_2_bar;
        if (colorRes == R.color.course_3_fill) return R.attr.jx_course_3_fill;
        if (colorRes == R.color.course_3_bar) return R.attr.jx_course_3_bar;
        if (colorRes == R.color.course_4_fill) return R.attr.jx_course_4_fill;
        if (colorRes == R.color.course_4_bar) return R.attr.jx_course_4_bar;
        if (colorRes == R.color.course_5_fill) return R.attr.jx_course_5_fill;
        if (colorRes == R.color.course_5_bar) return R.attr.jx_course_5_bar;
        return 0;
    }

    /** 按当前主题解析一个颜色资源；主题色板内的自动跟随主题，白/黑等固定色保持原值 */
    public static int color(Context ctx, int colorRes) {
        int attr = attrFor(colorRes);
        if (attr != 0) {
            return attrColor(ctx, attr);
        }
        return ContextCompat.getColor(ctx, colorRes);
    }
}
