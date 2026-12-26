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
    private TextView seasonValue;
    private LinearLayout seatList;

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
        seasonValue = findViewById(R.id.seasonValue);
        seatList = findViewById(R.id.seatList);

        ((ImageButton) findViewById(R.id.settingsBack)).setOnClickListener(v -> finish());
        findViewById(R.id.rowNotifyPerm).setOnClickListener(v -> requestOrOpenNotifySettings());
        findViewById(R.id.rowSeason).setOnClickListener(v -> pickSeason());
        findViewById(R.id.btnTestNotify).setOnClickListener(v -> sendTest());
        findViewById(R.id.btnAddSeat).setOnClickListener(v -> pickSeatTime());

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

    private void pickSeason() {
        final String[] items = {"夏季作息（下午 14:30 开始）", "冬季作息（下午 14:00 开始）"};
        int cur = NotifyPrefs.isWinter(this) ? 1 : 0;
        new MaterialAlertDialogBuilder(this)
                .setTitle(ClassTime.hasFetched() ? "内置兜底作息（已按教务抓取时间提醒）" : "上课作息")
                .setSingleChoiceItems(items, cur, (d, which) -> {
                    NotifyPrefs.setWinter(this, which == 1);
                    NotifyScheduler.rescheduleAll(this);
                    refresh();
                    toast(ClassTime.hasFetched()
                            ? "当前已按教务抓取时间提醒，重同步课表后仍以教务时间为准"
                            : "已切换作息");
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== 图书馆座位 ====================

    private void pickSeatTime() {
        Calendar def = Calendar.getInstance();
        def.add(Calendar.HOUR_OF_DAY, 1);
        new TimePickerDialog(this, (view, hour, minute) -> {
            Calendar expire = Calendar.getInstance();
            expire.set(Calendar.HOUR_OF_DAY, hour);
            expire.set(Calendar.MINUTE, minute);
            expire.set(Calendar.SECOND, 0);
            expire.set(Calendar.MILLISECOND, 0);
            if (expire.getTimeInMillis() <= System.currentTimeMillis()) {
                // 选了一个已经过去的时间点，按「明天这个时间」记录更符合直觉
                expire.add(Calendar.DAY_OF_MONTH, 1);
                toast("已按明天 " + String.format(Locale.CHINA, "%02d:%02d", hour, minute) + " 到期记录");
            }
            askSeatPlace(expire.getTimeInMillis());
        }, def.get(Calendar.HOUR_OF_DAY), def.get(Calendar.MINUTE), true).show();
    }

    private void askSeatPlace(final long expireAt) {
        final EditText input = new EditText(this);
        input.setHint("如：三楼自习区 A12（可留空）");
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setTextColor(ThemeKit.attrColor(this, R.attr.jx_text_primary));
        input.setHintTextColor(ThemeKit.attrColor(this, R.attr.jx_text_hint));
        FrameLayout wrap = new FrameLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        wrap.setPadding(pad, pad / 3, pad, 0);
        wrap.addView(input, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        new MaterialAlertDialogBuilder(this)
                .setTitle("座位位置")
                .setView(wrap)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    SeatStore.add(this, input.getText().toString(), expireAt);
                    NotifyScheduler.rescheduleAll(this);
                    refresh();
                    toast("已记录，到期前 15 分钟提醒");
                })
                .show();
    }

    private void bindSeatList() {
        seatList.removeAllViews();
        List<SeatStore.Seat> all = SeatStore.load();
        long now = System.currentTimeMillis();
        float d = getResources().getDisplayMetrics().density;
        if (all.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有记录座位到期时间");
            empty.setTextSize(12);
            empty.setTextColor(ThemeKit.attrColor(this, R.attr.jx_text_hint));
            empty.setPadding(0, Math.round(10 * d), 0, Math.round(6 * d));
            seatList.addView(empty);
            return;
        }
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.CHINA);
        SimpleDateFormat mdhm = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA);
        SimpleDateFormat md = new SimpleDateFormat("yyyyMMdd", Locale.CHINA);
        for (final SeatStore.Seat s : all) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(ThemeKit.attrColor(this, R.attr.jx_card));
            bg.setCornerRadius(16 * d);
            bg.setStroke(Math.round(d), ThemeKit.attrColor(this, R.attr.jx_line));
            row.setBackground(bg);
            int p = Math.round(13 * d);
            row.setPadding(p, Math.round(10 * d), Math.round(8 * d), Math.round(10 * d));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Math.round(8 * d);
            row.setLayoutParams(rlp);

            boolean today = md.format(new Date(s.expireAt)).equals(md.format(new Date(now)));
            String when = today ? hm.format(new Date(s.expireAt)) : mdhm.format(new Date(s.expireAt));
            String state;
            if (s.expireAt <= now) {
                state = "已过期";
            } else if (s.reminded) {
                state = "已提醒";
            } else {
                state = "到期前 15 分钟提醒";
            }

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView place = new TextView(this);
            place.setText(s.place.isEmpty() ? "图书馆座位" : s.place);
            place.setTextSize(14);
            place.setTextColor(ThemeKit.attrColor(this, R.attr.jx_text_primary));
            mid.addView(place);
            TextView meta = new TextView(this);
            meta.setText(when + " 到期 · " + state);
            meta.setTextSize(11);
            meta.setTextColor(ThemeKit.attrColor(this, R.attr.jx_text_hint));
            meta.setPadding(0, Math.round(3 * d), 0, 0);
            mid.addView(meta);
            row.addView(mid);

            TextView del = new TextView(this);
            del.setText("删除");
            del.setTextSize(13);
            del.setTextColor(ThemeKit.attrColor(this, R.attr.jx_brand));
            int dpad = Math.round(9 * d);
            del.setPadding(dpad, dpad, dpad, dpad);
            del.setClickable(true);
            del.setOnClickListener(v -> {
                SeatStore.remove(this, s.id);
                NotifyScheduler.rescheduleAll(this);
                refresh();
            });
            row.addView(del);
            seatList.addView(row);
        }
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
        suppress = false;

        boolean fetched = ClassTime.hasFetched();
        seasonValue.setText(fetched ? "已按教务"
                : (NotifyPrefs.isWinter(this) ? "冬季 14:00" : "夏季 14:30"));
        TextView seasonSub = findViewById(R.id.seasonSub);
        if (seasonSub != null) {
            String summary = ClassTime.fetchedSummary();
            seasonSub.setText(fetched && !summary.isEmpty()
                    ? "已按教务课表抓取时间提醒：" + summary + "（点此改内置兜底作息）"
                    : "决定下午课程的课前提醒时间：夏季 14:30 起，冬季 14:00 起");
        }
        bindSeatList();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
