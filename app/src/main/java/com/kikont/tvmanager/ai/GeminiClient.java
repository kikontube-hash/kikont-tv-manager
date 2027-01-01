package com.kikont.tvmanager.ai;

import android.util.Base64;

import com.kikont.tvmanager.security.KeyVault;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class GeminiClient {

    private static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");

    private static final List<String> CHAT_MODELS = Arrays.asList(
            "gemini-3.5-flash-lite",
            "gemini-flash-latest",
            "gemini-3.1-flash-lite"
    );

    private static final List<String> VISION_MODELS = Arrays.asList(
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
            "gemini-flash-latest"
    );

    private static final List<String> IMAGE_GEN_MODELS = Arrays.asList(
            "gemini-3.1-flash-image",
            "gemini-3.1-flash-lite-image"
    );

    private static final List<String> TTS_MODELS = Arrays.asList(
            "gemini-2.5-flash-preview-tts",
            "gemini-3.8-flash-lite-tts",
            "gemini-3.8-flash-tts"
    );

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(75, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build();

    public static class Result {
        public final boolean success;
        public final String text;
        public final byte[] imageBytes;
        public final String modelUsed;
        public final String error;

        public Result(boolean success, String text, byte[] imageBytes, String modelUsed, String error) {
            this.success = success;
            this.text = text;
            this.imageBytes = imageBytes;
            this.modelUsed = modelUsed;
            this.error = error;
        }
    }

    public Result chatWithRotation(KeyVault vault, List<JSONObject> contents, String systemInstruction) {
        List<String> keys = vault.getGeminiKeys();
        if (keys.isEmpty()) return new Result(false, "", null, "", "لا يوجد مفتاح Gemini محفوظ");
        String lastErr = "";
        for (int attempt = 0; attempt < keys.size(); attempt++) {
            Result res = chat(vault.getGeminiKey(), contents, systemInstruction);
            if (res.success) return res;
            lastErr = res.error;
            if (keys.size() > 1) vault.rotateGeminiKey();
        }
        return new Result(false, "", null, "", "فشلت كل مفاتيح Gemini (" + keys.size() + "): " + lastErr);
    }

    public Result analyzeImageWithRotation(KeyVault vault, byte[] img, String mime, String prompt, List<JSONObject> history) {
        List<String> keys = vault.getGeminiKeys();
        if (keys.isEmpty()) return new Result(false, "", null, "", "لا يوجد مفتاح Gemini محفوظ");
        String lastErr = "";
        for (int attempt = 0; attempt < keys.size(); attempt++) {
            Result res = analyzeImage(vault.getGeminiKey(), img, mime, prompt, history);
            if (res.success) return res;
            lastErr = res.error;
            if (keys.size() > 1) vault.rotateGeminiKey();
        }
        return new Result(false, "", null, "", lastErr);
    }

    public Result transcribeAudioWithRotation(KeyVault vault, byte[] audioBytes, String mimeType) {
        List<String> keys = vault.getGeminiKeys();
        if (keys.isEmpty()) return new Result(false, "", null, "", "لا يوجد مفتاح Gemini محفوظ");
        String lastErr = "";
        for (int attempt = 0; attempt < keys.size(); attempt++) {
            Result res = transcribeAudio(vault.getGeminiKey(), audioBytes, mimeType);
            if (res.success) return res;
            lastErr = res.error;
            if (keys.size() > 1) vault.rotateGeminiKey();
        }
        return new Result(false, "", null, "", lastErr);
    }

    public Result generateSpeechWithRotation(KeyVault vault, String text) {
        List<String> keys = vault.getGeminiKeys();
        if (keys.isEmpty()) return new Result(false, "", null, "", "لا يوجد مفتاح Gemini");
        String lastErr = "";
        for (int attempt = 0; attempt < keys.size(); attempt++) {
            Result res = generateSpeech(vault.getGeminiKey(), text);
            if (res.success) return res;
            lastErr = res.error;
            if (keys.size() > 1) vault.rotateGeminiKey();
        }
        return new Result(false, "", null, "", lastErr);
    }

    public Result generateImageWithRotation(KeyVault vault, String prompt, byte[] refImage) {
        List<String> keys = vault.getGeminiKeys();
        if (keys.isEmpty()) return new Result(false, "", null, "", "لا يوجد مفتاح Gemini");
        String lastErr = "";
        for (int attempt = 0; attempt < keys.size(); attempt++) {
            Result res = generateImage(vault.getGeminiKey(), prompt, refImage);
            if (res.success) return res;
            lastErr = res.error;
            if (keys.size() > 1) vault.rotateGeminiKey();
        }
        return new Result(false, "", null, "", lastErr);
    }

    public Result chat(String apiKey, List<JSONObject> contents, String systemInstruction) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new Result(false, "", null, "", "مفتاح Gemini غير محفوظ");
        }
        String lastError = "";
        for (String model : CHAT_MODELS) {
            Result res = callGenerateContent(apiKey.trim(), model, contents, systemInstruction, false);
            if (res.success) return res;
            lastError = res.error;
        }
        return new Result(false, "", null, "", lastError);
    }

    public Result analyzeImage(String apiKey, byte[] imageBytes, String mimeType, String prompt, List<JSONObject> history) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new Result(false, "", null, "", "مفتاح Gemini غير محفوظ");
        }
        try {
            JSONArray parts = new JSONArray();
            if (prompt != null && !prompt.trim().isEmpty()) {
                parts.put(new JSONObject().put("text", prompt));
            } else {
                parts.put(new JSONObject().put("text", "حلّل هذه الصورة واشرح محتواها بالعربية بوضوح."));
            }
            parts.put(new JSONObject().put("inlineData", new JSONObject()
                    .put("mimeType", mimeType == null ? "image/jpeg" : mimeType)
                    .put("data", Base64.encodeToString(imageBytes, Base64.NO_WRAP))));

            JSONObject userContent = new JSONObject()
                    .put("role", "user")
                    .put("parts", parts);

            List<JSONObject> contents = new java.util.ArrayList<>();
            if (history != null) contents.addAll(history);
            contents.add(userContent);

            String lastError = "";
            for (String model : VISION_MODELS) {
                Result res = callGenerateContent(apiKey.trim(), model, contents, null, false);
                if (res.success) return res;
                lastError = res.error;
            }
            return new Result(false, "", null, "", lastError);
        } catch (Exception e) {
            return new Result(false, "", null, "", e.getMessage());
        }
    }

    public Result transcribeAudio(String apiKey, byte[] audioBytes, String mimeType) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new Result(false, "", null, "", "مفتاح Gemini غير محفوظ");
        }
        try {
            JSONArray parts = new JSONArray();
            parts.put(new JSONObject().put("text",
                    "استمع إلى هذا التسجيل الصوتي واكتب النص المنطوق فقط بالضبط كما قيل (بالعربية أو الدارجة أو اللغة المستخدمة) بدون أي شرح أو إضافات."));
            parts.put(new JSONObject().put("inlineData", new JSONObject()
                    .put("mimeType", mimeType == null ? "audio/mp4" : mimeType)
                    .put("data", Base64.encodeToString(audioBytes, Base64.NO_WRAP))));

            List<JSONObject> contents = Arrays.asList(
                    new JSONObject().put("role", "user").put("parts", parts)
            );
            String lastError = "";
            for (String model : CHAT_MODELS) {
                Result res = callGenerateContent(apiKey.trim(), model, contents, null, false);
                if (res.success) return res;
                lastError = res.error;
            }
            return new Result(false, "", null, "", lastError);
        } catch (Exception e) {
            return new Result(false, "", null, "", e.getMessage());
        }
    }

    public Result generateSpeech(String apiKey, String text) {
        if (apiKey == null || apiKey.trim().isEmpty() || text == null || text.trim().isEmpty()) {
            return new Result(false, "", null, "", "لا يوجد مفتاح أو نص");
        }
        String lastError = "";
        for (String model : TTS_MODELS) {
            try {
                JSONObject voiceCfg = "gemini-2.5-flash-preview-tts".equals(model)
                        ? new JSONObject().put("prebuiltVoiceConfig", new JSONObject().put("voiceName", "Kore"))
                        : new JSONObject().put("voice", "Kore");

                JSONObject body = new JSONObject();
                body.put("contents", new JSONArray().put(
                        new JSONObject().put("parts", new JSONArray().put(
                                new JSONObject().put("text", text.trim())))));
                body.put("generationConfig", new JSONObject()
                        .put("responseModalities", new JSONArray().put("AUDIO"))
                        .put("speechConfig", new JSONObject().put("voiceConfig", voiceCfg)));

                String url = BASE_URL + model + ":generateContent?key=" + apiKey.trim();
                Request req = new Request.Builder()
                        .url(url)
                        .post(RequestBody.create(body.toString(), JSON_TYPE))
                        .build();

                try (Response resp = client.newCall(req).execute()) {
                    String respStr = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        lastError = "HTTP " + resp.code() + ": " + extractErr(respStr);
                        continue;
                    }
                    JSONObject json = new JSONObject(respStr);
                    JSONArray candidates = json.optJSONArray("candidates");
                    if (candidates != null && candidates.length() > 0) {
                        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
                        if (content != null) {
                            JSONArray respParts = content.optJSONArray("parts");
                            if (respParts != null) {
                                for (int i = 0; i < respParts.length(); i++) {
                                    JSONObject p = respParts.getJSONObject(i);
                                    if (p.has("inlineData")) {
                                        JSONObject inline = p.getJSONObject("inlineData");
                                        String b64 = inline.optString("data", "");
                                        String mime = inline.optString("mimeType", "audio/L16;rate=24000");
                                        if (!b64.isEmpty()) {
                                            return new Result(true, mime, Base64.decode(b64, Base64.DEFAULT), model, "");
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                lastError = e.getMessage();
            }
        }
        return new Result(false, "", null, "", lastError);
    }

    public Result generateImage(String apiKey, String prompt, byte[] refImage) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new Result(false, "", null, "", "مفتاح Gemini غير محفوظ");
        }
        try {
            JSONArray parts = new JSONArray();
            parts.put(new JSONObject().put("text", prompt));
            if (refImage != null && refImage.length > 0) {
                parts.put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", Base64.encodeToString(refImage, Base64.NO_WRAP))));
            }
            List<JSONObject> contents = Arrays.asList(
                    new JSONObject().put("role", "user").put("parts", parts)
            );
            String lastError = "";
            for (String model : IMAGE_GEN_MODELS) {
                Result res = callGenerateContent(apiKey.trim(), model, contents, null, true);
                if (res.success && (res.imageBytes != null || !res.text.isEmpty())) return res;
                lastError = res.error;
            }
            return new Result(false, "", null, "",
                    "تعذر إنشاء الصورة: " + lastError);
        } catch (Exception e) {
            return new Result(false, "", null, "", e.getMessage());
        }
    }

    public String testKey(String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) return "غير مضبوط";
        try {
            JSONArray parts = new JSONArray().put(new JSONObject().put("text", "قل: تم"));
            List<JSONObject> contents = Arrays.asList(new JSONObject().put("role", "user").put("parts", parts));
            Result res = callGenerateContent(apiKey.trim(), CHAT_MODELS.get(0), contents, null, false);
            if (res.success) return "يعمل بنجاح (" + res.modelUsed + ")";
            return "فشل: " + res.error;
        } catch (Exception e) {
            return "خطأ: " + e.getMessage();
        }
    }

    public String testAllKeys(KeyVault vault) {
        List<String> keys = vault.getGeminiKeys();
        if (keys.isEmpty()) return "لا توجد مفاتيح Gemini محفوظة.";
        int active = vault.getActiveGeminiIndex();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i);
            String mask = k.length() > 6 ? ("..." + k.substring(k.length() - 5)) : k;
            String mark = (i == active) ? " [النشط]" : "";
            sb.append("  • مفتاح ").append(i + 1).append(" (").append(mask).append(")").append(mark)
                    .append(": ").append(testKey(k)).append("\n");
        }
        return sb.toString().trim();
    }

    private Result callGenerateContent(String apiKey, String model, List<JSONObject> contents,
                                       String systemInstruction, boolean wantImageOutput) {
        try {
            JSONObject body = new JSONObject();
            JSONArray contentsArr = new JSONArray();
            for (JSONObject c : contents) contentsArr.put(c);
            body.put("contents", contentsArr);

            if (systemInstruction != null && !systemInstruction.trim().isEmpty()) {
                body.put("systemInstruction", new JSONObject()
                        .put("parts", new JSONArray().put(new JSONObject().put("text", systemInstruction))));
            }

            if (wantImageOutput) {
                body.put("generationConfig", new JSONObject()
                        .put("responseModalities", new JSONArray().put("TEXT").put("IMAGE")));
            }

            String url = BASE_URL + model + ":generateContent?key=" + apiKey;
            Request req = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(body.toString(), JSON_TYPE))
                    .build();

            try (Response resp = client.newCall(req).execute()) {
                String respStr = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    return new Result(false, "", null, model, "HTTP " + resp.code() + ": " + extractErr(respStr));
                }
                JSONObject json = new JSONObject(respStr);
                JSONArray candidates = json.optJSONArray("candidates");
                if (candidates == null || candidates.length() == 0) {
                    return new Result(false, "", null, model, "لم يرجع النموذج أي رد");
                }
                JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
                if (content == null) {
                    return new Result(false, "", null, model, "محتوى الرد فارغ");
                }
                JSONArray respParts = content.optJSONArray("parts");
                StringBuilder textOut = new StringBuilder();
                byte[] imgOut = null;
                if (respParts != null) {
                    for (int i = 0; i < respParts.length(); i++) {
                        JSONObject part = respParts.getJSONObject(i);
                        if (part.has("text")) textOut.append(part.getString("text"));
                        if (part.has("inlineData")) {
                            String b64 = part.getJSONObject("inlineData").optString("data", "");
                            if (!b64.isEmpty()) imgOut = Base64.decode(b64, Base64.DEFAULT);
                        }
                    }
                }
                return new Result(true, textOut.toString().trim(), imgOut, model, "");
            }
        } catch (Exception e) {
            return new Result(false, "", null, model, e.getMessage());
        }
    }

    private String extractErr(String jsonStr) {
        try {
            JSONObject obj = new JSONObject(jsonStr);
            if (obj.has("error")) {
                return obj.getJSONObject("error").optString("message", jsonStr);
            }
        } catch (Exception ignored) {}
        return jsonStr.length() > 140 ? jsonStr.substring(0, 140) : jsonStr;
    }
}
