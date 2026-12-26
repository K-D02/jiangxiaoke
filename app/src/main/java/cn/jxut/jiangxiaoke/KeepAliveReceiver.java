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
        if (!Jxut.isLoggedIn()) {
            return;
        }
        Jxut.Probe p = Jxut.probe();
        if (p.ok) {
            Store.putLong("keepalive_at", System.currentTimeMillis());
            Jxut.clearStale();
            Log.i(TAG, "session alive");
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
            return;
        }
        if (!p.known) {
            // 断网/中转页，没有证据说会话过期。别白跑一次验证码识别，
            // 更别把「网络不好」记成掉登录。
            Log.i(TAG, "probe inconclusive, skip auto login url=" + p.url);
            return;
        }
        Log.i(TAG, "session expired, try auto login allowed=" + AutoLogin.allowed());
        if (AutoLogin.allowed()) {
            AutoLogin.runAsync(null);
        }
    }
}
