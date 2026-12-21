package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 用 kuaidi100 的真实返回结构验证物流时间线的数据链路：
 * 有轨迹时能逐条解析出时间与描述，无轨迹时给出明确空态而不是被当成"已签收"。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ExpressParseTest {

    /** 真实返回体结构：message=ok、com、state、data 按时间倒序 */
    private static final String TRACKED = "{\"message\":\"ok\",\"nu\":\"75312345678901\","
            + "\"ischeck\":\"0\",\"com\":\"zhongtong\",\"status\":\"200\",\"state\":\"0\","
            + "\"data\":["
            + "{\"time\":\"2026-12-08 09:12:33\",\"ftime\":\"2026-12-08 09:12:33\","
            + "\"context\":\"快件已到达【南昌青山湖集散中心】\",\"location\":\"\"},"
            + "{\"time\":\"2026-12-07 21:04:10\",\"ftime\":\"2026-12-07 21:04:10\","
            + "\"context\":\"快件已从【南昌红谷滩网点】发出\",\"location\":\"\"},"
            + "{\"time\":\"2026-12-07 15:20:02\",\"ftime\":\"2026-12-07 15:20:02\","
            + "\"context\":\"【南昌红谷滩网点】已揽收\",\"location\":\"\"}]}";

    private static final String NO_DATA = "{\"message\":\"ok\",\"nu\":\"75312345678901\","
            + "\"com\":\"zhongtong\",\"state\":\"-1\","
            + "\"data\":[{\"time\":\"2026-12-08 10:00:00\",\"context\":\"查无结果\"}]}";

    @Test
    public void parsesTimelineStepsInOrder() {
        Express.Result r = Express.parse(TRACKED, "zhongtong");
        assertTrue(r.ok);
        assertEquals(3, r.steps.size());
        assertEquals("在途中", r.stateText);
        assertEquals("zhongtong", r.company);
        // 最新一条排在最前，界面即以此作为高亮条
        assertEquals("2026-12-08 09:12:33", r.steps.get(0).time);
        assertTrue(r.steps.get(0).context.contains("南昌青山湖集散中心"));
        assertEquals("2026-12-07 15:20:02", r.steps.get(2).time);
    }

    @Test
    public void emptyResultIsNotTreatedAsSuccess() {
        Express.Result r = Express.parse(NO_DATA, "zhongtong");
        assertFalse(r.ok);
        // 「查无结果」是接口占位而非单号错误，话术要指向「这个接口没有」而不是「单号有误」
        assertTrue(r.message.contains("免费接口") && r.message.contains("轨迹"));
    }

    /** 中通 79 是新增号段，漏了它会把 7916706541708 判成识别不出 */
    @Test
    public void zhongtongNewPrefixIsRecognized() {
        assertEquals("zhongtong", Express.detect("7916706541708"));
        assertEquals("zhongtong", Express.detect("75312345678901"));
        assertEquals("zhongtong", Express.detect("78912345678901"));
    }

    @Test
    public void garbageBodyFailsGracefully() {
        Express.Result r = Express.parse("{\"message\":\"参数错误\"}", "sf");
        assertFalse(r.ok);
        assertFalse(r.message.isEmpty());
    }

    /** 新版返回只有 status=200、没有 message，旧逻辑会把它判成失败 */
    @Test
    public void acceptsNewStatusShape() {
        String body = "{\"status\":\"200\",\"com\":\"jd\",\"state\":\"1\","
                + "\"data\":[{\"time\":\"2026-12-08 08:00:00\",\"context\":\"已揽收\"}]}";
        Express.Result r = Express.parse(body, "jd");
        assertTrue(r.ok);
        assertEquals(1, r.steps.size());
        assertEquals("已揽收", r.steps.get(0).context);
    }

    /** status=201 是限流，给的话术必须能让用户知道「等一会儿」而不是「单号错了」 */
    @Test
    public void rateLimitGetsActionableMessage() {
        Express.Result r = Express.parse("{\"status\":\"201\",\"msg\":\"查询太频繁\"}", "yuantong");
        assertFalse(r.ok);
        assertTrue(r.message.contains("频繁"));
    }

    /** 顺丰、京东必须填手机后四位，界面上要提前说清楚 */
    @Test
    public void phoneRequiredCompaniesAreDeclared() {
        assertTrue(Express.needsPhone("shunfeng"));
        assertTrue(Express.needsPhone("jd"));
        assertFalse(Express.needsPhone("zhongtong"));
        assertFalse(Express.needsPhone("yuantong"));
    }

    /** 手动选公司时表里不能有重复编码，否则弹窗里会出现两个同名项 */
    @Test
    public void companyTableHasNoDuplicateCode() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String[] c : Express.COMPANIES) {
            assertTrue("重复编码：" + c[0], seen.add(c[0]));
            assertFalse("公司名不能为空：" + c[0], c[1].trim().isEmpty());
        }
    }
}
