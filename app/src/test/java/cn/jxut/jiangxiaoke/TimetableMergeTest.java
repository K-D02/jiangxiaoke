package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * 教务同步与本地补课的合并规则。
 * 关键契约：手动补的课、图片识别的课，同步之后必须还在。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class TimetableMergeTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Store.remove("courses");
    }

    private static Course course(String name, int day, int start, int end, String teacher,
                                 String source) {
        Course c = new Course();
        c.name = name;
        c.day = day;
        c.start = start;
        c.end = end;
        c.teacher = teacher;
        c.source = source;
        return c;
    }

    private static List<Course> one(Course c) {
        List<Course> l = new ArrayList<>();
        l.add(c);
        return l;
    }

    @Test
    public void manualCourseSurvivesSync() {
        // 本地：一门教务课 + 一门自己补的课（教务里没有）
        List<Course> local = new ArrayList<>();
        local.add(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER));
        local.add(course("形势与政策", 4, 7, 8, "", Course.SRC_MANUAL));
        Timetable.save(local);

        // 教务只返回原来那一门
        Timetable.MergeResult r = Timetable.mergeWithServer(
                one(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER)));

        assertEquals("补的课不能被同步冲掉", 2, r.list.size());
        assertEquals(1, r.keptLocal);
        assertTrue(hasCourse(r.list, "形势与政策"));
        assertTrue(hasCourse(r.list, "高等数学"));
    }

    @Test
    public void recognizedCourseSurvivesSync() {
        List<Course> local = new ArrayList<>();
        local.add(course("大学英语", 3, 3, 4, "李娜", Course.SRC_OCR));
        Timetable.save(local);

        Timetable.MergeResult r = Timetable.mergeWithServer(
                one(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER)));

        assertEquals(2, r.list.size());
        assertEquals(1, r.keptLocal);
        assertEquals(Course.SRC_OCR, find(r.list, "大学英语").source);
    }

    @Test
    public void serverChangesTeacherInPlace() {
        List<Course> local = one(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER));
        Timetable.save(local);

        Timetable.MergeResult r = Timetable.mergeWithServer(
                one(course("高等数学", 1, 1, 2, "李四", Course.SRC_SERVER)));

        assertEquals("同一门课应就地更新而不是新增", 1, r.list.size());
        assertEquals(0, r.added);
        assertEquals("李四", r.list.get(0).teacher);
    }

    @Test
    public void courseDroppedBySchoolIsRemoved() {
        List<Course> local = new ArrayList<>();
        local.add(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER));
        local.add(course("已停开的课", 2, 5, 6, "", Course.SRC_SERVER));
        local.add(course("补的实验课", 5, 9, 10, "", Course.SRC_MANUAL));
        Timetable.save(local);

        Timetable.MergeResult r = Timetable.mergeWithServer(
                one(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER)));

        assertEquals(1, r.removed);
        assertEquals(2, r.list.size());
        assertFalse("教务删掉的课应消失", hasCourse(r.list, "已停开的课"));
        assertTrue("手动补的课要留下", hasCourse(r.list, "补的实验课"));
    }

    @Test
    public void newServerCourseIsCountedAsAdded() {
        Timetable.save(one(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER)));

        List<Course> server = new ArrayList<>();
        server.add(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER));
        server.add(course("线性代数", 2, 3, 4, "王强", Course.SRC_SERVER));

        Timetable.MergeResult r = Timetable.mergeWithServer(server);
        assertEquals(2, r.list.size());
        assertEquals(1, r.added);
        assertEquals(1, r.updated);
    }

    @Test
    public void duplicateKeyFromLocalIsNotDoubled() {
        // 本地手动课与教务课同名同节次：以教务为准，不重复堆叠
        List<Course> local = new ArrayList<>();
        local.add(course("高等数学", 1, 1, 2, "张伟", Course.SRC_MANUAL));
        Timetable.save(local);

        Timetable.MergeResult r = Timetable.mergeWithServer(
                one(course("高等数学", 1, 1, 2, "新老师", Course.SRC_SERVER)));

        assertEquals(1, r.list.size());
        assertEquals("新老师", r.list.get(0).teacher);
        assertEquals(Course.SRC_SERVER, r.list.get(0).source);
    }

    @Test
    public void emptyServerResultKeepsLocalButClearsServerCourses() {
        List<Course> local = new ArrayList<>();
        local.add(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER));
        local.add(course("补的课", 6, 1, 2, "", Course.SRC_MANUAL));
        Timetable.save(local);

        Timetable.MergeResult r = Timetable.mergeWithServer(new ArrayList<>());
        assertEquals(1, r.list.size());
        assertEquals("补的课", r.list.get(0).name);
        assertEquals(1, r.keptLocal);
    }

    @Test
    public void addRecognizedSkipsExistingKey() {
        Timetable.save(one(course("高等数学", 1, 1, 2, "张伟", Course.SRC_SERVER)));

        List<Course> picks = new ArrayList<>();
        picks.add(course("高等数学", 1, 1, 2, "张伟", Course.SRC_OCR));
        picks.add(course("体育", 2, 5, 6, "", Course.SRC_OCR));

        int n = Timetable.addRecognized(picks);
        assertEquals("同名的已存在，只应新增一门", 1, n);
        assertEquals(2, Timetable.load().size());
    }

    private static boolean hasCourse(List<Course> list, String name) {
        return find(list, name) != null;
    }

    private static Course find(List<Course> list, String name) {
        for (Course c : list) {
            if (name.equals(c.name)) {
                return c;
            }
        }
        return null;
    }
}
