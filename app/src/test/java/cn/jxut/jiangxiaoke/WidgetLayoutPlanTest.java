package cn.jxut.jiangxiaoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 小组件自适应布局的回归。
 *
 * 背景：桌面网格/图标大小一改，系统会重新分配格子尺寸。之前小组件按固定 3 行排，
 * 尺寸变小后最后一行甚至「下一节」被裁掉，看起来就是「显示不全」。
 * 现在按可用高度分档，这里锁住「选中档位的内容总高不超过可用高度」这条不变式。
 */
public class WidgetLayoutPlanTest {

    /** 与 TodayWidget.planFor 内部一致的实测尺寸（dp） */
    private static final int BASE = 20 + 36 + 5;
    private static final int ROW = 20;
    private static final int SUB = 17;
    private static final int NEXT = 19;

    private static int need(TodayWidget.Plan p) {
        return BASE + p.rows * ROW + (p.sub ? SUB : 0) + (p.next ? NEXT : 0);
    }

    /** 任何高度下都不能排超出格子的内容——这条是「显示不全」的根因 */
    @Test
    public void planNeverExceedsAvailableHeight() {
        for (int h = 70; h <= 400; h += 1) {
            TodayWidget.Plan p = TodayWidget.planFor(h);
            if (p.rows == 0) {
                continue;
            }
            assertTrue("高度 " + h + " 下排了 " + need(p) + "dp 的内容", need(p) <= h);
        }
    }

    @Test
    public void tallWidgetShowsThreeRows() {
        TodayWidget.Plan p = TodayWidget.planFor(160);
        assertEquals(3, p.rows);
        assertTrue(p.sub);
        assertTrue(p.next);
    }

    /** 基准 2x2 的高度：放不下 3 行 + 副标题 + 底部，必须降级 */
    @Test
    public void standardHeightDropsBottomHintFirst() {
        TodayWidget.Plan p = TodayWidget.planFor(150);
        assertEquals(3, p.rows);
        assertTrue(p.sub);
        assertFalse("高度不够时先砍底部提示", p.next);
    }

    @Test
    public void mediumHeightKeepsTwoRows() {
        TodayWidget.Plan p = TodayWidget.planFor(110);
        assertEquals(2, p.rows);
        assertTrue(need(p) <= 110);
    }

    /** 被拉到最小时只留日期，不能出现半截文字 */
    @Test
    public void tinyHeightShowsNoRows() {
        TodayWidget.Plan p = TodayWidget.planFor(70);
        assertEquals(0, p.rows);
        assertFalse(p.sub);
        assertFalse(p.next);
    }

    /** 拿不到系统尺寸时用中性默认，不能报 0 行 */
    @Test
    public void unknownHeightFallsBackToFullLayout() {
        TodayWidget.Plan p = TodayWidget.planFor(0);
        assertEquals(3, p.rows);
        assertTrue(p.sub);
        assertTrue(p.next);
    }

    /** 行数是单调的：格子越高，能显示的课不少于更矮的情况 */
    @Test
    public void rowsAreMonotonic() {
        int prev = -1;
        for (int h = 70; h <= 400; h += 5) {
            int rows = TodayWidget.planFor(h).rows;
            assertTrue("高度 " + h + " 反而更少行", rows >= prev);
            prev = rows;
        }
    }

    /**
     * 两行模式（课名 + 教室/老师）：一门课要 34dp。
     * 仍然必须满足「内容总高不超过格子」，只是能放的课变少——这是显示老师的代价。
     */
    @Test
    public void twoLineModeNeverExceedsHeight() {
        for (int h = 70; h <= 400; h += 1) {
            TodayWidget.Plan p = TodayWidget.planFor(h, true);
            if (p.rows == 0) {
                continue;
            }
            int need = BASE + p.rows * 34 + (p.sub ? SUB : 0) + (p.next ? NEXT : 0);
            assertTrue("高度 " + h + " 下排了 " + need + "dp 的两行内容", need <= h);
        }
    }

    /** 两行模式比单行模式能放的课一定不多（同高度） */
    @Test
    public void twoLineModeShowsNoMoreRowsThanSingleLine() {
        for (int h = 70; h <= 400; h += 5) {
            TodayWidget.Plan one = TodayWidget.planFor(h, false);
            TodayWidget.Plan two = TodayWidget.planFor(h, true);
            assertTrue("两行模式反而放更多：" + h, two.rows <= one.rows);
        }
    }

    /** 跨零点闹钟必须落在「明天的 00:02」，且一定在未来 */
    @Test
    public void midnightTickIsTomorrowJustAfterZero() {
        long at = WidgetTick.nextMidnightMillis();
        long now = System.currentTimeMillis();
        assertTrue("必须在未来", at > now);
        assertTrue("不能超过 25 小时", at - now < 25L * 3600 * 1000);
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(at);
        assertEquals(0, c.get(java.util.Calendar.HOUR_OF_DAY));
        assertEquals(2, c.get(java.util.Calendar.MINUTE));
    }

    /** OPPO 夜里闹钟会被压后，早晨 7 点这一条必须始终在未来 */
    @Test
    public void morningTickIsSevenOClockInFuture() {
        long at = WidgetTick.nextMorningMillis();
        long now = System.currentTimeMillis();
        assertTrue("必须在未来", at > now);
        assertTrue("不能超过 25 小时", at - now < 25L * 3600 * 1000);
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(at);
        assertEquals(7, c.get(java.util.Calendar.HOUR_OF_DAY));
        assertEquals(0, c.get(java.util.Calendar.MINUTE));
    }
}
