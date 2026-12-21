package cn.jxut.jiangxiaoke;

import android.util.Base64;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 最小 WebSocket 客户端（RFC 6455，仅文本帧）。
 *
 * 为什么自己写：扫码登录的状态是服务端通过 wss 推送的，
 * 而项目一直只依赖 HttpURLConnection；为了这一个连接引入 okhttp + kotlin stdlib
 * 要多背两兆多的包体，不划算。这里只实现登录流程真正用到的那部分：
 *   TLS 握手 → HTTP Upgrade → 文本帧收发 → ping/pong → close。
 */
public final class Wss {

    public interface Listener {
        void onText(String text);

        void onClosed(String reason);
    }

    private static final String TAG = "JXK-WSS";
    private static final SecureRandom RND = new SecureRandom();
    private static final java.util.concurrent.ExecutorService CLOSER =
            java.util.concurrent.Executors.newCachedThreadPool();

    private final SSLSocket socket;
    private final OutputStream out;
    private final InputStream in;
    private final Listener listener;
    private volatile boolean closed = false;
    private Thread reader;

    private Wss(SSLSocket socket, Listener listener) throws IOException {
        this.socket = socket;
        this.listener = listener;
        this.out = socket.getOutputStream();
        this.in = new BufferedInputStream(socket.getInputStream());
    }

    /**
     * 建立连接并完成 Upgrade。阻塞调用，请放在工作线程。
     *
     * @param cookie 握手时要带上的 Cookie（扫码登录需要 auth_code）
     */
    public static Wss open(String host, String path, String cookie, Listener l) throws IOException {
        SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket s = (SSLSocket) f.createSocket();
        s.connect(new InetSocketAddress(host, 443), 15000);
        s.setSoTimeout(0);

        // 必须开主机名校验，否则中间人可以冒充门户把登录凭据拿走
        SSLParameters p = s.getSSLParameters();
        p.setEndpointIdentificationAlgorithm("HTTPS");
        s.setSSLParameters(p);
        s.startHandshake();

        Wss w = new Wss(s, l);
        w.handshake(host, path, cookie);
        w.reader = new Thread(w::loop, "wss-reader");
        w.reader.setDaemon(true);
        w.reader.start();
        return w;
    }

    private void handshake(String host, String path, String cookie) throws IOException {
        byte[] nonce = new byte[16];
        RND.nextBytes(nonce);
        String key = Base64.encodeToString(nonce, Base64.NO_WRAP);

        StringBuilder req = new StringBuilder();
        req.append("GET ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(host).append("\r\n");
        req.append("Upgrade: websocket\r\n");
        req.append("Connection: Upgrade\r\n");
        req.append("Sec-WebSocket-Key: ").append(key).append("\r\n");
        req.append("Sec-WebSocket-Version: 13\r\n");
        req.append("Origin: https://").append(host).append("\r\n");
        if (cookie != null && !cookie.isEmpty()) {
            req.append("Cookie: ").append(cookie).append("\r\n");
        }
        req.append("User-Agent: ").append(Http.UA).append("\r\n");
        req.append("\r\n");
        out.write(req.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();

        String status = readLine(in);
        while (true) {
            String line = readLine(in);
            if (line == null || line.isEmpty()) {
                break;
            }
        }
        if (status == null || !status.contains("101")) {
            throw new IOException("握手失败：" + status);
        }
        Log.i(TAG, "upgraded " + status);
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                b.write(c);
            }
        }
        if (c == -1 && b.size() == 0) {
            return null;
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private void loop() {
        String reason = "连接关闭";
        try {
            while (!closed) {
                int b0 = in.read();
                if (b0 < 0) {
                    reason = "服务端断开";
                    break;
                }
                int b1 = in.read();
                if (b1 < 0) {
                    reason = "服务端断开";
                    break;
                }
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0f;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7f;
                if (len == 126) {
                    len = (readByte() << 8) | readByte();
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        len = (len << 8) | readByte();
                    }
                }
                byte[] mask = new byte[4];
                if (masked) {
                    readFully(mask);
                }
                byte[] payload = new byte[(int) len];
                readFully(payload);
                if (masked) {
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] ^= mask[i % 4];
                    }
                }

                if (opcode == 0x1) {
                    String text = new String(payload, StandardCharsets.UTF_8);
                    if (fin) {
                        listener.onText(text);
                    }
                } else if (opcode == 0x8) {
                    reason = "服务端结束会话";
                    break;
                } else if (opcode == 0x9) {
                    writeFrame(0xA, payload);
                }
            }
        } catch (Exception e) {
            reason = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : (":" + e.getMessage()));
            Log.w(TAG, "loop end: " + reason);
        } finally {
            close();
            if (listener != null) {
                listener.onClosed(reason);
            }
        }
    }

    private int readByte() throws IOException {
        int c = in.read();
        if (c < 0) {
            throw new IOException("连接已断开");
        }
        return c;
    }

    private void readFully(byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) {
                throw new IOException("连接已断开");
            }
            off += n;
        }
    }

    /** 发送一个文本帧（客户端发出的帧必须加掩码） */
    public void send(String text) {
        try {
            writeFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "send failed: " + e.getMessage());
        }
    }

    private void writeFrame(int opcode, byte[] payload) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(0x80 | opcode);
        int len = payload.length;
        byte[] mask = new byte[4];
        RND.nextBytes(mask);
        if (len < 126) {
            b.write(0x80 | len);
        } else if (len < 65536) {
            b.write(0x80 | 126);
            b.write((len >> 8) & 0xff);
            b.write(len & 0xff);
        } else {
            b.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) {
                b.write((int) (((long) len >> (8 * i)) & 0xff));
            }
        }
        b.write(mask, 0, 4);
        for (int i = 0; i < len; i++) {
            b.write(payload[i] ^ mask[i % 4]);
        }
        synchronized (out) {
            out.write(b.toByteArray());
            out.flush();
        }
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        // SSLSocket.close() 会写 close_notify，属于网络操作；
        // 关闭动作常由界面线程触发，这里必须挪到后台，否则直接 NetworkOnMainThreadException。
        final SSLSocket s = socket;
        CLOSER.execute(() -> {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        });
    }

    public boolean isClosed() {
        return closed;
    }
}
