package cn.jxut.jiangxiaoke;

import android.content.Context;
import android.content.SharedPreferences;

/** 本地存储（SharedPreferences 单例） */
public final class Store {

    private static SharedPreferences sp;
    private static Context app;

    private Store() {
    }

    public static void init(Context ctx) {
        if (app == null) {
            app = ctx.getApplicationContext();
        }
        if (sp == null) {
            sp = ctx.getApplicationContext().getSharedPreferences("jiangxiaoke", Context.MODE_PRIVATE);
        }
    }

    public static Context ctx() {
        return app;
    }

    public static SharedPreferences p() {
        return sp;
    }

    public static String get(String key, String def) {
        try {
            return sp.getString(key, def);
        } catch (Exception e) {
            return def;
        }
    }

    public static void put(String key, String value) {
        sp.edit().putString(key, value).apply();
    }

    public static long getLong(String key, long def) {
        return sp.getLong(key, def);
    }

    public static void putLong(String key, long value) {
        sp.edit().putLong(key, value).apply();
    }

    public static int getInt(String key, int def) {
        return sp.getInt(key, def);
    }

    public static void putInt(String key, int value) {
        sp.edit().putInt(key, value).apply();
    }

    public static boolean getBool(String key, boolean def) {
        return sp.getBoolean(key, def);
    }

    public static void putBool(String key, boolean value) {
        sp.edit().putBoolean(key, value).apply();
    }

    /**
     * 关键标志同步落盘。
     *
     * apply() 先写内存再排队刷磁盘，进程被用户从最近任务里划掉时，
     * 队列里没写完的那一下就丢了。登录标志正是这种「丢一下就掉登录」的数据，
     * 所以单独用 commit() 写，返回后才算真的记上。
     */
    public static boolean putBoolSync(String key, boolean value) {
        try {
            return sp.edit().putBoolean(key, value).commit();
        } catch (Exception e) {
            return false;
        }
    }

    public static void remove(String... keys) {
        SharedPreferences.Editor e = sp.edit();
        for (String k : keys) {
            e.remove(k);
        }
        e.apply();
    }
}
