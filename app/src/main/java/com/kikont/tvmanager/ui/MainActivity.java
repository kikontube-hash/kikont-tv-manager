package com.kikont.tvmanager.ui;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.kikont.tvmanager.ai.AssistantBrain;
import com.kikont.tvmanager.search.ImageSearchManager;
import com.kikont.tvmanager.security.KeyVault;
import com.kikont.tvmanager.security.QrCompanionServer;
import com.kikont.tvmanager.tools.BoxDoctorTool;
import com.kikont.tvmanager.tools.TvBoxTools;
import com.kikont.tvmanager.tools.VoiceRecorderHelper;
import com.kikont.tvmanager.tv.RemoteAccessibilityService;
import com.kikont.tvmanager.tv.TvOverlayService;
import com.kikont.tvmanager.tv.TvRemoteNavigator;
import com.kikont.tvmanager.tv.TvUiHelper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class MainActivity extends AppCompatActivity {

    private KeyVault vault;
    private AssistantBrain brain;
    private VoiceRecorderHelper voice;
    private QrCompanionServer qrServer;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final OkHttpClient imgClient = new OkHttpClient();

    private LinearLayout chatContainer;
    private ScrollView chatScroll;
    private EditText promptInput;
    private FrameLayout micOrbWrapper;
    private View micOrbGlow;
    private FrameLayout micOrbCircle;
    private ObjectAnimator orbPulse;
    private Button ttsBtn, accBtn;
    private TextView qrDetailsText;

    private final BroadcastReceiver remoteReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (QrCompanionServer.ACTION_REMOTE_COMMAND.equals(action)) {
                String cmd = intent.getStringExtra(QrCompanionServer.EXTRA_COMMAND_TEXT);
                if (cmd != null && !cmd.trim().isEmpty()) {
                    promptInput.setText("");
                    sendTextCommand(cmd.trim());
                }
            } else if (QrCompanionServer.ACTION_PHONE_VOICE_DONE.equals(action)) {
                String reply = intent.getStringExtra(QrCompanionServer.EXTRA_COMMAND_TEXT);
                if (reply != null && !reply.trim().isEmpty()) {
                    appendBotBubble(reply, null, null);
                    if (vault.isTtsEnabled()) voice.speak(reply);
                }
            } else if (QrCompanionServer.ACTION_LIVE_TYPING.equals(action)) {
                String tgt = intent.getStringExtra(QrCompanionServer.EXTRA_TYPING_TARGET);
                String txt = intent.getStringExtra(QrCompanionServer.EXTRA_TYPING_TEXT);
                if ("cmd".equals(tgt) && txt != null) {
                    promptInput.setText(txt);
                    promptInput.setSelection(txt.length());
                }
            } else if (QrCompanionServer.ACTION_KEYS_UPDATED.equals(action)) {
                String summary = intent.getStringExtra(QrCompanionServer.EXTRA_STATUS_TEXT);
                if (summary != null) appendBotBubble(summary, null, null);
            } else if (QrCompanionServer.ACTION_FILE_RECEIVED.equals(action)) {
                String path = intent.getStringExtra(QrCompanionServer.EXTRA_FILE_PATH);
                String name = intent.getStringExtra(QrCompanionServer.EXTRA_FILE_NAME);
                if (path != null) addReceivedFileBanner(new File(path), name);
            } else if (QrCompanionServer.ACTION_REMOTE_DPAD.equals(action)) {
                TvRemoteNavigator.handleDpadOnActivity(MainActivity.this,
                        intent.getStringExtra(QrCompanionServer.EXTRA_DPAD_KEY));
            }
        }
    };

    private final ActivityResultLauncher<String> micPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Toast.makeText(this, granted ? "تم تفعيل الميكروفون ✓" : "يمكنك التحدث من تطبيق الهاتف عبر QR", Toast.LENGTH_SHORT).show();
            });

    private final ActivityResultLauncher<String[]> imagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) handlePickedImage(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        vault = new KeyVault(this);
        brain = new AssistantBrain(this);
        voice = new VoiceRecorderHelper(this);
        qrServer = QrCompanionServer.getInstance(this);
        qrServer.start();

        buildTvUi();
        requestMicIfNeeded();
    }

    private void buildTvUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 16, 24, 16);
        GradientDrawable bgGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#0B1020"), Color.parseColor("#111936"), Color.parseColor("#090D1A")});
        root.setBackground(bgGrad);

        // الشريط العلوي البسيط
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

        LinearLayout miniActions = new LinearLayout(this);
        miniActions.setOrientation(LinearLayout.HORIZONTAL);
        Button popupBtn = makePillButton("🪟 نافذة منبثقة", "#172036");
        popupBtn.setOnClickListener(v -> TvOverlayService.togglePopup(this));
        miniActions.addView(popupBtn);

        Button imgBtn = makePillButton("🖼️ تحليل صورة", "#172036");
        imgBtn.setOnClickListener(v -> imagePickerLauncher.launch(new String[]{"image/*"}));
        miniActions.addView(imgBtn);

        Button diagBtn = makePillButton("🔍 تشخيص", "#172036");
        diagBtn.setOnClickListener(v -> startActivity(new Intent(this, DiagnosticsActivity.class)));
        miniActions.addView(diagBtn);
        topBar.addView(miniActions, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        title.setText("مساعد التلفاز");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        topBar.addView(title);
        root.addView(topBar);

        // المنطقة الوسطى: يسار QR | وسط زر الميكروفون المضيء | يمين المحادثة
        LinearLayout heroRow = new LinearLayout(this);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        heroRow.setGravity(Gravity.CENTER_VERTICAL);

        // 1) اليسار: بطاقة QR + الرمز
        LinearLayout qrCard = new LinearLayout(this);
        qrCard.setOrientation(LinearLayout.VERTICAL);
        qrCard.setGravity(Gravity.CENTER_HORIZONTAL);
        qrCard.setPadding(12, 8, 12, 8);

        ImageView qrImg = new ImageView(this);
        Bitmap qrBmp = qrServer.generateQrBitmap(210);
        if (qrBmp != null) qrImg.setImageBitmap(qrBmp);
        qrImg.setBackgroundColor(Color.WHITE);
        qrImg.setPadding(6, 6, 6, 6);
        qrCard.addView(qrImg, new LinearLayout.LayoutParams(210, 210));

        qrDetailsText = new TextView(this);
        qrDetailsText.setTextColor(Color.parseColor("#CBD5E1"));
        qrDetailsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        qrDetailsText.setGravity(Gravity.CENTER);
        qrDetailsText.setPadding(0, 8, 0, 0);
        qrDetailsText.setText("امسح لربط الهاتف\n" + qrServer.getServerUrl() + "\nالرمز: " + qrServer.getPinCode());
        qrCard.addView(qrDetailsText);
        heroRow.addView(qrCard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.28f));

        // 2) الوسط: زر الميكروفون الدائري المتوهج
        FrameLayout centerWrap = new FrameLayout(this);
        micOrbWrapper = new FrameLayout(this);
        micOrbWrapper.setFocusable(true);
        micOrbWrapper.setFocusableInTouchMode(false);
        micOrbWrapper.setOnClickListener(v -> toggleVoice());

        micOrbGlow = new View(this);
        GradientDrawable halo = new GradientDrawable();
        halo.setShape(GradientDrawable.OVAL);
        halo.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        halo.setGradientRadius(145f);
        halo.setColors(new int[]{Color.parseColor("#CC7C3AED"), Color.parseColor("#5538BDF8"), Color.TRANSPARENT});
        micOrbGlow.setBackground(halo);
        FrameLayout.LayoutParams glowLp = new FrameLayout.LayoutParams(260, 260, Gravity.CENTER);
        micOrbWrapper.addView(micOrbGlow, glowLp);

        micOrbCircle = new FrameLayout(this);
        applyOrbStyle(false, false);
        ImageView micIcon = new ImageView(this);
        micIcon.setImageDrawable(createMicDrawable());
        micOrbCircle.addView(micIcon, new FrameLayout.LayoutParams(96, 96, Gravity.CENTER));
        micOrbWrapper.addView(micOrbCircle, new FrameLayout.LayoutParams(170, 170, Gravity.CENTER));

        micOrbWrapper.setOnFocusChangeListener((v, hasFocus) -> {
            v.setScaleX(hasFocus ? 1.07f : 1.0f);
            v.setScaleY(hasFocus ? 1.07f : 1.0f);
            applyOrbStyle(voice.isRecording(), hasFocus);
        });

        centerWrap.addView(micOrbWrapper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        heroRow.addView(centerWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.32f));

        // 3) اليمين: المحادثة
        chatScroll = new ScrollView(this);
        TvUiHelper.prepareTvScrollView(chatScroll);
        chatContainer = new LinearLayout(this);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        chatContainer.setPadding(8, 6, 8, 6);
        chatScroll.addView(chatContainer);
        heroRow.addView(chatScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.40f));

        root.addView(heroRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // صف الأزرار 1: التحكم بالوسائط والصوت والمداخل
        HorizontalScrollView hsv1 = makeButtonScroller();
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER);

        Button playBtn = makePillButton("⏯️ تشغيل/إيقاف", "#161F36");
        playBtn.setOnClickListener(v -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        row1.addView(playBtn);

        Button rewBtn = makePillButton("⏪ إرجاع", "#161F36");
        rewBtn.setOnClickListener(v -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_REWIND));
        row1.addView(rewBtn);

        Button fwdBtn = makePillButton("⏩ تقديم", "#161F36");
        fwdBtn.setOnClickListener(v -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD));
        row1.addView(fwdBtn);

        Button volDownBtn = makePillButton("🔉 خفض", "#161F36");
        volDownBtn.setOnClickListener(v -> TvRemoteNavigator.adjustTvVolume(this, "VOL_DOWN"));
        row1.addView(volDownBtn);

        Button volUpBtn = makePillButton("🔊 رفع", "#161F36");
        volUpBtn.setOnClickListener(v -> TvRemoteNavigator.adjustTvVolume(this, "VOL_UP"));
        row1.addView(volUpBtn);

        Button muteBtn = makePillButton("🔇 كتم", "#161F36");
        muteBtn.setOnClickListener(v -> TvRemoteNavigator.adjustTvVolume(this, "MUTE"));
        row1.addView(muteBtn);

        Button toolsBtn = makePillButton("🔌 المداخل / الأدوات", "#161F36");
        toolsBtn.setOnClickListener(v -> startActivity(new Intent(this, TvToolsActivity.class)));
        row1.addView(toolsBtn);

        hsv1.addView(row1);
        root.addView(hsv1);

        // صف الأزرار 2: معلومات الجهاز والشبكة والتطبيقات والإعدادات
        HorizontalScrollView hsv2 = makeButtonScroller();
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER);

        Button devBtn = makePillButton("ℹ️ الجهاز", "#161F36");
        devBtn.setOnClickListener(v -> {
            String rep = BoxDoctorTool.getDeviceHealthReport(this);
            appendBotBubble(rep, null, null);
            if (vault.isTtsEnabled()) voice.speak(rep);
        });
        row2.addView(devBtn);

        Button netBtn = makePillButton("📶 الشبكة", "#161F36");
        netBtn.setOnClickListener(v -> {
            appendBotBubble("⏳ جارٍ فحص الشبكة وسرعة الإنترنت...", null, null);
            executor.execute(() -> {
                String spd = TvBoxTools.testInternetSpeed();
                mainHandler.post(() -> {
                    appendBotBubble(spd, null, null);
                    if (vault.isTtsEnabled()) voice.speak(spd);
                });
            });
        });
        row2.addView(netBtn);

        Button delAppBtn = makePillButton("🗑️ حذف تطبيق", "#161F36");
        delAppBtn.setOnClickListener(v -> startActivity(new Intent(this, TvToolsActivity.class)));
        row2.addView(delAppBtn);

        accBtn = makePillButton("⚠️ فعّل التحكم الكامل", "#161F36");
        accBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                startActivity(new Intent(this, SettingsActivity.class));
            }
        });
        row2.addView(accBtn);

        ttsBtn = makePillButton("🔊 النطق: نعم", "#161F36");
        ttsBtn.setOnClickListener(v -> {
            vault.setTtsEnabled(!vault.isTtsEnabled());
            refreshDynamicButtons();
        });
        row2.addView(ttsBtn);

        Button apiBtn = makePillButton("⚙️ مفتاح API", "#161F36");
        apiBtn.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        row2.addView(apiBtn);

        hsv2.addView(row2);
        root.addView(hsv2);

        // الشريط السفلي للكتابة الدائرية والإرسال
        LinearLayout inputBar = new LinearLayout(this);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        inputBar.setGravity(Gravity.CENTER_VERTICAL);
        inputBar.setPadding(0, 8, 0, 0);

        Button sendBtn = makePillButton("إرسال", "#1C2742");
        sendBtn.setOnClickListener(v -> {
            String txt = promptInput.getText().toString().trim();
            if (!txt.isEmpty()) {
                promptInput.setText("");
                sendTextCommand(txt);
            }
        });
        inputBar.addView(sendBtn);

        promptInput = new EditText(this);
        promptInput.setHint("اكتب هنا...");
        promptInput.setSingleLine(true);
        promptInput.setTextColor(Color.WHITE);
        promptInput.setHintTextColor(Color.parseColor("#94A3B8"));
        promptInput.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        promptInput.setPadding(24, 14, 24, 14);
        GradientDrawable inNorm = new GradientDrawable();
        inNorm.setColor(Color.parseColor("#111936"));
        inNorm.setCornerRadius(40f);
        inNorm.setStroke(2, Color.parseColor("#334155"));
        GradientDrawable inFoc = new GradientDrawable();
        inFoc.setColor(Color.parseColor("#0F172A"));
        inFoc.setCornerRadius(40f);
        inFoc.setStroke(4, Color.parseColor("#FACC15"));
        StateListDrawable inStates = new StateListDrawable();
        inStates.addState(new int[]{android.R.attr.state_focused}, inFoc);
        inStates.addState(new int[]{}, inNorm);
        promptInput.setBackground(inStates);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ep.setMargins(10, 0, 0, 0);
        inputBar.addView(promptInput, ep);
        root.addView(inputBar);

        setContentView(root);
        appendBotBubble("أهلاً بك! اضغط على الميكروفون المضيء أو امسح رمز QR من هاتفك للتحكم.", null, null);
        micOrbWrapper.requestFocus();
    }

    private HorizontalScrollView makeButtonScroller() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setFocusable(false);
        hsv.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setPadding(0, 4, 0, 4);
        return hsv;
    }

    private Button makePillButton(String text, String fillHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setPadding(24, 10, 24, 10);
        TvUiHelper.applyTvFocusStyle(b, fillHex, "#2563EB", "#FACC15", 40f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(5, 3, 5, 3);
        b.setLayoutParams(lp);
        return b;
    }

    private void applyOrbStyle(boolean recording, boolean focused) {
        GradientDrawable orb = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                recording
                        ? new int[]{Color.parseColor("#EF4444"), Color.parseColor("#DC2626"), Color.parseColor("#F97316")}
                        : new int[]{Color.parseColor("#EC4899"), Color.parseColor("#8B5CF6"), Color.parseColor("#06B6D4"), Color.parseColor("#22C55E")});
        orb.setShape(GradientDrawable.OVAL);
        if (focused) orb.setStroke(6, Color.parseColor("#FACC15"));
        else orb.setStroke(3, Color.parseColor("#7DD3FC"));
        micOrbCircle.setBackground(orb);
    }

    private Drawable createMicDrawable() {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override
            public void draw(Canvas canvas) {
                int w = getBounds().width();
                int h = getBounds().height();
                paint.setColor(Color.WHITE);
                paint.setStyle(Paint.Style.FILL);
                RectF capsule = new RectF(w * 0.36f, h * 0.14f, w * 0.64f, h * 0.58f);
                canvas.drawRoundRect(capsule, w * 0.14f, w * 0.14f, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(4f, w * 0.065f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                RectF arc = new RectF(w * 0.24f, h * 0.30f, w * 0.76f, h * 0.72f);
                canvas.drawArc(arc, 0, 180, false, paint);
                canvas.drawLine(w * 0.5f, h * 0.72f, w * 0.5f, h * 0.86f, paint);
                canvas.drawLine(w * 0.35f, h * 0.86f, w * 0.65f, h * 0.86f, paint);
            }
            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter colorFilter) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    private void startOrbPulse() {
        stopOrbPulse();
        orbPulse = ObjectAnimator.ofPropertyValuesHolder(
                micOrbWrapper,
                PropertyValuesHolder.ofFloat("scaleX", 1.0f, 1.12f),
                PropertyValuesHolder.ofFloat("scaleY", 1.0f, 1.12f));
        orbPulse.setDuration(420);
        orbPulse.setRepeatCount(ValueAnimator.INFINITE);
        orbPulse.setRepeatMode(ValueAnimator.REVERSE);
        orbPulse.start();
    }

    private void stopOrbPulse() {
        if (orbPulse != null) { orbPulse.cancel(); orbPulse = null; }
        micOrbWrapper.setScaleX(1.0f);
        micOrbWrapper.setScaleY(1.0f);
    }

    private void sendMediaKey(int keyCode) {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        } catch (Exception ignored) {}
    }

    private void refreshDynamicButtons() {
        if (ttsBtn != null) {
            ttsBtn.setText(vault.isTtsEnabled() ? "🔊 النطق: نعم" : "🔇 النطق: لا");
        }
        if (accBtn != null) {
            accBtn.setText(RemoteAccessibilityService.isServiceEnabled() ? "✅ التحكم مفعّل" : "⚠️ فعّل التحكم الكامل");
        }
        if (qrDetailsText != null) {
            qrDetailsText.setText("امسح لربط الهاتف\n" + qrServer.getServerUrl() + "\nالرمز: " + qrServer.getPinCode());
        }
    }

    private void addReceivedFileBanner(File file, String name) {
        Button openFileBtn = TvUiHelper.createTvButton(
                this, "📥 وصلك ملف من الهاتف: " + name + " — OK للفتح/التثبيت", "#14532D", "#FFFFFF");
        openFileBtn.setOnClickListener(v -> Toast.makeText(this, TvBoxTools.openOrInstallFile(this, file), Toast.LENGTH_SHORT).show());
        chatContainer.addView(openFileBtn);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void requestMicIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
        }
    }

    private void sendTextCommand(String text) {
        appendUserBubble(text);
        executor.execute(() -> {
            AssistantBrain.BrainResponse res = brain.processText(text, null, null);
            mainHandler.post(() -> {
                appendBotBubble(res.replyText, res.images, res.generatedImage);
                if (vault.isTtsEnabled()) voice.speak(res.replyText);
            });
        });
    }

    private void toggleVoice() {
        voice.stopSpeaking();
        if (!voice.isRecording()) {
            if (!voice.hasMicPermission()) { requestMicIfNeeded(); return; }
            if (voice.startRecording()) {
                applyOrbStyle(true, micOrbWrapper.isFocused());
                startOrbPulse();
            } else {
                Toast.makeText(this, "استخدم تطبيق الهاتف عبر مسح QR للتحدث مباشرة!", Toast.LENGTH_SHORT).show();
            }
        } else {
            stopOrbPulse();
            applyOrbStyle(false, micOrbWrapper.isFocused());
            File audioFile = voice.stopRecording();
            if (audioFile == null) return;
            appendUserBubble("🎤 جارٍ فهم الصوت...");
            executor.execute(() -> {
                AssistantBrain.BrainResponse res = brain.processVoiceFile(audioFile, "audio/mp4");
                //noinspection ResultOfMethodCallIgnored
                audioFile.delete();
                mainHandler.post(() -> {
                    appendBotBubble(res.replyText, res.images, res.generatedImage);
                    if (vault.isTtsEnabled()) voice.speak(res.replyText);
                });
            });
        }
    }

    private void handlePickedImage(Uri uri) {
        appendUserBubble("🖼️ جارٍ تحليل الصورة...");
        executor.execute(() -> {
            byte[] imgBytes = readScaledImageBytes(uri);
            if (imgBytes == null) {
                mainHandler.post(() -> appendBotBubble("تعذر فتح الصورة.", null, null));
                return;
            }
            AssistantBrain.BrainResponse res = brain.processText(
                    "حلّل هذه الصورة واشرح تفاصيلها بالعربية.", imgBytes, "image/jpeg");
            mainHandler.post(() -> appendBotBubble(res.replyText, null, null));
        });
    }

    private byte[] readScaledImageBytes(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            Bitmap orig = BitmapFactory.decodeStream(is);
            if (orig == null) return null;
            int maxDim = 1280;
            int w = orig.getWidth();
            int h = orig.getHeight();
            if (w > maxDim || h > maxDim) {
                float scale = Math.min((float) maxDim / w, (float) maxDim / h);
                Bitmap scaled = Bitmap.createScaledBitmap(orig, (int) (w * scale), (int) (h * scale), true);
                orig.recycle();
                orig = scaled;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            orig.compress(Bitmap.CompressFormat.JPEG, 85, baos);
            orig.recycle();
            return baos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private void appendUserBubble(String text) {
        TextView tv = makeBubble(text, true);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.END);
        wrap.addView(tv);
        chatContainer.addView(wrap);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void appendBotBubble(String text, List<ImageSearchManager.ImageItem> imgs, byte[] genImg) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.START);
        TextView tv = makeBubble(text, false);
        tv.setOnClickListener(v -> voice.speak(text));
        box.addView(tv);

        if (genImg != null && genImg.length > 0) {
            Bitmap bmp = BitmapFactory.decodeByteArray(genImg, 0, genImg.length);
            if (bmp != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                iv.setAdjustViewBounds(true);
                iv.setMaxHeight(260);
                TvUiHelper.applyTvFocusStyle(iv, "#1E293B", "#334155", "#FACC15", 14f);
                iv.setOnClickListener(v -> showZoomDialog(bmp, "صورة مولدة بالذكاء الاصطناعي"));
                box.addView(iv);
            }
        }

        if (imgs != null && !imgs.isEmpty()) {
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            int limit = Math.min(3, imgs.size());
            for (int i = 0; i < limit; i++) {
                ImageSearchManager.ImageItem item = imgs.get(i);
                ImageView iv = new ImageView(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(150, 105);
                lp.setMargins(4, 6, 4, 6);
                iv.setLayoutParams(lp);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                TvUiHelper.applyTvFocusStyle(iv, "#1E293B", "#334155", "#FACC15", 10f);
                strip.addView(iv);
                executor.execute(() -> {
                    Bitmap b = downloadBitmap(item.imageUrl);
                    if (b != null) {
                        mainHandler.post(() -> {
                            iv.setImageBitmap(b);
                            iv.setOnClickListener(v -> showZoomDialog(b, item.title + " (" + item.source + ")"));
                        });
                    }
                });
            }
            box.addView(strip);
        }

        chatContainer.addView(box);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private TextView makeBubble(String text, boolean user) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.min(18, vault.getFontSizeSp()));
        TvUiHelper.applyTvFocusStyle(tv, user ? "#2563EB" : "#18223A", user ? "#3B82F6" : "#283554", "#FACC15", 28f);
        tv.setPadding(22, 12, 22, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 5, 0, 5);
        tv.setLayoutParams(lp);
        return tv;
    }

    private Bitmap downloadBitmap(String url) {
        try {
            Request req = new Request.Builder().url(url).addHeader("User-Agent", "KikontTvManager/1.0").get().build();
            try (Response r = imgClient.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return null;
                byte[] bytes = r.body().bytes();
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void showZoomDialog(Bitmap bmp, String caption) {
        Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(Color.BLACK);

        ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        final boolean[] zoomed = {false};
        iv.setFocusable(true);
        iv.setOnClickListener(v -> {
            zoomed[0] = !zoomed[0];
            iv.setScaleX(zoomed[0] ? 2.2f : 1.0f);
            iv.setScaleY(zoomed[0] ? 2.2f : 1.0f);
        });
        wrap.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView cap = new TextView(this);
        cap.setText(caption + " (OK للتكبير أو رجوع للإغلاق)");
        cap.setTextColor(Color.WHITE);
        cap.setGravity(Gravity.CENTER);
        cap.setPadding(12, 12, 12, 12);
        wrap.addView(cap);

        dlg.setContentView(wrap);
        dlg.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TvRemoteNavigator.setAppInForeground(true);
        refreshDynamicButtons();
        IntentFilter filter = new IntentFilter();
        filter.addAction(QrCompanionServer.ACTION_REMOTE_COMMAND);
        filter.addAction(QrCompanionServer.ACTION_PHONE_VOICE_DONE);
        filter.addAction(QrCompanionServer.ACTION_FILE_RECEIVED);
        filter.addAction(QrCompanionServer.ACTION_REMOTE_DPAD);
        filter.addAction(QrCompanionServer.ACTION_LIVE_TYPING);
        filter.addAction(QrCompanionServer.ACTION_KEYS_UPDATED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(remoteReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(remoteReceiver, filter);
        }
    }

    @Override
    protected void onPause() {
        TvRemoteNavigator.setAppInForeground(false);
        try { unregisterReceiver(remoteReceiver); } catch (Exception ignored) {}
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopOrbPulse();
        voice.destroy();
        super.onDestroy();
    }
}
