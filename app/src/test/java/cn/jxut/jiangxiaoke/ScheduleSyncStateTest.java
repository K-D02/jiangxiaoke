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

/**
 * 课表自动同步的状态记录。
 *
 * 自动同步靠「上次同步时刻」判断该不该发请求，这个时间一旦写错，
 * 要么永远不自动同步，要么每次切页都打一遍教务接口。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ScheduleSyncStateTest {

    @Before
    public void setUp() {
        Store.init(RuntimeEnvironment.getApplication());
        Store.remove("schedule_sync_at", "schedule_cache_tag", "sid",
                "term_monday", "total_weeks");
    }

    @Test
    public void neverSyncedReadsAsZero() {
        // 0 是「从没同步过」的哨兵值：自动同步据此判断「本地空着就赶紧拉一次」
        assertEquals(0, Timetable.lastSyncAt());
    }

    @Test
    public void markSyncedStoresRecentTimestamp() {
        long before = System.currentTimeMillis();
        Timetable.markSynced();
        long at = Timetable.lastSyncAt();
        assertTrue("刚记下的时间不该比调用前早", at >= before);
        assertTrue("也不该跑到未来", at <= System.currentTimeMillis());
    }

    @Test
    public void agoTextCoversTheWholeRange() {
        long now = System.currentTimeMillis();
        assertEquals("", Timetable.syncAgoText(0));
        assertEquals("刚刚", Timetable.syncAgoText(now));
        assertEquals("5 分钟前", Timetable.syncAgoText(now - 5 * 60 * 1000L));
        assertEquals("59 分钟前", Timetable.syncAgoText(now - 59 * 60 * 1000L));
        // 超过一小时就换成具体时刻，用户对「几小时前」没有时间感
        assertTrue(Timetable.syncAgoText(now - 3 * 3600 * 1000L).startsWith("今天 "));
        assertTrue(Timetable.syncAgoText(now - 30 * 3600 * 1000L).startsWith("昨天 "));
        // 更久之前直接给日期，不带「今天/昨天」的误导
        String old = Timetable.syncAgoText(now - 5 * 24 * 3600 * 1000L);
        assertTrue(old.contains("月") && old.contains("日"));
    }

    @Test
    public void autoSyncOnlyWhenCacheMissingOrForeign() {
        long now = 1_800_000_000_000L;
        // 本地空着：第一次登录（或清了数据），该拉一次存到本地
        assertTrue(Timetable.shouldAutoSync(false, false, 0, now));
        assertTrue(Timetable.shouldAutoSync(false, true, 0, now));
        // 本地有课且属于当前账号当前学期：不再自动同步，放多久都不打接口
        assertFalse(Timetable.shouldAutoSync(true, true, 0, now));
        // 本地有课但属于别的学期（或换了账号）：旧课表是错的，该重新拉
        assertTrue(Timetable.shouldAutoSync(true, false, 0, now));
    }

    @Test
    public void cacheTagFollowsAccountAndTerm() {
        Timetable.setTermMonday("2026-09-07");
        Store.put("sid", "2026001");
        Timetable.markSynced();
        assertTrue("刚同步完就该算当前缓存", Timetable.cacheMatchesCurrent());

        // 换学期：旧课表的周次全错位，必须重新同步
        Timetable.setTermMonday("2027-02-22");
        assertFalse(Timetable.cacheMatchesCurrent());

        // 换账号：同样不能把上一个人的课表当自己的
        Timetable.setTermMonday("2026-09-07");
        Store.put("sid", "2026002");
        assertFalse(Timetable.cacheMatchesCurrent());
    }

    @Test
    public void failureCoolsDownBeforeRetrying() {
        long now = 1_800_000_000_000L;
        // 上次失败，冷却中：哪怕本地空着也不能一直重试
        assertFalse(Timetable.shouldAutoSync(false, false, now + 29 * 60_000L, now));
        // 冷却结束，本地仍空：继续试
        assertTrue(Timetable.shouldAutoSync(false, false, now - 1, now));
    }
}
