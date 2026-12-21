package cn.jxut.jiangxiaoke;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 上传附件的选文件逻辑。
 *
 * 这一块原本没有宿主实现（WebView 默认直接忽略 {@code <input type="file">}），
 * 请假表单点「上传附件」是彻底没反应。补上之后，能不能选、能不能多选、
 * accept 里的扩展名有没有被翻译成 MIME，都在这里钉住。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class UploadPickerTest {

    @Test
    public void noAcceptMeansAnyFile() {
        assertArrayEquals(new String[]{UploadPicker.ANY}, UploadPicker.mimeTypes(null));
        assertArrayEquals(new String[]{UploadPicker.ANY}, UploadPicker.mimeTypes(new String[0]));
        assertArrayEquals(new String[]{UploadPicker.ANY}, UploadPicker.mimeTypes(new String[]{""}));
    }

    @Test
    public void imageWildcardStaysWildcard() {
        assertArrayEquals(new String[]{"image/*"},
                UploadPicker.mimeTypes(new String[]{"image/*"}));
    }

    @Test
    public void extensionIsTranslatedToMime() {
        assertArrayEquals(new String[]{"application/pdf"},
                UploadPicker.mimeTypes(new String[]{".pdf"}));
        assertArrayEquals(new String[]{"image/jpeg"},
                UploadPicker.mimeTypes(new String[]{"JPG"}));
        assertArrayEquals(new String[]{"application/zip"},
                UploadPicker.mimeTypes(new String[]{".zip"}));
    }

    @Test
    public void unknownExtensionDropsOutInsteadOfBreakingThePicker() {
        // 认不出来的扩展名不能变成非法 MIME 塞给系统，否则选择器会直接崩
        assertArrayEquals(new String[]{UploadPicker.ANY},
                UploadPicker.mimeTypes(new String[]{".xk9"}));
        assertArrayEquals(new String[]{"image/*"},
                UploadPicker.mimeTypes(new String[]{".xk9", "image/*"}));
    }

    @Test
    public void anyWinsOverEverythingElse() {
        assertArrayEquals(new String[]{UploadPicker.ANY},
                UploadPicker.mimeTypes(new String[]{"image/*", "*/*", ".pdf"}));
    }

    @Test
    public void commaSeparatedAcceptIsSplitAndDeduped() {
        String[] got = UploadPicker.mimeTypes(new String[]{"image/*,.pdf,.docx"});
        assertEquals(3, got.length);
        // 通配符没有被拆成具体图片类型，说明原样保留了
        assertFalse(Arrays.asList(got).contains("image/jpeg"));
        assertTrue(Arrays.asList(got).contains("image/*"));
        assertTrue(Arrays.asList(got).contains("application/pdf"));
        assertTrue(Arrays.asList(got).contains(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));

        String[] dup = UploadPicker.mimeTypes(new String[]{"image/*", "image/*,.pdf"});
        assertEquals(2, dup.length);
    }

    @Test
    public void singleTypeGoesOnIntentTypeNotOnExtra() {
        Intent i = UploadPicker.build(new String[]{"image/*"}, false);
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, i.getAction());
        assertEquals("image/*", i.getType());
        assertNotNull(i.getCategories());
        assertTrue(i.getCategories().contains(Intent.CATEGORY_OPENABLE));
        assertFalse(i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
        assertTrue((i.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
    }

    @Test
    public void multipleTypesFallBackToAnyPlusMimeTypes() {
        // OPEN_DOCUMENT 的 type 只吃单段，多类型必须 */* + EXTRA_MIME_TYPES，否则会退化成「所有文件」
        Intent i = UploadPicker.build(new String[]{"image/*", ".pdf"}, false);
        assertEquals(UploadPicker.ANY, i.getType());
        String[] mimes = i.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        assertNotNull(mimes);
        assertEquals(2, mimes.length);
    }

    @Test
    public void multiSelectIsPassedThrough() {
        Intent i = UploadPicker.build(null, true);
        assertTrue(i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, true));
        assertEquals(UploadPicker.ANY, i.getType());
    }

    @Test
    public void cancelledPickerYieldsNothing() {
        assertEquals(0, UploadPicker.collect(null).length);
    }

    @Test
    public void singlePickComesFromData() {
        Intent data = new Intent();
        data.setData(Uri.parse("content://media/external/images/media/42"));
        Uri[] got = UploadPicker.collect(data);
        assertEquals(1, got.length);
        assertEquals("content://media/external/images/media/42", got[0].toString());
    }

    @Test
    public void multiPickComesFromClipData() {
        ClipData clip = ClipData.newRawUri("a", Uri.parse("content://a/1"));
        clip.addItem(new ClipData.Item(Uri.parse("content://a/2")));
        Intent data = new Intent();
        data.setClipData(clip);
        // 有的机型同时把第一项也塞进 getData，不能因此变成三条
        data.setData(Uri.parse("content://a/1"));
        Uri[] got = UploadPicker.collect(data);
        assertEquals(2, got.length);
        assertEquals("content://a/1", got[0].toString());
        assertEquals("content://a/2", got[1].toString());
    }
}
