package cn.jxut.jiangxiaoke;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 课表截图导入：选图 → 离线识别 → 列出结果逐条核对 → 追加进课表。
 * 导入的课标记为「图片识别」来源，之后教务同步不会覆盖。
 */
public class ImportActivity extends AppCompatActivity {

    public static final String EXTRA_IMPORTED = "imported";

    private ImageView preview;
    private TextView status;
    private LinearLayout listBox;
    private MaterialButton save;

    private final List<Course> courses = new ArrayList<>();
    private final Set<Integer> checked = new HashSet<>();
    private OcrSchedule.Result lastResult;

    private TextRecognizer recognizer;

    private final ActivityResultLauncher<String> picker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::onPicked);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import);

        preview = findViewById(R.id.importPreview);
        status = findViewById(R.id.importStatus);
        listBox = findViewById(R.id.importList);
        save = findViewById(R.id.importSave);

        findViewById(R.id.importBack).setOnClickListener(x -> finish());
        findViewById(R.id.importPick).setOnClickListener(x -> picker.launch("image/*"));
        save.setOnClickListener(x -> doImport());

        recognizer = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (recognizer != null) {
            recognizer.close();
        }
    }

    private void onPicked(Uri uri) {
        if (uri == null) {
            return;
        }
        showThumb(uri);
        courses.clear();
        checked.clear();
        renderList();
        showStatus("正在识别图片里的文字…");
        recognize(uri);
    }

    private void showThumb(Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int sample = 1;
            int longest = Math.max(o.outWidth, o.outHeight);
            while (longest / sample > 1200) {
                sample *= 2;
            }
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                Bitmap bm = BitmapFactory.decodeStream(in, null, opt);
                if (bm != null) {
                    preview.setImageBitmap(bm);
                    preview.setVisibility(View.VISIBLE);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void recognize(Uri uri) {
        InputImage image;
        try {
            // fromFilePath 会读 EXIF 方向，手机竖拍的截图不会横过来
            image = InputImage.fromFilePath(this, uri);
        } catch (Exception e) {
            showStatus("读不出这张图片：" + e.getClass().getSimpleName());
            return;
        }
        recognizer.process(image)
                .addOnSuccessListener(text -> {
                    List<OcrSchedule.Line> lines = new ArrayList<>();
                    for (Text.TextBlock block : text.getTextBlocks()) {
                        for (Text.Line line : block.getLines()) {
                            Rect r = line.getBoundingBox();
                            if (r == null) {
                                continue;
                            }
                            lines.add(new OcrSchedule.Line(line.getText(),
                                    r.left, r.top, r.right, r.bottom));
                        }
                    }
                    lastResult = OcrSchedule.parse(lines);
                    courses.clear();
                    courses.addAll(lastResult.courses);
                    checked.clear();
                    for (int i = 0; i < courses.size(); i++) {
                        checked.add(i);
                    }
                    renderList();
                    showStatus(lastResult.note);
                })
                .addOnFailureListener(e ->
                        showStatus("识别失败：" + (e.getMessage() == null
                                ? e.getClass().getSimpleName() : e.getMessage())));
    }

    private void showStatus(String text) {
        status.setText(text);
        status.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void renderList() {
        listBox.removeAllViews();
        View empty = findViewById(R.id.importEmpty);
        if (empty != null) {
            empty.setVisibility(courses.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (courses.isEmpty()) {
            save.setEnabled(false);
            save.setText("导入到课表");
            return;
        }

        for (int i = 0; i < courses.size(); i++) {
            listBox.addView(courseItem(i, courses.get(i)));
        }

        // 「手动补一门」：识别漏掉的课可以在这里直接加
        TextView addMore = new TextView(this);
        addMore.setText("＋ 识别漏了？手动补一门");
        addMore.setTextSize(13);
        addMore.setTextColor(color(R.color.brand));
        addMore.setGravity(Gravity.CENTER);
        addMore.setPadding(0, dp(14), 0, dp(6));
        addMore.setClickable(true);
        addMore.setOnClickListener(x -> editDialog(null));
        listBox.addView(addMore);

        updateSaveButton();
    }

    private View courseItem(int index, Course c) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        CheckBox cb = new CheckBox(this);
        cb.setChecked(checked.contains(index));
        cb.setPadding(0, 0, 0, 0);
        cb.setOnCheckedChangeListener((b, isChecked) -> {
            if (isChecked) {
                checked.add(index);
            } else {
                checked.remove(index);
            }
            updateSaveButton();
        });
        top.addView(cb, new LinearLayout.LayoutParams(dp(36),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView name = new TextView(this);
        name.setText(c.name);
        name.setTextSize(14);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(color(R.color.text_primary));
        name.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(name);

        TextView edit = new TextView(this);
        edit.setText("修改");
        edit.setTextSize(12);
        edit.setTextColor(color(R.color.brand));
        edit.setBackgroundResource(R.drawable.bg_chip);
        edit.setPadding(dp(10), dp(4), dp(10), dp(4));
        edit.setClickable(true);
        edit.setOnClickListener(x -> editDialog(c));
        top.addView(edit);
        card.addView(top);

        TextView meta = new TextView(this);
        StringBuilder sb = new StringBuilder(c.timeText());
        if (!c.room.isEmpty()) {
            sb.append(" · ").append(c.room);
        }
        if (!c.teacher.isEmpty()) {
            sb.append(" · ").append(c.teacher);
        }
        sb.append(" · ").append(c.weeks.isEmpty() ? "每周" : c.weeks + " 周");
        meta.setText(sb.toString());
        meta.setTextSize(12);
        meta.setTextColor(color(R.color.text_hint));
        meta.setPadding(dp(36), dp(2), 0, 0);
        card.addView(meta);
        return card;
    }

    private void updateSaveButton() {
        int n = checked.size();
        save.setEnabled(n > 0);
        save.setText(n == 0 ? "导入到课表" : "导入选中的 " + n + " 门课");
    }

    /** 修改 / 新增一条识别结果（不改动其它条目） */
    private void editDialog(Course target) {
        final boolean isNew = target == null;
        final Course c = isNew ? newCourse() : target;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        TextView nameField = field(box, "课程名称", c.name);
        TextView roomField = field(box, "上课地点", c.room);
        TextView teacherField = field(box, "任课教师", c.teacher);
        TextView weeksField = field(box, "周次，如 1-16（留空=每周）", c.weeks);

        TextView dayLabel = new TextView(this);
        dayLabel.setText("星期");
        dayLabel.setTextSize(12);
        dayLabel.setTextColor(color(R.color.text_hint));
        dayLabel.setPadding(0, dp(10), 0, dp(4));
        box.addView(dayLabel);

        String[] days = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
        android.widget.Spinner daySpinner = new android.widget.Spinner(this,
                null, android.R.attr.spinnerStyle);
        daySpinner.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, days));
        daySpinner.setSelection(Math.max(0, Math.min(6, c.day - 1)));
        box.addView(daySpinner);

        String[] sections = new String[12];
        for (int i = 0; i < 12; i++) {
            sections[i] = "第 " + (i + 1) + " 节";
        }
        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.setPadding(0, dp(10), 0, 0);

        LinearLayout startBox = new LinearLayout(this);
        startBox.setOrientation(LinearLayout.VERTICAL);
        startBox.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        startBox.addView(miniLabel("开始节次"));
        android.widget.Spinner startSpinner = new android.widget.Spinner(this,
                null, android.R.attr.spinnerStyle);
        startSpinner.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, sections));
        startSpinner.setSelection(Math.max(0, Math.min(11, c.start - 1)));
        startBox.addView(startSpinner);

        LinearLayout endBox = new LinearLayout(this);
        endBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        elp.leftMargin = dp(10);
        endBox.setLayoutParams(elp);
        endBox.addView(miniLabel("结束节次"));
        android.widget.Spinner endSpinner = new android.widget.Spinner(this,
                null, android.R.attr.spinnerStyle);
        endSpinner.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, sections));
        endSpinner.setSelection(Math.max(0, Math.min(11, c.end - 1)));
        endBox.addView(endSpinner);

        secRow.addView(startBox);
        secRow.addView(endBox);
        box.addView(secRow);

        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.addView(box);

        new MaterialAlertDialogBuilder(this)
                .setTitle(isNew ? "补一门课" : "修改识别结果")
                .setView(sc)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String nm = nameField.getText().toString().trim();
                    if (nm.isEmpty()) {
                        toast("课程名称不能为空");
                        return;
                    }
                    c.name = nm;
                    c.room = roomField.getText().toString().trim();
                    c.teacher = teacherField.getText().toString().trim();
                    c.weeks = weeksField.getText().toString().trim();
                    c.day = daySpinner.getSelectedItemPosition() + 1;
                    c.start = startSpinner.getSelectedItemPosition() + 1;
                    c.end = endSpinner.getSelectedItemPosition() + 1;
                    if (c.end < c.start) {
                        c.end = c.start;
                    }
                    c.source = Course.SRC_OCR;
                    if (isNew) {
                        courses.add(c);
                        checked.add(courses.size() - 1);
                    }
                    renderList();
                })
                .show();
    }

    private Course newCourse() {
        Course c = new Course();
        c.day = Timetable.todayDayOfWeek();
        c.start = 1;
        c.end = 2;
        c.source = Course.SRC_OCR;
        return c;
    }

    private void doImport() {
        List<Course> picks = new ArrayList<>();
        for (int i : checked) {
            if (i >= 0 && i < courses.size()) {
                picks.add(courses.get(i));
            }
        }
        if (picks.isEmpty()) {
            toast("先勾选要导入的课程");
            return;
        }
        int n = Timetable.addRecognized(picks);
        String msg = n == picks.size()
                ? "已导入 " + n + " 门课"
                : "已导入 " + n + " 门课，" + (picks.size() - n) + " 门课表里已经有了";
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        setResult(RESULT_OK);
        finish();
    }

    private TextView field(LinearLayout box, String hint, String value) {
        TextView label = new TextView(this);
        label.setText(hint);
        label.setTextSize(12);
        label.setTextColor(color(R.color.text_hint));
        label.setPadding(0, dp(8), 0, dp(4));
        box.addView(label);

        android.widget.EditText real = new android.widget.EditText(this);
        real.setText(value == null ? "" : value);
        real.setTextSize(14);
        real.setTextColor(color(R.color.text_primary));
        real.setHintTextColor(color(R.color.text_hint));
        real.setBackgroundResource(R.drawable.bg_input);
        real.setPadding(dp(12), dp(10), dp(12), dp(10));
        real.setSingleLine(true);
        box.addView(real);
        return real;
    }

    private TextView miniLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(color(R.color.text_hint));
        t.setPadding(0, 0, 0, dp(4));
        return t;
    }

    private int color(int id) {
        return ContextCompat.getColor(this, id);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
