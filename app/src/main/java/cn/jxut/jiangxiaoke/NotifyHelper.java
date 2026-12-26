package cn.jxut.jiangxiaoke;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 通知渠道、通知内容与灵动岛分发 */
public final class NotifyHelper {

    public static final String CH_COURSE = "jx_course_remind";
    public static final String CH_DAILY = "jx_daily_schedule";
    public static final String CH_SEAT = "jx_seat_remind";
    public static final String CH_INFO = "jx_info";

    public static final int ID_COURSE = 7101;
    public static final int ID_DAILY = 7102;
    public static final int ID_SEAT = 7103;
    public static final int ID_TEST = 7199;
    public static final int ID_LOGIN = 7111;
    public static final int ID_POWER = 7112;

    private NotifyHelper() {
    }

    // ==================== 权限与渠道 ====================

    public static boolean canNotify(Context ctx) {
        if (ctx == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled();
    }

    public static void ensureChannels(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx == null) {
            return;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        createChannel(nm, CH_COURSE, "课前提醒", NotificationManager.IMPORTANCE_HIGH,
                "课程开始前 30 分钟提醒，锁屏可见");
        createChannel(nm, CH_DAILY, "今日课程", NotificationManager.IMPORTANCE_DEFAULT,
                "每天早上汇总当天的课程，锁屏可见");
        createChannel(nm, CH_SEAT, "图书馆座位", NotificationManager.IMPORTANCE_HIGH,
                "图书馆座位预约到期前 15 分钟提醒");
        createChannel(nm, CH_INFO, "校园信息", NotificationManager.IMPORTANCE_DEFAULT,
                "电费余额、登录过期等信息提醒");
    }

    private static void createChannel(NotificationManager nm, String id, String name,
                                      int importance, String desc) {
        NotificationChannel ch = new NotificationChannel(id, name, importance);
        ch.setDescription(desc);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        if (importance >= NotificationManager.IMPORTANCE_HIGH) {
            ch.enableVibration(true);
        }
        nm.createNotificationChannel(ch);
    }

    // ==================== 跳转与发送 ====================

    private static int piFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return flags;
    }

    private static PendingIntent openMain(Context ctx, int req, int tabId) {
        Intent i = new Intent(ctx, MainActivity.class);
        if (tabId != 0) {
            i.putExtra(MainActivity.EXTRA_TAB, tabId);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(ctx, req, i, piFlags());
    }

    private static PendingIntent openLogin(Context ctx, int req) {
        Intent i = new Intent(ctx, LoginActivity.class);
        return PendingIntent.getActivity(ctx, req, i, piFlags());
    }

    private static int accentColor(Context ctx) {
        return ContextCompat.getColor(ctx, R.color.brand);
    }

    private static NotificationCompat.Builder base(Context ctx, String channel, PendingIntent click) {
        return new NotificationCompat.Builder(ctx, channel)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(accentColor(ctx))
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(click)
                .setCategory(NotificationCompat.CATEGORY_EVENT);
    }

    private static void send(Context ctx, int id, NotificationCompat.Builder b) {
        ensureChannels(ctx);
        if (!canNotify(ctx)) {
            return;
        }
        try {
            NotificationManagerCompat.from(ctx).notify(id, b.build());
        } catch (SecurityException ignored) {
        }
    }

    /** 灵动岛开关打开且具备悬浮窗权限时，把同一条提醒弹成顶部胶囊 */
    private static void island(Context ctx, String title, String text, PendingIntent click) {
        if (NotifyPrefs.isIslandEnabled(ctx) && IslandOverlay.canShow(ctx)) {
            IslandOverlay.show(ctx, title, text, click);
        }
    }

    // ==================== 各类通知 ====================

    /** 课前 30 分钟 */
    public static void notifyClass(Context ctx, String name, String room, String teacher, String timeText) {
        if (ctx == null || name == null || name.isEmpty()) {
            return;
        }
        int lead = NotifyPrefs.CLASS_LEAD_MINUTES;
        String title = lead + " 分钟后上课 · " + name;
        StringBuilder sb = new StringBuilder();
        if (timeText != null && !timeText.isEmpty()) {
            sb.append(timeText);
        }
        if (room != null && !room.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(room);
        }
        if (teacher != null && !teacher.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(teacher);
        }
        String text = sb.toString();
        PendingIntent click = openMain(ctx, ID_COURSE, R.id.tab_schedule);
        NotificationCompat.Builder b = base(ctx, CH_COURSE, click)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(title + "\n" + text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_EVENT);
        send(ctx, ID_COURSE, b);
        island(ctx, title, text, click);
    }

    /** 今日课程锁屏通知：早上汇总当天全部课程 */
    public static void notifyDaily(Context ctx, String title, List<String> lines) {
        if (ctx == null || lines == null || lines.isEmpty()) {
            return;
        }
        StringBuilder big = new StringBuilder();
        NotificationCompat.InboxStyle inbox = new NotificationCompat.InboxStyle();
        inbox.setBigContentTitle(title);
        int shown = 0;
        for (String line : lines) {
            if (big.length() > 0) {
                big.append('\n');
            }
            big.append(line);
            if (shown < 6) {
                inbox.addLine(line);
                shown++;
            }
        }
        if (lines.size() > 6) {
            inbox.addLine("…还有 " + (lines.size() - 6) + " 门");
        }
        PendingIntent click = openMain(ctx, ID_DAILY, R.id.tab_schedule);
        NotificationCompat.Builder b = base(ctx, CH_DAILY, click)
                .setContentTitle(title)
                .setContentText(lines.get(0))
                .setStyle(inbox)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);
        send(ctx, ID_DAILY, b);
        island(ctx, title, lines.get(0), click);
    }

    /** 图书馆座位到期前 15 分钟 */
    public static void notifySeat(Context ctx, String place, long expireAt, int remainMinutes) {
        if (ctx == null) {
            return;
        }
        String where = place == null || place.isEmpty() ? "图书馆座位" : place;
        String hm = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(expireAt));
        int remain = Math.max(1, remainMinutes);
        String title = "图书馆座位还有 " + remain + " 分钟到期";
        String text = where + " · " + hm + " 到期，记得带走物品或及时续约";
        PendingIntent click = openMain(ctx, ID_SEAT, R.id.tab_home);
        NotificationCompat.Builder b = base(ctx, CH_SEAT, click)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH);
        send(ctx, ID_SEAT, b);
        island(ctx, title, where + " · " + hm + " 到期", click);
    }

    /** 发送测试通知（验证渠道、权限和灵动岛） */
    public static void notifyTest(Context ctx) {
        if (ctx == null) {
            return;
        }
        String title = "测试通知 · 通知提醒已就绪";
        String text = "课前 30 分钟、今日课程、图书馆座位到期都会这样提醒你";
        PendingIntent click = openMain(ctx, ID_TEST, 0);
        NotificationCompat.Builder b = base(ctx, CH_INFO, click)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text));
        send(ctx, ID_TEST, b);
        island(ctx, "江小科提醒", "测试通知已送达，灵动岛正常工作", click);
    }

    // ==================== 信息类通知（每日去重） ====================

    private static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
    }

    /**
     * 信息类通知统一入口：受「信息通知」总开关约束，同一天同一类只提醒一次，
     * 避免每次进 App 都重复轰炸。
     */
    public static void infoOncePerDay(Context ctx, String key, int id, String title, String text,
                                      Intent open, int reqCode) {
        if (ctx == null || !NotifyPrefs.isInfoEnabled(ctx)) {
            return;
        }
        Store.init(ctx);
        String dayKey = "notify_info_day_" + key;
        String today = todayKey();
        if (today.equals(Store.get(dayKey, ""))) {
            return;
        }
        Store.put(dayKey, today);

        PendingIntent click = open == null
                ? openMain(ctx, reqCode, 0)
                : PendingIntent.getActivity(ctx, reqCode, open, piFlags());
        NotificationCompat.Builder b = base(ctx, CH_INFO, click)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text));
        send(ctx, id, b);
        island(ctx, title, text, click);
    }

    /** 会话过期，引导一次扫码续期 */
    public static void notifyLoginExpired(Context ctx) {
        Intent i = new Intent(ctx, LoginActivity.class);
        infoOncePerDay(ctx, "login", ID_LOGIN, "登录已过期",
                "点这里用微信扫一扫重新授权，约 10 秒恢复", i, ID_LOGIN);
    }

    /** 电费余额低于阈值时提醒 */
    public static void notifyLowPower(Context ctx, double balance) {
        if (balance >= NotifyPrefs.LOW_POWER_YUAN) {
            return;
        }
        Intent i = new Intent(ctx, MainActivity.class);
        i.putExtra(MainActivity.EXTRA_TAB, R.id.tab_power);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        infoOncePerDay(ctx, "power", ID_POWER, "电费余额不足",
                String.format(Locale.CHINA, "当前余额 ¥%.2f，记得及时充值", balance), i, ID_POWER);
    }

    /** 测试/外部使用：列出全部已声明渠道，便于诊断 */
    static List<String> channelIds() {
        List<String> ids = new ArrayList<>();
        ids.add(CH_COURSE);
        ids.add(CH_DAILY);
        ids.add(CH_SEAT);
        ids.add(CH_INFO);
        return ids;
    }
}
