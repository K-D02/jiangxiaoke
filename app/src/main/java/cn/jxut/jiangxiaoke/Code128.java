package cn.jxut.jiangxiaoke;

/**
 * Code128 条码编码（输出模块位串，1 为黑条）。
 *
 * 码表取自 Code128 标准 107 个符号的条空模式，每符号 11 模块，终止符 13 模块。
 * 编码策略与常见的自动选择一致：纯数字且长度够就用 Code C（两位一符号，条码更短），
 * 其余走 Code B（ASCII 32-126）。
 *
 * 输出结果在 Code128Test 里与成熟实现的编码结果逐位比对，避免生成扫不出来的假条码。
 */
public final class Code128 {

    /** 107 个符号的模块位串：0-102 数据符，103/104/105 起始符，106 终止符 */
    private static final String[] BARS = {
            "11011001100", "11001101100", "11001100110", "10010011000", "10010001100",
            "10001001100", "10011001000", "10011000100", "10001100100", "11001001000",
            "11001000100", "11000100100", "10110011100", "10011011100", "10011001110",
            "10111001100", "10011101100", "10011100110", "11001110010", "11001011100",
            "11001001110", "11011100100", "11001110100", "11101101110", "11101001100",
            "11100101100", "11100100110", "11101100100", "11100110100", "11100110010",
            "11011011000", "11011000110", "11000110110", "10100011000", "10001011000",
            "10001000110", "10110001000", "10001101000", "10001100010", "11010001000",
            "11000101000", "11000100010", "10110111000", "10110001110", "10001101110",
            "10111011000", "10111000110", "10001110110", "11101110110", "11010001110",
            "11000101110", "11011101000", "11011100010", "11011101110", "11101011000",
            "11101000110", "11100010110", "11101101000", "11101100010", "11100011010",
            "11101111010", "11001000010", "11110001010", "10100110000", "10100001100",
            "10010110000", "10010000110", "10000101100", "10000100110", "10110010000",
            "10110000100", "10011010000", "10011000010", "10000110100", "10000110010",
            "11000010010", "11001010000", "11110111010", "11000010100", "10001111010",
            "10100111100", "10010111100", "10010011110", "10111100100", "10011110100",
            "10011110010", "11110100100", "11110010100", "11110010010", "11011011110",
            "11011110110", "11110110110", "10101111000", "10100011110", "10001011110",
            "10111101000", "10111100010", "11110101000", "11110100010", "10111011110",
            "10111101110", "11101011110", "11110101110", "11010000100", "11010010000",
            "11010011100", "1100011101011"
    };

    private static final int START_B = 104;
    private static final int START_C = 105;
    private static final int MODE_C = 99;
    private static final int STOP = 106;

    private Code128() {
    }

    /** 生成模块位串；含不可编码字符时返回空串 */
    public static String bits(String data) {
        int[] symbols = encode(data);
        if (symbols.length == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(symbols.length * 11 + 2);
        for (int s : symbols) {
            sb.append(BARS[s]);
        }
        return sb.toString();
    }

    /** 符号值序列：起始符 + 数据符 + 校验符 + 终止符 */
    static int[] encode(String data) {
        if (data == null || data.isEmpty()) {
            return new int[0];
        }
        StringBuilder digits = new StringBuilder();
        boolean allDigits = true;
        for (int i = 0; i < data.length(); i++) {
            if (!Character.isDigit(data.charAt(i))) {
                allDigits = false;
                break;
            }
            digits.append(data.charAt(i));
        }

        java.util.List<Integer> out = new java.util.ArrayList<>();
        int start;
        if (allDigits && digits.length() >= 4) {
            if (digits.length() % 2 == 0) {
                start = START_C;
                out.add(start);
                for (int i = 0; i < digits.length(); i += 2) {
                    out.add(Integer.parseInt(digits.substring(i, i + 2)));
                }
            } else {
                // 奇数位：先用 B 表示首位数字，再切到 C 两位一组
                start = START_B;
                out.add(start);
                out.add(digits.charAt(0) - 32);
                out.add(MODE_C);
                for (int i = 1; i < digits.length(); i += 2) {
                    out.add(Integer.parseInt(digits.substring(i, i + 2)));
                }
            }
        } else {
            start = START_B;
            out.add(start);
            for (int i = 0; i < data.length(); i++) {
                char c = data.charAt(i);
                if (c < 32 || c > 126) {
                    return new int[0];
                }
                out.add(c - 32);
            }
        }

        int sum = start;
        for (int i = 1; i < out.size(); i++) {
            sum += i * out.get(i);
        }
        out.add(sum % 103);
        out.add(STOP);

        int[] result = new int[out.size()];
        for (int i = 0; i < out.size(); i++) {
            result[i] = out.get(i);
        }
        return result;
    }
}
