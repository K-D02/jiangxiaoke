package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 验证码图送进 OCR 前的预处理。
 *
 * 学校验证码是彩色字压在白底上，原图通常只有 60×20。
 * 直接喂给 ML Kit 基本认不出来，必须先压成黑白、再放大，这两步不能悄悄失效。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class AutoLoginOcrPrepTest {

    private Bitmap strip(int color) {
        Bitmap b = Bitmap.createBitmap(6, 2, Bitmap.Config.ARGB_8888);
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 2; y++) {
                b.setPixel(x, y, color);
            }
        }
        return b;
    }

    @Test
    public void outputIsPaddedAndEnlarged() {
        Bitmap src = strip(0xFFFFFFFF);
        Bitmap out = AutoLogin.prepareForOcr(src);
        // 原图 6×2，会被放大并四周补 12px 白边
        assertTrue("必须放大，否则 ML Kit 认不出小字", out.getWidth() > 6);
        assertTrue(out.getHeight() > 2);
        // 四角是补出来的白边
        assertEquals(0xFFFFFFFF, out.getPixel(0, 0));
        assertEquals(0xFFFFFFFF, out.getPixel(out.getWidth() - 1, out.getHeight() - 1));
    }

    @Test
    public void pureWhiteStaysWhite() {
        Bitmap out = AutoLogin.prepareForOcr(strip(0xFFFFFFFF));
        int cx = out.getWidth() / 2;
        int cy = out.getHeight() / 2;
        assertEquals("白底不能被当成笔画", 0xFFFFFFFF, out.getPixel(cx, cy));
    }

    @Test
    public void coloredStrokeBecomesBlack() {
        // 纯绿：三个通道里有两个很高，只有一个偏低——正是「彩色字」的形态
        Bitmap src = strip(0xFF33CC33);
        Bitmap out = AutoLogin.prepareForOcr(src);
        int cx = out.getWidth() / 2;
        int cy = out.getHeight() / 2;
        int px = out.getPixel(cx, cy);
        assertEquals("彩色笔画应被压成黑色", 0xFF, (px >> 24) & 0xFF);
        assertTrue("笔画必须足够暗", ((px >> 16) & 0xFF) < 60);
    }

    @Test
    public void palePinkIsStillTreatedAsInk() {
        // 验证码里的粉色（R 高、G 低）在灰度上不算暗，但单通道明显低，必须判成笔画
        Bitmap src = strip(0xFFE040A0);
        Bitmap out = AutoLogin.prepareForOcr(src);
        int px = out.getPixel(out.getWidth() / 2, out.getHeight() / 2);
        assertTrue("浅色笔画也不能漏掉", ((px >> 16) & 0xFF) < 60);
    }
}
