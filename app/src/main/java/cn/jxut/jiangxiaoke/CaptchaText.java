package cn.jxut.jiangxiaoke;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 验证码文字的归一化。
 *
 * 学校的图形验证码是 4 位彩色字符，没有干扰线，但识别出来经常带噪：
 * 全角数字、空格、把 0 认成 O、把 1 认成 l 或 I。
 * 这里只做纯字符串处理，方便拿真实识别结果做回归。
 */
public final class CaptchaText {

    /** 一组常见误认：识别结果里的字母，多半是数字被看错 */
    private static final char[][] CONFUSABLE = {
            {'O', '0'}, {'o', '0'}, {'D', '0'},
            {'I', '1'}, {'l', '1'}, {'i', '1'}, {'|', '1'},
            {'Z', '2'}, {'z', '2'},
            {'S', '5'}, {'s', '5'},
            {'G', '6'},
            {'B', '8'},
            {'q', '9'}, {'g', '9'},
    };

    private CaptchaText() {
    }

    /** 全角转半角，只留下字母与数字 */
    public static String cleanup(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= '０' && ch <= '９') {
                ch = (char) ('0' + (ch - '０'));
            } else if (ch >= 'Ａ' && ch <= 'Ｚ') {
                ch = (char) ('A' + (ch - 'Ａ'));
            } else if (ch >= 'ａ' && ch <= 'ｚ') {
                ch = (char) ('a' + (ch - 'ａ'));
            }
            boolean digit = ch >= '0' && ch <= '9';
            boolean upper = ch >= 'A' && ch <= 'Z';
            boolean lower = ch >= 'a' && ch <= 'z';
            if (digit || upper || lower) {
                sb.append(ch);
            }
        }
        String s = sb.toString();
        // 验证码是 4 位；识别偶尔会把两个字符粘成一串，截到 8 位够用了
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    /**
     * 生成要依次尝试的候选串。
     *
     * 第一个永远是识别原样——识别对了就不该乱改；
     * 第二个把易混字母按数字重写（验证码里绝大多数是数字）。
     * 只给两个，避免一次重登把账号试锁。
     */
    public static List<String> variants(String raw) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String base = cleanup(raw);
        if (base.isEmpty()) {
            return new ArrayList<>();
        }
        out.add(base);

        StringBuilder digit = new StringBuilder();
        boolean changed = false;
        for (int i = 0; i < base.length(); i++) {
            char ch = base.charAt(i);
            char mapped = ch;
            for (char[] pair : CONFUSABLE) {
                if (pair[0] == ch) {
                    mapped = pair[1];
                    break;
                }
            }
            if (mapped != ch) {
                changed = true;
            }
            digit.append(mapped);
        }
        if (changed) {
            out.add(digit.toString());
        }
        // 服务端不区分大小写时，小写版本有时能救回被大小写坑到的那一次
        String lower = base.toLowerCase(Locale.ROOT);
        if (!lower.equals(base) && !digit.toString().equals(lower)) {
            out.add(lower);
        }
        return new ArrayList<>(out);
    }

    /** 识别结果看着不像验证码（空、或长度差得离谱）时直接放弃这一轮 */
    public static boolean usable(String raw) {
        String s = cleanup(raw);
        return s.length() >= 3 && s.length() <= 6;
    }
}
