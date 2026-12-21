package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 我的页的 Bug 反馈入口：布局上显示的群号必须和复制用的常量一致。
 * 不 inflate 布局——Robolectric  inflate SwitchMaterial 需要完整 Material 主题，跟这一行无关。
 */
public class FeedbackEntryTest {

    @Test
    public void feedbackRowShowsTheSameQqGroupWeCopy() throws Exception {
        String xml = new String(Files.readAllBytes(
                Paths.get("src/main/res/layout/view_profile.xml")), StandardCharsets.UTF_8);
        assertTrue("应有反馈入口", xml.contains("android:id=\"@+id/btnFeedback\""));
        assertTrue("应有副标题 id", xml.contains("android:id=\"@+id/feedbackSub\""));
        assertEquals("1121717044", MainActivity.FEEDBACK_QQ);
        assertTrue("布局文案要带群号", xml.contains(MainActivity.FEEDBACK_QQ));
        assertTrue("要说明是点击复制", xml.contains("点击复制群号"));
    }
}
