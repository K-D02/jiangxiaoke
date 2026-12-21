package cn.jxut.jiangxiaoke;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 取件身份码。
 *
 * 菜鸟驿站、京东、顺丰这些平台的取件身份码要靠各自账号登录才能刷新，第三方应用拿不到；
 * 所以这里做的是把用户自己看到的那串码存下来，出门取件时全屏放大、调亮，画成条码给驿站扫描枪读。
 * 完全本地保存，不外传。
 */
public final class Identity {

    private static final String KEY = "identities";

    /** 平台编码 → 显示名 */
    public static final String[][] PLATFORMS = {
            {"cainiao", "菜鸟驿站"},
            {"jd", "京东物流"},
            {"sf", "顺丰速运"},
            {"yuantong", "圆通速递"},
            {"taobao", "淘宝 / 天猫"},
            {"pdd", "拼多多"},
            {"douyin", "抖音电商"},
            {"other", "其他平台"},
    };

    public static class Item {
        public String platform = "";
        public String code = "";
        public String note = "";
        public String phone = "";
        public long t;
    }

    private Identity() {
    }

    public static String platformName(String code) {
        for (String[] p : PLATFORMS) {
            if (p[0].equals(code)) {
                return p[1];
            }
        }
        return code == null || code.isEmpty() ? "其他平台" : code;
    }

    public static List<Item> list() {
        List<Item> out = new ArrayList<>();
        String raw = Store.get(KEY, "");
        if (raw.isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.platform = o.optString("platform", "");
                it.code = o.optString("code", "");
                it.note = o.optString("note", "");
                it.phone = o.optString("phone", "");
                it.t = o.optLong("t", 0);
                if (!it.code.isEmpty()) {
                    out.add(it);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void save(List<Item> items) {
        JSONArray arr = new JSONArray();
        try {
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("platform", it.platform);
                o.put("code", it.code);
                o.put("note", it.note);
                o.put("phone", it.phone);
                o.put("t", it.t);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        Store.put(KEY, arr.toString());
    }

    /** 同平台同码只保留一条，新加的排在最前 */
    public static void add(Item item) {
        if (item == null || item.code == null || item.code.trim().isEmpty()) {
            return;
        }
        item.code = item.code.trim();
        item.t = System.currentTimeMillis();
        List<Item> items = list();
        for (int i = 0; i < items.size(); i++) {
            Item x = items.get(i);
            if (x.code.equals(item.code) && x.platform.equals(item.platform)) {
                items.remove(i);
                break;
            }
        }
        items.add(0, item);
        while (items.size() > 20) {
            items.remove(items.size() - 1);
        }
        save(items);
    }

    public static void remove(String platform, String code) {
        List<Item> items = list();
        for (int i = 0; i < items.size(); i++) {
            Item x = items.get(i);
            if (x.code.equals(code) && x.platform.equals(platform)) {
                items.remove(i);
                break;
            }
        }
        save(items);
    }

    public static void clear() {
        Store.remove(KEY);
    }
}
