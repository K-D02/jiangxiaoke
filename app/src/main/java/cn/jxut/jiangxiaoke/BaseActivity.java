package cn.jxut.jiangxiaoke;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/**
 * 所有页面的基类：进入前套上用户选中的主题，回到前台时发现主题变了就重建。
 *
 * 主题选择在设置页改了之后并不立刻影响栈里的旧页面，
 * 所以 onResume 里比较一次「进入时的主题」和「当前主题」，不同就 recreate——
 * 返回上一页时颜色已经是新主题，不需要杀进程重开。
 */
public abstract class BaseActivity extends AppCompatActivity {

    private int appliedThemeId = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Store.init(this);
        appliedThemeId = ThemeKit.current(this);
        setTheme(ThemeKit.styleRes(appliedThemeId));
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        int now = ThemeKit.current(this);
        if (now != appliedThemeId) {
            appliedThemeId = now;
            recreate();
        }
    }
}
