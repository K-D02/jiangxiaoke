package cn.jxut.jiangxiaoke;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 图书馆座位预约到期时间（本地记录）。
 *
 * 学校图书馆座位预约在门户里是独立 H5，没有可直接读取预约单的原生接口，
 * 所以这里让用户把「到期时间 + 位置」记在 App 里，到期前 15 分钟本地闹钟提醒。
 */
public final class SeatStore {

    private static final String KEY = "seat_reminders";

    public static final class Seat {
        public long id;
        public String place = "";
        public long expireAt;
        public boolean reminded;
    }

    private SeatStore() {
    }

    public static List<Seat> load() {
        List<Seat> out = new ArrayList<>();
        String raw = Store.get(KEY, "");
        if (raw.isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Seat s = new Seat();
                s.id = o.optLong("id", 0);
                s.place = o.optString("place", "");
                s.expireAt = o.optLong("expireAt", 0);
                s.reminded = o.optBoolean("reminded", false);
                if (s.id > 0 && s.expireAt > 0) {
                    out.add(s);
                }
            }
        } catch (Exception ignored) {
        }
        out.sort((a, b) -> Long.compare(a.expireAt, b.expireAt));
        return out;
    }

    public static void save(List<Seat> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Seat s : list) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("place", s.place == null ? "" : s.place);
                o.put("expireAt", s.expireAt);
                o.put("reminded", s.reminded);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        Store.put(KEY, arr.toString());
    }

    public static Seat add(Context ctx, String place, long expireAt) {
        if (ctx != null) {
            Store.init(ctx);
        }
        Seat s = new Seat();
        s.id = System.currentTimeMillis();
        // 同一毫秒连点两次时把 id 错开
        for (Seat old : load()) {
            if (old.id == s.id) {
                s.id++;
            }
        }
        s.place = place == null || place.trim().isEmpty() ? "图书馆座位" : place.trim();
        s.expireAt = expireAt;
        s.reminded = false;
        List<Seat> all = load();
        all.add(s);
        save(all);
        return s;
    }

    public static boolean remove(Context ctx, long id) {
        if (ctx != null) {
            Store.init(ctx);
        }
        List<Seat> all = load();
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id == id) {
                all.remove(i);
                save(all);
                return true;
            }
        }
        return false;
    }

    /**
     * 自动清理已到期的座位记录（到期时间 <= now），返回删掉了几条。
     * 到期后记录不再保留在首页，也不会再参与提醒排序；有变化才落盘。
     */
    public static int pruneExpired(long now) {
        List<Seat> all = load();
        int before = all.size();
        java.util.Iterator<Seat> it = all.iterator();
        while (it.hasNext()) {
            if (it.next().expireAt <= now) {
                it.remove();
            }
        }
        int removed = before - all.size();
        if (removed > 0) {
            save(all);
        }
        return removed;
    }

    /** 还没提醒、还没到期的预约数（设置页摘要用） */
    public static int pendingCount(Context ctx, long now) {
        if (ctx != null) {
            Store.init(ctx);
        }
        int n = 0;
        for (Seat s : load()) {
            if (!s.reminded && s.expireAt > now) {
                n++;
            }
        }
        return n;
    }
}
