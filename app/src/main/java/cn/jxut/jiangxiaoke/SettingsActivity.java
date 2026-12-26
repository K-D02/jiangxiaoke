package cn.jxut.jiangxiaoke;

import android.Manifest;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 外观与提醒设置：六套主题色板 + 通知开关 + 图书馆座位到期记录。
 */
public class SettingsActivity extends BaseActivity {

    private TextView themeCurrent;
    private LinearLayout themeGrid;
    private TextView notifyPermTitle;
    private TextView notifyPermSub;
    private TextView btnNotifyPerm;
    private SwitchMaterial switchClass;
    private SwitchMaterial switchDaily;
    private SwitchMaterial switchInfo;
    private SwitchMaterial switchSeat;
    private SwitchMaterial switchIsland;
    private SwitchMaterial switchRefresh;
    private TextView refreshSub;

    /** 刷新开关状态时抑制监听，避免 setChecked 反过来写偏好、重排闹钟 */
    private boolean suppress;

    private final ActivityResultLauncher<String> notifPerm =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) {
                    Toast.makeText(this, "未授予通知权限，提醒暂时不会弹出", Toast.LENGTH_SHORT).show();
                }
                refresh();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        themeCurrent = findViewById(R.id.themeCurrent);
        themeGrid = findViewById(R.id.themeGrid);
        notifyPermTitle = findViewById(R.id.notifyPermTitle);
        notifyPermSub = findViewById(R.id.notifyPermSub);
        btnNotifyPerm = findViewById(R.id.btnNotifyPerm);
        switchClass = findViewById(R.id.switchClass);
        switchDaily = findViewById(R.id.switchDaily);
        switchInfo = findViewById(R.id.switchInfo);
        switchSeat = findViewById(R.id.switchSeat);
        switchIsland = findViewById(R.id.switchIsland);
        switchRefresh = findViewById(R.id.switchRefresh);
        refreshSub = findViewById(R.id.refreshSub);

        ((ImageButton) findViewById(R.id.settingsBack)).setOnClickListener(v -> finish());
        findViewById(R.id.rowNotifyPerm).setOnClickListener(v -> requestOrOpenNotifySettings());
        findViewById(R.id.btnTestNotify).setOnClickListener(v -> sendTest());

        buildThemeGrid();
        bindSwitches();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从系统悬浮窗授权页回来：没给权限就把开关回退，避免「开着却不生效」
        if (NotifyPrefs.isIslandEnabled(this) && !IslandOverlay.canShow(this)) {
            NotifyPrefs.setIslandEnabled(this, false);
            Toast.makeText(this, "未授予悬浮窗权限，灵动岛未开启", Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    // ==================== 主题 ====================

    private void buildThemeGrid() {
        themeGrid.removeAllViews();
        ThemeKit.Spec[] specs = ThemeKit.specs();
        int cols = 3;
        float d = getResources().getDisplayMetrics().density;
        for (int start = 0; start < specs.length; start += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            for (int i = 0; i < cols; i++) {
                int idx = start + i;
                if (idx >= specs.length) {
                    View blank = new View(this);
                    row.addView(blank, new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                row.addView(themeCell(specs[idx]), new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            themeGrid.addView(row);
        }
    }

    private View themeCell(final ThemeKit.Spec spec) {
        final boolean selected = ThemeKit.current(this) == spec.id;
        float d = getResources().getDisplayMetrics().density;

        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Math.round(5 * d);
        cell.setPadding(pad, pad, pad, pad);
        cell.setClickable(true);
        cell.setOnClickListener(v -> selectTheme(spec.id));

        // 色块：主题主色 → 浅色/深色的渐变预览，选中时描一圈醒目边框
        View swatch = new View(this);
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{spec.swatch, spec.swatch2});
        gd.setCornerRadius(15 * d);
        gd.setStroke(Math.round((selected ? 3 : 1) * d),
                selected ? ThemeKit.attrColor(this, R.attr.jx_text_primary) : 0x22000000);
        swatch.setBackground(gd);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(52 * d));
        swLp.setMargins(2, 0, 2, 0);
        cell.addView(swatch, swLp);

        TextView name = new TextView(this);
        name.setText(selected ? spec.name + " ✓" : spec.name);
        name.setTextSize(12);
        name.setTextColor(selected ? ThemeKit.attrColor(this, R.attr.jx_brand)
                : ThemeKit.attrColor(this, R.attr.jx_text_secondary));
        if (selected) {
            name.setTypeface(Typeface.DEFAULT_BOLD);
        }
        name.setPadding(0, Math.round(6 * d), 0, Math.round(4 * d));
        name.setGravity(Gravity.CENTER);
        cell.addView(name);
        return cell;
    }

    private void selectTheme(int id) {
        if (ThemeKit.current(this) == id) {
            return;
        }
        ThemeKit.select(this, id);
        // BaseActivity.onResume 会检测到主题变化并重建，整页立即换成新配色
        recreate();
    }

    // ==================== 通知开关 ====================

    private void bindSwitches() {
        switchClass.setOnCheckedChangeListener((b, on) -> {
            if (suppress) {
                return;
            }
            NotifyPrefs.setClassEnabled(this, on);
            afterToggle(on);
        });
        switchDaily.setOnCheckedChangeListener((b, on) -> {
            if (suppress) {
                return;
            }
            NotifyPrefs.setDailyEnabled(this, on);
            afterToggle(on);
        });
        switchInfo.setOnCheckedChangeListener((b, on) -> {
            if (suppress) {
                return;
            }
            NotifyPrefs.setInfoEnabled(this, on);
            afterToggle(on);
        });
        switchSeat.setOnCheckedChangeListener((b, on) -> {
            if (suppress) {
                return;
            }
            NotifyPrefs.setSeatEnabled(this, on);
            afterToggle(on);
        });
        switchRefresh.setOnCheckedChangeListener((b, on) -> {
            if (suppress) {
                return;
            }
            HighRefresh.setEnabled(on);
            float rate = HighRefresh.apply(getWindow());
            if (on) {
                toast(rate > 0 ? "已开启高刷新率（本页 " + Math.round(rate) + "Hz）"
                        : "已开启高刷新率，设备支持 120Hz 时自动生效");
            } else {
                toast("已关闭高刷新率，跟随系统");
            }
            refresh();
        });
        switchIsland.setOnCheckedChangeListener((b, on) -> {
            if (suppress) {
                return;
            }
            if (on && !IslandOverlay.canShow(this)) {
                NotifyPrefs.setIslandEnabled(this, true);
                toast("请允许「显示在其他应用上层」");
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    NotifyPrefs.setIslandEnabled(this, false);
                    toast("无法打开悬浮窗授权页");
                }
                refresh();
                return;
            }
            NotifyPrefs.setIslandEnabled(this, on);
            if (on) {
                toast("灵动岛已开启，通知时会从顶部滑出");
            }
            refresh();
        });
    }

    private void afterToggle(boolean on) {
        if (on) {
            ensureNotifyPermission();
        }
        NotifyScheduler.rescheduleAll(this);
        refresh();
    }

    private boolean hasNotifPermission() {
        return NotifyHelper.canNotify(this);
    }

    private void ensureNotifyPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission()) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
    }

    private void requestOrOpenNotifySettings() {
        if (hasNotifPermission()) {
            toast("通知权限已开启");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            try {
                Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(i);
            } catch (Exception e) {
                toast("请到系统设置里允许「江小科」的通知");
            }
        }
    }

    private void sendTest() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission()) {
            toast("请先允许通知，再发送测试通知");
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        NotifyHelper.notifyTest(this);
        toast(NotifyPrefs.isIslandEnabled(this) && IslandOverlay.canShow(this)
                ? "已发送测试通知，顶部会滑出灵动岛" : "已发送测试通知");
    }

    // ==================== 刷新 ====================

    private void refresh() {
        ThemeKit.Spec cur = ThemeKit.spec(ThemeKit.current(this));
        themeCurrent.setText("当前：" + cur.name + " · 共 " + ThemeKit.specs().length + " 套可选");

        // 试试重建色板，让选中态跟上（主题切换走 recreate，这里是保险）
        if (themeGrid.getChildCount() == 0) {
            buildThemeGrid();
        }

        boolean permitted = hasNotifPermission();
        notifyPermTitle.setText(permitted ? "系统通知权限：已允许" : "系统通知权限：未开启");
        notifyPermSub.setText(permitted
                ? "课前提醒、今日课程、座位到期都会正常提醒"
                : "允许通知后，提醒才能弹出；点这里去开启");
        btnNotifyPerm.setVisibility(permitted ? View.GONE : View.VISIBLE);

        suppress = true;
        switchClass.setChecked(NotifyPrefs.isClassEnabled(this));
        switchDaily.setChecked(NotifyPrefs.isDailyEnabled(this));
        switchInfo.setChecked(NotifyPrefs.isInfoEnabled(this));
        switchSeat.setChecked(NotifyPrefs.isSeatEnabled(this));
        switchIsland.setChecked(NotifyPrefs.isIslandEnabled(this));
        switchRefresh.setChecked(HighRefresh.enabled());
        suppress = false;

        float maxRate = HighRefresh.maxRate(getWindow());
        String hz = maxRate > 0 ? Math.round(maxRate) + "Hz" : "";
        boolean on = HighRefresh.enabled();
        refreshSub.setText((on ? "已开启 · 优先使用屏幕最高刷新率" : "优先使用屏幕最高刷新率，设备支持 120Hz 时可满帧")
                + (hz.isEmpty() ? "" : "（本机最高 " + hz + "）"));

    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
