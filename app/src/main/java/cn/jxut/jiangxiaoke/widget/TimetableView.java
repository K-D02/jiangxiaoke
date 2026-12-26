package cn.jxut.jiangxiaoke.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import cn.jxut.jiangxiaoke.Course;
import cn.jxut.jiangxiaoke.R;
import cn.jxut.jiangxiaoke.ThemeKit;
import cn.jxut.jiangxiaoke.Timetable;

/** 自绘周课表网格 */
public class TimetableView extends View {

    public interface OnCourseTap {
        void onTap(Course course);
    }

    /** 左右滑动切周：delta 为 +1（下一周）或 -1（上一周） */
    public interface OnWeekSwipe {
        void onSwipe(int delta);
    }

    /** 点表头上的日期：day 为 1（周一）… 7（周日） */
    public interface OnDayTap {
        void onDayTap(int day);
    }

    private static final int SECTIONS = 12;

    private static final String[] DAY_NAMES = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    // 配色随主题走：构造时从 ThemeKit 解析，不再写死浅色值
    private final int[] FILL = new int[6];
    private final int[] BAR = new int[6];
    private int C_BRAND;
    private int C_BRAND_SOFT;
    private int C_TITLE;
    private int C_SUB;
    private int C_HINT;
    private int C_LINE;
    private int C_PAPER;

    /** 给颜色叠上透明度：0x00RRGGBB + alpha */
    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private final List<Course> courses = new ArrayList<>();
    private final List<RectF> hitRects = new ArrayList<>();
    private final List<Course> hitCourses = new ArrayList<>();

    private int week = 1;
    private boolean currentWeek = true;
    /** 正在单日视图里看的那一天（1…7）；0 表示没有 */
    private int selectedDay;
    private OnCourseTap listener;
    private OnWeekSwipe weekSwipe;
    private OnDayTap dayTap;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridLine = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float gutter;
    private final float headerH;
    private final float rowH;

    private float downX;
    private float downY;

    public TimetableView(Context context) {
        this(context, null);
    }

    public TimetableView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        gutter = 26 * d;
        headerH = 52 * d;
        rowH = 58 * d;

        C_BRAND = ThemeKit.color(context, R.color.brand);
        C_BRAND_SOFT = ThemeKit.color(context, R.color.brand_light);
        C_TITLE = ThemeKit.color(context, R.color.text_primary);
        C_SUB = ThemeKit.color(context, R.color.text_secondary);
        C_HINT = ThemeKit.color(context, R.color.text_hint);
        // 网格线比正文更轻，取线色再叠一层透明度；纸面用卡片色半透明，深色主题下也成立
        C_LINE = withAlpha(ThemeKit.color(context, R.color.line), 0x8C);
        C_PAPER = withAlpha(ThemeKit.color(context, R.color.card), 0xB8);
        int[] fills = {R.color.course_0_fill, R.color.course_1_fill, R.color.course_2_fill,
                R.color.course_3_fill, R.color.course_4_fill, R.color.course_5_fill};
        int[] bars = {R.color.course_0_bar, R.color.course_1_bar, R.color.course_2_bar,
                R.color.course_3_bar, R.color.course_4_bar, R.color.course_5_bar};
        for (int i = 0; i < 6; i++) {
            // 半透明填充：让课表格子后面的光斑隐约透出来，保持玻璃质地
            FILL[i] = withAlpha(ThemeKit.color(context, fills[i]), 0xD9);
            BAR[i] = ThemeKit.color(context, bars[i]);
        }

        gridLine.setColor(C_LINE);
        gridLine.setStrokeWidth(Math.max(1f, d * 0.8f));

        text.setColor(C_TITLE);
        text.setTextSize(11 * d);
    }

    public void setListener(OnCourseTap l) {
        this.listener = l;
    }

    public void setOnWeekSwipe(OnWeekSwipe l) {
        this.weekSwipe = l;
    }

    public void setOnDayTap(OnDayTap l) {
        this.dayTap = l;
    }

    /** 单日视图打开时把对应的那一列标出来，用户才知道自己在看哪一天 */
    public void setSelectedDay(int day) {
        if (selectedDay == day) {
            return;
        }
        selectedDay = day;
        invalidate();
    }

    public void setData(int week, boolean isCurrentWeek, List<Course> list) {
        this.week = week;
        this.currentWeek = isCurrentWeek;
        courses.clear();
        if (list != null) {
            courses.addAll(list);
        }
        invalidate();
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        float d = getResources().getDisplayMetrics().density;
        int h = (int) (headerH + SECTIONS * rowH + 10 * d);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float d = getResources().getDisplayMetrics().density;
        int w = getWidth();
        float colW = (w - gutter) / 7f;
        float gridTop = headerH;
        float gridBottom = headerH + SECTIONS * rowH;

        paint.setColor(C_PAPER);
        c.drawRect(0, 0, w, getHeight(), paint);

        // 表头：今天用品牌色并加一个小圆点，其余保持克制。
        // 点日期能看这一天的完整课程，所以被选中的那一列也同样加底色——那是一个可点的控件。
        int today = currentWeek ? Timetable.todayDayOfWeek() : -1;
        for (int i = 0; i < 7; i++) {
            float cx = gutter + i * colW + colW / 2f;
            boolean isToday = (i + 1) == today;
            boolean isSel = (i + 1) == selectedDay;
            if (isToday || isSel) {
                paint.setColor(C_BRAND_SOFT);
                RectF bg = new RectF(gutter + i * colW + 2 * d, 6 * d,
                        gutter + (i + 1) * colW - 2 * d, headerH - 6 * d);
                c.drawRoundRect(bg, 11 * d, 11 * d, paint);
            }
            text.setColor((isToday || isSel) ? C_BRAND : C_TITLE);
            text.setTextSize(11.5f * d);
            text.setFakeBoldText(isToday || isSel);
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText(DAY_NAMES[i], cx, 25 * d, text);

            text.setColor((isToday || isSel) ? C_BRAND : C_HINT);
            text.setTextSize(9f * d);
            text.setFakeBoldText(false);
            c.drawText(Timetable.dateOf(week, i + 1), cx, 38 * d, text);

            if (isSel) {
                // 选中态用一条短横线，和「今天」的小圆点区分开，两个同时出现也不打架
                paint.setColor(C_BRAND);
                RectF line = new RectF(cx - 9 * d, headerH - 5 * d, cx + 9 * d, headerH - 2.5f * d);
                c.drawRoundRect(line, 1.5f * d, 1.5f * d, paint);
            } else if (isToday) {
                paint.setColor(C_BRAND);
                c.drawCircle(cx, headerH - 3.5f * d, 2f * d, paint);
            }
        }

        // 节次
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(C_HINT);
        text.setTextSize(9.5f * d);
        for (int s = 0; s < SECTIONS; s++) {
            float cy = gridTop + s * rowH + rowH / 2f + 3.5f * d;
            c.drawText(String.valueOf(s + 1), gutter / 2f, cy, text);
        }

        // 网格：只画横线，竖线更淡，视觉更干净
        for (int s = 0; s <= SECTIONS; s++) {
            float y = gridTop + s * rowH;
            c.drawLine(gutter, y, w, y, gridLine);
        }
        gridLine.setAlpha(140);
        for (int i = 0; i <= 7; i++) {
            float x = gutter + i * colW;
            c.drawLine(x, gridTop, x, gridBottom, gridLine);
        }
        gridLine.setAlpha(255);

        // 课程块
        hitRects.clear();
        hitCourses.clear();
        for (int day = 1; day <= 7; day++) {
            List<Course> dayCourses = new ArrayList<>();
            for (Course cc : courses) {
                if (cc.day == day) {
                    dayCourses.add(cc);
                }
            }
            if (dayCourses.isEmpty()) {
                continue;
            }
            dayCourses.sort((a, b) -> Integer.compare(a.start, b.start));

            int n = dayCourses.size();
            int[] lane = new int[n];
            List<Integer> laneEnds = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Course cc = dayCourses.get(i);
                int assigned = -1;
                for (int l = 0; l < laneEnds.size(); l++) {
                    if (laneEnds.get(l) < cc.start) {
                        assigned = l;
                        break;
                    }
                }
                if (assigned < 0) {
                    laneEnds.add(cc.end);
                    assigned = laneEnds.size() - 1;
                } else {
                    laneEnds.set(assigned, cc.end);
                }
                lane[i] = assigned;
            }
            int laneCount = Math.max(1, laneEnds.size());

            for (int i = 0; i < n; i++) {
                Course cc = dayCourses.get(i);
                float laneW = colW / laneCount;
                float left = gutter + (day - 1) * colW + lane[i] * laneW + 2f * d;
                float right = left + laneW - 4f * d;
                float top = gridTop + (cc.start - 1) * rowH + 3 * d;
                float bottom = gridTop + cc.end * rowH - 3 * d;
                if (bottom - top < rowH * 0.5f) {
                    bottom = top + rowH * 0.5f;
                }
                RectF r = new RectF(left, top, right, bottom);

                int idx = Math.abs(cc.color) % FILL.length;
                paint.setColor(FILL[idx]);
                c.drawRoundRect(r, 10 * d, 10 * d, paint);

                // 左侧竖色条，比整块高饱和更耐看
                paint.setColor(BAR[idx]);
                RectF barRect = new RectF(left, top + 6 * d, left + 3 * d, bottom - 6 * d);
                c.drawRoundRect(barRect, 1.5f * d, 1.5f * d, paint);

                float textLeft = left + 8 * d;
                float avail = right - textLeft - 3 * d;
                text.setTextAlign(Paint.Align.LEFT);
                text.setColor(C_TITLE);
                text.setFakeBoldText(true);
                text.setTextSize(10.8f * d);
                float ty = top + 15 * d;
                List<String> lines = wrap(cc.name, text, avail, 2);
                for (String line : lines) {
                    c.drawText(line, textLeft, ty, text);
                    ty += 12.5f * d;
                }

                if (!cc.room.isEmpty() && ty < bottom - 3 * d) {
                    text.setFakeBoldText(false);
                    text.setTextSize(9.2f * d);
                    text.setColor(C_SUB);
                    c.drawText(ellipsize(cc.room, text, avail), textLeft, ty, text);
                    ty += 11 * d;
                }

                // 任课教师：排在教室下面，字号再小一点、颜色更淡，做到「看得到但不抢眼」。
                // 块太矮（单节课）时 ty 已经越界，自然跳过，不会压到边框。
                if (!cc.teacher.isEmpty() && ty < bottom - 3 * d) {
                    text.setFakeBoldText(false);
                    text.setTextSize(9.2f * d);
                    text.setColor(C_HINT);
                    c.drawText(ellipsize(cc.teacher, text, avail), textLeft, ty, text);
                    ty += 11 * d;
                }

                // 手动补的课加一个小标记，跟教务同步的区分开
                if (cc.isLocalOnly() && bottom - ty > 9 * d) {
                    text.setTextSize(8.5f * d);
                    text.setColor(C_HINT);
                    c.drawText(Course.SRC_OCR.equals(cc.source) ? "识别" : "补录",
                            textLeft, ty, text);
                }

                hitRects.add(r);
                hitCourses.add(cc);
            }
        }
    }

    private List<String> wrap(String s, Paint p, float maxWidth, int maxLines) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) {
            return out;
        }
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (p.measureText(line.toString() + ch) > maxWidth && line.length() > 0) {
                out.add(line.toString());
                line.setLength(0);
                if (out.size() == maxLines) {
                    return out;
                }
            }
            line.append(ch);
        }
        if (line.length() > 0 && out.size() < maxLines) {
            out.add(line.toString());
        }
        return out;
    }

    private String ellipsize(String s, Paint p, float maxWidth) {
        if (p.measureText(s) <= maxWidth) {
            return s;
        }
        String dots = "…";
        int len = s.length();
        while (len > 0 && p.measureText(s.substring(0, len) + dots) > maxWidth) {
            len--;
        }
        return s.substring(0, Math.max(0, len)) + dots;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                float d = getResources().getDisplayMetrics().density;
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;
                float absDx = Math.abs(dx);
                float absDy = Math.abs(dy);
                // 横向滑动切周：向左滑看下一周，向右滑看上一周。
                // 阈值取 56dp，正好避开「想点课程却手抖」的那一点点位移。
                if (weekSwipe != null && absDx > 56 * d && absDx > absDy * 1.6f) {
                    weekSwipe.onSwipe(dx < 0 ? 1 : -1);
                    return true;
                }
                if (absDx < 12 && absDy < 12) {
                    // 表头是「日期按钮」：点它看这一天的完整课表
                    if (dayTap != null && e.getY() < headerH && e.getX() > gutter) {
                        float colW = (getWidth() - gutter) / 7f;
                        int day = (int) ((e.getX() - gutter) / colW) + 1;
                        dayTap.onDayTap(Math.max(1, Math.min(7, day)));
                        return true;
                    }
                    for (int i = hitRects.size() - 1; i >= 0; i--) {
                        if (hitRects.get(i).contains(e.getX(), e.getY())) {
                            if (listener != null) {
                                listener.onTap(hitCourses.get(i));
                            }
                            return true;
                        }
                    }
                }
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}
