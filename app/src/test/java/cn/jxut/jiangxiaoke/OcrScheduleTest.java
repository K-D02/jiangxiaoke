package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 课表截图解析的回归测试。
 * 坐标按真实教务课表的版式摆：表头横排、节次数字在最左列、每格三行字。
 */
public class OcrScheduleTest {

    private static final float[] COLS = {140, 320, 500, 680, 860};

    private static List<OcrSchedule.Line> header() {
        String[] names = {"周一", "周二", "周三", "周四", "周五"};
        List<OcrSchedule.Line> out = new ArrayList<>();
        for (int i = 0; i < COLS.length; i++) {
            out.add(new OcrSchedule.Line(names[i], COLS[i] - 30, 30, COLS[i] + 30, 55));
        }
        return out;
    }

    private static void sections(List<OcrSchedule.Line> out, float[] ys) {
        for (int i = 0; i < ys.length; i++) {
            out.add(new OcrSchedule.Line(String.valueOf(i + 1), 30, ys[i] - 10, 50, ys[i] + 10));
        }
    }

    private static List<OcrSchedule.Line> grid() {
        List<OcrSchedule.Line> L = header();
        sections(L, new float[]{120, 220, 320, 420});
        return L;
    }

    @Test
    public void readsCourseWithTeacherRoomAndWeeks() {
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("高等数学(1-16周)", 60, 100, 200, 122));
        L.add(new OcrSchedule.Line("张伟", 60, 126, 140, 144));
        L.add(new OcrSchedule.Line("教3-201", 60, 148, 170, 166));

        OcrSchedule.Result r = OcrSchedule.parse(L);

        assertTrue("应找到星期表头", r.hasHeader);
        assertTrue("应找到节次数字", r.hasSections);
        assertEquals(5, r.columns);
        assertEquals(1, r.courses.size());
        Course c = r.courses.get(0);
        assertEquals("高等数学", c.name);
        assertEquals("张伟", c.teacher);
        assertEquals("教3-201", c.room);
        assertEquals("1-16", c.weeks);
        assertEquals(1, c.day);
        assertEquals(1, c.start);
        assertEquals(1, c.end);
        assertEquals(Course.SRC_OCR, c.source);
    }

    @Test
    public void secondCourseLandsOnItsOwnDayAndSection() {
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("高等数学(1-16周)", 60, 100, 200, 122));
        L.add(new OcrSchedule.Line("张伟", 60, 126, 140, 144));
        L.add(new OcrSchedule.Line("大学英语", 430, 200, 560, 222));
        L.add(new OcrSchedule.Line("李娜", 430, 226, 490, 244));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals(2, r.courses.size());

        Course en = null;
        for (Course c : r.courses) {
            if ("大学英语".equals(c.name)) {
                en = c;
            }
        }
        assertTrue("应识别出大学英语", en != null);
        assertEquals(3, en.day);
        assertEquals(2, en.start);
        assertEquals("李娜", en.teacher);
        assertEquals("", en.weeks);
    }

    @Test
    public void dateRowUnderHeaderIsNotTreatedAsCourse() {
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("03-02", COLS[0] - 20, 60, COLS[0] + 20, 78));
        L.add(new OcrSchedule.Line("高等数学", 60, 100, 200, 122));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals("日期行不该变成课程", 1, r.courses.size());
        assertEquals("高等数学", r.courses.get(0).name);
    }

    @Test
    public void weekListFormIsKept() {
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("体育(1,3,5周)", 60, 100, 200, 122));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals(1, r.courses.size());
        assertEquals("体育", r.courses.get(0).name);
        assertEquals("1,3,5", r.courses.get(0).weeks);
    }

    @Test
    public void missingHeaderStillProducesSomethingAndExplains() {
        List<OcrSchedule.Line> L = new ArrayList<>();
        L.add(new OcrSchedule.Line("高等数学", 60, 100, 200, 122));
        L.add(new OcrSchedule.Line("张伟", 60, 126, 140, 144));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertFalse(r.hasHeader);
        assertEquals(1, r.courses.size());
        assertTrue("没表头时要提示用户核对，实际：" + r.note, r.note.contains("表头"));
    }

    @Test
    public void blankInputIsHandledWithoutCrash() {
        OcrSchedule.Result r = OcrSchedule.parse(new ArrayList<>());
        assertEquals(0, r.courses.size());
        assertFalse(r.note.isEmpty());

        OcrSchedule.Result r2 = OcrSchedule.parse(null);
        assertEquals(0, r2.courses.size());
    }

    @Test
    public void noiseAndSectionLabelsAreDropped() {
        // 只有表头、节次和「上午」这类标签，不该产出课程
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("上午", 30, 90, 80, 108));
        L.add(new OcrSchedule.Line("第3周", COLS[0] - 20, 300, COLS[0] + 20, 318));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals(0, r.courses.size());
    }

    @Test
    public void sameCellTextLinesMergeIntoOneCourse() {
        List<OcrSchedule.Line> L = grid();
        // 一格五行：课名 + 教师 + 教室 + 周次 + 备注，必须合成一门而不是五门
        L.add(new OcrSchedule.Line("数据结构", 60, 100, 200, 120));
        L.add(new OcrSchedule.Line("王强", 60, 122, 140, 140));
        L.add(new OcrSchedule.Line("实验楼203", 60, 142, 190, 160));
        L.add(new OcrSchedule.Line("1-8周", 60, 162, 140, 178));
        L.add(new OcrSchedule.Line("上机", 60, 180, 120, 196));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals(1, r.courses.size());
        Course c = r.courses.get(0);
        assertEquals("数据结构", c.name);
        assertEquals("王强", c.teacher);
        assertEquals("实验楼203", c.room);
        assertEquals("1-8", c.weeks);
    }

    @Test
    public void wrappedCourseNameIsJoinedBack() {
        // 格子窄，课名被折成两行；两行间距明显小于和教室的间距，应该拼回去
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("数据库系统原", 60, 100, 190, 118));
        L.add(new OcrSchedule.Line("理与应用", 60, 119, 160, 136));
        L.add(new OcrSchedule.Line("J18-404", 60, 150, 170, 168));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals(1, r.courses.size());
        Course c = r.courses.get(0);
        assertEquals("数据库系统原理与应用", c.name);
        assertEquals("J18-404", c.room);
    }

    @Test
    public void phoneChromeAroundTheTableIsIgnored() {
        // 直接截手机界面时，状态栏时间和 App 标签栏会一起被识别进来
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("15:04", 20, 8, 90, 30));
        L.add(new OcrSchedule.Line("我的课表", 60, 55, 180, 80));
        L.add(new OcrSchedule.Line("第1周 · 本周", 460, 62, 620, 84));
        L.add(new OcrSchedule.Line("首页", 40, 1180, 100, 1205));
        L.add(new OcrSchedule.Line("我的", 480, 1180, 540, 1205));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals(0, r.courses.size());
    }

    @Test
    public void misreadChromeWordsAreStillDropped() {
        // OCR 把「课」认成「裸」「漂」，标题和标签栏不能变成课程
        List<OcrSchedule.Line> L = grid();
        L.add(new OcrSchedule.Line("我的裸表", 33, 87, 151, 117));
        L.add(new OcrSchedule.Line("|首页", 87, 1888, 128, 1909));
        L.add(new OcrSchedule.Line("漂表", 303, 1888, 344, 1909));
        L.add(new OcrSchedule.Line("12/07 -12/13·点此设置开学日期", 391, 214, 688, 235));

        OcrSchedule.Result r = OcrSchedule.parse(L);
        assertEquals(0, r.courses.size());
    }
}
