package cn.jxut.jiangxiaoke;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 长期登录用的本机凭据。
 *
 * 会话是会过期的：门户下发的 sid 属于滑动过期，超过一段时间没有任何请求，
 * 服务端就把会话丢掉，用户看到的就是「一段时间没用又要重新登录」。
 * 只靠 Cookie 撑不住，所以把学号密码留一份在本机，会话过期时自动换一个新的。
 *
 * 存的不是明文：用 AndroidKeyStore 里的 AES-256 密钥做 GCM 加密，
 * 密钥由系统密钥库托管、不可导出，root 之后也只能在**这台**设备上解，
 * 拿到别的机器就是一段随机字节。仍然建议用户在应用内随时关掉这项功能。
 */
public final class Credential {

    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "jxk_credential";
    private static final String KEY_SID = "cred_sid";
    private static final String KEY_PWD = "cred_pwd";
    private static final String KEY_ON = "keep_login";
    private static final String KEY_FAILS = "cred_fails";

    /**
     * 连续失败几次就不再自动尝试。
     *
     * 这条必须有：如果用户改了密码而本机还存着旧的，自动重登会一直失败，
     * 学校认证中心连错若干次会锁账号——那才是真正的灾难。
     */
    public static final int MAX_FAILS = 3;

    private Credential() {
    }

    /** 默认开启：用户要的就是「不用反复登录」。可在「我的」里关掉。 */
    public static boolean enabled() {
        return Store.getBool(KEY_ON, true);
    }

    public static void setEnabled(boolean on) {
        Store.putBool(KEY_ON, on);
        if (!on) {
            clear();
        }
    }

    /** 有可用的凭据（开关开着且确实存了密码） */
    public static boolean has() {
        return enabled() && !Store.get(KEY_PWD, "").isEmpty();
    }

    /** @return 是否真的存下了。加密不可用时会返回 false，调用方据此告知用户 */
    public static boolean save(String sid, String password) {
        if (sid == null || sid.isEmpty() || password == null || password.isEmpty()) {
            return false;
        }
        String s = encrypt(sid);
        String p = encrypt(password);
        if (s.isEmpty() || p.isEmpty()) {
            // 系统密钥库不可用（极少见）：宁可不记，也不退化成明文落盘
            return false;
        }
        Store.put(KEY_SID, s);
        Store.put(KEY_PWD, p);
        Store.putInt(KEY_FAILS, 0);
        return true;
    }

    public static String sid() {
        return decrypt(Store.get(KEY_SID, ""));
    }

    public static String password() {
        return decrypt(Store.get(KEY_PWD, ""));
    }

    public static void clear() {
        Store.remove(KEY_SID, KEY_PWD);
        Store.putInt(KEY_FAILS, 0);
    }

    public static int failCount() {
        return Store.getInt(KEY_FAILS, 0);
    }

    public static void noteFailure() {
        Store.putInt(KEY_FAILS, failCount() + 1);
    }

    public static void resetFailures() {
        Store.putInt(KEY_FAILS, 0);
    }

    /** 还能不能自动重登：有凭据，且没被「连续失败」这条保险丝掐掉 */
    public static boolean autoLoginAllowed() {
        return has() && failCount() < MAX_FAILS;
    }

    // ================= 加解密 =================

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance(STORE);
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            return (SecretKey) ks.getKey(ALIAS, null);
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    /** 密文布局：12 字节 IV + GCM 密文（含 tag），整体 Base64 */
    private static String encrypt(String plain) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            // 加密不可用时宁可不存，也不要把明文落盘
            return "";
        }
    }

    private static String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        try {
            byte[] all = Base64.decode(stored, Base64.NO_WRAP);
            if (all.length < 13) {
                return "";
            }
            byte[] iv = new byte[12];
            byte[] ct = new byte[all.length - 12];
            System.arraycopy(all, 0, iv, 0, 12);
            System.arraycopy(all, 12, ct, 0, ct.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** 仅用于测试与诊断：把随机 IV 填满，避免某些实现给出全零 IV */
    static byte[] randomIv() {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        return iv;
    }
}
