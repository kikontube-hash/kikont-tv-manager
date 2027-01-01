package com.kikont.tvremote;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.speech.tts.TextToSpeech;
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
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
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

public class PhoneMainActivity extends AppCompatActivity {

    private static final int TV_PORT = 8765;
    private static final String PREFS = "kikont_remote_prefs";

    private SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(75, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build();

    private MediaRecorder recorder;
    private File currentAudioFile;
    private boolean recording = false;
    private MediaPlayer mediaPlayer;
    private TextToSpeech phoneTts;
    private boolean phoneTtsReady = false;
    private boolean voiceReplyEnabled = true;
    private volatile boolean stopAudioQueue = false;
    private String lastReplyText = "";
    private volatile boolean isReconnecting = false;

    private LinearLayout pairCard, controlContainer;
    private EditText ipEdit, pinEdit, cmdEdit, gEdit, sEdit, qEdit, cityEdit;
    private TextView pairStatus, voiceResultBox, keyResultBox;
    private Button bigMicBtn, voiceToggleBtn, replayBtn, stopPhoneVoiceBtn;
    private ObjectAnimator micPulseAnim;

    private final ActivityResultLauncher<ScanOptions> qrScannerLauncher =
            registerForActivityResult(new ScanContract(), result -> {
                if (result.getContents() != null) {
                    if (!handleScannedOrPasted(result.getContents())) {
                        Toast.makeText(this, "تم مسح: " + result.getContents(), Toast.LENGTH_SHORT).show();
                    }
                }
            });

    private final ActivityResultLauncher<String> micPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) toggleDirectVoice();
                else Toast.makeText(this, "يجب السماح بالميكروفون للتحدث مع التلفاز", Toast.LENGTH_SHORT).show();
            });

    private final ActivityResultLauncher<String[]> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) uploadFileToTv(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        voiceReplyEnabled = prefs.getBoolean("voice_reply", true);
        initPhoneTts();
        buildUi();
        if (!handleDeepLinkIntent(getIntent())) {
            updatePairingState();
        }
    }

    private void initPhoneTts() {
        try {
            phoneTts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS) {
                    int r = phoneTts.setLanguage(new Locale("ar"));
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        phoneTts.setLanguage(Locale.getDefault());
                    }
                    phoneTtsReady = true;
                }
            });
        } catch (Exception ignored) {}
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleDeepLinkIntent(intent);
    }

    private boolean handleDeepLinkIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        return handleScannedOrPasted(intent.getData().toString());
    }

    private boolean handleScannedOrPasted(String rawText) {
        if (rawText == null) return false;
        String raw = rawText.trim();
        if (raw.startsWith("kikont://pair")) {
            Uri data = Uri.parse(raw);
            String ip = data.getQueryParameter("ip");
            String token = data.getQueryParameter("token");
            String pin = data.getQueryParameter("pin");
            if (ip != null && !ip.trim().isEmpty() && token != null && !token.trim().isEmpty()) {
                prefs.edit().putString("tv_ip", ip.trim()).putString("tv_token", token.trim()).apply();
                updatePairingState();
                Toast.makeText(this, "✅ تم الاقتران التلقائي بالتلفاز بنجاح!", Toast.LENGTH_LONG).show();
                return true;
            }
            if (ip != null && !ip.trim().isEmpty()) ipEdit.setText(ip.trim());
            if (pin != null && !pin.trim().isEmpty()) {
                pinEdit.setText(pin.trim());
                doPairWithTv();
                return true;
            }
        }
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            try {
                Uri u = Uri.parse(raw);
                String host = u.getHost();
                String tok = u.getQueryParameter("pair");
                if (host != null && tok != null && !tok.isEmpty()) {
                    prefs.edit().putString("tv_ip", host).putString("tv_token", tok).apply();
                    updatePairingState();
                    Toast.makeText(this, "✅ تم الاقتران الفوري عبر QR!", Toast.LENGTH_LONG).show();
                    return true;
                }
            } catch (Exception ignored) {}
        }
        if (raw.matches("\\d{4,6}")) {
            pinEdit.setText(raw);
            if (!ipEdit.getText().toString().trim().isEmpty()) doPairWithTv();
            else Toast.makeText(this, "تم لصق رمز PIN ✓", Toast.LENGTH_SHORT).show();
            return true;
        }
        return false;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 64, 24, 32);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(sys.left + 24, sys.top + 20, sys.right + 24, sys.bottom + 24);
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("📱 Kikon Remote — صديقك وريموت التلفاز");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setPadding(0, 0, 0, 8);
        root.addView(title);

        pairCard = makeCard();
        pairStatus = new TextView(this);
        pairStatus.setTextColor(Color.parseColor("#FACC15"));
        pairStatus.setText("امسح رمز QR الظاهر على يسار شاشة التلفاز للربط الفوري:");
        pairCard.addView(pairStatus);

        Button qrScanBtn = makeBtn("📷 مسح رمز QR من التلفاز للربط الفوري", "#22C55E", "#0F172A");
        qrScanBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        qrScanBtn.setPadding(20, 26, 20, 26);
        qrScanBtn.setOnClickListener(v -> launchQrScanner());
        pairCard.addView(qrScanBtn);

        Button pasteCodeBtn = makeBtn("📋 لصق كود الربط من الحافظة", "#334155", "#FFFFFF");
        pasteCodeBtn.setOnClickListener(v -> pastePairingCodeFromClipboard());
        pairCard.addView(pasteCodeBtn);

        Button scanBtn = makeBtn("🔍 إعادة البحث عن التلفاز في الشبكة", "#38BDF8", "#0F172A");
        scanBtn.setOnClickListener(v -> discoverTvOnWifi(false));
        pairCard.addView(scanBtn);

        ipEdit = makeInput("عنوان IP التلفاز (يُملأ تلقائياً)");
        ipEdit.setText(prefs.getString("tv_ip", ""));
        pairCard.addView(ipEdit);

        pinEdit = makeInput("أو أدخل رمز PIN الظاهر على يسار التلفاز");
        pinEdit.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        pairCard.addView(pinEdit);

        Button pairBtn = makeBtn("🔗 اقتران يدوي بالتلفاز", "#1E40AF", "#FFFFFF");
        pairBtn.setOnClickListener(v -> doPairWithTv());
        pairCard.addView(pairBtn);
        root.addView(pairCard);

        controlContainer = new LinearLayout(this);
        controlContainer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout micCard = makeCard();
        bigMicBtn = new Button(this);
        bigMicBtn.setText("🎤 اضغط للتحدث مع التلفاز");
        bigMicBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        bigMicBtn.setPadding(24, 38, 24, 38);
        styleMicButton("#0284C7", "#7DD3FC", "#FFFFFF");
        bigMicBtn.setOnClickListener(v -> toggleDirectVoice());
        micCard.addView(bigMicBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout audioControls = new LinearLayout(this);
        audioControls.setOrientation(LinearLayout.HORIZONTAL);
        voiceToggleBtn = makeBtn(voiceReplyEnabled ? "🔊 الصوت بالهاتف: مفعّل" : "🔇 الصوت: مكتوم", "#334155", "#FFFFFF");
        voiceToggleBtn.setOnClickListener(v -> {
            voiceReplyEnabled = !voiceReplyEnabled;
            prefs.edit().putBoolean("voice_reply", voiceReplyEnabled).apply();
            voiceToggleBtn.setText(voiceReplyEnabled ? "🔊 الصوت بالهاتف: مفعّل" : "🔇 الصوت: مكتوم");
            if (!voiceReplyEnabled) stopPlayingAudio();
        });
        audioControls.addView(voiceToggleBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        stopPhoneVoiceBtn = makeBtn("⏹️ إيقاف", "#7F1D1D", "#FFFFFF");
        stopPhoneVoiceBtn.setVisibility(View.GONE);
        stopPhoneVoiceBtn.setOnClickListener(v -> stopPlayingAudio());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f);
        slp.setMargins(6, 6, 0, 6);
        audioControls.addView(stopPhoneVoiceBtn, slp);

        replayBtn = makeBtn("🔊 أعد", "#1E40AF", "#FFFFFF");
        replayBtn.setVisibility(View.GONE);
        replayBtn.setOnClickListener(v -> playLongTtsOnPhone(lastReplyText));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f);
        rlp.setMargins(6, 6, 0, 6);
        audioControls.addView(replayBtn, rlp);
        micCard.addView(audioControls);

        LinearLayout funRow = new LinearLayout(this);
        funRow.setOrientation(LinearLayout.HORIZONTAL);
        Button pStory = makeBtn("📖 قصة", "#1E293B", "#FACC15");
        pStory.setOnClickListener(v -> postForm("/api/command", "cmd=" + enc("احكي ليا قصة مشوقة بالدارجة"), null));
        funRow.addView(pStory, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button pQuiz = makeBtn("🧠 مسابقة", "#1E293B", "#38BDF8");
        pQuiz.setOnClickListener(v -> postForm("/api/command", "cmd=" + enc("لعب معايا مسابقة أسئلة وحزازير"), null));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        qlp.setMargins(6, 6, 6, 6);
        funRow.addView(pQuiz, qlp);

        Button pRam = makeBtn("🧹 تسريع", "#1E293B", "#22C55E");
        pRam.setOnClickListener(v -> postForm("/api/command", "cmd=" + enc("نظف الرام وسرع الصندوق"), null));
        funRow.addView(pRam, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        micCard.addView(funRow);

        voiceResultBox = new TextView(this);
        voiceResultBox.setTextColor(Color.WHITE);
        voiceResultBox.setBackgroundColor(Color.parseColor("#0F172A"));
        voiceResultBox.setPadding(14, 12, 14, 12);
        voiceResultBox.setVisibility(View.GONE);
        micCard.addView(voiceResultBox);

        cmdEdit = makeInput("أو اكتب هنا ليظهر فوراً على شاشة التلفاز...");
        cmdEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                postForm("/api/typing", "target=cmd&text=" + enc(s.toString()), null);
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
        rTitle.setText("🎮 الريموت الكامل");
        rTitle.setTextColor(Color.WHITE);
        rTitle.setPadding(0, 0, 0, 10);
        remoteCard.addView(rTitle);

        remoteCard.addView(makeRemoteRow(new String[]{"", "▲", ""}, new String[]{"", "DPAD_UP", ""}));
        remoteCard.addView(makeRemoteRow(new String[]{"◀", "OK", "▶"}, new String[]{"DPAD_LEFT", "DPAD_CENTER", "DPAD_RIGHT"}));
        remoteCard.addView(makeRemoteRow(new String[]{"", "▼", ""}, new String[]{"", "DPAD_DOWN", ""}));
        remoteCard.addView(makeRemoteRow(new String[]{"↩️ رجوع", "🏠 الرئيسية"}, new String[]{"BACK", "HOME"}));
        remoteCard.addView(makeRemoteRow(new String[]{"🔉 -", "🔇 كتم", "🔊 +"}, new String[]{"VOL_DOWN", "MUTE", "VOL_UP"}));
        controlContainer.addView(remoteCard);

        LinearLayout fileCard = makeCard();
        Button sendFileBtn = makeBtn("📁 إرسال ملف / APK للتلفاز", "#38BDF8", "#0F172A");
        sendFileBtn.setOnClickListener(v -> filePickerLauncher.launch(new String[]{"*/*"}));
        fileCard.addView(sendFileBtn);
        controlContainer.addView(fileCard);

        LinearLayout keysCard = makeCard();
        gEdit = makeInput("أضف مفتاح Gemini جديد (يُضاف مع السابق بدون مسح)");
        gEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        qEdit = makeInput("أضف مفتاح Groq جديد (اختياري)");
        qEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        sEdit = makeInput("مفتاح Serper للصور (اختياري)");
        sEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        cityEdit = makeInput("المدينة (مثلاً Casablanca)");
        keysCard.addView(gEdit);
        keysCard.addView(qEdit);
        keysCard.addView(sEdit);
        keysCard.addView(cityEdit);

        LinearLayout kRow = new LinearLayout(this);
        Button saveK = makeBtn("➕ إضافة وحفظ", "#22C55E", "#0F172A");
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

        Button rotK = makeBtn("🔄 تبديل", "#1E40AF", "#FFFFFF");
        rotK.setOnClickListener(v -> postForm("/api/rotate_key", "", res -> keyResultBox.setText(res)));
        LinearLayout.LayoutParams rotLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f);
        rotLp.setMargins(6, 6, 0, 6);
        kRow.addView(rotK, rotLp);

        Button testK = makeBtn("🔍 فحص الكل", "#38BDF8", "#0F172A");
        testK.setOnClickListener(v -> {
            keyResultBox.setText("⏳ جارٍ فحص جميع المفاتيح...");
            postForm("/api/test_keys", "", res -> keyResultBox.setText(res));
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        tlp.setMargins(6, 6, 0, 6);
        kRow.addView(testK, tlp);
        keysCard.addView(kRow);

        keyResultBox = new TextView(this);
        keyResultBox.setTextColor(Color.parseColor("#86EFAC"));
        keyResultBox.setPadding(6, 10, 6, 4);
        keysCard.addView(keyResultBox);
        controlContainer.addView(keysCard);

        Button copyPairBtn = makeBtn("📋 نسخ كود الربط السريع", "#334155", "#FFFFFF");
        copyPairBtn.setOnClickListener(v -> copyCurrentPairCode());
        controlContainer.addView(copyPairBtn);

        Button unpairBtn = makeBtn("🔓 تغيير التلفاز / إعادة الاقتران", "#7F1D1D", "#FFFFFF");
        unpairBtn.setOnClickListener(v -> {
            prefs.edit().remove("tv_token").apply();
            updatePairingState();
        });
        controlContainer.addView(unpairBtn);

        root.addView(controlContainer);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void launchQrScanner() {
        ScanOptions opts = new ScanOptions();
        opts.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
        opts.setPrompt("وجّه الكاميرا نحو رمز QR الظاهر على يسار شاشة التلفاز");
        opts.setBeepEnabled(true);
        opts.setOrientationLocked(false);
        qrScannerLauncher.launch(opts);
    }

    private void copyCurrentPairCode() {
        String ip = prefs.getString("tv_ip", "");
        String tok = prefs.getString("tv_token", "");
        if (ip.isEmpty() || tok.isEmpty()) return;
        String code = "kikont://pair?ip=" + ip + "&token=" + tok;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("KikontPair", code));
            Toast.makeText(this, "✅ تم نسخ كود الربط السريع!", Toast.LENGTH_SHORT).show();
        }
    }

    private void pastePairingCodeFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                || cm.getPrimaryClip().getItemCount() == 0) {
            Toast.makeText(this, "الحافظة فارغة — انسخ الكود أولاً", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        String raw = cs == null ? "" : cs.toString().trim();
        if (!handleScannedOrPasted(raw)) {
            Toast.makeText(this, "تم اللصق: " + raw, Toast.LENGTH_SHORT).show();
        }
    }

    private void updatePairingState() {
        boolean paired = !prefs.getString("tv_ip", "").isEmpty() && !prefs.getString("tv_token", "").isEmpty();
        pairCard.setVisibility(paired ? View.GONE : View.VISIBLE);
        controlContainer.setVisibility(paired ? View.VISIBLE : View.GONE);
        if (paired) refreshTvStatus();
        else discoverTvOnWifi(false);
    }

    private void discoverTvOnWifi(boolean silentReconnect) {
        if (silentReconnect && isReconnecting) return;
        if (silentReconnect) isReconnecting = true;
        else pairStatus.setText("⏳ جارٍ البحث التلقائي عن التلفاز — أو اضغط «مسح رمز QR» مباشرة:");

        String myIp = getLocalIpAddress();
        int lastDot = myIp.lastIndexOf('.');
        if (lastDot <= 0) {
            isReconnecting = false;
            if (!silentReconnect) pairStatus.setText("📷 اضغط «مسح رمز QR» للربط الفوري مع التلفاز:");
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
                            .url("http://" + candidate + ":" + TV_PORT + "/api/ping")
                            .get().build();
                    try (Response resp = fastClient.newCall(r).execute()) {
                        if (resp.isSuccessful() && resp.body() != null) {
                            String txt = resp.body().string();
                            if (txt.startsWith("KIKONT_TV|")) {
                                found.set(true);
                                String model = txt.substring(10);
                                mainHandler.post(() -> {
                                    if (silentReconnect) {
                                        prefs.edit().putString("tv_ip", candidate).apply();
                                        Toast.makeText(this, "🔄 تم إعادة الاتصال بالتلفاز تلقائياً", Toast.LENGTH_SHORT).show();
                                        refreshTvStatus();
                                    } else {
                                        ipEdit.setText(candidate);
                                        pairStatus.setText("✅ تم العثور على التلفاز: " + model + " (" + candidate + ")");
                                    }
                                });
                            }
                        }
                    }
                } catch (Exception ignored) {}
            });
        }
        scanPool.shutdown();
        executor.execute(() -> {
            try { scanPool.awaitTermination(4, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            isReconnecting = false;
            if (!found.get() && !silentReconnect) {
                mainHandler.post(() -> pairStatus.setText("📷 اضغط زر «مسح رمز QR» أعلاه للربط الفوري بالتلفاز:"));
            }
        });
    }

    private String getLocalIpAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) return addr.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }

    private void doPairWithTv() {
        String ip = ipEdit.getText().toString().trim();
        String pin = pinEdit.getText().toString().trim();
        if (ip.isEmpty() || pin.isEmpty()) {
            Toast.makeText(this, "أدخل IP ورمز PIN أو امسح QR", Toast.LENGTH_SHORT).show();
            return;
        }
        executor.execute(() -> {
            try {
                Request req = new Request.Builder()
                        .url("http://" + ip + ":" + TV_PORT + "/api/pair")
                        .post(RequestBody.create("pin=" + enc(pin), MediaType.parse("application/x-www-form-urlencoded")))
                        .build();
                try (Response resp = http.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    mainHandler.post(() -> {
                        if (resp.isSuccessful() && !body.isEmpty()) {
                            prefs.edit().putString("tv_ip", ip).putString("tv_token", body.trim()).apply();
                            updatePairingState();
                            Toast.makeText(this, "✅ تم الاقتران الدائم بنجاح!", Toast.LENGTH_SHORT).show();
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

        if (!recording) {
            stopPlayingAudio();
            if (startMicRecording()) {
                bigMicBtn.setText("⏹️ جارٍ الاستماع... اضغط للإرسال والتنفيذ");
                styleMicButton("#DC2626", "#FCA5A5", "#FFFFFF");
                startMicPulse();
            } else {
                Toast.makeText(this, "تعذر تشغيل الميكروفون", Toast.LENGTH_SHORT).show();
            }
        } else {
            stopMicPulse();
            File f = stopMicRecording();
            if (f == null) { resetMicButton(); return; }
            bigMicBtn.setText("⏳ جارٍ الإرسال والتنفيذ على التلفاز...");
            styleMicButton("#D97706", "#FEF08A", "#0F172A");

            executor.execute(() -> {
                try {
                    String url = "http://" + prefs.getString("tv_ip", "") + ":" + TV_PORT + "/api/upload_audio";
                    Request req = new Request.Builder()
                            .url(url)
                            .addHeader("X-Pair-Token", prefs.getString("tv_token", ""))
                            .addHeader("X-File-Name", "voice.m4a")
                            .post(RequestBody.create(f, MediaType.parse("audio/mp4")))
                            .build();
                    try (Response resp = http.newCall(req).execute()) {
                        String reply = resp.body() != null ? resp.body().string() : "";
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                        mainHandler.post(() -> {
                            lastReplyText = reply;
                            voiceResultBox.setVisibility(View.VISIBLE);
                            voiceResultBox.setText(reply);
                            replayBtn.setVisibility(View.VISIBLE);
                            bigMicBtn.setText("✅ تم التنفيذ! اضغط للتحدث مجدداً");
                            styleMicButton("#16A34A", "#86EFAC", "#0F172A");
                            if (voiceReplyEnabled) playLongTtsOnPhone(reply);
                            mainHandler.postDelayed(this::resetMicButton, 2600);
                        });
                    }
                } catch (Exception e) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                    mainHandler.post(() -> {
                        Toast.makeText(this, "تعذر الاتصال بالتلفاز — جارٍ البحث...", Toast.LENGTH_SHORT).show();
                        resetMicButton();
                        discoverTvOnWifi(true);
                    });
                }
            });
        }
    }

    private boolean startMicRecording() {
        try {
            currentAudioFile = new File(getCacheDir(), "phone_cmd_" + System.currentTimeMillis() + ".m4a");
            recorder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    ? new MediaRecorder(this)
                    : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(16000);
            recorder.setAudioEncodingBitRate(48000);
            recorder.setOutputFile(currentAudioFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            return true;
        } catch (Exception e) {
            recording = false;
            return false;
        }
    }

    private File stopMicRecording() {
        if (!recording || recorder == null) return null;
        try { recorder.stop(); } catch (Exception ignored) {}
        try { recorder.release(); } catch (Exception ignored) {}
        recorder = null;
        recording = false;
        return currentAudioFile;
    }

    private void playLongTtsOnPhone(String text) {
        if (text == null || text.trim().isEmpty()) return;
        String clean = text.replaceAll("🎤 «.*?»", "")
                .replaceAll("[📺🎤🔊📱▶️⏱️🌤️🧠🎨🧹🩺🚀📦📥•✅❌⚠️📖🎬🌙⏰]", " ").trim();
        if (clean.isEmpty()) return;
        if (clean.length() > 4500) clean = clean.substring(0, 4500);
        List<String> chunks = splitChunks(clean, 850);
        if (chunks.isEmpty()) return;

        stopPlayingAudio();
        stopAudioQueue = false;
        mainHandler.post(() -> stopPhoneVoiceBtn.setVisibility(View.VISIBLE));
        playChunkIndex(chunks, 0);
    }

    private void playChunkIndex(List<String> chunks, int index) {
        if (stopAudioQueue || index >= chunks.size()) {
            mainHandler.post(() -> stopPhoneVoiceBtn.setVisibility(View.GONE));
            return;
        }
        String ip = prefs.getString("tv_ip", "");
        String tok = prefs.getString("tv_token", "");
        if (ip.isEmpty() || tok.isEmpty()) {
            speakWithLocalPhoneTts(chunks, index);
            return;
        }

        executor.execute(() -> {
            try {
                Request req = new Request.Builder()
                        .url("http://" + ip + ":" + TV_PORT + "/api/tts")
                        .addHeader("X-Pair-Token", tok)
                        .post(RequestBody.create("text=" + enc(chunks.get(index)), MediaType.parse("application/x-www-form-urlencoded")))
                        .build();
                try (Response resp = http.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        speakWithLocalPhoneTts(chunks, index);
                        return;
                    }
                    if (stopAudioQueue) return;
                    byte[] wav = resp.body().bytes();
                    File outWav = new File(getCacheDir(), "tts_chunk_" + (index % 2) + ".wav");
                    try (FileOutputStream fos = new FileOutputStream(outWav)) {
                        fos.write(wav);
                    }
                    mainHandler.post(() -> {
                        if (stopAudioQueue) return;
                        try {
                            releasePlayerOnly();
                            mediaPlayer = new MediaPlayer();
                            mediaPlayer.setDataSource(outWav.getAbsolutePath());
                            mediaPlayer.setOnCompletionListener(mp -> playChunkIndex(chunks, index + 1));
                            mediaPlayer.prepare();
                            mediaPlayer.start();
                        } catch (Exception e) {
                            speakWithLocalPhoneTts(chunks, index);
                        }
                    });
                }
            } catch (Exception e) {
                speakWithLocalPhoneTts(chunks, index);
            }
        });
    }

    private void speakWithLocalPhoneTts(List<String> chunks, int startIndex) {
        mainHandler.post(() -> {
            if (stopAudioQueue || !phoneTtsReady || phoneTts == null) return;
            for (int i = startIndex; i < chunks.size(); i++) {
                int mode = (i == startIndex) ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
                phoneTts.speak(chunks.get(i), mode, null, "ph_" + i);
            }
        });
    }

    private List<String> splitChunks(String text, int maxLen) {
        List<String> out = new ArrayList<>();
        String rem = text.trim();
        while (!rem.isEmpty()) {
            if (rem.length() <= maxLen) { out.add(rem); break; }
            int cut = -1;
            String zone = rem.substring(0, maxLen);
            for (char sep : new char[]{'\n', '.', '؟', '!', '،'}) {
                int idx = zone.lastIndexOf(sep);
                if (idx > maxLen / 3 && idx > cut) cut = idx + 1;
            }
            if (cut <= 0) {
                int sp = zone.lastIndexOf(' ');
                cut = sp > 0 ? sp : maxLen;
            }
            out.add(rem.substring(0, cut).trim());
            rem = rem.substring(cut).trim();
        }
        return out;
    }

    private void releasePlayerOnly() {
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                mediaPlayer.release();
            } catch (Exception ignored) {}
            mediaPlayer = null;
        }
    }

    private void stopPlayingAudio() {
        stopAudioQueue = true;
        releasePlayerOnly();
        if (phoneTts != null) {
            try { phoneTts.stop(); } catch (Exception ignored) {}
        }
        mainHandler.post(() -> {
            if (stopPhoneVoiceBtn != null) stopPhoneVoiceBtn.setVisibility(View.GONE);
        });
    }

    private void resetMicButton() {
        bigMicBtn.setText("🎤 اضغط للتحدث مع التلفاز");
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
        if (micPulseAnim != null) { micPulseAnim.cancel(); micPulseAnim = null; }
        bigMicBtn.setScaleX(1.0f);
        bigMicBtn.setScaleY(1.0f);
    }

    private void refreshTvStatus() {
        executor.execute(() -> {
            try {
                Request req = new Request.Builder()
                        .url("http://" + prefs.getString("tv_ip", "") + ":" + TV_PORT + "/api/status")
                        .addHeader("X-Pair-Token", prefs.getString("tv_token", ""))
                        .get().build();
                try (Response resp = http.newCall(req).execute()) {
                    if (resp.isSuccessful() && resp.body() != null) {
                        String s = resp.body().string();
                        mainHandler.post(() -> keyResultBox.setText(s));
                    }
                }
            } catch (Exception e) {
                discoverTvOnWifi(true);
            }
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
                        .url("http://" + prefs.getString("tv_ip", "") + ":" + TV_PORT + "/api/upload_file")
                        .addHeader("X-Pair-Token", prefs.getString("tv_token", ""))
                        .addHeader("X-File-Name", enc(name))
                        .post(streamBody)
                        .build();
                try (Response resp = http.newCall(req).execute()) {
                    String out = resp.body() != null ? resp.body().string() : "تم";
                    mainHandler.post(() -> Toast.makeText(this, out, Toast.LENGTH_LONG).show());
                }
            } catch (Exception e) {
                mainHandler.post(() -> Toast.makeText(this, "فشل إرسال الملف", Toast.LENGTH_SHORT).show());
                discoverTvOnWifi(true);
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
        String ip = prefs.getString("tv_ip", "");
        String tok = prefs.getString("tv_token", "");
        if (ip.isEmpty() || tok.isEmpty()) return;
        executor.execute(() -> {
            try {
                Request req = new Request.Builder()
                        .url("http://" + ip + ":" + TV_PORT + path)
                        .addHeader("X-Pair-Token", tok)
                        .post(RequestBody.create(formBody, MediaType.parse("application/x-www-form-urlencoded")))
                        .build();
                try (Response resp = http.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (resp.code() == 403) {
                        mainHandler.post(() -> {
                            prefs.edit().remove("tv_token").apply();
                            updatePairingState();
                        });
                    } else if (cb != null) {
                        mainHandler.post(() -> cb.onRes(body));
                    }
                }
            } catch (Exception e) {
                if (!"/api/typing".equals(path)) discoverTvOnWifi(true);
            }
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
        stopPlayingAudio();
        stopMicRecording();
        if (phoneTts != null) {
            try { phoneTts.shutdown(); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
