package cn.jxut.jiangxiaoke;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 「网页显示已登录、App 首页却说会话过期」的修复。
 *
 * 原生探测打的是 {@code /app/1?groupid=...}，学校把这个地址改成 404 了；
 * SSO 页却还能正常渲染「登录成功」。所以认领登录态必须看页面内容，
 * 不能靠 URL 也不能靠那支已经失效的探针。这里把脚本的关键约定钉住。
 */
public class SsoAdoptTest {

    @Test
    public void scriptRecognisesTheSuccessPage() {
        String js = WebActivity.SSO_SUCCESS_JS;
        assertTrue("成功页的核心文案必须参与判定", js.contains("登录成功"));
        assertTrue("姓名要从「XX，欢迎登录」里取", js.contains("欢迎登录"));
        assertTrue("中英文逗号都要认", js.contains("[，,]"));
        assertTrue("判定结果必须是 JSON，宿主才能取值", js.contains("JSON.stringify"));
        assertTrue(js.contains("ok:ok"));
    }

    @Test
    public void jsonFieldHandlesEscapedCallbackValue() {
        // evaluateJavascript 回传的是「JSON 字符串的字面量」，外层带引号、内层被转义
        String raw = "{\\\"ok\\\":true,\\\"name\\\":\\\"林小北\\\"}";
        String unescaped = raw.replace("\\\"", "\"");
        assertEquals("林小北", WebActivity.jsonField(unescaped, "name"));
        assertTrue(unescaped.contains("\"ok\":true"));
    }

    @Test
    public void jsonFieldToleratesMissingField() {
        assertEquals("", WebActivity.jsonField("{\"ok\":false}", "name"));
        assertEquals("", WebActivity.jsonField(null, "name"));
    }
}
