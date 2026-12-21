package cn.jxut.jiangxiaoke;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 收件手机号绑定。
 *
 * 只存在本机，用于两件事：查快递时给需要核验的快递公司（顺丰、京东等）带上后四位；
 * 以及在身份码里标注这张码属于哪个号码。不上传、不参与校内接口。
 */
public final class Phone {

    private static final String KEY = "phones";

    public static class Item {
        public String number = "";
        public String label = "";
        public boolean def;
    }

    private Phone() {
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
                it.number = o.optString("number", "");
                it.label = o.optString("label", "");
                it.def = o.optBoolean("def", false);
                if (!it.number.isEmpty()) {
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
                o.put("number", it.number);
                o.put("label", it.label);
                o.put("def", it.def);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        Store.put(KEY, arr.toString());
    }

    /** 已存在则更新标签，不会产生重复号码 */
    public static void add(String number, String label) {
        String num = normalize(number);
        if (num.isEmpty()) {
            return;
        }
        List<Item> items = list();
        boolean first = items.isEmpty();
        for (Item it : items) {
            if (it.number.equals(num)) {
                it.label = label == null ? "" : label.trim();
                save(items);
                return;
            }
        }
        Item it = new Item();
        it.number = num;
        it.label = label == null ? "" : label.trim();
        it.def = first;
        items.add(it);
        save(items);
    }

    public static void remove(String number) {
        List<Item> items = list();
        boolean removedDefault = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).number.equals(normalize(number))) {
                removedDefault = items.get(i).def;
                items.remove(i);
                break;
            }
        }
        if (removedDefault && !items.isEmpty()) {
            items.get(0).def = true;
        }
        save(items);
    }

    public static void setDefault(String number) {
        String num = normalize(number);
        List<Item> items = list();
        for (Item it : items) {
            it.def = it.number.equals(num);
        }
        save(items);
    }

    public static Item def() {
        List<Item> items = list();
        for (Item it : items) {
            if (it.def) {
                return it;
            }
        }
        return items.isEmpty() ? null : items.get(0);
    }

    /** 只保留数字，去掉 +86、空格、横线 */
    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replaceAll("[^0-9]", "");
        if (s.length() == 13 && s.startsWith("86")) {
            s = s.substring(2);
        }
        return s;
    }

    public static boolean valid(String raw) {
        return normalize(raw).matches("1\\d{10}");
    }

    public static String mask(String raw) {
        String s = normalize(raw);
        if (s.length() < 7) {
            return s;
        }
        return s.substring(0, 3) + "****" + s.substring(s.length() - 4);
    }

    /** 顺丰、京东等查询需要收件人手机后四位 */
    public static String last4(String raw) {
        String s = normalize(raw);
        return s.length() >= 4 ? s.substring(s.length() - 4) : s;
    }
}
