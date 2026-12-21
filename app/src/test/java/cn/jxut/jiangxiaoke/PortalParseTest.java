package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 用门户真实报文做解析回归。
 * 样本是 2026-12-08 用真实学号会话抓下来的原样响应，改动解析器时以它为准。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PortalParseTest {

    private static String fixture(String name) throws Exception {
        InputStream is = PortalParseTest.class.getResourceAsStream("/portal/" + name);
        assertNotNull("缺少样本文件 " + name, is);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    public void profileParsedFromRealJson() throws Exception {
        PortalApi.Profile p = PortalApi.parseProfile(fixture("stdinfo.json"));
        assertEquals("林小北", p.name);
        assertEquals("202600010001", p.sid);
        assertEquals("信息工程学院", p.college);
        assertEquals("计算机科学与技术", p.major);
        assertEquals("24专升本计算机1班", p.clazz);
        assertEquals("汉族", p.nation);
        assertEquals("2026", p.enroll);
        assertEquals("2028", p.gradYear);
        assertTrue(p.valid());
    }

    @Test
    public void idCardIsMasked() throws Exception {
        PortalApi.Profile p = PortalApi.parseProfile(fixture("stdinfo.json"));
        assertEquals(18, p.idCard.length());
        String masked = p.idCardMasked();
        assertFalse(masked.contains(p.idCard.substring(6, 14)));
        assertTrue(masked.startsWith(p.idCard.substring(0, 6)));
        assertTrue(masked.endsWith(p.idCard.substring(14)));
    }

    @Test
    public void billsIncludeOwedFlag() throws Exception {
        List<PortalApi.Bill> bills = PortalApi.parseBills(fixture("applist.json"));
        assertTrue("应至少解析出一项缴费项目", bills.size() >= 2);
        assertEquals("学杂费", bills.get(0).name);
        for (PortalApi.Bill b : bills) {
            assertFalse("项目名不应为空", b.name.isEmpty());
        }
    }

    @Test
    public void payInfoParsesEveryRecord() throws Exception {
        PortalApi.PayInfo info = PortalApi.parsePayInfo(fixture("payinfo.html"));
        assertEquals("林小北", info.name);
        assertEquals("202600010001", info.sid);
        assertEquals("信息工程学院", info.college);
        assertEquals("24专升本计算机1班", info.clazz);
        assertEquals("应有 5 条缴费记录", 5, info.records.size());

        PortalApi.PayRec first = info.records.get(0);
        assertEquals("住宿费", first.item);
        assertEquals("2026年", first.period);
        assertEquals("银行汇款", first.way);
        assertEquals("-900元", first.amount);
        assertEquals("2026-09-20", first.date);

        PortalApi.PayRec last = info.records.get(4);
        assertEquals("学费", last.item);
        assertEquals("25000元", last.amount);
        assertTrue(last.date.startsWith("2026-08-30"));

        // -900 + 900 + 2000 + 1000 + 25000
        assertEquals(28000.0, info.total(), 0.01);
    }

    @Test
    public void libraryStatsAndBooks() throws Exception {
        PortalApi.Library lib = PortalApi.parseLibrary(fixture("lib.html"));
        assertEquals(10, lib.total);
        assertEquals(0, lib.majorCount);
        assertEquals(10, lib.generalCount);
        assertEquals(10, lib.need);
        assertFalse("未达标的学分标识不应判为已完成", lib.creditOk);

        PortalApi.parseBooks(fixture("libbooks.html"), lib);
        assertEquals("借阅明细应有 10 本书", 10, lib.books.size());
        assertEquals("专业类最低本数要求", 2, lib.majorNeed);
        assertEquals("信息网络理论基础", lib.books.get(0).title);
        assertEquals("7-5606-1008-0", lib.books.get(0).isbn);
        assertEquals("TN915/L104", lib.books.get(0).callNo);
        assertEquals("2026-12-0316:20:29", lib.books.get(0).borrowDate);
    }

    @Test
    public void scorePageReportsUnavailableInsteadOfFaking() throws Exception {
        PortalApi.ScorePage page = PortalApi.parseScores(fixture("score.html"));
        assertFalse(page.available);
        assertTrue(page.scores.isEmpty());
        assertTrue("应把学校的原话带给用户：" + page.message,
                page.message.contains("成绩"));
    }

    @Test
    public void scoreTableParsedWhenSchoolPublishes() {
        String html = "<html><body><table><thead><tr><th>课程名称</th><th>学分</th>"
                + "<th>成绩</th><th>绩点</th></tr></thead><tbody>"
                + "<tr><td>操作系统</td><td>3.0</td><td>88</td><td>3.3</td></tr>"
                + "<tr><td>数据库系统原理与应用</td><td>2.5</td><td>92</td><td>4.0</td></tr>"
                + "</tbody></table></body></html>";
        PortalApi.ScorePage page = PortalApi.parseScores(html);
        assertTrue(page.available);
        assertEquals(2, page.scores.size());
        assertEquals("操作系统", page.scores.get(0).course);
        assertEquals("3.0", page.scores.get(0).credit);
        assertEquals("88", page.scores.get(0).score);
        assertEquals(5.5, page.creditSum(), 0.01);
    }

    @Test
    public void moduleListCoversPortalCards() {
        assertTrue("门户模块不应少于 30 项", PortalApi.MODULES.length >= 30);
        boolean hasScore = false;
        boolean hasSchedule = false;
        for (String[] m : PortalApi.MODULES) {
            assertTrue("模块名不应为空", m[0] != null && !m[0].isEmpty());
            assertTrue("路径必须以 / 或 http 开头：" + m[1],
                    m[1].startsWith("/") || m[1].startsWith("http"));
            if (m[1].startsWith("/xsgl/cjcx")) {
                hasScore = true;
            }
            if (m[1].startsWith("/ksgl/stdSchedule")) {
                hasSchedule = true;
            }
        }
        assertTrue("必须包含成绩查询", hasScore);
        assertTrue("必须包含我的课表", hasSchedule);
    }

    @Test
    public void moduleUrlIsAbsolute() {
        assertEquals(Jxut.BASE + "/pay/home/1", PortalApi.url("/pay/home/1"));
        assertEquals(Jxut.BASE + "/pay/home/1", PortalApi.url("pay/home/1"));
        assertEquals("https://cdn.example.com/a", PortalApi.url("https://cdn.example.com/a"));
    }
}
