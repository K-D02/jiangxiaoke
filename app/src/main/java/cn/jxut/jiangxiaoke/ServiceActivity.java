package cn.jxut.jiangxiaoke;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 校园服务大厅：把门户里的接口拉回原生界面。
 *
 * 数据来源全部是门户子系统的真实接口（见 PortalApi），页面本身不再需要用户
 * 在 WebView 里一层层点进去。拿不到数据的模块保留一键直达入口，不硬造内容。
 */
public class ServiceActivity extends BaseActivity {

    private static final String TAG = "JXK";

    private LinearLayout content;
    private TextView subtitle;
    private boolean loading;

    private PortalApi.Profile profile;
    private PortalApi.PayInfo payInfo;
    private List<PortalApi.Bill> bills = new ArrayList<>();
    private PortalApi.Library library;
    private PortalApi.ScorePage scorePage;
    private String loadError = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        setContentView(R.layout.activity_service);

        content = findViewById(R.id.serviceContent);
        subtitle = findViewById(R.id.serviceSubtitle);
        ((ImageButton) findViewById(R.id.serviceBack)).setOnClickListener(v -> finish());
        findViewById(R.id.serviceRefresh).setOnClickListener(v -> load());

        render();
        load();
    }

    // ==================== 加载 ====================

    private void load() {
        if (!Jxut.sessionValid()) {
            subtitle.setText(Jxut.isLoggedIn() ? "登录已过期，请重新登录" : "未登录");
            render();
            return;
        }
        if (loading) {
            return;
        }
        loading = true;
        subtitle.setText("正在同步门户数据…");

        new Thread(() -> {
            String err = "";
            PortalApi.Profile p = null;
            PortalApi.PayInfo pi = null;
            List<PortalApi.Bill> bl = new ArrayList<>();
            PortalApi.Library lib = null;
            PortalApi.ScorePage sp = null;
            try {
                p = PortalApi.profile();
            } catch (Exception e) {
                err = desc(e);
                Log.w(TAG, "service profile: " + e);
            }
            try {
                pi = PortalApi.payInfo();
            } catch (Exception e) {
                Log.w(TAG, "service pay: " + e);
            }
            try {
                bl = PortalApi.bills();
            } catch (Exception e) {
                Log.w(TAG, "service bills: " + e);
            }
            try {
                lib = PortalApi.library();
            } catch (Exception e) {
                Log.w(TAG, "service library: " + e);
            }
            try {
                sp = PortalApi.scores();
            } catch (Exception e) {
                Log.w(TAG, "service score: " + e);
            }

            final PortalApi.Profile fp = p;
            final PortalApi.PayInfo fpi = pi;
            final List<PortalApi.Bill> fbl = bl;
            final PortalApi.Library flib = lib;
            final PortalApi.ScorePage fsp = sp;
            final String fe = err;

            runOnUiThread(() -> {
                loading = false;
                profile = fp;
                payInfo = fpi;
                bills = fbl;
                library = flib;
                scorePage = fsp;
                loadError = fe;
                subtitle.setText(subtitleText());
                render();
            });
        }).start();
    }

    private String subtitleText() {
        if (!Jxut.sessionValid()) {
            return Jxut.isLoggedIn() ? "登录已过期，请重新登录" : "未登录，部分数据不可用";
        }
        if (!loadError.isEmpty()) {
            return loadError;
        }
        if (profile != null && profile.valid()) {
            return profile.clazz.isEmpty() ? "已同步门户数据" : profile.clazz;
        }
        return "已同步门户数据";
    }

    private String desc(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    // ==================== 渲染 ====================

    private void render() {
        content.removeAllViews();
        if (!Jxut.sessionValid()) {
            boolean expired = Jxut.isLoggedIn();
            content.addView(hintCard(expired ? "登录已过期" : "还没有登录校内账号",
                    expired ? "当前登录状态已失效，重新登录后这里会重新同步学籍、缴费、借阅和成绩。"
                            : "校园服务的数据来自门户接口，需要先登录一次。登录后这里会自动同步学籍、"
                            + "缴费、借阅和成绩。"));
            content.addView(primaryButton(expired ? "重新登录" : "去登录", () -> startActivity(
                    new Intent(this, LoginActivity.class))));
            renderModules();
            return;
        }
        renderProfileCard();
        renderPayCard();
        renderLibraryCard();
        renderScoreCard();
        renderModules();
    }

    private void renderProfileCard() {
        LinearLayout card = card();
        if (profile == null || !profile.valid()) {
            card.addView(sectionTitle("学籍档案"));
            card.addView(hint("暂未取到学籍信息，下拉刷新或点右上角重试"));
        } else {
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);

            TextView avatar = new TextView(this);
            String initial = profile.name.isEmpty() ? "生" : profile.name.substring(0, 1);
            avatar.setText(initial);
            avatar.setTextSize(20);
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setTextColor(0xFFFFFFFF);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackgroundResource(R.drawable.bg_dot);
            avatar.getBackground().setTint(ThemeKit.attrColor(this, R.attr.jx_header));
            head.addView(avatar, new LinearLayout.LayoutParams(dp(46), dp(46)));

            LinearLayout nameBox = new LinearLayout(this);
            nameBox.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(12);
            nameBox.setLayoutParams(nlp);

            TextView name = new TextView(this);
            name.setText(profile.name);
            name.setTextSize(17);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(color(R.color.text_primary));
            nameBox.addView(name);

            TextView sid = new TextView(this);
            sid.setText("学号 " + profile.sid);
            sid.setTextSize(12);
            sid.setTextColor(color(R.color.text_hint));
            sid.setPadding(0, dp(3), 0, 0);
            nameBox.addView(sid);
            head.addView(nameBox);

            TextView tag = new TextView(this);
            tag.setText(profile.major.isEmpty() ? "在读" : profile.major);
            tag.setTextSize(11);
            tag.setTextColor(color(R.color.brand));
            tag.setBackgroundResource(R.drawable.bg_chip);
            tag.setPadding(dp(8), dp(4), dp(8), dp(4));
            head.addView(tag);
            card.addView(head);

            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setPadding(0, dp(10), 0, 0);
            kv(grid, "学院", profile.college);
            kv(grid, "专业", profile.major);
            kv(grid, "班级", profile.clazz);
            if (!profile.enroll.isEmpty() || !profile.gradYear.isEmpty()) {
                kv(grid, "入学 / 预计毕业", profile.enroll + " / " + profile.gradYear);
            }
            String extra = join(profile.nation, profile.political);
            if (!extra.isEmpty()) {
                kv(grid, "民族 / 政治面貌", extra);
            }
            if (!profile.idCard.isEmpty()) {
                kv(grid, "身份证号", profile.idCardMasked());
            }
            card.addView(grid);
        }
        content.addView(card);
    }

    private void renderPayCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("缴费与账务"));

        if (payInfo == null || payInfo.records.isEmpty()) {
            card.addView(hint("暂未取到缴费记录"));
        } else {
            LinearLayout stat = new LinearLayout(this);
            stat.setOrientation(LinearLayout.HORIZONTAL);
            stat.setPadding(0, dp(4), 0, dp(10));

            stat.addView(statBlock("已交合计",
                    String.format(Locale.CHINA, "¥%,.0f", payInfo.total()), R.color.brand));
            stat.addView(statBlock("记录笔数", payInfo.records.size() + " 笔", R.color.text_primary));

            int owed = 0;
            for (PortalApi.Bill b : bills) {
                if (b.owed) {
                    owed++;
                }
            }
            stat.addView(statBlock("欠费项目", owed == 0 ? "无" : owed + " 项",
                    owed == 0 ? R.color.success : R.color.danger));
            card.addView(stat);

            int from = Math.max(0, payInfo.records.size() - 3);
            for (int i = payInfo.records.size() - 1; i >= from; i--) {
                PortalApi.PayRec r = payInfo.records.get(i);
                card.addView(payRow(r));
            }
            card.addView(linkRow("查看全部缴费明细", () -> open(PortalApi.PAY_INFO, "缴费明细")));
        }
        content.addView(card);
    }

    private void renderLibraryCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("图书借阅"));

        if (library == null || (library.total == 0 && library.books.isEmpty())) {
            card.addView(hint("暂未取到借阅数据"));
            content.addView(card);
            return;
        }
        LinearLayout stat = new LinearLayout(this);
        stat.setOrientation(LinearLayout.HORIZONTAL);
        stat.setPadding(0, dp(4), 0, dp(10));
        stat.addView(statBlock("借阅总数", String.valueOf(library.total), R.color.brand));
        stat.addView(statBlock("专业类", String.valueOf(library.majorCount), R.color.text_primary));
        stat.addView(statBlock("通识类", String.valueOf(library.generalCount), R.color.text_primary));
        card.addView(stat);

        if (library.need > 0) {
            TextView progress = new TextView(this);
            String tail;
            if (library.creditOk) {
                tail = "，已达标";
            } else if (library.majorNeed > 0) {
                tail = "，未达标（专业类需至少 " + library.majorNeed + " 本，当前 "
                        + library.majorCount + " 本）";
            } else {
                tail = "，未达标";
            }
            progress.setText("阅读学分：需完成 " + library.need + " 本，已借 "
                    + library.total + " 本" + tail);
            progress.setTextSize(12);
            progress.setTextColor(color(library.creditOk ? R.color.success : R.color.text_secondary));
            progress.setPadding(0, 0, 0, dp(8));
            card.addView(progress);
        }

        int shown = 0;
        for (PortalApi.Book b : library.books) {
            if (shown++ >= 3) {
                break;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(7), 0, dp(7));

            TextView title = new TextView(this);
            title.setText("《" + b.title + "》");
            title.setTextSize(13);
            title.setTextColor(color(R.color.text_primary));
            title.setMaxLines(1);
            row.addView(title);

            TextView meta = new TextView(this);
            meta.setText((b.author.isEmpty() ? "" : b.author + " · ") + b.isbn);
            meta.setTextSize(11);
            meta.setTextColor(color(R.color.text_hint));
            meta.setPadding(0, dp(2), 0, 0);
            row.addView(meta);
            card.addView(row);
        }
        if (library.books.size() > 3) {
            card.addView(linkRow("查看全部 " + library.books.size() + " 本借阅", () ->
                    open(PortalApi.LIB_BOOKS, "借阅详情")));
        } else if (!library.books.isEmpty()) {
            card.addView(linkRow("查看借阅详情", () -> open(PortalApi.LIB_BOOKS, "借阅详情")));
        }
        content.addView(card);
    }

    private void renderScoreCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("成绩"));

        if (scorePage == null) {
            card.addView(hint("暂未取到成绩数据"));
            card.addView(linkRow("打开成绩查询", () -> open(PortalApi.SCORE, "成绩查询")));
            content.addView(card);
            return;
        }
        if (!scorePage.available) {
            card.addView(hint(scorePage.message));
            card.addView(linkRow("打开成绩查询", () -> open(PortalApi.SCORE, "成绩查询")));
            content.addView(card);
            return;
        }
        for (PortalApi.Score s : scorePage.scores) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            TextView course = new TextView(this);
            course.setText(s.course);
            course.setTextSize(13);
            course.setTextColor(color(R.color.text_primary));
            course.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(course);

            TextView credit = new TextView(this);
            credit.setText(s.credit + " 学分");
            credit.setTextSize(11);
            credit.setTextColor(color(R.color.text_hint));
            credit.setPadding(0, 0, dp(10), 0);
            row.addView(credit);

            TextView score = new TextView(this);
            score.setText(s.score);
            score.setTextSize(15);
            score.setTypeface(Typeface.DEFAULT_BOLD);
            score.setTextColor(color(R.color.brand));
            row.addView(score);
            card.addView(row);
        }
        TextView sum = new TextView(this);
        sum.setText(String.format(Locale.CHINA, "共 %d 门，合计 %.1f 学分",
                scorePage.scores.size(), scorePage.creditSum()));
        sum.setTextSize(11);
        sum.setTextColor(color(R.color.text_hint));
        sum.setPadding(0, dp(4), 0, 0);
        card.addView(sum);
        content.addView(card);
    }

    /** 模块按门户栏目分组，九宫格直达，不再经过门户首页 */
    private void renderModules() {
        Map<String, List<String[]>> groups = new LinkedHashMap<>();
        for (String[] m : PortalApi.MODULES) {
            List<String[]> list = groups.get(m[2]);
            if (list == null) {
                list = new ArrayList<>();
                groups.put(m[2], list);
            }
            list.add(m);
        }
        for (Map.Entry<String, List<String[]>> e : groups.entrySet()) {
            TextView title = sectionTitle(e.getKey());
            title.setPadding(0, dp(14), 0, dp(8));
            content.addView(title);

            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setBackgroundResource(R.drawable.bg_card);
            grid.setPadding(dp(6), dp(10), dp(6), dp(10));

            LinearLayout line = null;
            int i = 0;
            for (String[] m : e.getValue()) {
                if (i % 3 == 0) {
                    line = new LinearLayout(this);
                    line.setOrientation(LinearLayout.HORIZONTAL);
                    grid.addView(line);
                }
                line.addView(moduleCell(m[0], m[1]));
                i++;
            }
            content.addView(grid);
        }
    }

    private View moduleCell(String name, String path) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, dp(10), 0, dp(10));
        cell.setBackgroundResource(selectableBackground());
        cell.setClickable(true);
        cell.setOnClickListener(v -> {
            // 课表已经有原生页面，再开一个网页只会让人在网页里重新找一遍
            if (path != null && path.startsWith("/ksgl/stdSchedule")) {
                backToSchedule();
                return;
            }
            open(PortalApi.url(path), name);
        });
        cell.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView icon = new TextView(this);
        icon.setText(safeInitial(name));
        icon.setTextSize(15);
        icon.setTypeface(Typeface.DEFAULT_BOLD);
        icon.setTextColor(color(R.color.text_secondary));
        icon.setGravity(Gravity.CENTER);
        icon.setBackgroundResource(R.drawable.bg_char_tile);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(36), dp(36));
        icon.setLayoutParams(ilp);
        cell.addView(icon);

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextSize(11);
        label.setTextColor(color(R.color.text_secondary));
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(1);
        label.setPadding(dp(2), dp(7), dp(2), 0);
        cell.addView(label);
        return cell;
    }

    /** 模块名里常带符号（如「助学贷款/退伍补偿」），取首字做图标 */
    private String safeInitial(String name) {
        if (name == null || name.isEmpty()) {
            return "·";
        }
        char c = name.charAt(0);
        return String.valueOf(c);
    }

    // ==================== 组件 ====================

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(16), dp(14), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private View hintCard(String title, String sub) {
        LinearLayout card = card();
        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextSize(15);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        t1.setTextColor(color(R.color.text_primary));
        card.addView(t1);

        TextView t2 = new TextView(this);
        t2.setText(sub);
        t2.setTextSize(12);
        t2.setTextColor(color(R.color.text_hint));
        t2.setLineSpacing(dp(3), 1f);
        t2.setPadding(0, dp(6), 0, 0);
        card.addView(t2);
        return card;
    }

    private TextView sectionTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(color(R.color.text_primary));
        return t;
    }

    private TextView hint(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(color(R.color.text_hint));
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, dp(6), 0, dp(4));
        return t;
    }

    private void kv(LinearLayout parent, String key, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(5), 0, dp(5));

        TextView k = new TextView(this);
        k.setText(key);
        k.setTextSize(12);
        k.setTextColor(color(R.color.text_hint));
        k.setLayoutParams(new LinearLayout.LayoutParams(dp(110),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(k);

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(12.5f);
        v.setTextColor(color(R.color.text_secondary));
        v.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(v);
        parent.addView(row);
    }

    private View statBlock(String label, String value, int valueColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(19);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(color(valueColor));
        v.setGravity(Gravity.CENTER);
        box.addView(v);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11);
        l.setTextColor(color(R.color.text_hint));
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(3), 0, 0);
        box.addView(l);
        return box;
    }

    private View payRow(PortalApi.PayRec r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView item = new TextView(this);
        item.setText(r.item + (r.period.isEmpty() ? "" : " · " + r.period));
        item.setTextSize(13);
        item.setTextColor(color(R.color.text_primary));
        mid.addView(item);

        TextView meta = new TextView(this);
        meta.setText(r.way + " · " + r.date);
        meta.setTextSize(11);
        meta.setTextColor(color(R.color.text_hint));
        meta.setPadding(0, dp(2), 0, 0);
        mid.addView(meta);
        row.addView(mid);

        TextView amount = new TextView(this);
        amount.setText(r.amount);
        amount.setTextSize(14);
        amount.setTypeface(Typeface.DEFAULT_BOLD);
        boolean negative = r.amount.startsWith("-");
        amount.setTextColor(color(negative ? R.color.text_secondary : R.color.text_primary));
        row.addView(amount);
        return row;
    }

    private View linkRow(String text, Runnable action) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTextColor(color(R.color.brand));
        t.setPadding(0, dp(10), 0, dp(2));
        t.setClickable(true);
        t.setOnClickListener(v -> action.run());
        return t;
    }

    private View primaryButton(String text, Runnable action) {
        com.google.android.material.button.MaterialButton b =
                new com.google.android.material.button.MaterialButton(this, null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        lp.bottomMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    private void open(String url, String title) {
        Intent i = new Intent(this, WebActivity.class);
        i.putExtra(WebActivity.EXTRA_URL, url);
        i.putExtra(WebActivity.EXTRA_TITLE, title);
        startActivity(i);
    }

    /** 回到主界面的课表 tab（原生课表），而不是把网页课表再开一遍 */
    private void backToSchedule() {
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra(MainActivity.EXTRA_TAB, R.id.tab_schedule);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    private String join(String a, String b) {
        if (a == null || a.isEmpty()) {
            return b == null ? "" : b;
        }
        if (b == null || b.isEmpty()) {
            return a;
        }
        return a + " / " + b;
    }

    private int color(int res) {
        return ThemeKit.color(this, res);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private int selectableBackground() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }
}
