package cn.jxut.jiangxiaoke;

import android.content.Context;

import org.json.JSONArray;

import java.util.LinkedHashSet;
import java.util.Set;

/** 通知偏好：每一项提醒都可单独开关；默认开课前提醒与今日课程，其余按需开启 */
public final class NotifyPrefs {

    public static final String KEY_CLASS = "notify_class";
    public static final String KEY_DAILY = "notify_daily";
    public static final String KEY_INFO = "notify_info";
    public static final String KEY_SEAT = "notify_seat";
    public static final String KEY_ISLAND = "notify_island";
    public static final String KEY_WINTER = "notify_winter";
    private static final String KEY_CLASS_DONE = "notify_class_done";

    /** 课程提前提醒的分钟数：需求固定为课前 30 分钟 */
    public static final int CLASS_LEAD_MINUTES = 30;
    /** 图书馆座位到期前的提醒分钟数 */
    public static final int SEAT_LEAD_MINUTES = 15;
    /** 低余额提醒阈值（元） */
    public static final double LOW_POWER_YUAN = 20.0;

    private NotifyPrefs() {
    }

    private static void init(Context ctx) {
        if (ctx != null) {
            Store.init(ctx);
        }
    }

    public static boolean isClassEnabled(Context ctx) {
        init(ctx);
        return Store.getBool(KEY_CLASS, true);
    }

    public static void setClassEnabled(Context ctx, boolean on) {
        init(ctx);
        Store.putBool(KEY_CLASS, on);
    }

    public static boolean isDailyEnabled(Context ctx) {
        init(ctx);
        return Store.getBool(KEY_DAILY, true);
    }

    public static void setDailyEnabled(Context ctx, boolean on) {
        init(ctx);
        Store.putBool(KEY_DAILY, on);
    }

    public static boolean isInfoEnabled(Context ctx) {
        init(ctx);
        return Store.getBool(KEY_INFO, true);
    }

    public static void setInfoEnabled(Context ctx, boolean on) {
        init(ctx);
        Store.putBool(KEY_INFO, on);
    }

    public static boolean isSeatEnabled(Context ctx) {
        init(ctx);
        return Store.getBool(KEY_SEAT, true);
    }

    public static void setSeatEnabled(Context ctx, boolean on) {
        init(ctx);
        Store.putBool(KEY_SEAT, on);
    }

    public static boolean isIslandEnabled(Context ctx) {
        init(ctx);
        return Store.getBool(KEY_ISLAND, false);
    }

    public static void setIslandEnabled(Context ctx, boolean on) {
        init(ctx);
        Store.putBool(KEY_ISLAND, on);
    }

    /** false=夏季作息（14:30 下午第一节），true=冬季作息（14:00） */
    public static boolean isWinter(Context ctx) {
        init(ctx);
        return Store.getBool(KEY_WINTER, false);
    }

    public static void setWinter(Context ctx, boolean winter) {
        init(ctx);
        Store.putBool(KEY_WINTER, winter);
    }

    // ---- 已提醒过的课程触发点：避免在课点附近反复改设置/重排时重复弹同一节课 ----

    public static Set<String> classDone() {
        Set<String> out = new LinkedHashSet<>();
        String raw = Store.get(KEY_CLASS_DONE, "");
        if (raw.isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                out.add(arr.optString(i, ""));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void markClassDone(String key) {
        if (key == null || key.isEmpty()) {
            return;
        }
        Set<String> set = classDone();
        set.add(key);
        // 只留最近 80 条，避免无限增长
        while (set.size() > 80) {
            String first = set.iterator().next();
            set.remove(first);
        }
        JSONArray arr = new JSONArray();
        for (String s : set) {
            arr.put(s);
        }
        Store.put(KEY_CLASS_DONE, arr.toString());
    }
}
