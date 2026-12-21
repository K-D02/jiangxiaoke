package cn.jxut.jiangxiaoke;

import org.json.JSONObject;

/** 一门课程 */
public class Course {

    /** 教务系统同步来的，下次同步会被覆盖 */
    public static final String SRC_SERVER = "server";
    /** 手动补的课，同步永远不覆盖 */
    public static final String SRC_MANUAL = "manual";
    /** 图片识别导入的，同步永远不覆盖 */
    public static final String SRC_OCR = "ocr";

    /** 教务的课程块 id，合并多周数据时用来认出「同一门课」 */
    public String serverId = "";
    public String name = "";
    public String teacher = "";
    public String room = "";
    /** 周次表达式：1-16 / 1,3,5 / 1-8,10-16；留空表示每周 */
    public String weeks = "";
    public int day = 1;     // 1=周一 … 7=周日
    public int start = 1;   // 起始节
    public int end = 2;     // 结束节
    public int color = 0;   // 调色板索引
    /** 来源：server / manual / ocr */
    public String source = SRC_SERVER;

    /** 同步时不参与覆盖的课程（手动补的、图片识别的） */
    public boolean isLocalOnly() {
        return SRC_MANUAL.equals(source) || SRC_OCR.equals(source);
    }

    public String sourceName() {
        if (SRC_MANUAL.equals(source)) {
            return "手动添加";
        }
        if (SRC_OCR.equals(source)) {
            return "图片识别";
        }
        return "教务同步";
    }

    /**
     * 判重键：同名同天同节次还不够——单双周可能换教室、换老师，
     * 这些是不同的课位，旧键会把它们并成一门，表现就是「课少了」。
     */
    public String key() {
        return name + "|" + day + "|" + start + "|" + end
                + "|" + (weeks == null ? "" : weeks)
                + "|" + (room == null ? "" : room);
    }

    public boolean activeIn(int week) {
        if (weeks == null || weeks.trim().isEmpty()) {
            return true;
        }
        String w = weeks.replace("周", "").replace(" ", "");
        boolean oddOnly = w.contains("单") || w.contains("奇");
        boolean evenOnly = w.contains("双") || w.contains("偶");
        if (oddOnly && week % 2 != 1) {
            return false;
        }
        if (evenOnly && week % 2 != 0) {
            return false;
        }
        w = w.replace("单", "").replace("奇", "").replace("双", "").replace("偶", "");
        // 正方会写成「1-16周(单)」「第1-16周」，统一只留数字和分隔符，
        // 不然去掉标记后残留的括号会让整段周次解析失败——表现就是「这门课哪周都不显示」。
        w = w.replaceAll("[^0-9,\\-;；，]", "");
        w = w.replace("；", ";").replace("，", ",");
        if (w.isEmpty()) {
            return true;
        }
        for (String part : w.split("[,，;；]")) {
            if (part.isEmpty()) {
                continue;
            }
            int dash = part.indexOf('-');
            if (dash > 0) {
                try {
                    int a = Integer.parseInt(part.substring(0, dash).trim());
                    int b = Integer.parseInt(part.substring(dash + 1).trim());
                    if (week >= Math.min(a, b) && week <= Math.max(a, b)) {
                        return true;
                    }
                } catch (Exception ignored) {
                }
            } else {
                try {
                    if (Integer.parseInt(part.trim()) == week) {
                        return true;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return false;
    }

    public String timeText() {
        return "周" + dayName(day) + " 第" + start + "-" + end + "节";
    }

    public static String dayName(int day) {
        String[] n = {"", "一", "二", "三", "四", "五", "六", "日"};
        return (day >= 1 && day <= 7) ? n[day] : "一";
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("serverId", serverId);
            o.put("name", name);
            o.put("teacher", teacher);
            o.put("room", room);
            o.put("weeks", weeks);
            o.put("day", day);
            o.put("start", start);
            o.put("end", end);
            o.put("color", color);
            o.put("source", source);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static Course fromJson(JSONObject o) {
        Course c = new Course();
        c.serverId = o.optString("serverId", "");
        c.name = o.optString("name", "");
        c.teacher = o.optString("teacher", "");
        c.room = o.optString("room", "");
        c.weeks = o.optString("weeks", "");
        c.day = o.optInt("day", 1);
        c.start = o.optInt("start", 1);
        c.end = o.optInt("end", c.start);
        c.color = o.optInt("color", 0);
        // 老数据没有 source 字段：早期版本只有教务同步，按 server 处理
        c.source = o.optString("source", SRC_SERVER);
        if (c.end < c.start) {
            c.end = c.start;
        }
        return c;
    }

    public String detail() {
        StringBuilder sb = new StringBuilder();
        if (!teacher.isEmpty()) {
            sb.append("教师：").append(teacher);
        }
        if (!room.isEmpty()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("地点：").append(room);
        }
        if (!weeks.isEmpty()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("周次：").append(weeks);
        }
        return sb.toString();
    }
}
