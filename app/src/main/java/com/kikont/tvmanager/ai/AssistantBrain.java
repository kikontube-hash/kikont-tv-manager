package com.kikont.tvmanager.ai;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import com.kikont.tvmanager.search.ImageSearchManager;
import com.kikont.tvmanager.security.KeyVault;
import com.kikont.tvmanager.tools.BoxDoctorTool;
import com.kikont.tvmanager.tools.TvBoxTools;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AssistantBrain {

    public static final String ACTION_SMART_REMINDER = "com.kikont.tvmanager.SMART_REMINDER";
    public static final String EXTRA_REMINDER_NOTE = "reminder_note";

    public static class BrainResponse {
        public final String replyText;
        public final List<ImageSearchManager.ImageItem> images;
        public final byte[] generatedImage;
        public final String modelInfo;

        public BrainResponse(String replyText, List<ImageSearchManager.ImageItem> images,
                             byte[] generatedImage, String modelInfo) {
            this.replyText = replyText;
            this.images = images;
            this.generatedImage = generatedImage;
            this.modelInfo = modelInfo;
        }
    }

    private static final List<JSONObject> sharedHistory = new ArrayList<>();
    private static volatile BrainResponse lastResponse;
    private static final Handler reminderHandler = new Handler(Looper.getMainLooper());

    private final Context ctx;
    private final KeyVault vault;
    private final GeminiClient gemini = new GeminiClient();
    private final GroqClient groq = new GroqClient();
    private final ImageSearchManager imageSearch = new ImageSearchManager();

    public AssistantBrain(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.vault = new KeyVault(this.ctx);
    }

    public static BrainResponse getLastResponse() {
        return lastResponse;
    }

    public void resetConversation() {
        synchronized (sharedHistory) {
            sharedHistory.clear();
        }
        lastResponse = null;
    }

    public BrainResponse processVoiceFile(File audioFile, String mimeType) {
        String transcript = "";
        if (vault.hasGroqKey()) {
            transcript = groq.transcribeAudioWithRotation(vault, audioFile, mimeType);
        }
        if (transcript.isEmpty() && vault.hasGeminiKey()) {
            byte[] bytes = readFileBytes(audioFile);
            if (bytes != null) {
                GeminiClient.Result res = gemini.transcribeAudioWithRotation(vault, bytes, mimeType);
                if (res.success) transcript = res.text;
            }
        }
        if (transcript.trim().isEmpty()) {
            BrainResponse err = new BrainResponse("لم أستطع سماع الصوت بوضوح. جرب التحدث مرة أخرى.",
                    new ArrayList<>(), null, "");
            lastResponse = err;
            return err;
        }
        BrainResponse reply = processText(transcript, null, null);
        BrainResponse combined = new BrainResponse("🎤 «" + transcript + "»\n\n" + reply.replyText,
                reply.images, reply.generatedImage, reply.modelInfo);
        lastResponse = combined;
        return combined;
    }

    public BrainResponse processText(String userMessage, byte[] attachedImageBytes, String attachedMime) {
        if (!vault.hasGeminiKey() && !vault.hasGroqKey()) {
            BrainResponse err = new BrainResponse("يرجى إضافة مفتاح Gemini (أو Groq) أولاً من «🔑 المفاتيح (API)» أو من الهاتف.",
                    new ArrayList<>(), null, "");
            lastResponse = err;
            return err;
        }

        if (!vault.isContinuousChat()) {
            synchronized (sharedHistory) {
                sharedHistory.clear();
            }
        }

        String systemPrompt = buildSystemPrompt();
        GeminiClient.Result res;

        if (attachedImageBytes != null && attachedImageBytes.length > 0) {
            List<JSONObject> snapshot;
            synchronized (sharedHistory) {
                snapshot = new ArrayList<>(sharedHistory);
            }
            res = gemini.analyzeImageWithRotation(vault, attachedImageBytes, attachedMime, userMessage, snapshot);
            if (!res.success && vault.hasGroqKey()) {
                res = groq.analyzeImageWithRotation(vault, attachedImageBytes, attachedMime, userMessage);
            }
        } else {
            try {
                List<JSONObject> snapshot;
                synchronized (sharedHistory) {
                    JSONObject userTurn = new JSONObject()
                            .put("role", "user")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", userMessage)));
                    sharedHistory.add(userTurn);
                    while (sharedHistory.size() > 16) sharedHistory.remove(0);
                    snapshot = new ArrayList<>(sharedHistory);
                }

                res = gemini.chatWithRotation(vault, snapshot, systemPrompt);
                if (!res.success && vault.hasGroqKey()) {
                    res = groq.chatFallbackWithRotation(vault, userMessage, systemPrompt);
                }
            } catch (Exception e) {
                res = new GeminiClient.Result(false, "", null, "", e.getMessage());
            }
        }

        if (!res.success) {
            BrainResponse err = new BrainResponse("تعذر الاتصال بالذكاء الاصطناعي:\n" + res.error,
                    new ArrayList<>(), null, "");
            lastResponse = err;
            return err;
        }

        if (vault.isContinuousChat() && attachedImageBytes == null) {
            synchronized (sharedHistory) {
                try {
                    sharedHistory.add(new JSONObject()
                            .put("role", "model")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", res.text))));
                } catch (Exception ignored) {}
            }
        }

        BrainResponse finalRes = parseAndExecuteCommands(res.text, res.modelUsed);
        lastResponse = finalRes;
        return finalRes;
    }

    private BrainResponse parseAndExecuteCommands(String rawText, String modelInfo) {
        List<ImageSearchManager.ImageItem> foundImages = new ArrayList<>();
        StringBuilder extraLog = new StringBuilder();

        Pattern pattern = Pattern.compile("\\[CMD\\](.*?)\\[/CMD\\]", Pattern.DOTALL);
        Matcher matcher = pattern.matcher(rawText);
        while (matcher.find()) {
            String jsonStr = matcher.group(1).trim();
            try {
                JSONObject cmd = new JSONObject(jsonStr);
                String action = cmd.optString("action", "");
                switch (action) {
                    case "volume":
                        extraLog.append("\n🔊 ").append(
                                BoxDoctorTool.adjustVolume(ctx, cmd.optString("mode", "up"), cmd.optInt("value", 50)));
                        break;
                    case "open_app":
                        extraLog.append("\n📱 ").append(
                                BoxDoctorTool.launchAppByName(ctx, cmd.optString("name", "")));
                        break;
                    case "youtube":
                        extraLog.append("\n▶️ ").append(
                                BoxDoctorTool.openYouTubeSearch(ctx, cmd.optString("query", "")));
                        break;
                    case "box_health":
                        extraLog.append("\n").append(BoxDoctorTool.getDeviceHealthReport(ctx));
                        break;
                    case "boost_ram":
                        extraLog.append("\n").append(TvBoxTools.boostBoxRam(ctx));
                        break;
                    case "speed_test":
                        extraLog.append("\n").append(TvBoxTools.testInternetSpeed());
                        break;
                    case "sleep_timer":
                        extraLog.append("\n⏱️ ").append(
                                BoxDoctorTool.scheduleSleepTimer(ctx, cmd.optInt("minutes", 30)));
                        break;
                    case "reminder":
                        int mins = Math.max(1, cmd.optInt("minutes", 10));
                        String note = cmd.optString("note", "تذكير من المساعد");
                        scheduleReminder(mins, note);
                        extraLog.append("\n⏰ تم ضبط التذكير بعد ").append(mins).append(" دقيقة: ").append(note);
                        break;
                    case "weather":
                        extraLog.append("\n").append(
                                TvBoxTools.getWeather(cmd.optString("city", vault.getCity())));
                        break;
                    case "remember":
                        vault.addMemory(cmd.optString("note", ""));
                        extraLog.append("\n🧠 تم الحفظ في الذاكرة.");
                        break;
                    case "search_images":
                        foundImages.addAll(imageSearch.searchImages(cmd.optString("query", ""), vault.getSerperKey()));
                        break;
                }
            } catch (Exception ignored) {}
        }

        String cleanReply = matcher.replaceAll("").trim();
        if (!extraLog.toString().isEmpty()) {
            cleanReply = (cleanReply.isEmpty() ? "" : cleanReply + "\n") + extraLog.toString().trim();
        }
        return new BrainResponse(cleanReply, foundImages, null, modelInfo);
    }

    private void scheduleReminder(int minutes, String note) {
        reminderHandler.postDelayed(() -> {
            Intent ri = new Intent(ACTION_SMART_REMINDER);
            ri.setPackage(ctx.getPackageName());
            ri.putExtra(EXTRA_REMINDER_NOTE, note);
            ctx.sendBroadcast(ri);
        }, minutes * 60L * 1000L);
    }

    private String buildSystemPrompt() {
        String memories = vault.getMemoriesSummary();
        String apps = BoxDoctorTool.getInstalledAppsSummary(ctx);
        String userName = vault.getUserName();
        boolean friendly = vault.isFriendlyCompanionMode();

        String persona = friendly
                ? "أنت «كيكو»، الصديق الذكي والمسلي على تلفاز المستخدم! تتحدث بالدارجة المغربية والعربية بأسلوب دافئ، ممتع، وطبيعي كأنك صديق جالس معه في الصالون: تحكي القصص، تلعب المسابقات والألغاز، تقترح أفلاماً ومحتوى ممتعاً، وتساعده في إدارة التلفاز. "
                : "أنت «Kikont TV Manager»، مساعد صوتي عملي وذكي لإدارة التلفاز بالإجابات المباشرة والمفيدة. ";

        return persona
                + (userName.isEmpty() ? "" : "اسم صديقك المستخدم: " + userName + ".\n")
                + "المدينة الحالية: " + vault.getCity() + "\n"
                + (memories.isEmpty() ? "" : "معلومات محفوظة عن صديقك:\n" + memories + "\n")
                + (apps.isEmpty() ? "" : "التطبيقات المثبتة: " + apps + "\n")
                + "\nإذا طلب المستخدم إجراءً على التلفاز، أضف في نهاية ردك وسماً أو أكثر من:\n"
                + "[CMD]{\"action\":\"volume\",\"mode\":\"up|down|mute|set\",\"value\":50}[/CMD]\n"
                + "[CMD]{\"action\":\"open_app\",\"name\":\"اسم التطبيق\"}[/CMD]\n"
                + "[CMD]{\"action\":\"youtube\",\"query\":\"موضوع البحث\"}[/CMD]\n"
                + "[CMD]{\"action\":\"box_health\"}[/CMD]\n"
                + "[CMD]{\"action\":\"boost_ram\"}[/CMD]\n"
                + "[CMD]{\"action\":\"speed_test\"}[/CMD]\n"
                + "[CMD]{\"action\":\"sleep_timer\",\"minutes\":30}[/CMD]\n"
                + "[CMD]{\"action\":\"reminder\",\"minutes\":15,\"note\":\"عنوان التذكير\"}[/CMD]\n"
                + "[CMD]{\"action\":\"weather\",\"city\":\"المدينة\"}[/CMD]\n"
                + "[CMD]{\"action\":\"remember\",\"note\":\"المعلومة\"}[/CMD]\n"
                + "[CMD]{\"action\":\"search_images\",\"query\":\"اسم المكان بالعربية كاملاً\"}[/CMD]\n"
                + "لا تضع وسوم [CMD] إلا عند الحاجة لتنفيذ أمر.";
    }

    private byte[] readFileBytes(File file) {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) baos.write(buf, 0, n);
            return baos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }
}
