package cn.jxut.jiangxiaoke;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;

/**
 * 液态玻璃透镜板（Android 13 / API 33+，AGSL 单 pass RenderEffect）。
 *
 * 真·背景采样：onDraw 里把压在玻璃下面的页面内容（RenderNode 显示列表）画进本视图的
 * 绘制层，系统把这个绘制层作为 AGSL 的 {@code content} 采样输入 → 不存在位图回读：
 *   1. 内层 RenderEffect 高斯模糊（磨砂）；
 *   2. 外层 RuntimeShader 按圆角矩形 SDF 算边缘法线与斜面厚度剖面，沿法线向内做
 *      引力透镜式折射（边缘把内侧背景压缩成镜像），RGB 三通道折射量错开产生棱镜色散，
 *      再加饱和度提升、玻璃染色、迎光/背光两瓣菲涅尔亮边与迎光内侧辉光、底部厚度内阴影。
 *
 * 光学模型参考开源项目 QWEA0/Liquid-Glass-Android（MIT，Copyright (c) 2025-2026 pandadog）
 * 与 Kyant0/AndroidLiquidGlass（Apache-2.0）的 SDF 折射 / 色散 / 光照思路；
 * 着色器与采样绘制为本项目按 Android View 体系自行实现，未引入其源码或二进制依赖。
 *
 * API < 33 或着色器构建失败时 enable() 返回 false / 自动退回 XML 里的静态玻璃底与胶囊底色。
 */
public class NavGlassBackdropView extends View {

    private static final String TAG = "JXK-GLASS";

    private static final String LENS_AGSL =
            "uniform shader content;\n" +
            "uniform float2 viewSize;\n" +
            "uniform float radius;\n" +
            "uniform float bevel;\n" +
            "uniform float refractPx;\n" +
            "uniform float dispersion;\n" +
            "uniform float2 lightDir;\n" +
            "uniform float specStrength;\n" +
            "uniform float4 tintColor;\n" +
            "uniform float satFactor;\n" +
            "uniform float sheen;\n" +
            "float sdRoundBox(float2 p, float2 b, float r) {\n" +
            "    float2 q = abs(p) - b + r;\n" +
            "    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;\n" +
            "}\n" +
            "half4 main(float2 coord) {\n" +
            "    float2 sz = viewSize;\n" +
            "    if (coord.x < 0.0 || coord.y < 0.0 || coord.x >= sz.x || coord.y >= sz.y) {\n" +
            "        return half4(0.0);\n" +
            "    }\n" +
            "    float2 halfSz = sz * 0.5;\n" +
            "    float2 p = coord - halfSz;\n" +
            "    float d = sdRoundBox(p, halfSz, radius);\n" +
            "    float cov = clamp(0.5 - d / 1.5, 0.0, 1.0);\n" +
            "    if (cov <= 0.004) {\n" +
            "        return half4(0.0);\n" +
            "    }\n" +
            "    float2 n = float2(\n" +
            "        sdRoundBox(p + float2(1.0, 0.0), halfSz, radius) - sdRoundBox(p - float2(1.0, 0.0), halfSz, radius),\n" +
            "        sdRoundBox(p + float2(0.0, 1.0), halfSz, radius) - sdRoundBox(p - float2(0.0, 1.0), halfSz, radius)\n" +
            "    );\n" +
            "    float nl = length(n);\n" +
            "    if (nl > 0.0001) { n = n / nl; } else { n = float2(0.0, -1.0); }\n" +
            "    float t = clamp(-d / max(bevel, 1.0), 0.0, 1.0);\n" +
            "    float gB = 0.04;\n" +
            "    float slope = (pow(1.0 + 4.0 * t, -2.0) - gB) / (1.0 - gB);\n" +
            "    float2 offset = n * (slope * refractPx);\n" +
            "    float2 hi = sz - float2(1.0);\n" +
            "    float2 cR = clamp(coord - offset * (1.0 - dispersion * slope), float2(1.0), hi);\n" +
            "    float2 cG = clamp(coord - offset, float2(1.0), hi);\n" +
            "    float2 cB = clamp(coord - offset * (1.0 + dispersion * slope), float2(1.0), hi);\n" +
            "    float3 col = float3(content.eval(cR).r, content.eval(cG).g, content.eval(cB).b);\n" +
            "    float lum = dot(col, float3(0.2126, 0.7152, 0.0722));\n" +
            "    float satMax = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));\n" +
            "    float room = 1.0 - smoothstep(0.2, 0.85, satMax);\n" +
            "    float hl = 1.0 - smoothstep(0.75, 0.98, lum);\n" +
            "    float amount = 1.0 + (satFactor - 1.0) * mix(0.3, 1.0, room * hl);\n" +
            "    col = clamp(mix(float3(lum), col, amount), float3(0.0), float3(1.0));\n" +
            "    col = mix(col, tintColor.rgb, tintColor.a);\n" +
            "    float2 q = coord / sz;\n" +
            "    float diag = clamp(1.0 - (q.x * 0.55 + q.y * 0.95), 0.0, 1.0);\n" +
            "    col += float3(sheen * diag * diag * cov);\n" +
            "    float facing = dot(n, -lightDir);\n" +
            "    float lobeF = pow(max(facing, 0.0), 3.2);\n" +
            "    float lobeB = pow(max(-facing, 0.0), 3.2);\n" +
            "    float hair = clamp(1.0 - abs(d + 1.5) / 2.0, 0.0, 1.0) * cov;\n" +
            "    float bandW = clamp(bevel * 0.4, 4.0, 22.0);\n" +
            "    float glowIn = clamp((-d - 1.0) / 3.0, 0.0, 1.0);\n" +
            "    float glow = glowIn * pow(clamp(1.0 - (-d - 3.5) / bandW, 0.0, 1.0), 1.5) * cov;\n" +
            "    float spec = (hair * 0.8 * (lobeF + 0.45 * lobeB) + glow * 0.32 * lobeF) * specStrength;\n" +
            "    col += float3(spec);\n" +
            "    float lower = max(n.y, 0.0);\n" +
            "    float shade = lower * pow(clamp(1.0 - t, 0.0, 1.0), 2.0);\n" +
            "    col *= 1.0 - 0.12 * shade;\n" +
            "    col = clamp(col, float3(0.0), float3(1.0));\n" +
            "    return half4(half3(col * cov), half(cov));\n" +
            "}\n";

    private float blurDp = 4.2f;
    private float bevelDp = 14f;
    private float refractDp = 6.5f;
    private float dispersion = 0.42f;
    private float specStrength = 0.95f;
    private float saturation = 1.38f;
    private float sheen = 0f;
    private int tintColor = 0x3DFFFFFF;

    private View source;
    private View root;
    private boolean wanted;
    private boolean active;
    private RuntimeShader shader;
    private int fallbackBgRes;

    private final int[] selfLoc = new int[2];
    private final int[] rootLoc = new int[2];
    private final int[] srcLoc = new int[2];

    public NavGlassBackdropView(Context context) {
        super(context);
    }

    public NavGlassBackdropView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public NavGlassBackdropView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    /** 透镜光学参数（dp 与 0~1 强度、ARGB 染色）；需在 enable 前调用 */
    public void configure(float blurDp, float bevelDp, float refractDp, float dispersion,
                          float specStrength, float saturation, int tintColor) {
        this.blurDp = blurDp;
        this.bevelDp = bevelDp;
        this.refractDp = refractDp;
        this.dispersion = dispersion;
        this.specStrength = specStrength;
        this.saturation = saturation;
        this.tintColor = tintColor;
    }

    /** 玻璃体内部的斜向镜面辉光强度（0 关闭；选中胶囊用，让玻璃泡自身带光泽，而不是只靠边缘反光） */
    public void setSheen(float sheen) {
        this.sheen = sheen;
    }

    /**
     * 开启真背景采样。rootView 用来补画页面底色（根容器背景），sourceView 是压在玻璃下面的
     * 内容视图（与本视图同级、排在前面绘制）。fallbackBgRes 非 0 时，效果构建失败会恢复它。
     */
    public boolean enable(View rootView, View sourceView, int fallbackBackgroundRes) {
        fallbackBgRes = fallbackBackgroundRes;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || rootView == null || sourceView == null) {
            return false;
        }
        try {
            if (shader == null) {
                shader = new RuntimeShader(LENS_AGSL);
            }
        } catch (Throwable t) {
            Log.w(TAG, "RuntimeShader compile failed: " + t);
            shader = null;
            return false;
        }
        root = rootView;
        source = sourceView;
        wanted = true;
        // 玻璃自己画底色与透镜，先撤掉 XML 里的静态备用底
        setBackground(null);
        active = false;
        if (getWidth() > 0 && getHeight() > 0) {
            buildEffect();
        }
        invalidate();
        return true;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (wanted) {
            buildEffect();
        }
    }

    private void buildEffect() {
        if (!wanted || shader == null) {
            return;
        }
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        try {
            float radius = h * 0.5f;
            float lx = 0.28f;
            float ly = 0.96f;
            float ll = (float) Math.sqrt(lx * lx + ly * ly);
            lx /= ll;
            ly /= ll;
            shader.setFloatUniform("viewSize", (float) w, (float) h);
            shader.setFloatUniform("radius", radius);
            shader.setFloatUniform("bevel", dp(bevelDp));
            shader.setFloatUniform("refractPx", dp(refractDp));
            shader.setFloatUniform("dispersion", dispersion);
            shader.setFloatUniform("lightDir", lx, ly);
            shader.setFloatUniform("specStrength", specStrength);
            shader.setFloatUniform("satFactor", saturation);
            shader.setFloatUniform("sheen", sheen);
            shader.setFloatUniform("tintColor",
                    Color.red(tintColor) / 255f, Color.green(tintColor) / 255f,
                    Color.blue(tintColor) / 255f, Color.alpha(tintColor) / 255f);
            RenderEffect lens = RenderEffect.createRuntimeShaderEffect(shader, "content");
            float blur = dp(blurDp);
            RenderEffect blurFx = RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP);
            setRenderEffect(RenderEffect.createChainEffect(lens, blurFx));
            active = true;
        } catch (Throwable t) {
            Log.w(TAG, "build glass effect failed: " + t);
            setRenderEffect(null);
            active = false;
            if (fallbackBgRes != 0) {
                setBackgroundResource(fallbackBgRes);
            }
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!active || source == null) {
            return;
        }
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        canvas.save();
        canvas.clipRect(0, 0, w, h);
        getLocationInWindow(selfLoc);
        // 页面底色（根容器背景）先补画，再画整棵内容树的显示列表
        if (root != null) {
            Drawable bg = root.getBackground();
            if (bg != null) {
                root.getLocationInWindow(rootLoc);
                canvas.save();
                canvas.translate(rootLoc[0] - selfLoc[0], rootLoc[1] - selfLoc[1]);
                bg.draw(canvas);
                canvas.restore();
            }
        }
        source.getLocationInWindow(srcLoc);
        canvas.save();
        canvas.translate(srcLoc[0] - selfLoc[0], srcLoc[1] - selfLoc[1]);
        // 公开的 View.draw 实时重放内容树（不碰内容自己的 RenderNode，避免录制重入）；
        // 它不带自身滚动偏移，这里补上，滚动容器才能对上位置
        canvas.translate(-source.getScrollX(), -source.getScrollY());
        source.draw(canvas);
        canvas.restore();
        canvas.restore();
    }
}
