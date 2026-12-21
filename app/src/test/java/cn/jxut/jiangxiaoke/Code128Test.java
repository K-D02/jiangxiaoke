package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 条码编码回归。
 * 期望值来自成熟条码库对同一输入的编码结果（逐位比对），
 * 保证应用里画出来的条码是真能被扫描枪识读的，不是装饰图。
 */
public class Code128Test {

    /** "75312345678901"：14 位偶数，走 Code C */
    private static final String EXPECT_MIDDLE =
            "110100111001100001001011011000110111011011101011101100010000"
                    + "1011001101101111011001101100111001101001100011101011";

    /**
     * "SFEXPRESS"：纯字母，走 Code B。
     * 纯字母场景下与参考实现的位串必须逐位相同——码表、校验位、终止符任一环节错了这里就挂。
     * （字母+数字混合时参考实现会自动切 Code C 压缩长度，本实现统一用 B，条码略长但同样合法可扫，
     * 因此混合串不做位串等同断言。）
     */
    private static final String EXPECT_SF =
            "110100100001101110100010001100010100011010001110001011011101"
                    + "110110110001011101000110100011011101000110111010001011001000"
                    + "01100011101011";

    @Test
    public void numericUsesCodeCAndMatchesReference() {
        assertEquals(EXPECT_MIDDLE, Code128.bits("75312345678901"));
    }

    @Test
    public void alphanumericUsesCodeBAndMatchesReference() {
        assertEquals(EXPECT_SF, Code128.bits("SFEXPRESS"));
    }

    @Test
    public void everySymbolIsElevenModulesAndEndsWithStop() {
        String bits = Code128.bits("12345678");
        assertTrue(bits.endsWith("1100011101011"));
        int body = bits.length() - 13;
        assertEquals(0, body % 11);
    }

    @Test
    public void checksumFollowsStandard() {
        // START_C + 12 + 34，校验位 = (105 + 1*12 + 2*34) % 103 = 82
        int[] s = Code128.encode("1234");
        assertEquals(105, s[0]);
        assertEquals(12, s[1]);
        assertEquals(34, s[2]);
        assertEquals(82, s[3]);
        assertEquals(106, s[4]);
    }

    @Test
    public void oddDigitCountSwitchesToCodeCAfterFirst() {
        int[] s = Code128.encode("7531234");
        assertEquals(104, s[0]);
        assertEquals('7' - 32, s[1]);
        assertEquals(99, s[2]);
        assertEquals(53, s[3]);
        assertEquals(12, s[4]);
        assertEquals(34, s[5]);
        assertEquals("起始+首位+切换+三组数字+校验+终止", 8, s.length);
        assertEquals(106, s[s.length - 1]);
    }

    @Test
    public void unsupportedCharsProduceNothing() {
        assertEquals("", Code128.bits("身份码"));
        assertEquals("", Code128.bits(""));
    }
}
