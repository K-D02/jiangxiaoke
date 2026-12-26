package cn.jxut.jiangxiaoke;

import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 课表同步的编排层：先走正方教务（权威数据源），失败再退回校园微门户。
 *
 * 为什么以正方为主：正方是学校正式的教务系统，课表、周次、教室都以它为准；
 * 微门户那份课表是二次分发的，字段少、周次表达也不如正方规整。
 * 但门户的登录态更稳定（有 30 天 auth_code），所以留着当兜底——
 * 正方的统一认证偶发抽风时，至少还能同步出课表，不至于让用户面对空表格。
 */
public final class ScheduleSync {

    private static final String TAG = "JXK";

    public static final String SRC_ZHENGFANG = "正方教务";
    public static final String SRC_PORTAL = "校园门户";

    private ScheduleSync() {
    }

    public static final class Result {
        public final List<Course> courses = new ArrayList<>();
        /** 这次数据来自哪个系统 */
        public String source = "";
        /** 诊断用的一行明细 */
        public String detail = "";
        /** 微门户兜底时失败的周数；正方只有一个请求，成功即 0 */
        public int failures = 0;
        /** 抓到几周（正方一次拿整学期，按数据里的最大周次算） */
        public int weekCount = 1;
        /** 取数是否完整到可以删掉「服务端已不再返回」的旧课 */
        public boolean complete = true;
    }

    public static Result sync() throws IOException {
        Result r = new Result();
        IOException zfError = null;

        try {
            long t0 = System.currentTimeMillis();
            String html = ZhengfangApi.fetchTimetable();
            List<Course> list = ZhengfangApi.parse(html);
            int maxWeek = 0;
            for (Course c : list) {
                maxWeek = Math.max(maxWeek, Timetable.maxWeekOf(c.weeks));
            }
            if (!list.isEmpty()) {
                // 课表页行首的节次时间一并抓下来，课前提醒/通知里的时间以教务为准
                ClassTime.PeriodTable times = ZhengfangApi.parsePeriodTimes(html);
                ClassTime.saveFetched(times);
                r.courses.addAll(list);
                r.source = SRC_ZHENGFANG;
                r.weekCount = Math.max(1, maxWeek);
                r.complete = true;
                r.detail = "正方教务：" + list.size() + " 门课 / " + r.weekCount + " 周 · "
                        + (System.currentTimeMillis() - t0) + "ms";
                Log.i(TAG, "sync via zhengfang ok: " + r.detail);
                Store.put("schedule_source", r.source);
                Store.put("schedule_sync_detail", r.detail);
                return r;
            }
            zfError = new IOException("正方课表页解析出 0 门课");
        } catch (IOException e) {
            zfError = e;
            Log.w(TAG, "zhengfang sync failed: " + e);
        }

        // 兜底：微门户
        try {
            ScheduleApi.SyncReport report = ScheduleApi.syncAllDetailed();
            if (!report.courses.isEmpty()) {
                r.courses.addAll(report.courses);
                r.source = SRC_PORTAL;
                r.failures = report.failures;
                r.weekCount = report.weeks.length;
                r.complete = report.failures == 0;
                r.detail = "正方不可用（" + brief(zfError) + "），已用校园门户："
                        + report.summary();
                Log.i(TAG, "sync fallback to portal: " + r.detail);
                Store.put("schedule_source", r.source);
                Store.put("schedule_sync_detail", r.detail);
                return r;
            }
        } catch (IOException e) {
            Log.w(TAG, "portal fallback failed: " + e);
        }

        throw zfError == null ? new IOException("两个课表数据源都不可用") : zfError;
    }

    private static String brief(Exception e) {
        if (e == null) {
            return "未知原因";
        }
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }
}
