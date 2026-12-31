package com.kikont.tvmanager.ui;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.kikont.tvmanager.security.KeyVault;
import com.kikont.tvmanager.security.QrCompanionServer;
import com.kikont.tvmanager.tools.BoxDoctorTool;
import com.kikont.tvmanager.tools.VoiceRecorderHelper;

import java.io.File;
import java.io.InputStream;
import java.net.URLEncoder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

public class PhoneRemoteActivity extends AppCompatActivity {

    private KeyVault vault;
    private VoiceRecorderHelper voice;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build();

    private LinearLayout pairCard, controlContainer;
    private EditText ipEdit, pinEdit, cmdEdit, gEdit, sEdit, qEdit, cityEdit;
    private TextView pairStatus, voiceResultBox, keyResultBox;
    private Button bigMicBtn;
    private ObjectAnimator micPulseAnim;

    private final ActivityResultLauncher<String> micPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), g -> {
                if (g) toggleDirectVoice();
                else Toast.makeText(this, "يجب السماح بالميكروفون للتحدث مباشرة", Toast.LENGTH_SHORT).show();
            });

    private final ActivityResultLauncher<String[]> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) uploadFileToTv(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        vault = new KeyVault(this);
        voice = new VoiceRecorderHelper(this);
        buildUi();
        updatePairingState();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 28);

        TextView title = new TextView(this);
        title.setText("📱 ريموت والميكروفون المباشر للتلفاز");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        root.addView(title);

        pairCard = makeCard();
        pairStatus = new TextView(this);
        pairStatus.setTextColor(Color.parseColor("#FACC15"));
        pairStatus.setText("ابحث عن التلفاز تلقائياً أو أدخل IP وPIN (مرة واحدة فقط):");
        pairCard.addView(pairStatus);

        Button scanBtn = makeBtn("🔍 بحث تلقائي عن التلفاز في الشبكة", "#38BDF8", "#0F172A");
        scanBtn.setOnClickListener(v -> discoverTvOnWifi());
        pairCard.addView(scanBtn);

        ipEdit = makeInput("عنوان IP التلفاز (مثلاً 192.168.1.15)");
        ipEdit.setText(vault.getPairedTvIp());
        pairCard.addView(ipEdit);

        pinEdit = makeInput("رمز PIN الظاهر على التلفاز (4 أرقام)");
        pinEdit.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        pairCard.addView(pinEdit);

        Button pairBtn = makeBtn("🔗 اقتران دائم بالتلفاز", "#22C55E", "#0F172A");
        pairBtn.setOnClickListener(v -> doPairWithTv());
        pairCard.addView(pairBtn);
        root.addView(pairCard);

        controlContainer = new LinearLayout(this);
        controlContainer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout micCard = makeCard();
        bigMicBtn = new Button(this);
        bigMicBtn.setText("🎤 اضغط للتحدث وتنفيذ الأمر");
        bigMicBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        bigMicBtn.setPadding(24, 36, 24, 36);
        styleMicButton("#0284C7", "#7DD3FC", "#FFFFFF");
        bigMicBtn.setOnClickListener(v -> toggleDirectVoice());
        micCard.addView(bigMicBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        voiceResultBox = new TextView(this);
        voiceResultBox.setTextColor(Color.WHITE);
        voiceResultBox.setPadding(8, 12, 8, 4);
        voiceResultBox.setVisibility(View.GONE);
        micCard.addView(voiceResultBox);

        cmdEdit = makeInput("أو اكتب هنا ليظهر فوراً على التلفاز...");
        cmdEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                sendLiveTyping("cmd", s.toString());
            }
        });
        micCard.addView(cmdEdit);

        Button sendCmdBtn = makeBtn("🚀 إرسال النص للتلفاز", "#22C55E", "#0F172A");
        sendCmdBtn.setOnClickListener(v -> {
            String t = cmdEdit.getText().toString().trim();
            if (t.isEmpty()) return;
            cmdEdit.setText("");
            postForm("/api/command", "cmd=" + enc(t), null);
        });
        micCard.addView(sendCmdBtn);
        controlContainer.addView(micCard);

        LinearLayout remoteCard = makeCard();
        TextView rTitle = new TextView(this);
        rTitle.setText("🎮 أزرار التحكم عن بعد");
        rTitle.setTextColor(Color.WHITE);
        rTitle.setPadding(0, 0, 0, 10);
        remoteCard.addView(rTitle);

        remoteCard.addView(makeRemoteRow(new String[]{"", "▲", ""}, new String[]{"", "DPAD_UP", ""}));
        remoteCard.addView(makeRemoteRow(new String[]{"◀", "OK", "▶"}, new String[]{"DPAD_LEFT", "DPAD_CENTER", "DPAD_RIGHT"}));
        remoteCard.addView(makeRemoteRow(new String[]{"", "▼", ""}, new String[]{"", "DPAD_DOWN", ""}));
        remoteCard.addView(makeRemoteRow(new String[]{"↩️ رجوع", "🏠 الرئيسية", "⏯️"}, new String[]{"BACK", "HOME", "PLAY_PAUSE"}));
        remoteCard.addView(makeRemoteRow(new String[]{"🔉 -", "🔇 كتم", "🔊 +"}, new String[]{"VOL_DOWN", "MUTE", "VOL_UP"}));
        controlContainer.addView(remoteCard);

        LinearLayout fileCard = makeCard();
        Button sendFileBtn = makeBtn("📁 إرسال ملف / صورة / APK للتلفاز", "#38BDF8", "#0F172A");
        sendFileBtn.setOnClickListener(v -> filePickerLauncher.launch(new String[]{"*/*"}));
        fileCard.addView(sendFileBtn);
        controlContainer.addView(fileCard);

        LinearLayout keysCard = makeCard();
        gEdit = makeInput("الصق مفتاح Gemini هنا");
        gEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        sEdit = makeInput("الصق مفتاح Serper (اختياري)");
        sEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        qEdit = makeInput("الصق مفتاح Groq (اختياري)");
        qEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        cityEdit = makeInput("المدينة (مثلاً Casablanca)");
        keysCard.addView(gEdit);
        keysCard.addView(sEdit);
        keysCard.addView(qEdit);
        keysCard.addView(cityEdit);

        LinearLayout kRow = new LinearLayout(this);
        Button saveK = makeBtn("💾 حفظ المفاتيح", "#22C55E", "#0F172A");
        saveK.setOnClickListener(v -> {
            String body = "gemini=" + enc(gEdit.getText().toString())
                    + "&serper=" + enc(sEdit.getText().toString())
                    + "&groq=" + enc(qEdit.getText().toString())
                    + "&city=" + enc(cityEdit.getText().toString());
            postForm("/api/keys", body, res -> {
                gEdit.setText(""); sEdit.setText(""); qEdit.setText("");
                keyResultBox.setText(res);
            });
        });
        kRow.addView(saveK, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button testK = makeBtn("🔍 فحص الصلاحية", "#38BDF8", "#0F172A");
        testK.setOnClickListener(v -> {
            keyResultBox.setText("⏳ جارٍ الفحص...");
            postForm("/api/test_keys", "", res -> keyResultBox.setText(res));
        });
        kRow.addView(testK, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        keysCard.addView(kRow);

        keyResultBox = new TextView(this);
        keyResultBox.setTextColor(Color.parseColor("#86EFAC"));
        keyResultBox.setPadding(6, 10, 6, 4);
        keysCard.addView(keyResultBox);
        controlContainer.addView(keysCard);

        Button unpairBtn = makeBtn("🔓 تغيير التلفاز / إعادة الاقتران", "#7F1D1D", "#FFFFFF");
        unpairBtn.setOnClickListener(v -> {
            vault.setPairedTvInfo("", "");
            updatePairingState();
        });
        controlContainer.addView(unpairBtn);

        root.addView(controlContainer);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void updatePairingState() {
        boolean paired = !vault.getPairedTvIp().isEmpty() && !vault.getPairedTvToken().isEmpty();
        pairCard.setVisibility(paired ? View.GONE : View.VISIBLE);
        controlContainer.setVisibility(paired ? View.VISIBLE : View.GONE);
        if (paired) refreshTvStatus();
    }

    private void discoverTvOnWifi() {
        pairStatus.setText("⏳ جارٍ البحث عن التلفاز في شبكة Wi-Fi...");
        String myIp = BoxDoctorTool.getLocalIpAddress();
        int lastDot = myIp.lastIndexOf('.');
        if (lastDot <= 0) {
            pairStatus.setText("⚠️ تأكد من اتصالك بنفس شبكة Wi-Fi للتلفاز");
            return;
        }
        String subnet = myIp.substring(0, lastDot + 1);
        AtomicBoolean found = new AtomicBoolean(false);
        ExecutorService scanPool = Executors.newFixedThreadPool(40);
        OkHttpClient fastClient = new OkHttpClient.Builder()
                .connectTimeout(350, TimeUnit.MILLISECONDS)
                .readTimeout(500, TimeUnit.MILLISECONDS)
                .build();

        for (int i = 1; i <= 254; i++) {
            final String candidate = subnet + i;
            scanPool.execute(() -> {
                if (found.get()) return;
                try {
                    Request r = new Request.Builder()
                            .url("http://" + candidate + ":" + QrCompanionServer.PORT + "/api/ping")
                            .get().build();
                    try (Response resp = fastClient.newCall(r).execute()) {
                        if (resp.isSuccessful() && resp.body() != null) {
                            String txt = resp.body().string();
                            if (txt.startsWith("KIKONT_TV|")) {
                                found.set(true);
                                String model = txt.substring(10);
                                mainHandler.post(() -> {
                                    ipEdit.setText(candidate);
                                    pairStatus.setText("✅ تم العثور على التلفاز: " + model + " (" + candidate + ")");
                                });
                            }
                        }
                    }
                } catch (Exception ignored) {}
            });
        }
        scanPool.shutdown();
        executor.execute(() -> {
            try {
                scanPool.awaitTermination(4, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            if (!found.get()) {
                mainHandler.post(() -> pairStatus.setText("⚠️ لم يُعثر تلقائياً — تأكد من فتح التطبيق على التلفاز وأدخل IP الظاهر فيه."));
            }
        });
    }

    private void doPairWithTv() {
        String ip = ipEdit.getText().toString().trim();
        String pin = pinEdit.getText().toString().trim();
        if (ip.isEmpty() || pin.isEmpty()) {
            Toast.makeText(this, "أدخل IP التلفاز ورمز PIN", Toast.LENGTH_SHORT).show();
            return;
        }
        executor.execute(() -> {
            try {
                Request req = new Request.Builder()
                        .url("http://" + ip + ":" + QrCompanionServer.PORT + "/api/pair")
                        .post(RequestBody.create("pin=" + enc(pin), MediaType.parse("application/x-www-form-urlencoded")))
                        .build();
                try (Response resp = http.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    mainHandler.post(() -> {
                        if (resp.isSuccessful() && !body.isEmpty()) {
                            vault.setPairedTvInfo(ip, body.trim());
                            updatePairingState();
                            Toast.makeText(this, "✅ تم الاقتران الدائم بالتلفاز!", Toast.LENGTH_SHORT).show();
                        } else {
                            pairStatus.setText("❌ رمز PIN غير صحيح أو التطبيق مغلق على التلفاز");
                        }
                    });
                }
            } catch (Exception e) {
                mainHandler.post(() -> pairStatus.setText("❌ تعذر الاتصال بـ " + ip));
            }
        });
    }

    private void toggleDirectVoice() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }

        if (!voice.isRecording()) {
            if (voice.startRecording()) {
                bigMicBtn.setText("⏹️ جارٍ التسجيل... اضغط للإرسال والتنفيذ");
                styleMicButton("#DC2626", "#FCA5A5", "#FFFFFF");
                startMicPulse();
            } else {
                Toast.makeText(this, "تعذر فتح ميكروفون الهاتف", Toast.LENGTH_SHORT).show();
            }
        } else {
            stopMicPulse();
            File f = voice.stopRecording();
            if (f == null) {
                resetMicButton();
                return;
            }
            bigMicBtn.setText("⏳ جارٍ الإرسال والتنفيذ على التلفاز...");
            styleMicButton("#D97706", "#FEF08A", "#0F172A");

            executor.execute(() -> {
                try {
                    String url = "http://" + vault.getPairedTvIp() + ":" + QrCompanionServer.PORT + "/api/upload_audio";
                    Request req = new Request.Builder()
                            .url(url)
                            .addHeader("X-Pair-Token", vault.getPairedTvToken())
                            .addHeader("X-File-Name", "voice.m4a")
                            .post(RequestBody.create(f, MediaType.parse("audio/mp4")))
                            .build();
                    try (Response resp = http.newCall(req).execute()) {
                        String reply = resp.body() != null ? resp.body().string() : "";
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                        mainHandler.post(() -> {
                            voiceResultBox.setVisibility(View.VISIBLE);
                            voiceResultBox.setText(reply);
                            bigMicBtn.setText("✅ تم التنفيذ! اضغط للتحدث مجدداً");
                            styleMicButton("#16A34A", "#86EFAC", "#0F172A");
                            mainHandler.postDelayed(this::resetMicButton, 2600);
                        });
                    }
                } catch (Exception e) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                    mainHandler.post(() -> {
                        Toast.makeText(this, "تعذر الإرسال للتلفاز", Toast.LENGTH_SHORT).show();
                        resetMicButton();
                    });
                }
            });
        }
    }

    private void resetMicButton() {
        bigMicBtn.setText("🎤 اضغط للتحدث وتنفيذ الأمر");
        styleMicButton("#0284C7", "#7DD3FC", "#FFFFFF");
    }

    private void styleMicButton(String fillHex, String borderHex, String textHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(28f);
        gd.setStroke(5, Color.parseColor(borderHex));
        bigMicBtn.setBackground(gd);
        bigMicBtn.setTextColor(Color.parseColor(textHex));
    }

    private void startMicPulse() {
        stopMicPulse();
        micPulseAnim = ObjectAnimator.ofPropertyValuesHolder(
                bigMicBtn,
                PropertyValuesHolder.ofFloat("scaleX", 1.0f, 1.04f),
                PropertyValuesHolder.ofFloat("scaleY", 1.0f, 1.04f));
        micPulseAnim.setDuration(450);
        micPulseAnim.setRepeatCount(ValueAnimator.INFINITE);
        micPulseAnim.setRepeatMode(ValueAnimator.REVERSE);
        micPulseAnim.start();
    }

    private void stopMicPulse() {
        if (micPulseAnim != null) {
            micPulseAnim.cancel();
            micPulseAnim = null;
        }
        bigMicBtn.setScaleX(1.0f);
        bigMicBtn.setScaleY(1.0f);
    }

    private void sendLiveTyping(String target, String text) {
        postForm("/api/typing", "target=" + target + "&text=" + enc(text), null);
    }

    private void refreshTvStatus() {
        executor.execute(() -> {
            try {
                Request req = new Request.Builder()
                        .url("http://" + vault.getPairedTvIp() + ":" + QrCompanionServer.PORT + "/api/status")
                        .addHeader("X-Pair-Token", vault.getPairedTvToken())
                        .get().build();
                try (Response resp = http.newCall(req).execute()) {
                    if (resp.isSuccessful() && resp.body() != null) {
                        String s = resp.body().string();
                        mainHandler.post(() -> keyResultBox.setText(s));
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    private void uploadFileToTv(Uri uri) {
        String name = getFileName(uri);
        Toast.makeText(this, "⏳ جارٍ إرسال " + name + "...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                RequestBody streamBody = new RequestBody() {
                    @Override public MediaType contentType() { return MediaType.parse("application/octet-stream"); }
                    @Override public void writeTo(BufferedSink sink) throws java.io.IOException {
                        try (InputStream is = getContentResolver().openInputStream(uri)) {
                            if (is == null) return;
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = is.read(buf)) != -1) sink.write(buf, 0, n);
                        }
                    }
                };
                Request req = new Request.Builder()
                        .url("http://" + vault.getPairedTvIp() + ":" + QrCompanionServer.PORT + "/api/upload_file")
                        .addHeader("X-Pair-Token", vault.getPairedTvToken())
                        .addHeader("X-File-Name", enc(name))
                        .post(streamBody)
                        .build();
                try (Response resp = http.newCall(req).execute()) {
                    String out = resp.body() != null ? resp.body().string() : "تم";
                    mainHandler.post(() -> Toast.makeText(this, out, Toast.LENGTH_LONG).show());
                }
            } catch (Exception e) {
                mainHandler.post(() -> Toast.makeText(this, "فشل إرسال الملف", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private String getFileName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return "file_" + System.currentTimeMillis();
    }

    private interface StrCb { void onRes(String s); }

    private void postForm(String path, String formBody, StrCb cb) {
        String ip = vault.getPairedTvIp();
        String tok = vault.getPairedTvToken();
        if (ip.isEmpty() || tok.isEmpty()) return;
        executor.execute(() -> {
            try {
                Request req = new Request.Builder()
                        .url("http://" + ip + ":" + QrCompanionServer.PORT + path)
                        .addHeader("X-Pair-Token", tok)
                        .post(RequestBody.create(formBody, MediaType.parse("application/x-www-form-urlencoded")))
                        .build();
                try (Response resp = http.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (resp.code() == 403) {
                        mainHandler.post(() -> {
                            vault.setPairedTvInfo(ip, "");
                            updatePairingState();
                        });
                    } else if (cb != null) {
                        mainHandler.post(() -> cb.onRes(body));
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    private LinearLayout makeRemoteRow(String[] labels, String[] keys) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(6, 6, 6, 6);
            if (labels[i].isEmpty()) {
                row.addView(new View(this), lp);
            } else {
                String k = keys[i];
                Button b = makeBtn(labels[i], "DPAD_CENTER".equals(k) ? "#22C55E" : "#334155",
                        "DPAD_CENTER".equals(k) ? "#0F172A" : "#FFFFFF");
                b.setOnClickListener(v -> postForm("/api/remote", "key=" + k, null));
                row.addView(b, lp);
            }
        }
        return row;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor("#1E293B"));
        gd.setCornerRadius(18f);
        card.setBackground(gd);
        card.setPadding(18, 18, 18, 18);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 12, 0, 12);
        card.setLayoutParams(lp);
        return card;
    }

    private EditText makeInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(Color.parseColor("#94A3B8"));
        et.setBackgroundColor(Color.parseColor("#0F172A"));
        et.setPadding(16, 14, 16, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 8, 0, 8);
        et.setLayoutParams(lp);
        return et;
    }

    private Button makeBtn(String text, String bgHex, String txtHex) {
        Button b = new Button(this);
        b.setText(text);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(14f);
        b.setBackground(gd);
        b.setTextColor(Color.parseColor(txtHex));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 6, 0, 6);
        b.setLayoutParams(lp);
        return b;
    }

    private String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Exception e) { return ""; }
    }

    @Override
    protected void onDestroy() {
        stopMicPulse();
        voice.destroy();
        super.onDestroy();
    }
}
