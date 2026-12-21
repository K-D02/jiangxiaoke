package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/**
 * 验证码文字归一化。
 *
 * 自动重登最脆弱的一环就是这里：识别结果多带一个空格、把 0 写成 O，
 * 这一次重登就白跑一趟。这些转换必须能单独验证。
 */
public class CaptchaTextTest {

    @Test
    public void fullWidthBecomesHalfWidth() {
        assertEquals("6007", CaptchaText.cleanup("６００７"));
        assertEquals("AB12", CaptchaText.cleanup("ＡＢ１２"));
    }

    @Test
    public void noiseIsDropped() {
        assertEquals("6007", CaptchaText.cleanup(" 6 0 0 7 "));
        assertEquals("a9b2", CaptchaText.cleanup("a9-b2"));
        assertEquals("", CaptchaText.cleanup("。、；"));
        assertEquals("", CaptchaText.cleanup(null));
    }

    @Test
    public void tooLongIsTruncated() {
        assertEquals(8, CaptchaText.cleanup("1234567890abc").length());
    }

    @Test
    public void lettersThatAreReallyDigitsGetASecondChance() {
        List<String> v = CaptchaText.variants("6OO7");
        // 第一个候选永远是识别原样：识别对了就不该乱改
        assertEquals("6OO7", v.get(0));
        assertTrue(v.contains("6007"));
    }

    @Test
    public void pureDigitsProduceOnlyOneCandidate() {
        List<String> v = CaptchaText.variants("6007");
        assertEquals(1, v.size());
        assertEquals("6007", v.get(0));
    }

    @Test
    public void emptyInputProducesNothing() {
        assertTrue(CaptchaText.variants("").isEmpty());
        assertTrue(CaptchaText.variants(null).isEmpty());
    }

    @Test
    public void usabilityIsStrictEnoughToSkipGarbage() {
        assertTrue(CaptchaText.usable("6007"));
        assertTrue(CaptchaText.usable("6O07"));
        assertTrue(CaptchaText.usable(" a9b2 "));
        assertFalse(CaptchaText.usable(""));
        assertFalse(CaptchaText.usable("6"));
        assertFalse(CaptchaText.usable("abcdefgh"));
    }

    @Test
    public void transientErrorsDoNotBurnTheFuse() {
        // 网络问题、取不到验证码都属于「还没真试过」，不能计入连续失败
        assertTrue(AutoLogin.isTransient("网络异常"));
        assertTrue(AutoLogin.isTransient("取不到验证码"));
        assertTrue(AutoLogin.isTransient("验证码识别不出来"));
        assertTrue(AutoLogin.isTransient(null));
        // 密码错了是真失败，必须计
        assertFalse(AutoLogin.isTransient("学号或密码错误"));
        assertFalse(AutoLogin.isTransient("验证码错误或已过期"));
    }
}
