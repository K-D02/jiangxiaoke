package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 手机号规整规则：快递接口只认 11 位、后四位做归属校验，
 * 用户在输入框里常带空格、+86、横线，这里统一清洗后再存。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PhoneTest {

    @Test
    public void normalizesCommonFormats() {
        assertEquals("13800138000", Phone.normalize("138 0013 8000"));
        assertEquals("13800138000", Phone.normalize("138-0013-8000"));
        assertEquals("13800138000", Phone.normalize("+86 13800138000"));
        assertEquals("13800138000", Phone.normalize("8613800138000"));
    }

    @Test
    public void validatesElevenDigitsStartingWithOne() {
        assertTrue(Phone.valid("13800138000"));
        assertTrue(Phone.valid("+86 138 0013 8000"));
        assertFalse(Phone.valid("1380013800"));
        assertFalse(Phone.valid("23800138000"));
        assertFalse(Phone.valid(""));
    }

    @Test
    public void masksMiddleDigits() {
        assertEquals("138****8000", Phone.mask("13800138000"));
    }

    @Test
    public void last4FeedsCarrierVerification() {
        assertEquals("8000", Phone.last4("13800138000"));
        assertEquals("8000", Phone.last4("138 0013 8000"));
        assertEquals("", Phone.last4(""));
    }
}
