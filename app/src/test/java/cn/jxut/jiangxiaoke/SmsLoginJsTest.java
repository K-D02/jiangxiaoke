package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 手机号登录是靠注入 JS 驱动网页完成的，这里盯住两件容易复发的事：
 *
 * 1. 提交前必须把隐藏域 loginType 切成 mobileCode。
 *    不切的话服务端按账号登录处理，回「用户名和密码不能为空」——1.5.1 就是这么坏的。
 * 2. 号码与动态码要放进 JS 字符串字面量，引号必须转义，否则脚本会被截断。
 */
@RunWith(RobolectricTestRunner.class)
public class SmsLoginJsTest {

    @Test
    public void loginJsSwitchesToMobileCodeBranch() {
        String js = LoginActivity.smsLoginJs("13000000000", "123456");
        assertTrue("必须点一次「手机号登录」页签", js.contains("data-panel=\"sms\""));
        assertTrue("loginType 必须显式写成 mobileCode", js.contains("lt.value='mobileCode'"));
        assertTrue(js.contains("submitSmsLogin()"));
    }

    @Test
    public void sendJsAlsoSwitchesBranch() {
        // 发码虽然不看 loginType，但页签不切的话 errorBanner 藏在另一块面板里，
        // 后续读错误会读不到，所以两步都要切。
        String js = LoginActivity.sendSmsJs("13000000000");
        assertTrue(js.contains("lt.value='mobileCode'"));
        assertTrue(js.contains("sendSms()"));
    }

    @Test
    public void quotesAreEscaped() {
        String js = LoginActivity.jsStr("1'2\\3");
        assertEquals("'1\\'2\\\\3'", js);
    }

    @Test
    public void phoneAndCodeLandInTheirOwnFields() {
        String js = LoginActivity.smsLoginJs("13800138000", "987654");
        assertTrue(js.contains("usertel_text"));
        assertTrue(js.contains("usertel_code"));
        assertTrue(js.contains("'13800138000'"));
        assertTrue(js.contains("'987654'"));
    }

    @Test
    public void blankInputsStillProduceValidScript() {
        String js = LoginActivity.smsLoginJs(null, null);
        assertFalse(js.contains("null"));
        assertTrue(js.contains("value='';"));
    }

    @Test
    public void serverJargonBecomesActionable() {
        // 服务端从会话取不到号码时说的是「手机号必填」，对用户毫无指导意义
        assertEquals("请先点「发送验证码」，再把收到的动态码填进来",
                LoginActivity.humanizeSmsError("手机号必填"));
        // loginType 没切过去时服务端说的是这句
        assertTrue(LoginActivity.humanizeSmsError("用户名和密码不能为空").contains("改用网页登录"));
        // 码不对时最关键的一句：一条新短信会顶掉前一条，只能用最新的
        assertTrue(LoginActivity.humanizeSmsError("动态码错误或已过期").contains("最新"));
        // 没被识别的原因原样透出，不要吞掉学校给的具体说明
        assertEquals("该手机号未绑定任何用户", LoginActivity.humanizeSmsError("该手机号未绑定任何用户"));
        assertEquals("", LoginActivity.humanizeSmsError(null));
        assertEquals("", LoginActivity.humanizeSmsError("   "));
    }

    @Test
    public void codeRejectionIsRecognised() {
        assertTrue(LoginActivity.isCodeRejected("动态码错误或已过期"));
        assertTrue(LoginActivity.isCodeRejected("动态验证码不能为空"));
        assertFalse("号码问题不是码的问题", LoginActivity.isCodeRejected("手机号必填"));
        assertFalse(LoginActivity.isCodeRejected(""));
        assertFalse(LoginActivity.isCodeRejected(null));
    }

    @Test
    public void whitespaceInCodeIsRemovedBeforeSubmit() {
        // 长按复制经常带全角空格、换行；不洗掉就会「码明明是对的却报错」
        assertEquals("123456", LoginActivity.compact(" 12 34\n56 "));
        assertEquals("123456", LoginActivity.compact("123\u3000456"));
        assertEquals("123456", LoginActivity.compact("123\u200B456"));
        assertEquals("", LoginActivity.compact(null));
        String js = LoginActivity.smsLoginJs("138 0013 8000", "123 456");
        assertTrue(js.contains("'13800138000'"));
        assertTrue(js.contains("'123456'"));
    }

    @Test
    public void countdownIsReadFromButtonText() {
        assertEquals(87, LoginActivity.countdownIn("87秒后重试"));
        assertEquals(120, LoginActivity.countdownIn("120 秒后重试"));
        assertEquals(0, LoginActivity.countdownIn("发送验证码"));
        assertEquals(0, LoginActivity.countdownIn(null));
    }

    @Test
    public void sendJsRemembersWhetherPageWasAlreadyLocked() {
        // sendSms() 里有 smsLock：页面自己在倒计时时点它等于什么都没发生。
        // 不记这一笔，「按钮上有秒数」就会被当成发码成功，用户去等一条永远不来的短信。
        String js = LoginActivity.sendSmsJs("13000000000");
        assertTrue(js.contains("__jxkBtnBefore"));
        assertTrue(js.indexOf("__jxkBtnBefore") < js.indexOf("sendSms()"));
    }

    @Test
    public void webFallbackOpensOnTheSmsPanel() {
        // 网页版兜底要直接落在「手机号登录」上，否则用户看到的是扫码页，以为走错了
        String js = LoginActivity.webSmsJs("13000000000");
        assertTrue(js.contains("modeSwitch"));
        assertTrue(js.contains("data-panel=\"sms\""));
        assertTrue(js.contains("lt.value='mobileCode'"));
        assertTrue(js.contains("'13000000000'"));
    }

    @Test
    public void webFallbackWithoutPhoneShowsAccountFormNotQrCode() {
        // 走账号密码的人手机号框是空的。以前这种情形一个 JS 都不注入，
        // 网页默认停在微信扫码——用户只想输学号密码，看到的却是二维码。
        String js = LoginActivity.webFormJs();
        assertTrue("必须把页面从扫码切到表单", js.contains("modeSwitch"));
        assertTrue(js.contains("formMode"));
        assertFalse("没有手机号时不该切到手机号页签", js.contains("data-panel=\"sms\""));
        assertFalse("也不该预填号码", js.contains("usertel_text"));
    }

    @Test
    public void webFormAndWebSmsBothLeaveQrMode() {
        // 两条网页兜底路径都得先脱离扫码态，否则「账号密码」和「手机号」都会撞上二维码
        assertTrue(LoginActivity.webFormJs().contains("modeSwitch"));
        assertTrue(LoginActivity.webSmsJs("13800138000").contains("modeSwitch"));
    }

    @Test
    public void formModeJsChecksRealDisplayStateToAvoidToggleBack() {
        // 页面默认扫码态、切换靠 modeSwitch 的 click（它同时改 currentMode 内部变量）。
        // 必须先看真实 display 再点，否则重复注入会把表单又切回扫码 —— 用户就会在
        // 账号密码页看到二维码。也不能只改 class 不点，那样 currentMode 和界面脱节。
        String js = LoginActivity.formModeJs();
        assertTrue("要用真实显示状态判断", js.contains("getComputedStyle"));
        assertTrue("要确认表单是隐藏的", js.contains("display==='none'"));
        assertTrue("必须点击 modeSwitch，不能只改 class", js.contains("m.click()"));
    }

    @Test
    public void pageKindProbeLooksForTheLoginForm() {
        // 注入前必须先确认页面是登录表单：会话有效时 /sso/auth 会直接给「登录成功」落地页，
        // 那页上一个注入目标都不存在，脚本会静默失败（1.5.2 的「动态码错误或已过期」就是这么来的）
        String js = LoginActivity.pageKindJs();
        assertTrue(js.contains("fm1"));
        assertTrue(js.contains("'form'"));
        assertTrue(js.contains("'other'"));
    }
}
