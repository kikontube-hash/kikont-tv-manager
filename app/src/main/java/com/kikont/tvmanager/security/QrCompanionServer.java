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
import java.io.FileInputStream;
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
    private static volatile boolean phoneApkExtracted = false;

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

            if ("GET".equals(method) && "/download/phone.apk".equals(path)) {
                servePhoneApk(out);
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

            if ("POST".equals(method) && "/api/tts".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                Map<String, String> params = parseForm(bodyStr);
                String text = params.get("text");
                if (text != null) {
                    text = text.replaceAll("🎤 «.*?»", "").replaceAll("[📺🎤🔊📱▶️⏱️🌤️🧠🎨🧹🩺🚀📦📥•✅❌⚠️📖🎬🌙⏰]", " ").trim();
                }
                GeminiClient gem = new GeminiClient();
                GeminiClient.Result res = gem.generateSpeechWithRotation(vault, text);
                if ((!res.success || res.imageBytes == null) && vault.hasGroqKey()) {
                    GroqClient grq = new GroqClient();
                    res = grq.generateArabicSpeechWithRotation(vault, text);
                }
                if (!res.success || res.imageBytes == null) {
                    sendText(out, 500, "text/plain; charset=UTF-8", "TTS Error", null);
                    return;
                }
                byte[] wav = wrapPcmAsWav(res.imageBytes, 24000);
                sendBytes(out, "audio/wav", wav);
                return;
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

            if ("POST".equals(method) && "/api/rotate_key".equals(path)) {
                if (!isPaired) { sendText(out, 403, "text/plain; charset=UTF-8", "غير مقترن", null); return; }
                vault.rotateGeminiKey();
                vault.rotateGroqKey();
                String summary = buildKeysSummary();
                Intent ki = new Intent(ACTION_KEYS_UPDATED);
                ki.setPackage(ctx.getPackageName());
                ki.putExtra(EXTRA_STATUS_TEXT, summary);
                ctx.sendBroadcast(ki);
                sendText(out, 200, "text/plain; charset=UTF-8", summary, null);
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
                if (g != null && !g.trim().isEmpty()) vault.addGeminiKey(g.trim());
                if (ser != null && !ser.trim().isEmpty()) vault.setSerperKey(ser.trim());
                if (groq != null && !groq.trim().isEmpty()) vault.addGroqKey(groq.trim());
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
                String res = "🔍 فحص جميع المفاتيح المحفوظة:\n"
                        + "• Gemini:\n" + gem.testAllKeys(vault) + "\n"
                        + "• Groq:\n" + grq.testAllKeys(vault) + "\n"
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

    private void servePhoneApk(OutputStream out) {
        try {
            File cachedApk = new File(ctx.getCacheDir(), "KikontRemote.apk");
            if (!phoneApkExtracted || !cachedApk.exists() || cachedApk.length() == 0) {
                try (InputStream is = ctx.getAssets().open("kikont-phone.apk");
                     FileOutputStream fos = new FileOutputStream(cachedApk)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) != -1) fos.write(buf, 0, n);
                    fos.flush();
                }
                phoneApkExtracted = true;
            }
            long len = cachedApk.length();
            String header = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.android.package-archive\r\n"
                    + "Content-Disposition: attachment; filename=\"KikonRemote.apk\"\r\n"
                    + "Content-Length: " + len + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(header.getBytes(StandardCharsets.UTF_8));
            try (FileInputStream fis = new FileInputStream(cachedApk)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = fis.read(buf)) != -1) out.write(buf, 0, n);
            }
            out.flush();
        } catch (Exception e) {
            try { sendText(out, 404, "text/plain; charset=UTF-8", "Phone APK not found", null); } catch (Exception ignored) {}
        }
    }

    private byte[] wrapPcmAsWav(byte[] pcm, int sampleRate) {
        if (pcm.length > 44 && pcm[0] == 'R' && pcm[1] == 'I' && pcm[2] == 'F' && pcm[3] == 'F') return pcm;
        int dataLen = pcm.length;
        int totalLen = 36 + dataLen;
        int byteRate = sampleRate * 2;
        byte[] wav = new byte[44 + dataLen];
        wav[0] = 'R'; wav[1] = 'I'; wav[2] = 'F'; wav[3] = 'F';
        wav[4] = (byte) (totalLen & 0xff); wav[5] = (byte) ((totalLen >> 8) & 0xff);
        wav[6] = (byte) ((totalLen >> 16) & 0xff); wav[7] = (byte) ((totalLen >> 24) & 0xff);
        wav[8] = 'W'; wav[9] = 'A'; wav[10] = 'V'; wav[11] = 'E';
        wav[12] = 'f'; wav[13] = 'm'; wav[14] = 't'; wav[15] = ' ';
        wav[16] = 16; wav[20] = 1; wav[22] = 1;
        wav[24] = (byte) (sampleRate & 0xff); wav[25] = (byte) ((sampleRate >> 8) & 0xff);
        wav[26] = (byte) ((sampleRate >> 16) & 0xff); wav[27] = (byte) ((sampleRate >> 24) & 0xff);
        wav[28] = (byte) (byteRate & 0xff); wav[29] = (byte) ((byteRate >> 8) & 0xff);
        wav[30] = (byte) ((byteRate >> 16) & 0xff); wav[31] = (byte) ((byteRate >> 24) & 0xff);
        wav[32] = 2; wav[34] = 16;
        wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
        wav[40] = (byte) (dataLen & 0xff); wav[41] = (byte) ((dataLen >> 8) & 0xff);
        wav[42] = (byte) ((dataLen >> 16) & 0xff); wav[43] = (byte) ((dataLen >> 24) & 0xff);
        System.arraycopy(pcm, 0, wav, 44, dataLen);
        return wav;
    }

    private void sendBytes(OutputStream out, String contentType, byte[] bytes) throws Exception {
        String h = "HTTP/1.1 200 OK\r\nContent-Type: " + contentType
                + "\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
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
        int gCount = vault.getGeminiKeys().size();
        int qCount = vault.getGroqKeys().size();
        return "✅ المفاتيح المحفوظة (التنقل تلقائي عند انتهاء الرصيد):\n"
                + "• Gemini: " + (gCount > 0 ? gCount + " مفتاح (النشط #" + (vault.getActiveGeminiIndex() + 1) + ") ✓" : "غير محفوظ ✗") + "\n"
                + "• Groq: " + (qCount > 0 ? qCount + " مفتاح (النشط #" + (vault.getActiveGroqIndex() + 1) + ") ✓" : "غير مضاف (اختياري)") + "\n"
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
        String tvIp = BoxDoctorTool.getLocalIpAddress();
        return "<!DOCTYPE html><html lang='ar' dir='rtl'><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Kikont TV Setup & Remote</title>"
                + "<style>body{font-family:sans-serif;background:#0F172A;color:#F8FAFC;padding:14px;max-width:460px;margin:auto;}"
                + ".card{background:#1E293B;padding:14px;border-radius:14px;margin-bottom:14px;}"
                + ".dlCard{background:linear-gradient(135deg,#0C4A6E,#1E293B);border:2px solid #38BDF8;padding:16px;border-radius:16px;margin-bottom:14px;}"
                + "input,button{width:100%;padding:12px;margin:6px 0;border-radius:10px;border:1px solid #334155;box-sizing:border-box;font-size:15px;}"
                + "input{background:#0F172A;color:#FFF;}button{background:#38BDF8;color:#0F172A;font-weight:bold;border:none;cursor:pointer;}"
                + ".ok{background:#22C55E!important;color:#0F172A!important;}"
                + ".row{display:flex;gap:8px;}.row button{flex:1;}"
                + ".box{background:#0F172A;border:1px solid #22C55E;padding:10px;border-radius:10px;margin-top:8px;white-space:pre-line;font-size:14px;}"
                + "#status{background:#14532D;padding:10px;border-radius:10px;margin-bottom:10px;display:none;text-align:center;}"
                + "</style></head><body>"
                + "<h2>📺 الإعداد الأولي وتحميل تطبيق الهاتف</h2>"
                + "<div class='dlCard'>"
                + "<h3>📲 تطبيق الهاتف المستقل (Kikon Remote)</h3>"
                + "<p style='font-size:14px;color:#CBD5E1;margin:4px 0 10px'>1) حمّل وثبّت التطبيق ثم 2) اضغط «ربط تلقائي» لفتح التطبيق مقترناً فوراً:</p>"
                + "<a href='/download/phone.apk' style='text-decoration:none'><button class='ok' style='font-size:16px;padding:14px'>📥 1. تحميل تطبيق الهاتف من التلفاز</button></a>"
                + "<div id='deepPairRow' style='display:none;margin-top:6px'>"
                + "<a id='deepLinkBtn' href='#' style='text-decoration:none'><button style='font-size:16px;padding:14px'>⚡ 2. فتح وربط التطبيق تلقائياً الآن</button></a>"
                + "<button onclick='copyPairCode()' style='background:#334155;color:#FFF'>📋 نسخ كود الربط السريع</button>"
                + "</div></div>"
                + "<div id='status'></div>"
                + "<div id='pairBox' class='card' style='display:none'>"
                + "<h3>🔐 اقتران الإعداد الأولي</h3>"
                + "<input id='pinIn' type='number' placeholder='أدخل رمز PIN الظاهر على التلفاز'>"
                + "<button onclick='doPair()'>🔗 اقتران</button></div>"
                + "<div id='appBox' style='display:none'>"
                + "<div class='card'><h3>🔑 إضافة مفاتيح API (يدعم عدة مفاتيح)</h3>"
                + "<input id='gKey' type='password' placeholder='أضف مفتاح Gemini (أو عدة مفاتيح مفصولة بفاصلة)'>"
                + "<input id='sKey' type='password' placeholder='مفتاح Serper (اختياري)'>"
                + "<input id='qKey' type='password' placeholder='أضف مفتاح Groq (اختياري)'>"
                + "<input id='cityIn' type='text' placeholder='المدينة (مثلاً: Casablanca)'>"
                + "<div class='row'><button class='ok' onclick='saveKeys()'>➕ إضافة وحفظ</button><button onclick='testKeys()'>🔍 فحص الكل</button></div>"
                + "<div id='keyResult' class='box'>⏳ جارٍ تحميل حالة المفاتيح...</div></div>"
                + "<div class='card'><h3>✍️ إرسال نص للتلفاز</h3>"
                + "<input id='cmdIn' type='text' oninput=\"syncType('cmd',this.value)\" placeholder='اكتب هنا...'>"
                + "<button class='ok' onclick='sendCmd()'>🚀 إرسال</button></div>"
                + "</div>"
                + "<script>"
                + "let tok='" + activeToken + "',tvIp='" + tvIp + "';"
                + "if(tok){localStorage.setItem('kikont_pair',tok);}"
                + "else{tok=localStorage.getItem('kikont_pair')||'';}"
                + "function ui(){document.getElementById('pairBox').style.display=tok?'none':'block';document.getElementById('appBox').style.display=tok?'block':'none';document.getElementById('deepPairRow').style.display=tok?'block':'none';if(tok){document.getElementById('deepLinkBtn').href='kikont://pair?ip='+tvIp+'&token='+tok;loadStatus();}}"
                + "ui();"
                + "function copyPairCode(){let c='kikont://pair?ip='+tvIp+'&token='+tok;if(navigator.clipboard){navigator.clipboard.writeText(c).then(()=>msg('✅ تم نسخ كود الربط!'));}else{msg(c);}}"
                + "function msg(t){let s=document.getElementById('status');s.innerText=t;s.style.display='block';setTimeout(()=>s.style.display='none',4000);}"
                + "async function loadStatus(){let r=await fetch('/api/status',{headers:{'X-Pair-Token':tok}});if(r.ok){document.getElementById('keyResult').innerText=await r.text();}}"
                + "let tTimer=null;function syncType(tgt,val){clearTimeout(tTimer);tTimer=setTimeout(()=>fetch('/api/typing',{method:'POST',headers:{'X-Pair-Token':tok},body:'target='+tgt+'&text='+encodeURIComponent(val)}),120);}"
                + "async function doPair(){let p=document.getElementById('pinIn').value;let r=await fetch('/api/pair',{method:'POST',body:'pin='+encodeURIComponent(p)});if(r.ok){tok=await r.text();localStorage.setItem('kikont_pair',tok);ui();msg('✅ تم الاقتران!');}else{msg('❌ رمز غير صحيح');}}"
                + "async function sendCmd(){let c=document.getElementById('cmdIn').value;if(!c)return;let r=await fetch('/api/command',{method:'POST',headers:{'X-Pair-Token':tok},body:'cmd='+encodeURIComponent(c)});document.getElementById('cmdIn').value='';msg(await r.text());}"
                + "async function saveKeys(){let b='gemini='+encodeURIComponent(gKey.value)+'&serper='+encodeURIComponent(sKey.value)+'&groq='+encodeURIComponent(qKey.value)+'&city='+encodeURIComponent(cityIn.value);let r=await fetch('/api/keys',{method:'POST',headers:{'X-Pair-Token':tok},body:b});let res=await r.text();document.getElementById('keyResult').innerText=res;gKey.value='';sKey.value='';qKey.value='';msg('✅ تم الحفظ!');}"
                + "async function testKeys(){document.getElementById('keyResult').innerText='⏳ جارٍ الفحص...';let r=await fetch('/api/test_keys',{method:'POST',headers:{'X-Pair-Token':tok}});document.getElementById('keyResult').innerText=await r.text();}"
                + "</script></body></html>";
    }
}
