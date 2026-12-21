package cn.jxut.jiangxiaoke;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 电费余额记录（本地） */
public final class Power {

    private static final String KEY = "power_records";
    private static final int MAX = 200;

    private Power() {
    }

    public static class Rec {
        public long t;
        public double v;

        public Rec(long t, double v) {
            this.t = t;
            this.v = v;
        }
    }

    public static List<Rec> load() {
        List<Rec> out = new ArrayList<>();
        String raw = Store.get(KEY, "");
        if (raw.isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Rec(o.optLong("t"), o.optDouble("v")));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void add(double value) {
        List<Rec> list = load();
        long now = System.currentTimeMillis();
        if (!list.isEmpty() && Math.abs(list.get(list.size() - 1).t - now) < 60_000
                && Math.abs(list.get(list.size() - 1).v - value) < 0.005) {
            return;
        }
        list.add(new Rec(now, value));
        while (list.size() > MAX) {
            list.remove(0);
        }
        save(list);
    }

    public static void save(List<Rec> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Rec r : list) {
                JSONObject o = new JSONObject();
                o.put("t", r.t);
                o.put("v", r.v);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        Store.put(KEY, arr.toString());
    }

    public static void clear() {
        Store.remove(KEY);
    }

    public static Rec latest() {
        List<Rec> all = load();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    /** 依据最近记录的平均日消耗估算可用天数 */
    public static double daysLeft() {
        List<Rec> all = load();
        if (all.size() < 2) {
            return -1;
        }
        Rec first = all.get(Math.max(0, all.size() - 8));
        Rec last = all.get(all.size() - 1);
        double days = (last.t - first.t) / (1000d * 3600 * 24);
        if (days < 0.2) {
            return -1;
        }
        double burn = (first.v - last.v) / days;
        if (burn <= 0.01) {
            return -1;
        }
        return last.v / burn;
    }
}
