package com.kikont.tvmanager.ai;

import android.util.Base64;

import com.kikont.tvmanager.security.KeyVault;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class GroqClient {

    private static final String CHAT_URL = "https://api.groq.com/openai/v1/chat/completions";
    private static final String AUDIO_URL = "https://api.groq.com/openai/v1/audio/transcriptions";
    private static final String SPEECH_URL = "https://api.groq.com/openai/v1/audio/speech";
    private static final String MODELS_URL = "https://api.groq.com/openai/v1/models";
    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");

    private static final List<String> VISION_MODELS = Arrays.asList(
            "meta-llama/llama-4-scout-17b-16e-instruct",
            "meta-llama/llama-4-maverick-17b-128e-instruct",
            "qwen/qwen3-vl-32b-instruct"
    );

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build();

    public String transcribeAudioWithRotation(KeyVault vault, File audioFile, String mimeType) {
        List<String> keys = vault.getGroqKeys();
        for (int i = 0; i < keys.size(); i++) {
            String out = transcribeAudio(vault.getGroqKey(), audioFile, mimeType);
            if (!out.isEmpty()) return out;
            if (keys.size() > 1) vault.rotateGroqKey();
        }
        return "";
    }

    public GeminiClient.Result analyzeImageWithRotation(KeyVault vault, byte[] img, String mime, String prompt) {
        List<String> keys = vault.getGroqKeys();
        if (keys.isEmpty()) return new GeminiClient.Result(false, "", null, "", "لا يوجد مفتاح Groq");
        GeminiClient.Result last = null;
        for (int i = 0; i < keys.size(); i++) {
            last = analyzeImage(vault.getGroqKey(), img, mime, prompt);
            if (last.success) return last;
            if (keys.size() > 1) vault.rotateGroqKey();
        }
        return last;
    }

    public GeminiClient.Result chatFallbackWithRotation(KeyVault vault, String prompt, String sys) {
        List<String> keys = vault.getGroqKeys();
        if (keys.isEmpty()) return new GeminiClient.Result(false, "", null, "", "لا يوجد مفتاح Groq");
        GeminiClient.Result last = null;
        for (int i = 0; i < keys.size(); i++) {
            last = chatFallback(vault.getGroqKey(), prompt, sys);
            if (last.success) return last;
            if (keys.size() > 1) vault.rotateGroqKey();
        }
        return last;
    }

    public GeminiClient.Result generateArabicSpeechWithRotation(KeyVault vault, String text) {
        List<String> keys = vault.getGroqKeys();
        if (keys.isEmpty() || text == null || text.trim().isEmpty()) {
            return new GeminiClient.Result(false, "", null, "", "لا يوجد مفتاح Groq");
        }
        String chunk = text.trim();
        if (chunk.length() > 195) chunk = chunk.substring(0, 195);
        String lastErr = "";
        for (int i = 0; i < keys.size(); i++) {
            String key = vault.getGroqKey().trim();
            try {
                JSONObject body = new JSONObject()
                        .put("model", "canopylabs/orpheus-arabic-saudi")
                        .put("input", chunk)
                        .put("voice", "fahad")
                        .put("response_format", "wav");
                Request req = new Request.Builder()
                        .url(SPEECH_URL)
                        .addHeader("Authorization", "Bearer " + key)
                        .post(RequestBody.create(body.toString(), JSON_TYPE))
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (resp.isSuccessful() && resp.body() != null) {
                        byte[] wav = resp.body().bytes();
                        if (wav.length > 44) {
                            return new GeminiClient.Result(true, "audio/wav", wav, "Groq Orpheus", "");
                        }
                    }
                    lastErr = "HTTP " + resp.code();
                }
            } catch (Exception e) {
                lastErr = e.getMessage();
            }
            if (keys.size() > 1) vault.rotateGroqKey();
        }
        return new GeminiClient.Result(false, "", null, "", lastErr);
    }

    public String transcribeAudio(String apiKey, File audioFile, String mimeType) {
        if (apiKey == null || apiKey.trim().isEmpty() || audioFile == null || !audioFile.exists()) {
            return "";
        }
        try {
            RequestBody fileBody = RequestBody.create(
                    audioFile,
                    MediaType.parse(mimeType == null ? "audio/mp4" : mimeType)
            );
            MultipartBody requestBody = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", audioFile.getName(), fileBody)
                    .addFormDataPart("model", "whisper-large-v3-turbo")
                    .addFormDataPart("response_format", "json")
                    .build();

            Request req = new Request.Builder()
                    .url(AUDIO_URL)
                    .addHeader("Authorization", "Bearer " + apiKey.trim())
                    .post(requestBody)
                    .build();

            try (Response resp = client.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return "";
                JSONObject json = new JSONObject(resp.body().string());
                return json.optString("text", "").trim();
            }
        } catch (Exception e) {
            return "";
        }
    }

    public GeminiClient.Result analyzeImage(String apiKey, byte[] imageBytes, String mimeType, String prompt) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new GeminiClient.Result(false, "", null, "", "مفتاح Groq غير محفوظ");
        }
        String b64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP);
        String dataUrl = "data:" + (mimeType == null ? "image/jpeg" : mimeType) + ";base64," + b64;
        String textPrompt = (prompt == null || prompt.trim().isEmpty())
                ? "حلّل هذه الصورة واشرح محتواها بالعربية بدقة."
                : prompt;

        String lastErr = "";
        for (String model : VISION_MODELS) {
            try {
                JSONArray contentArr = new JSONArray()
                        .put(new JSONObject().put("type", "text").put("text", textPrompt))
                        .put(new JSONObject().put("type", "image_url")
                                .put("image_url", new JSONObject().put("url", dataUrl)));

                JSONObject body = new JSONObject()
                        .put("model", model)
                        .put("messages", new JSONArray().put(new JSONObject()
                                .put("role", "user")
                                .put("content", contentArr)));

                Request req = new Request.Builder()
                        .url(CHAT_URL)
                        .addHeader("Authorization", "Bearer " + apiKey.trim())
                        .post(RequestBody.create(body.toString(), JSON_TYPE))
                        .build();

                try (Response resp = client.newCall(req).execute()) {
                    String s = resp.body() != null ? resp.body().string() : "";
                    if (resp.isSuccessful()) {
                        JSONObject json = new JSONObject(s);
                        String out = json.getJSONArray("choices").getJSONObject(0)
                                .getJSONObject("message").getString("content");
                        return new GeminiClient.Result(true, out.trim(), null, "Groq: " + model, "");
                    }
                    lastErr = "HTTP " + resp.code();
                }
            } catch (Exception e) {
                lastErr = e.getMessage();
            }
        }
        return new GeminiClient.Result(false, "", null, "", "تعذر تحليل الصورة عبر Groq: " + lastErr);
    }

    public GeminiClient.Result chatFallback(String apiKey, String prompt, String systemPrompt) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new GeminiClient.Result(false, "", null, "", "مفتاح Groq غير محفوظ");
        }
        try {
            JSONArray msgs = new JSONArray();
            if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
                msgs.put(new JSONObject().put("role", "system").put("content", systemPrompt));
            }
            msgs.put(new JSONObject().put("role", "user").put("content", prompt));

            JSONObject body = new JSONObject()
                    .put("model", "llama-3.3-70b-versatile")
                    .put("messages", msgs);

            Request req = new Request.Builder()
                    .url(CHAT_URL)
                    .addHeader("Authorization", "Bearer " + apiKey.trim())
                    .post(RequestBody.create(body.toString(), JSON_TYPE))
                    .build();

            try (Response resp = client.newCall(req).execute()) {
                String s = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return new GeminiClient.Result(false, "", null, "", "HTTP " + resp.code());
                }
                JSONObject json = new JSONObject(s);
                String out = json.getJSONArray("choices").getJSONObject(0)
                        .getJSONObject("message").getString("content");
                return new GeminiClient.Result(true, out.trim(), null, "Groq: llama-3.3-70b", "");
            }
        } catch (Exception e) {
            return new GeminiClient.Result(false, "", null, "", e.getMessage());
        }
    }

    public String testKey(String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) return "غير مضبوط (اختياري)";
        try {
            Request req = new Request.Builder()
                    .url(MODELS_URL)
                    .addHeader("Authorization", "Bearer " + apiKey.trim())
                    .get()
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isSuccessful()) return "يعمل بنجاح (صور + Whisper + Orpheus)";
                return "فشل (HTTP " + resp.code() + ")";
            }
        } catch (Exception e) {
            return "خطأ: " + e.getMessage();
        }
    }

    public String testAllKeys(KeyVault vault) {
        List<String> keys = vault.getGroqKeys();
        if (keys.isEmpty()) return "غير مضبوط (اختياري)";
        int active = vault.getActiveGroqIndex();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i);
            String mask = k.length() > 6 ? ("..." + k.substring(k.length() - 5)) : k;
            String mark = (i == active) ? " [النشط]" : "";
            sb.append("  • Groq ").append(i + 1).append(" (").append(mask).append(")").append(mark)
                    .append(": ").append(testKey(k)).append("\n");
        }
        return sb.toString().trim();
    }
}
