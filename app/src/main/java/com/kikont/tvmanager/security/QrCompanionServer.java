package com.kikont.tvmanager.security;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.kikont.tvmanager.tools.BoxDoctorTool;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class QrCompanionServer {

    public static final String ACTION_REMOTE_COMMAND = "com.kikont.tvmanager.REMOTE_COMMAND";
    public static final String EXTRA_COMMAND_TEXT = "command_text";
    public static final int PORT = 8765;

    private final Context ctx;
    private final KeyVault vault;
    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private final String pinCode;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public QrCompanionServer(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.vault = new KeyVault(this.ctx);
        this.pinCode = String.format(Locale.US, "%04d", 1000 + new Random().nextInt(9000));
    }

    public String getPinCode() {
        return pinCode;
    }

    public String getServerUrl() {
        return "http://" + BoxDoctorTool.getLocalIpAddress() + ":" + PORT;
    }

    public Bitmap generateQrBitmap(int sizePx) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(getServerUrl(), BarcodeFormat.QR_CODE, sizePx, sizePx);
            Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565);
            for (int x = 0; x < sizePx; x++) {
                for (int y = 0; y < sizePx; y++) {
                    bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    public void start() {
        if (running) return;
        running = true;
        executor.execute(() -> {
            try {
                serverSocket = new ServerSocket(PORT);
                while (running) {
                    Socket client = serverSocket.accept();
                    executor.execute(() -> handleClient(client));
                }
            } catch (Exception ignored) {
                running = false;
            }
        });
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (Exception ignored) {}
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();

            ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
            int prev3 = 0, prev2 = 0, prev1 = 0, cur;
            while ((cur = in.read()) != -1) {
                headerBuf.write(cur);
                if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && cur == '\n') {
                    break;
                }
                prev3 = prev2;
                prev2 = prev1;
                prev1 = cur;
                if (headerBuf.size() > 16384) break;
            }

            String headerStr = new String(headerBuf.toByteArray(), StandardCharsets.UTF_8);
            if (headerStr.isEmpty()) return;

            String[] lines = headerStr.split("\r\n");
            String firstLine = lines[0];
            boolean isPost = firstLine.startsWith("POST ");

            int contentLength = 0;
            for (String line : lines) {
                if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                    try {
                        contentLength = Integer.parseInt(line.substring(15).trim());
                    } catch (Exception ignored) {}
                }
            }

            String bodyStr = "";
            if (isPost && contentLength > 0 && contentLength < 65536) {
                byte[] bodyBytes = new byte[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(bodyBytes, read, contentLength - read);
                    if (n == -1) break;
                    read += n;
                }
                bodyStr = new String(bodyBytes, 0, read, StandardCharsets.UTF_8);
            }

            String statusMsg = "";
            if (isPost) {
                Map<String, String> params = parseForm(bodyStr);
                String enteredPin = params.get("pin");
                if (!pinCode.equals(enteredPin)) {
                    statusMsg = "<div class='err'>❌ رمز PIN غير صحيح! انظر إلى شاشة التلفاز.</div>";
                } else {
                    String g = params.get("gemini");
                    String ser = params.get("serper");
                    String groq = params.get("groq");
                    String city = params.get("city");
                    String cmd = params.get("cmd");

                    if (g != null && !g.trim().isEmpty()) vault.setGeminiKey(g.trim());
                    if (ser != null && !ser.trim().isEmpty()) vault.setSerperKey(ser.trim());
                    if (groq != null && !groq.trim().isEmpty()) vault.setGroqKey(groq.trim());
                    if (city != null && !city.trim().isEmpty()) vault.setCity(city.trim());

                    if (cmd != null && !cmd.trim().isEmpty()) {
                        Intent intent = new Intent(ACTION_REMOTE_COMMAND);
                        intent.setPackage(ctx.getPackageName());
                        intent.putExtra(EXTRA_COMMAND_TEXT, cmd.trim());
                        ctx.sendBroadcast(intent);
                        statusMsg = "<div class='ok'>✅ تم إرسال الأمر إلى التلفاز بنجاح!</div>";
                    } else {
                        statusMsg = "<div class='ok'>✅ تم حفظ المفاتيح والإعدادات مشفرة على التلفاز!</div>";
                    }
                }
            }

            String html = buildHtmlPage(statusMsg);
            byte[] htmlBytes = html.getBytes(StandardCharsets.UTF_8);
            String httpHeader = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: text/html; charset=UTF-8\r\n"
                    + "Content-Length: " + htmlBytes.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(httpHeader.getBytes(StandardCharsets.UTF_8));
            out.write(htmlBytes);
            out.flush();
        } catch (Exception ignored) {}
    }

    private Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<>();
        if (body == null || body.isEmpty()) return map;
        for (String pair : body.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                try {
                    String k = URLDecoder.decode(pair.substring(0, idx), "UTF-8");
                    String v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8");
                    map.put(k, v);
                } catch (Exception ignored) {}
            }
        }
        return map;
    }

    private String buildHtmlPage(String statusHtml) {
        return "<!DOCTYPE html><html lang='ar' dir='rtl'><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width, initial-scale=1'>"
                + "<title>Kikont TV Manager - رفيق الهاتف</title>"
                + "<style>body{font-family:sans-serif;background:#0F172A;color:#F8FAFC;padding:16px;max-width:480px;margin:auto;}"
                + ".card{background:#1E293B;padding:16px;border-radius:12px;margin-bottom:16px;}"
                + "input,button{width:100%;padding:12px;margin:8px 0;border-radius:8px;border:1px solid #334155;box-sizing:border-box;font-size:15px;}"
                + "input{background:#0F172A;color:#FFF;}button{background:#38BDF8;color:#0F172A;font-weight:bold;border:none;cursor:pointer;}"
                + ".btn2{background:#22C55E;color:#0F172A;}.ok{background:#14532D;padding:10px;border-radius:8px;margin-bottom:12px;}"
                + ".err{background:#7F1D1D;padding:10px;border-radius:8px;margin-bottom:12px;}</style></head><body>"
                + "<h2>📺 Kikont TV Manager</h2>"
                + statusHtml
                + "<form method='POST'>"
                + "<div class='card'><label>🔐 رمز الحماية (PIN الظاهر على التلفاز):</label>"
                + "<input type='number' name='pin' placeholder='أدخل 4 أرقام' required></div>"
                + "<div class='card'><h3>🔑 إعداد المفاتيح (اتركه فارغاً للإبقاء على الحالي)</h3>"
                + "<input type='password' name='gemini' placeholder='مفتاح Gemini (أساسي)'>"
                + "<input type='password' name='serper' placeholder='مفتاح Serper (اختياري لصور Google)'>"
                + "<input type='password' name='groq' placeholder='مفتاح Groq (اختياري للصور والصوت)'>"
                + "<input type='text' name='city' placeholder='المدينة (مثلاً: Casablanca)'>"
                + "<button type='submit'>💾 حفظ المفاتيح في التلفاز</button></div>"
                + "<div class='card'><h3>🚀 إرسال أمر أو رسالة للتلفاز</h3>"
                + "<input type='text' name='cmd' placeholder='مثلاً: شنو حالة الصندوق؟ أو افتح يوتيوب'>"
                + "<button type='submit' class='btn2'>📤 إرسال للتلفاز</button></div>"
                + "</form></body></html>";
    }
}
