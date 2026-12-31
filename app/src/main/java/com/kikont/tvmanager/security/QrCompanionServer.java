package com.kikont.tvmanager.security;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Build;
import android.view.KeyEvent;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.kikont.tvmanager.ai.AssistantBrain;
import com.kikont.tvmanager.ai.GeminiClient;
import com.kikont.tvmanager.ai.GroqClient;
import com.kikont.tvmanager.tools.BoxDoctorTool;
import com.kikont.tvmanager.tools.TvBoxTools;
import com.kikont.tvmanager.tv.RemoteAccessibilityService;
import com.kikont.tvmanager.tv.TvRemoteNavigator;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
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
    public static final String ACTION_PHONE_VOICE_DONE = "com.kikont.tvmanager.PHONE_VOICE_DONE";
    public static final String ACTION_REMOTE_DPAD = "com.kikont.tvmanager.REMOTE_DPAD";
    public static final String EXTRA_DPAD_KEY = "dpad_key";
    public static final String ACTION_FILE_RECEIVED = "com.kikont.tvmanager.FILE_RECEIVED";
    public static final String EXTRA_FILE_PATH = "file_path";
    public static final String EXTRA_FILE_NAME = "file_name";
    public static final String ACTION_LIVE_TYPING = "com.kikont.tvmanager.LIVE_TYPING";
    public static final String EXTRA_TYPING_TEXT = "typing_text";
    public static final String EXTRA_TYPING_TARGET = "typing_target";
    public static final String ACTION_KEYS_UPDATED = "com.kikont.tvmanager.KEYS_UPDATED";
    public static final String EXTRA_STATUS_TEXT = "status_text";
    public static final int PORT = 8765;

    private static QrCompanionServer instance;

    private final Context ctx;
    private final KeyVault vault;
    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private final String pinCode;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public static synchronized QrCompanionServer getInstance(Context ctx) {
        if (instance == null) {
            instance = new QrCompanionServer(ctx);
        }
        return instance;
    }

    private QrCompanionServer(Context ctx) {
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

    public String getPairingUrl() {
        return getServerUrl() + "/?pair=" + vault.getOrCreatePairingToken();
    }

    public Bitmap generateQrBitmap(int sizePx) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(getPairingUrl(), BarcodeFormat.QR_CODE, sizePx, sizePx);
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

    public synchronized void start() {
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

    public synchronized void stop() {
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
                if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && cur == '\n') break;
                prev3 = prev2;
                prev2 = prev1;
                prev1 = cur;
                if (headerBuf.size() > 16384) break;
            }

            String headerStr = new String(headerBuf.toByteArray(), StandardCharsets.UTF_8);
            if (headerStr.isEmpty()) return;

            String[] lines = headerStr.split("\r\n");
            String[] reqParts = lines[0].split(" ");
            String method = reqParts.length > 0 ? reqParts[0] : "GET";
            String rawPath = reqParts.length > 1 ? reqParts[1] : "/";
            String path = rawPath;
            String query = "";
            int qIdx = rawPath.indexOf('?');
            if (qIdx >= 0) {
                path = rawPath.substring(0, qIdx);
                query = rawPath.substring(qIdx + 1);
            }

            long contentLength = 0;
            String cookieHeader = "";
            String xPairToken = "";
            String xFileName = "voice.webm";
            for (String line : lines) {
                String low = line.toLowerCase(Locale.ROOT);
                if (low.startsWith("content-length:")) {
                    try { contentLength = Long.parseLong(line.substring(15).trim()); } catch (Exception ignored) {}
                } else if (low.startsWith("cookie:")) {
                    cookieHeader = line.substring(7).trim();
                } else if (low.startsWith("x-pair-token:")) {
                    xPairToken = line.substring(13).trim();
                } else if (low.startsWith("x-file-name:")) {
                    try { xFileName = URLDecoder.decode(line.substring(12).trim(), "UTF-8"); } catch (Exception ignored) {}
                }
            }

            if ("GET".equals(method) && "/api/ping".equals(path)) {
                sendText(out, 200, "text/plain; charset=UTF-8", "KIKONT_TV|" + Build.MODEL, null);
                return;
            }

            String validToken = vault.getOrCreatePairingToken();
            boolean pairedByQuery = query.contains("pair=" + validToken);
            boolean pairedByCookie = cookieHeader.contains("kikont_pair=" + validToken);
            boolean pairedByHeader = validToken.equals(xPairToken);
            boolean isPaired = pairedByQuery || pairedByCookie || pairedByHeader;

            if ("POST".equals(method) && "/api/upload_file".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                String safeName = sanitizeFilename(xFileName);
                File dest = new File(TvBoxTools.getReceivedFilesDir(ctx), safeName);
                streamBodyToFile(in, contentLength, dest);

                Intent fi = new Intent(ACTION_FILE_RECEIVED);
                fi.setPackage(ctx.getPackageName());
                fi.putExtra(EXTRA_FILE_PATH, dest.getAbsolutePath());
                fi.putExtra(EXTRA_FILE_NAME, safeName);
                ctx.sendBroadcast(fi);

                sendText(out, 200, "text/plain; charset=UTF-8", "✅ تم إرسال الملف إلى التلفاز: " + safeName, null);
                return;
            }

            if ("POST".equals(method) && "/api/upload_audio".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                String ext = detectAudioExt(xFileName);
                String mime = detectAudioMime(ext);
                File audioFile = new File(ctx.getCacheDir(), "phone_voice_" + System.currentTimeMillis() + ext);
                streamBodyToFile(in, contentLength, audioFile);

                AssistantBrain brain = new AssistantBrain(ctx);
                AssistantBrain.BrainResponse br = brain.processVoiceFile(audioFile, mime);
                //noinspection ResultOfMethodCallIgnored
                audioFile.delete();

                Intent vi = new Intent(ACTION_PHONE_VOICE_DONE);
                vi.setPackage(ctx.getPackageName());
                vi.putExtra(EXTRA_COMMAND_TEXT, br.replyText);
                ctx.sendBroadcast(vi);

                sendText(out, 200, "text/plain; charset=UTF-8", br.replyText, null);
                return;
            }

            String bodyStr = "";
            if ("POST".equals(method) && contentLength > 0 && contentLength < 65536) {
                byte[] bodyBytes = new byte[(int) contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(bodyBytes, read, (int) contentLength - read);
                    if (n == -1) break;
                    read += n;
                }
                bodyStr = new String(bodyBytes, 0, read, StandardCharsets.UTF_8);
            }

            if ("POST".equals(method) && "/api/pair".equals(path)) {
                Map<String, String> params = parseForm(bodyStr);
                if (pinCode.equals(params.get("pin"))) {
                    String cookie = "kikont_pair=" + validToken + "; Max-Age=31536000; Path=/";
                    sendText(out, 200, "text/plain; charset=UTF-8", validToken, cookie);
                } else {
                    sendText(out, 403, "text/plain; charset=UTF-8", "PIN غير صحيح", null);
                }
                return;
            }

            if ("GET".equals(method) && "/api/status".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                sendText(out, 200, "text/plain; charset=UTF-8", buildKeysSummary(), null);
                return;
            }

            if ("POST".equals(method) && "/api/typing".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                Map<String, String> params = parseForm(bodyStr);
                Intent ti = new Intent(ACTION_LIVE_TYPING);
                ti.setPackage(ctx.getPackageName());
                ti.putExtra(EXTRA_TYPING_TEXT, params.get("text"));
                ti.putExtra(EXTRA_TYPING_TARGET, params.get("target"));
                ctx.sendBroadcast(ti);
                sendText(out, 200, "text/plain; charset=UTF-8", "OK", null);
                return;
            }

            if ("POST".equals(method) && "/api/remote".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                Map<String, String> params = parseForm(bodyStr);
                handleRemoteKey(params.get("key"));
                sendText(out, 200, "text/plain; charset=UTF-8", "OK", null);
                return;
            }

            if ("POST".equals(method) && "/api/command".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                Map<String, String> params = parseForm(bodyStr);
                String cmd = params.get("cmd");
                if (cmd != null && !cmd.trim().isEmpty()) {
                    Intent intent = new Intent(ACTION_REMOTE_COMMAND);
                    intent.setPackage(ctx.getPackageName());
                    intent.putExtra(EXTRA_COMMAND_TEXT, cmd.trim());
                    ctx.sendBroadcast(intent);
                }
                sendText(out, 200, "text/plain; charset=UTF-8", "✅ تم إرسال الأمر للتلفاز", null);
                return;
            }

            if ("POST".equals(method) && "/api/keys".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                Map<String, String> params = parseForm(bodyStr);
                String g = params.get("gemini");
                String ser = params.get("serper");
                String groq = params.get("groq");
                String city = params.get("city");
                if (g != null && !g.trim().isEmpty()) vault.setGeminiKey(g.trim());
                if (ser != null && !ser.trim().isEmpty()) vault.setSerperKey(ser.trim());
                if (groq != null && !groq.trim().isEmpty()) vault.setGroqKey(groq.trim());
                if (city != null && !city.trim().isEmpty()) vault.setCity(city.trim());

                String summary = buildKeysSummary();
                Intent ki = new Intent(ACTION_KEYS_UPDATED);
                ki.setPackage(ctx.getPackageName());
                ki.putExtra(EXTRA_STATUS_TEXT, summary);
                ctx.sendBroadcast(ki);

                sendText(out, 200, "text/plain; charset=UTF-8", summary, null);
                return;
            }

            if ("POST".equals(method) && "/api/test_keys".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                GeminiClient gem = new GeminiClient();
                GroqClient grq = new GroqClient();
                String res = "🔍 نتيجة فحص المفاتيح:\n"
                        + "• Gemini: " + gem.testKey(vault.getGeminiKey()) + "\n"
                        + "• Groq: " + grq.testKey(vault.getGroqKey()) + "\n"
                        + "• Serper: " + (vault.hasSerperKey() ? "محفوظ ✓" : "غير مضاف (اختياري)");

                Intent ki = new Intent(ACTION_KEYS_UPDATED);
                ki.setPackage(ctx.getPackageName());
                ki.putExtra(EXTRA_STATUS_TEXT, res);
                ctx.sendBroadcast(ki);

                sendText(out, 200, "text/plain; charset=UTF-8", res, null);
                return;
            }

            String setCookie = pairedByQuery
                    ? "kikont_pair=" + validToken + "; Max-Age=31536000; Path=/"
                    : null;
            String html = buildHtmlPage(isPaired ? validToken : "");
            sendText(out, 200, "text/html; charset=UTF-8", html, setCookie);
        } catch (Exception ignored) {}
    }

    private String detectAudioExt(String name) {
        String low = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (low.endsWith(".webm")) return ".webm";
        if (low.endsWith(".ogg")) return ".ogg";
        if (low.endsWith(".wav")) return ".wav";
        if (low.endsWith(".3gp")) return ".3gp";
        if (low.endsWith(".mp3")) return ".mp3";
        return ".m4a";
    }

    private String detectAudioMime(String ext) {
        if (".webm".equals(ext)) return "audio/webm";
        if (".ogg".equals(ext)) return "audio/ogg";
        if (".wav".equals(ext)) return "audio/wav";
        if (".3gp".equals(ext)) return "audio/3gpp";
        if (".mp3".equals(ext)) return "audio/mpeg";
        return "audio/mp4";
    }

    private String buildKeysSummary() {
        return "✅ حالة الحفظ على التلفاز (مشفّرة في Keystore):\n"
                + "• Gemini: " + (vault.hasGeminiKey() ? "محفوظ ✓" : "غير محفوظ ✗") + "\n"
                + "• Groq: " + (vault.hasGroqKey() ? "محفوظ ✓" : "غير مضاف (اختياري)") + "\n"
                + "• Serper: " + (vault.hasSerperKey() ? "محفوظ ✓" : "غير مضاف (اختياري)") + "\n"
                + "• المدينة: " + vault.getCity();
    }

    private void handleRemoteKey(String key) {
        if (key == null) return;
        if ("VOL_UP".equals(key) || "VOL_DOWN".equals(key) || "MUTE".equals(key)) {
            TvRemoteNavigator.adjustTvVolume(ctx, key);
            return;
        }
        if ("PLAY_PAUSE".equals(key)) {
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
            } catch (Exception ignored) {}
            return;
        }
        if ("HOME".equals(key) || "RECENTS".equals(key)) {
            RemoteAccessibilityService.performRemoteAction(key);
            return;
        }
        if (TvRemoteNavigator.isAppInForeground()) {
            Intent di = new Intent(ACTION_REMOTE_DPAD);
            di.setPackage(ctx.getPackageName());
            di.putExtra(EXTRA_DPAD_KEY, key);
            ctx.sendBroadcast(di);
        } else {
            RemoteAccessibilityService.performRemoteAction(key);
        }
    }

    private void streamBodyToFile(InputStream in, long len, File dest) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(dest)) {
            byte[] buf = new byte[16384];
            long remaining = len;
            while (remaining > 0) {
                int toRead = (int) Math.min(buf.length, remaining);
                int n = in.read(buf, 0, toRead);
                if (n == -1) break;
                fos.write(buf, 0, n);
                remaining -= n;
            }
            fos.flush();
        }
    }

    private String sanitizeFilename(String name) {
        if (name == null || name.trim().isEmpty()) return "file_" + System.currentTimeMillis();
        String base = new File(name).getName().replaceAll("[^a-zA-Z0-9._\\-\\u0600-\\u06FF ]", "_");
        return base.isEmpty() ? "file_" + System.currentTimeMillis() : base;
    }

    private void sendText(OutputStream out, int code, String contentType, String body, String cookie) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(code).append(code == 200 ? " OK\r\n" : " Forbidden\r\n");
        h.append("Content-Type: ").append(contentType).append("\r\n");
        h.append("Content-Length: ").append(bytes.length).append("\r\n");
        if (cookie != null) h.append("Set-Cookie: ").append(cookie).append("\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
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

    private String buildHtmlPage(String activeToken) {
        String serverUrl = getServerUrl();
        return "<!DOCTYPE html><html lang='ar' dir='rtl'><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Kikont TV Remote</title>"
                + "<style>body{font-family:sans-serif;background:#0F172A;color:#F8FAFC;padding:14px;max-width:460px;margin:auto;}"
                + ".card{background:#1E293B;padding:14px;border-radius:14px;margin-bottom:14px;}"
                + "input,button{width:100%;padding:12px;margin:6px 0;border-radius:10px;border:1px solid #334155;box-sizing:border-box;font-size:15px;}"
                + "input{background:#0F172A;color:#FFF;}button{background:#38BDF8;color:#0F172A;font-weight:bold;border:none;cursor:pointer;}"
                + ".dpad{display:grid;grid-template-columns:1fr 1fr 1fr;gap:8px;max-width:260px;margin:10px auto;}"
                + ".dpad button{margin:0;padding:16px;font-size:18px;background:#334155;color:#FFF;}"
                + ".ok{background:#22C55E!important;color:#0F172A!important;}"
                + ".row{display:flex;gap:8px;}.row button{flex:1;}"
                + ".box{background:#0F172A;border:1px solid #22C55E;padding:10px;border-radius:10px;margin-top:8px;white-space:pre-line;font-size:14px;}"
                + ".warnBox{background:#451A03;border:1px solid #F59E0B;padding:12px;border-radius:12px;margin-top:10px;font-size:13px;line-height:1.6;display:none;}"
                + "#status{background:#14532D;padding:10px;border-radius:10px;margin-bottom:10px;display:none;text-align:center;}"
                + ".micBtn{width:100%;padding:22px 16px;font-size:19px;border-radius:20px;background:linear-gradient(135deg,#0284C7,#38BDF8);color:#FFF;font-weight:bold;border:3px solid #7DD3FC;box-shadow:0 0 22px rgba(56,189,248,0.55);transition:all 0.25s ease;}"
                + ".micBtn.rec{background:linear-gradient(135deg,#DC2626,#EF4444);color:#FFF;border-color:#FCA5A5;animation:micPulse 1s infinite;}"
                + ".micBtn.busy{background:linear-gradient(135deg,#D97706,#FACC15);color:#0F172A;border-color:#FEF08A;box-shadow:0 0 26px rgba(250,204,21,0.8);}"
                + ".micBtn.done{background:linear-gradient(135deg,#16A34A,#22C55E);color:#0F172A;border-color:#86EFAC;box-shadow:0 0 28px rgba(34,197,94,0.9);}"
                + "@keyframes micPulse{0%{box-shadow:0 0 12px rgba(239,68,68,0.6);transform:scale(1);}50%{box-shadow:0 0 38px rgba(239,68,68,1);transform:scale(1.03);}100%{box-shadow:0 0 12px rgba(239,68,68,0.6);transform:scale(1);}}"
                + "</style></head><body>"
                + "<h2>📺 ريموت Kikont TV Manager</h2>"
                + "<div id='status'></div>"
                + "<div id='pairBox' class='card' style='display:none'>"
                + "<h3>🔐 اقتران لمرة واحدة</h3>"
                + "<p>أدخل رمز PIN الظاهر على التلفاز (مرة واحدة فقط):</p>"
                + "<input id='pinIn' type='number' placeholder='4 أرقام'>"
                + "<button onclick='doPair()'>🔗 اقتران دائم</button></div>"
                + "<div id='appBox' style='display:none'>"
                + "<div class='card'><h3>🎙️ التحدث مباشرة مع التلفاز</h3>"
                + "<button id='bigMicBtn' class='micBtn' onclick='togglePhoneMic()'>🎤 اضغط للتحدث مع التلفاز</button>"
                + "<div id='voiceResult' class='box' style='display:none'></div>"
                + "<div id='micFlagHelp' class='warnBox'>"
                + "<b>💡 لتسجيل الصوت مباشرة هنا بضغطة واحدة (مرة واحدة فقط في المتصفح):</b><br>"
                + "1) انسخ هذا الرابط بالضغط على الزر أسفله: <code>" + serverUrl + "</code><br>"
                + "2) افتح تبويباً جديداً في Brave واكتب: <code>brave://flags/#unsafely-treat-insecure-origin-as-secure</code><br>"
                + "3) فعّلها (Enabled) وألصق الرابط ثم اضغط <b>Relaunch</b>.<br>"
                + "<div class='row' style='margin-top:8px'>"
                + "<button onclick=\"copyOrigin()\">📋 نسخ الرابط</button>"
                + "<button class='ok' onclick=\"document.getElementById('audioIn').click()\">🎙️ تسجيل مؤقت الآن</button>"
                + "</div></div>"
                + "<input id='audioIn' type='file' accept='audio/*' capture='microphone' style='display:none' onchange='uploadPickedAudio(this.files[0])'>"
                + "<input id='cmdIn' type='text' style='margin-top:10px' oninput=\"syncType('cmd',this.value)\" placeholder='أو اكتب/استخدم ميكروفون الكيبورد ليظهر فوراً على التلفاز...'>"
                + "<button class='ok' onclick='sendCmd()'>🚀 إرسال النص للتلفاز</button></div>"
                + "<div class='card'><h3>🎮 الريموت الكامل</h3>"
                + "<div class='dpad'>"
                + "<div></div><button onclick=\"rk('DPAD_UP')\">▲</button><div></div>"
                + "<button onclick=\"rk('DPAD_RIGHT')\">▶</button><button class='ok' onclick=\"rk('DPAD_CENTER')\">OK</button><button onclick=\"rk('DPAD_LEFT')\">◀</button>"
                + "<div></div><button onclick=\"rk('DPAD_DOWN')\">▼</button><div></div>"
                + "</div>"
                + "<div class='row'><button onclick=\"rk('BACK')\">↩️ رجوع</button><button onclick=\"rk('HOME')\">🏠 الرئيسية</button><button onclick=\"rk('PLAY_PAUSE')\">⏯️</button></div>"
                + "<div class='row'><button onclick=\"rk('VOL_DOWN')\">🔉 -</button><button onclick=\"rk('MUTE')\">🔇</button><button onclick=\"rk('VOL_UP')\">🔊 +</button></div>"
                + "</div>"
                + "<div class='card'><h3>🔑 المفاتيح (حفظ + فحص مباشر)</h3>"
                + "<input id='gKey' type='password' oninput=\"syncType('key','جارٍ كتابة/لصق مفتاح Gemini على الهاتف...')\" placeholder='الصق مفتاح Gemini هنا'>"
                + "<input id='sKey' type='password' oninput=\"syncType('key','جارٍ كتابة/لصق مفتاح Serper على الهاتف...')\" placeholder='الصق مفتاح Serper (اختياري)'>"
                + "<input id='qKey' type='password' oninput=\"syncType('key','جارٍ كتابة/لصق مفتاح Groq على الهاتف...')\" placeholder='الصق مفتاح Groq (اختياري)'>"
                + "<input id='cityIn' type='text' placeholder='المدينة (مثلاً: Casablanca)'>"
                + "<div class='row'><button class='ok' onclick='saveKeys()'>💾 حفظ المفاتيح</button><button onclick='testKeys()'>🔍 فحص الصلاحية</button></div>"
                + "<div id='keyResult' class='box'>⏳ جارٍ تحميل حالة المفاتيح من التلفاز...</div></div>"
                + "<div class='card'><h3>📁 إرسال ملف أو APK للتلفاز</h3>"
                + "<input id='fileIn' type='file'>"
                + "<button onclick='sendFile()'>📤 إرسال الملف للتلفاز</button></div>"
                + "</div>"
                + "<script>"
                + "let tok='" + activeToken + "';"
                + "if(tok){localStorage.setItem('kikont_pair',tok);}"
                + "else{tok=localStorage.getItem('kikont_pair')||'';}"
                + "function ui(){document.getElementById('pairBox').style.display=tok?'none':'block';document.getElementById('appBox').style.display=tok?'block':'none';if(tok)loadStatus();}"
                + "ui();"
                + "function msg(t){let s=document.getElementById('status');s.innerText=t;s.style.display='block';setTimeout(()=>s.style.display='none',4000);}"
                + "function copyOrigin(){navigator.clipboard?navigator.clipboard.writeText('" + serverUrl + "').then(()=>msg('✅ تم نسخ الرابط')):msg('" + serverUrl + "');}"
                + "async function loadStatus(){let r=await fetch('/api/status',{headers:{'X-Pair-Token':tok}});if(r.ok){document.getElementById('keyResult').innerText=await r.text();}}"
                + "let tTimer=null;function syncType(tgt,val){clearTimeout(tTimer);tTimer=setTimeout(()=>fetch('/api/typing',{method:'POST',headers:{'X-Pair-Token':tok},body:'target='+tgt+'&text='+encodeURIComponent(val)}),120);}"
                + "async function doPair(){let p=document.getElementById('pinIn').value;let r=await fetch('/api/pair',{method:'POST',body:'pin='+encodeURIComponent(p)});if(r.ok){tok=await r.text();localStorage.setItem('kikont_pair',tok);ui();msg('✅ تم الاقتران الدائم!');}else{msg('❌ رمز غير صحيح');}}"
                + "async function rk(k){let r=await fetch('/api/remote',{method:'POST',headers:{'X-Pair-Token':tok},body:'key='+k});if(r.status===403){tok='';localStorage.removeItem('kikont_pair');ui();}}"
                + "async function sendCmd(){let c=document.getElementById('cmdIn').value;if(!c)return;let r=await fetch('/api/command',{method:'POST',headers:{'X-Pair-Token':tok},body:'cmd='+encodeURIComponent(c)});document.getElementById('cmdIn').value='';msg(await r.text());}"
                + "let mediaRec=null,chunks=[],isRec=false;"
                + "function setMicState(cls,label){let b=document.getElementById('bigMicBtn');b.className='micBtn'+(cls?' '+cls:'');b.innerText=label;}"
                + "async function togglePhoneMic(){"
                + "  if(isRec && mediaRec){isRec=false;mediaRec.stop();return;}"
                + "  if(navigator.mediaDevices && navigator.mediaDevices.getUserMedia){"
                + "    try{"
                + "      let stream=await navigator.mediaDevices.getUserMedia({audio:true});"
                + "      document.getElementById('micFlagHelp').style.display='none';"
                + "      chunks=[];let mime=MediaRecorder.isTypeSupported('audio/webm')?'audio/webm':'audio/mp4';"
                + "      mediaRec=new MediaRecorder(stream,{mimeType:mime});"
                + "      mediaRec.ondataavailable=e=>{if(e.data.size>0)chunks.push(e.data);};"
                + "      mediaRec.onstop=async()=>{"
                + "        stream.getTracks().forEach(t=>t.stop());"
                + "        let ext=mime.includes('webm')?'.webm':'.m4a';"
                + "        let blob=new Blob(chunks,{type:mime});"
                + "        await sendAudioBlob(blob,'voice'+ext);"
                + "      };"
                + "      mediaRec.start();isRec=true;"
                + "      setMicState('rec','⏹️ جارٍ الاستماع... اضغط للإرسال والتنفيذ');"
                + "    }catch(e){document.getElementById('micFlagHelp').style.display='block';}"
                + "  }else{document.getElementById('micFlagHelp').style.display='block';}"
                + "}"
                + "function uploadPickedAudio(f){if(!f)return;sendAudioBlob(f,f.name||'voice.m4a');}"
                + "async function sendAudioBlob(blob,fname){"
                + "  setMicState('busy','⏳ جارٍ الإرسال والتنفيذ على التلفاز...');"
                + "  try{"
                + "    let r=await fetch('/api/upload_audio',{method:'POST',headers:{'X-Pair-Token':tok,'X-File-Name':encodeURIComponent(fname)},body:blob});"
                + "    let txt=await r.text();"
                + "    let vr=document.getElementById('voiceResult');vr.style.display='block';vr.innerText=txt;"
                + "    setMicState('done','✅ تم التنفيذ! اضغط للتحدث مجدداً');"
                + "    setTimeout(()=>setMicState('','🎤 اضغط للتحدث مع التلفاز'),3000);"
                + "  }catch(e){setMicState('','🎤 اضغط للتحدث مع التلفاز');msg('❌ تعذر الإرسال');}"
                + "}"
                + "async function sendFile(){let f=document.getElementById('fileIn').files[0];if(!f)return;msg('⏳ جارٍ الإرسال...');let r=await fetch('/api/upload_file',{method:'POST',headers:{'X-Pair-Token':tok,'X-File-Name':encodeURIComponent(f.name)},body:f});msg(await r.text());}"
                + "async function saveKeys(){let b='gemini='+encodeURIComponent(gKey.value)+'&serper='+encodeURIComponent(sKey.value)+'&groq='+encodeURIComponent(qKey.value)+'&city='+encodeURIComponent(cityIn.value);let r=await fetch('/api/keys',{method:'POST',headers:{'X-Pair-Token':tok},body:b});let res=await r.text();document.getElementById('keyResult').innerText=res;gKey.value='';sKey.value='';qKey.value='';msg('✅ تم الحفظ على التلفاز!');}"
                + "async function testKeys(){document.getElementById('keyResult').innerText='⏳ جارٍ فحص الاتصال بالمفاتيح...';let r=await fetch('/api/test_keys',{method:'POST',headers:{'X-Pair-Token':tok}});document.getElementById('keyResult').innerText=await r.text();}"
                + "</script></body></html>";
    }
}
