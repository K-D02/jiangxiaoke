package cn.jxut.jiangxiaoke;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 后台续期入口。闹钟、开机、网络切换都会进来，统一走 {@link #tick()}。
 */
public class KeepAliveReceiver extends BroadcastReceiver {

    private static final String TAG = "JXK-KEEP";

    @Override
    public void onReceive(Context context, Intent intent) {
        Store.init(context);
        final String action = intent == null ? "" : String.valueOf(intent.getAction());
        // 开机/重启/覆盖安装后闹钟会被系统清掉，这里补装一次
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            KeepAlive.schedule(context);
            // 小组件的零点刷新闹钟同样会被清掉，顺手补排
            WidgetTick.schedule(context);
            // 课前/今日课程/图书馆座位的提醒闹钟一并恢复
            NotifyScheduler.rescheduleAll(context);
        }
        // 用户改了系统时间/时区：按新的本地时间重排提醒
        if (Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            NotifyScheduler.rescheduleAll(context);
        }
        // 解锁时也补一次续期：部分 ROM 会把后台闹钟拖死，靠用户拿起手机这一下兜底
        if (Intent.ACTION_USER_PRESENT.equals(action)
                && System.currentTimeMillis() - Store.getLong("keepalive_at", 0) < 5 * 60 * 1000L) {
            return;
        }
        if (!Jxut.isLoggedIn()) {
            return;
        }
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                tick();
            } catch (Throwable e) {
                Log.w(TAG, "tick failed: " + e);
            } finally {
                // 一次性闹钟跑完就没了，必须自己排下一次；登录态没了也要排，
                // 因为用户随时可能重新登录，排着不会有害（tick 里会立刻返回）。
                KeepAlive.schedule(context);
                pending.finish();
            }
        }, "keepalive-tick").start();
    }

    /**
     * 一次续期：先探会话，不行就重走 OAuth 让服务端重新下发；
     * 还不行说明会话真的被回收了，用本机凭据自动重登。
     */
    static void tick() {
        tick(null);
    }

    /**
     * @param onChanged 会话状态发生变化时回调（可能在后台线程），
     *                  让前台界面立刻在「已登录」和「登录已过期」之间切换；可为 null
     */
    static void tick(Runnable onChanged) {
        if (!Jxut.isLoggedIn()) {
            return;
        }
        boolean wasStale = Jxut.sessionStale();
        Jxut.Probe p = Jxut.probe();
        if (p.ok) {
            Store.putLong("keepalive_at", System.currentTimeMillis());
            Jxut.clearStale();
            Log.i(TAG, "session alive");
            if (wasStale) {
                fire(onChanged);
            }
            return;
        }
        try {
            Jxut.prepare();
        } catch (Exception e) {
            Log.w(TAG, "prepare failed: " + e);
            return;
        }
        p = Jxut.probe();
        if (p.ok) {
            Store.putLong("keepalive_at", System.currentTimeMillis());
            Jxut.clearStale();
            Log.i(TAG, "session renewed");
            if (wasStale) {
                fire(onChanged);
            }
            return;
        }
        if (!p.known) {
            // 断网/中转页，没有证据说会话过期。别白跑一次验证码识别，
            // 更别把「网络不好」记成掉登录。
            Log.i(TAG, "probe inconclusive, skip auto login url=" + p.url);
            return;
        }
        // 明确判定会话失效：记 stale 并立刻通知界面刷新，
        // 不能让首页/我的页面继续显示「已登录」。logged_in 标志仍然保留，
        // 保活闹钟与自动重登链路照常继续。
        Jxut.logoutSoft();
        Context ctx = Store.ctx();
        if (ctx != null) {
            NotifyHelper.notifyLoginExpired(ctx);
        }
        Log.i(TAG, "session expired, try auto login allowed=" + AutoLogin.allowed());
        fire(onChanged);
        if (AutoLogin.allowed()) {
            AutoLogin.runAsync((ok, msg) -> {
                // 成功时 saveSession 已清 stale；失败（人脸拦截/验证码/密码错）保持过期
                if (!ok) {
                    Jxut.logoutSoft();
                }
                Log.i(TAG, "auto login finished ok=" + ok + " msg=" + msg);
                fire(onChanged);
            });
        }
    }

    private static void fire(Runnable r) {
        if (r == null) {
            return;
        }
        try {
            r.run();
        } catch (Throwable ignored) {
        }
    }
}
