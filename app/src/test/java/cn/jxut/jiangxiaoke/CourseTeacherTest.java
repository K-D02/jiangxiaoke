package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 任课教师字段的存取回归。
 *
 * 课表卡片要显示老师，前提是同步下来能落盘、重启还能读回来。
 * teacher 在模型里一直存在，但历史上从没在课表页渲染过，
 * 所以补一条往返测试，防止以后改合并逻辑时把它丢掉。
 *
 * 必须跑 Robolectric：org.json 走的是 android.jar 里的实现，
 * 纯 JUnit 下拿到的是 stub，optString 会返回 null 而不是空串。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CourseTeacherTest {

    @Test
    public void teacherSurvivesJsonRoundTrip() {
        Course c = new Course();
        c.name = "高等数学";
        c.teacher = "张老师";
        c.room = "J1-201";
        c.day = 2;
        c.start = 3;
        c.end = 4;

        Course back = Course.fromJson(c.toJson());
        assertEquals("张老师", back.teacher);
        assertEquals("J1-201", back.room);
        assertEquals("高等数学", back.name);
    }

    /** 老数据没有 teacher 字段时不能抛异常，也不能把课程读丢 */
    @Test
    public void missingTeacherFallsBackToEmpty() {
        Course c = new Course();
        c.name = "大学物理";
        c.start = 1;
        c.end = 2;
        org.json.JSONObject o = c.toJson();
        o.remove("teacher");
        Course back = Course.fromJson(o);
        assertEquals("", back.teacher);
        assertEquals("大学物理", back.name);
    }

    /** 空教师不能污染判重键，否则同一门课会被拆成两条 */
    @Test
    public void teacherDoesNotAffectKey() {
        Course a = new Course();
        a.name = "线性代数";
        a.day = 1;
        a.start = 1;
        a.end = 2;
        Course b = new Course();
        b.name = "线性代数";
        b.day = 1;
        b.start = 1;
        b.end = 2;
        b.teacher = "李老师";
        assertEquals(a.key(), b.key());
    }

    @Test
    public void detailIncludesTeacherWhenPresent() {
        Course c = new Course();
        c.name = "概率论";
        c.teacher = "王老师";
        assertTrue(c.detail().contains("王老师"));
    }
}
