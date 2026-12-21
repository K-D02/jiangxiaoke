package cn.jxut.jiangxiaoke.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import cn.jxut.jiangxiaoke.Code128;

/**
 * Code128 条码视图：把身份码画成驿站扫描枪能读的一维码。
 * 白底黑条、按可用宽度自适应模块宽度，下面带可读原文。
 */
public class Code128View extends View {

    private String code = "";
    private String bits = "";

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public Code128View(Context context) {
        this(context, null);
    }

    public Code128View(Context context, AttributeSet attrs) {
        super(context, attrs);
        barPaint.setColor(Color.BLACK);
        barPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(0xFF1A202C);
        textPaint.setTextAlign(Paint.Align.CENTER);
        bgPaint.setColor(Color.WHITE);
        setBackgroundColor(Color.WHITE);
    }

    public void setCode(String value) {
        this.code = value == null ? "" : value.trim();
        this.bits = Code128.bits(this.code);
        invalidate();
    }

    public String getCode() {
        return code;
    }

    /** 该码值能否画成条码（含中文等多字节字符时不能） */
    public boolean drawable() {
        return bits != null && !bits.isEmpty();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveSize(dp(280), widthMeasureSpec);
        int h = resolveSize(dp(120), heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        canvas.drawRect(0, 0, w, h, bgPaint);

        int padX = dp(12);
        int padTop = dp(12);
        int textH = dp(26);
        int barTop = padTop;
        int barBottom = h - textH;

        if (bits.isEmpty() || barBottom <= barTop) {
            textPaint.setTextSize(dp(14));
            canvas.drawText(drawable() ? "" : "该码值含有条码不支持的字符", w / 2f, h / 2f, textPaint);
            return;
        }

        int modules = bits.length();
        float moduleW = (w - padX * 2f) / modules;
        if (moduleW < 1f) {
            moduleW = 1f;
        }
        float totalW = moduleW * modules;
        float left = (w - totalW) / 2f;

        int i = 0;
        while (i < modules) {
            if (bits.charAt(i) != '1') {
                i++;
                continue;
            }
            int start = i;
            while (i < modules && bits.charAt(i) == '1') {
                i++;
            }
            rect.set(left + start * moduleW, barTop,
                    left + i * moduleW, barBottom);
            canvas.drawRect(rect, barPaint);
        }

        textPaint.setTextSize(dp(15));
        textPaint.setFakeBoldText(true);
        canvas.drawText(code, w / 2f, h - dp(6), textPaint);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
