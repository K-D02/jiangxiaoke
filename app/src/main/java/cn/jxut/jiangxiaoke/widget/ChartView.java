package cn.jxut.jiangxiaoke.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import cn.jxut.jiangxiaoke.Power;
import cn.jxut.jiangxiaoke.R;
import cn.jxut.jiangxiaoke.ThemeKit;

/** 电费余额趋势折线图 */
public class ChartView extends View {

    private final List<Power.Rec> data = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ChartView(Context context) {
        this(context, null);
    }

    // 随主题解析的配色：深色主题下折线、数值和网格线都保持清晰
    private final int cBrand;
    private final int cLabel;
    private final int cCard;
    private final int cGrid;

    public ChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        cBrand = ThemeKit.color(context, R.color.brand);
        cLabel = ThemeKit.color(context, R.color.text_secondary);
        cCard = ThemeKit.color(context, R.color.card);
        cGrid = ThemeKit.color(context, R.color.line);
        text.setTextSize(9.5f * getResources().getDisplayMetrics().density);
        text.setColor(ThemeKit.color(context, R.color.text_hint));
    }

    public void setData(List<Power.Rec> recs) {
        data.clear();
        if (recs != null) {
            long cut = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
            for (Power.Rec r : recs) {
                if (r.t >= cut || recs.size() <= 2) {
                    data.add(r);
                }
            }
            if (data.size() > 40) {
                List<Power.Rec> trimmed = new ArrayList<>();
                int step = data.size() / 40;
                for (int i = 0; i < data.size(); i += step) {
                    trimmed.add(data.get(i));
                }
                data.clear();
                data.addAll(trimmed);
            }
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float d = getResources().getDisplayMetrics().density;
        float w = getWidth();
        float h = getHeight();
        float padL = 8 * d;
        float padR = 8 * d;
        float padT = 16 * d;
        float padB = 20 * d;
        float plotW = w - padL - padR;
        float plotH = h - padT - padB;

        if (data.size() < 2) {
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText("至少记录两次余额后显示趋势", w / 2f, h / 2f, text);
            return;
        }

        double max = data.get(0).v;
        double min = data.get(0).v;
        for (Power.Rec r : data) {
            max = Math.max(max, r.v);
            min = Math.min(min, r.v);
        }
        if (max - min < 0.5) {
            max += 0.5;
            min = Math.max(0, min - 0.5);
        }
        long tMin = data.get(0).t;
        long tMax = data.get(data.size() - 1).t;
        long span = Math.max(1, tMax - tMin);

        // 参考线
        paint.setColor((cGrid & 0x00FFFFFF) | 0x66000000);
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        for (int i = 0; i <= 2; i++) {
            float y = padT + plotH * i / 2f;
            c.drawLine(padL, y, w - padR, y, paint);
        }

        Path line = new Path();
        Path area = new Path();
        float firstX = 0;
        float firstY = 0;
        for (int i = 0; i < data.size(); i++) {
            Power.Rec r = data.get(i);
            float x = padL + plotW * (r.t - tMin) / (float) span;
            float y = padT + plotH * (1f - (float) ((r.v - min) / (max - min)));
            if (i == 0) {
                line.moveTo(x, y);
                firstX = x;
                firstY = y;
                area.moveTo(x, padT + plotH);
                area.lineTo(x, y);
            } else {
                line.lineTo(x, y);
                area.lineTo(x, y);
            }
        }
        float lastX = padL + plotW;
        area.lineTo(lastX, padT + plotH);
        area.close();

        paint.setShader(new LinearGradient(0, padT, 0, padT + plotH,
                (cBrand & 0x00FFFFFF) | 0x33000000, cBrand & 0x00FFFFFF, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        c.drawPath(area, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(cBrand);
        paint.setStrokeWidth(2 * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(line, paint);
        paint.setStyle(Paint.Style.FILL);

        // 最后一个点
        Power.Rec last = data.get(data.size() - 1);
        float ly = padT + plotH * (1f - (float) ((last.v - min) / (max - min)));
        paint.setColor(cCard);
        c.drawCircle(lastX, ly, 4 * d, paint);
        paint.setColor(cBrand);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * d);
        c.drawCircle(lastX, ly, 4 * d, paint);
        paint.setStyle(Paint.Style.FILL);

        // 标签
        SimpleDateFormat f = new SimpleDateFormat("MM/dd", Locale.CHINA);
        text.setTextAlign(Paint.Align.LEFT);
        c.drawText(f.format(new Date(tMin)), padL, h - 4 * d, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(f.format(new Date(tMax)), w - padR, h - 4 * d, text);

        text.setTextAlign(Paint.Align.RIGHT);
        paint.setColor(cLabel);
        paint.setTextSize(10 * d);
        paint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(String.format(Locale.CHINA, "%.2f", last.v) + " 元", w - padR, ly - 7 * d, paint);
    }
}
