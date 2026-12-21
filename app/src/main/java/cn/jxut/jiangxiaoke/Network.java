package cn.jxut.jiangxiaoke;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

/** 是否有可用网络。仅在决定「要不要白跑一趟登录」时用，失败一律按「有网」处理 */
public final class Network {

    private Network() {
    }

    public static boolean online() {
        try {
            Context c = Store.ctx();
            if (c == null) {
                return true;
            }
            ConnectivityManager cm =
                    (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return true;
            }
            NetworkCapabilities cap = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return cap != null && cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }
}
