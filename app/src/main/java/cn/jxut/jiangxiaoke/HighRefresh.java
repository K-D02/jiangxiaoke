package cn.jxut.jiangxiaoke;

import android.util.Log;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

/**
 * 高刷新率（120Hz）选项：只作用于本应用的窗口，不改系统设置、不需要权限。
 *
 * 打开后给 Window 设上屏幕支持的最高刷新率模式（preferredDisplayModeId / preferredRefreshRate），
 * 支持 120Hz 的屏幕就会跑满 120Hz；屏幕本身只有 60Hz 时自动用最高可用档，不会报错。
 */
public final class HighRefresh {

    private static final String TAG = "JXK-REFRESH";
    private static final String KEY = "high_refresh";

    private HighRefresh() {
    }

    public static boolean enabled() {
        return Store.getBool(KEY, false);
    }

    public static void setEnabled(boolean on) {
        Store.putBool(KEY, on);
    }

    /** 刷新率数组里最快的一档下标；空数组返回 -1（方便单测） */
    static int indexOfFastest(float[] rates) {
        if (rates == null || rates.length == 0) {
            return -1;
        }
        int best = 0;
        for (int i = 1; i < rates.length; i++) {
            if (rates[i] > rates[best] + 0.01f) {
                best = i;
            }
        }
        return best;
    }

    private static Display.Mode[] modesOf(Window window) {
        try {
            if (window == null || window.getWindowManager() == null) {
                return null;
            }
            Display display = window.getWindowManager().getDefaultDisplay();
            if (display == null) {
                return null;
            }
            return display.getSupportedModes();
        } catch (Exception e) {
            Log.w(TAG, "read display modes failed: " + e);
            return null;
        }
    }

    /** 当前屏幕支持的最高刷新率（Hz），读不到返回 0 */
    public static float maxRate(Window window) {
        Display.Mode[] modes = modesOf(window);
        if (modes == null || modes.length == 0) {
            return 0f;
        }
        float[] rates = new float[modes.length];
        for (int i = 0; i < modes.length; i++) {
            rates[i] = modes[i] == null ? 0f : modes[i].getRefreshRate();
        }
        int idx = indexOfFastest(rates);
        return idx < 0 ? 0f : rates[idx];
    }

    /**
     * 按开关把窗口刷新率偏好落到当前 Window 上：
     * 开启时选屏幕支持的最高刷新率模式；关闭时清回「跟随系统」。
     * 返回实际设定的刷新率（0 表示未开启或屏幕没有可用模式）。
     */
    @SuppressWarnings("deprecation")
    public static float apply(Window window) {
        if (window == null) {
            return 0f;
        }
        try {
            WindowManager.LayoutParams lp = window.getAttributes();
            if (!enabled()) {
                if (lp.preferredDisplayModeId != 0 || lp.preferredRefreshRate != 0f) {
                    lp.preferredDisplayModeId = 0;
                    lp.preferredRefreshRate = 0f;
                    window.setAttributes(lp);
                }
                return 0f;
            }
            Display.Mode[] modes = modesOf(window);
            if (modes == null || modes.length == 0) {
                return 0f;
            }
            float[] rates = new float[modes.length];
            for (int i = 0; i < modes.length; i++) {
                rates[i] = modes[i] == null ? 0f : modes[i].getRefreshRate();
            }
            int idx = indexOfFastest(rates);
            if (idx < 0 || modes[idx] == null) {
                return 0f;
            }
            int modeId = modes[idx].getModeId();
            float rate = rates[idx];
            if (lp.preferredDisplayModeId != modeId || Math.abs(lp.preferredRefreshRate - rate) > 0.01f) {
                lp.preferredDisplayModeId = modeId;
                lp.preferredRefreshRate = rate;
                window.setAttributes(lp);
            }
            return rate;
        } catch (Exception e) {
            Log.w(TAG, "apply high refresh failed: " + e);
            return 0f;
        }
    }
}
