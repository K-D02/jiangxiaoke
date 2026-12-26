package cn.jxut.jiangxiaoke;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 静默重登。
 *
 * 为什么需要它：门户的会话是滑动过期的，一段时间不用就失效。只靠 Cookie
 * 只能把「多久不用要重新登录」往后拖，不能根治。这里在会话确认失效时，
 * 用本机加密保存的学号密码自动换一个新会话——用户那边看到的是「还是登录状态」。
 *
 * 三道刹车，宁可让用户输一次密码，也不能把账号试锁：
 *   1. 只在 Credential 允许时执行（有凭据 + 没到连续失败上限）
 *   2. 每轮最多试 2 个验证码候选，最多 3 轮，每次换一张新验证码
 *   3. 一旦服务端说密码错，立刻停手并清掉本地凭据——那说明密码改了，继续试只会锁号
 */
public final class AutoLogin {

    private static final String TAG = "JXK-AUTO";
    /** 换几张验证码试；每张最多 2~3 个候选 */
    private static final int ROUNDS = 3;

    private static volatile boolean running = false;

    public interface Cb {
        void onDone(boolean ok, String message);
    }

    private AutoLogin() {
    }

    public static boolean allowed() {
        // 学校新规：密码登录要微信扫码+人脸实名。撞过一次就不再自动试，
        // 否则每个保活周期都白跑一轮验证码 OCR
        return Credential.autoLoginAllowed() && !Session.autoLoginNeedsFace();
    }

    /** 后台线程执行，回调也在后台线程 —— 调用方自己切 UI */
    public static void runAsync(Cb cb) {
        synchronized (AutoLogin.class) {
            if (running) {
                if (cb != null) {
                    cb.onDone(false, "正在自动登录");
                }
                return;
            }
            if (!allowed()) {
                if (cb != null) {
                    cb.onDone(false, "本机没有可用的登录凭据");
                }
                return;
            }
            if (!Network.online()) {
                // 没网就去试验证码，只会把「连续失败」的次数白白用掉
                if (cb != null) {
                    cb.onDone(false, "网络未连接");
                }
                return;
            }
            running = true;
        }
        new Thread(() -> {
            boolean ok = false;
            String msg = "自动登录失败";
            TextRecognizer rec = null;
            try {
                rec = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                String sid = Credential.sid();
                String pwd = Credential.password();
                if (sid.isEmpty() || pwd.isEmpty()) {
                    msg = "本机凭据已失效，请手动登录一次";
                    Credential.clear();
                } else {
                    String[] r = attempt(rec, sid, pwd);
                    ok = "ok".equals(r[0]);
                    msg = r[1];
                }
            } catch (Exception e) {
                msg = "自动登录异常：" + e.getClass().getSimpleName();
                Log.w(TAG, "auto login failed: " + e);
            } finally {
                if (rec != null) {
                    try {
                        rec.close();
                    } catch (Exception ignored) {
                    }
                }
                running = false;
            }
            if (ok) {
                Credential.resetFailures();
            } else if (!isTransient(msg)) {
                // 只有「认认真真试过但没成功」才累计，网络抖动不算，
                // 否则用户在地铁里开几次应用，保险丝就被烧断了
                Credential.noteFailure();
            }
            Log.i(TAG, "auto login ok=" + ok + " msg=" + msg);
            if (cb != null) {
                cb.onDone(ok, msg);
            }
        }, "auto-login").start();
    }

    /** 临时性失败：网络问题、服务端抽风。这类不该计入「连续失败」的保险丝 */
    static boolean isTransient(String msg) {
        if (msg == null) {
            return true;
        }
        return msg.contains("网络") || msg.contains("异常") || msg.contains("超时")
                || msg.contains("取不到验证码") || msg.contains("识别不出来")
                || msg.contains("人脸") || msg.contains("实名");
    }

    /** @return { "ok" | "fail" | "fatal", 说明 } */
    private static String[] attempt(TextRecognizer rec, String sid, String pwd) {
        String last = "";
        for (int round = 0; round < ROUNDS; round++) {
            try {
                // 每次重试都要重走一遍授权登记：验证码与 auth_code 都绑在会话上
                Jxut.prepare();
                byte[] img = Jxut.captcha();
                if (img == null || img.length == 0) {
                    last = "取不到验证码";
                    continue;
                }
                String raw = readCaptcha(rec, img);
                Log.i(TAG, "captcha round " + round + " raw=" + raw);
                if (!CaptchaText.usable(raw)) {
                    last = "验证码识别不出来";
                    continue;
                }
                List<String> codes = CaptchaText.variants(raw);
                for (String code : codes) {
                    Jxut.Result r = Jxut.login(sid, pwd, code);
                    if (r.needsFace) {
                        // 学校要求微信扫码+人脸实名：机器过不去，直接停手让人来扫码
                        Session.markAutoLoginNeedsFace();
                        return new String[]{"fail", "学校已启用微信扫码+人脸实名验证，无法自动登录，请用「微信扫码」登录"};
                    }
                    if (r.ok) {
                        Jxut.Probe p = Jxut.probe();
                        if (!p.ok) {
                            Jxut.prepare();
                            p = Jxut.probe();
                        }
                        if (p.ok) {
                            Session.clearAutoLoginNeedsFace();
                            Jxut.saveSession(p.sid.isEmpty() ? sid : p.sid, p.name);
                            return new String[]{"ok", "登录已自动续期"};
                        }
                        // 表单被收下却没给会话：多半就是被新的扫码+人脸页拦住了
                        Session.markAutoLoginNeedsFace();
                        return new String[]{"fail", "登录提交后会话没建立：学校可能要求微信扫码+人脸实名验证，请用「微信扫码」登录"};
                    }
                    last = r.message == null ? "" : r.message;
                    // 密码错了就是密码改了，再试只会把账号试锁
                    if (last.contains("密码") && !last.contains("验证码")) {
                        Credential.clear();
                        return new String[]{"fatal", last + "（已停止自动登录，请手动登录一次）"};
                    }
                }
            } catch (IOException e) {
                last = "网络异常";
            }
        }
        return new String[]{"fail", last.isEmpty() ? "自动登录失败" : last};
    }

    /**
     * 读验证码。
     *
     * 学校的验证码是彩色字符压在白底上：先用「是否有一个通道明显偏暗」做二值化，
     * 把彩色笔画压成纯黑、背景压成纯白，再放大到 ML Kit 舒服的字号、补一圈白边。
     * 直接喂原图（通常只有 60×20 像素）识别率极低。
     */
    static String readCaptcha(TextRecognizer rec, byte[] jpeg) {
        Bitmap src = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (src == null) {
            return "";
        }
        Bitmap big = prepareForOcr(src);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<String> out = new AtomicReference<>("");
        try {
            rec.process(InputImage.fromBitmap(big, 0))
                    .addOnSuccessListener(text -> {
                        out.set(text == null ? "" : text.getText());
                        latch.countDown();
                    })
                    .addOnFailureListener(e -> latch.countDown());
            latch.await(12, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "ocr failed: " + e);
        }
        if (big != src) {
            big.recycle();
        }
        src.recycle();
        return out.get();
    }

    /** 二值化 + 放大 + 补白边，返回新图（调用方负责回收） */
    static Bitmap prepareForOcr(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= 0) {
            return src;
        }
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int[] bw = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int r = (c >> 16) & 0xff;
            int g = (c >> 8) & 0xff;
            int b = c & 0xff;
            int min = Math.min(r, Math.min(g, b));
            // 白底三个通道都接近 255；彩色笔画总有一个通道被压得很低
            bw[i] = min < 190 ? 0xFF101010 : 0xFFFFFFFF;
        }
        Bitmap mono = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        mono.setPixels(bw, 0, w, 0, 0, w, h);

        // ML Kit 对文字高度有下限要求，原图往往只有 20px 高
        int scale = Math.max(1, Math.min(8, (int) Math.ceil(90f / Math.max(1, h))));
        int ow = w * scale;
        int oh = h * scale;
        Bitmap scaled = Bitmap.createScaledBitmap(mono, ow, oh, true);
        if (scaled != mono) {
            mono.recycle();
        }
        // 贴边太紧会漏字，四周补 12px 白边。
        // 这里直接按像素拼，不走 Canvas：Canvas 的合成在不同图形后端上行为不一致，
        // 而这步拿不到白边就等于白做。
        int pad = 12;
        int pw = ow + pad * 2;
        int ph = oh + pad * 2;
        int[] padPx = new int[pw * ph];
        java.util.Arrays.fill(padPx, 0xFFFFFFFF);
        int[] scPx = new int[ow * oh];
        scaled.getPixels(scPx, 0, ow, 0, 0, ow, oh);
        for (int y = 0; y < oh; y++) {
            System.arraycopy(scPx, y * ow, padPx, (y + pad) * pw + pad, ow);
        }
        Bitmap padded = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
        padded.setPixels(padPx, 0, pw, 0, 0, pw, ph);
        scaled.recycle();
        return padded;
    }
}
