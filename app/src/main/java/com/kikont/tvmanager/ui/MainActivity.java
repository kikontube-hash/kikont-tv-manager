package com.kikont.tvmanager.ui;

import android.Manifest;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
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
import com.kikont.tvmanager.tools.TvBoxTools;
import com.kikont.tvmanager.tools.VoiceRecorderHelper;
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
    private Button micButton;
    private TextView statusText;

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
                    statusText.setText("✍️ جارٍ الكتابة من الهاتف...");
                } else if ("key".equals(tgt) && txt != null) {
                    statusText.setText("🔑 " + txt);
                }
            } else if (QrCompanionServer.ACTION_KEYS_UPDATED.equals(action)) {
                String summary = intent.getStringExtra(QrCompanionServer.EXTRA_STATUS_TEXT);
                if (summary != null) {
                    statusText.setText("✅ تم تحديث وحفظ المفاتيح من الهاتف!");
                    appendBotBubble(summary, null, null);
                }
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
                Toast.makeText(this, granted ? "تم تفعيل الميكروفون ✓" : "استخدم وضع ريموت الهاتف للميكروفون", Toast.LENGTH_SHORT).show();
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

        buildUi();
        requestMicIfNeeded();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(20, 18, 20, 18);
        try {
            root.setBackgroundColor(Color.parseColor(vault.getBgColorHex()));
        } catch (Exception e) {
            root.setBackgroundColor(Color.parseColor("#0F172A"));
        }

        // الصف 1: العنوان + الإعدادات / QR
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("📺 Kikont TV Manager");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button settingsBtn = TvUiHelper.createTvButton(this, "⚙️ الإعدادات / QR", "#38BDF8", "#0F172A");
        settingsBtn.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        header.addView(settingsBtn);
        root.addView(header);

        // الصف 2: زر واضح وكبير بعرض الشاشة لوضع الهاتف
        Button phoneModeBtn = TvUiHelper.createTvButton(
                this, "📱 وضع الهاتف (ريموت + ميكروفون مباشر للتلفاز)", "#0284C7", "#FFFFFF");
        phoneModeBtn.setOnClickListener(v -> startActivity(new Intent(this, PhoneRemoteActivity.class)));
        LinearLayout.LayoutParams pmp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmp.setMargins(0, 8, 0, 6);
        root.addView(phoneModeBtn, pmp);

        // الصف 3: شريط أدوات قابل للتمرير (لا يختفي أي زر أبداً)
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setFocusable(false);
        hsv.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        hsv.setHorizontalScrollBarEnabled(false);

        LinearLayout quickBar = new LinearLayout(this);
        quickBar.setOrientation(LinearLayout.HORIZONTAL);

        Button toolsBtn = TvUiHelper.createTvButton(this, "🧰 أدوات الصندوق", "#22C55E", "#0F172A");
        toolsBtn.setOnClickListener(v -> startActivity(new Intent(this, TvToolsActivity.class)));
        quickBar.addView(toolsBtn);

        Button popupBtn = TvUiHelper.createTvButton(this, "النافذة المنبثقة", "#1E293B", "#FFFFFF");
        popupBtn.setOnClickListener(v -> TvOverlayService.togglePopup(this));
        quickBar.addView(popupBtn);

        Button diagBtn = TvUiHelper.createTvButton(this, "تشخيص", "#1E293B", "#FFFFFF");
        diagBtn.setOnClickListener(v -> startActivity(new Intent(this, DiagnosticsActivity.class)));
        quickBar.addView(diagBtn);

        Button boostBtn = TvUiHelper.createTvButton(this, "🧹 تسريع الرام", "#1E293B", "#FFFFFF");
        boostBtn.setOnClickListener(v -> appendBotBubble(TvBoxTools.boostBoxRam(this), null, null));
        quickBar.addView(boostBtn);

        Button imgBtn = TvUiHelper.createTvButton(this, "🖼️ تحليل صورة", "#1E293B", "#FFFFFF");
        imgBtn.setOnClickListener(v -> imagePickerLauncher.launch(new String[]{"image/*"}));
        quickBar.addView(imgBtn);

        Button newChatBtn = TvUiHelper.createTvButton(this, "🗑️ محادثة جديدة", "#1E293B", "#FFFFFF");
        newChatBtn.setOnClickListener(v -> {
            voice.stopSpeaking();
            brain.resetConversation();
            chatContainer.removeAllViews();
            appendBotBubble("تم بدء محادثة جديدة!", null, null);
        });
        quickBar.addView(newChatBtn);

        hsv.addView(quickBar);
        root.addView(hsv);

        statusText = new TextView(this);
        statusText.setTextColor(Color.parseColor("#22C55E"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusText.setText("📱 IP التلفاز: " + qrServer.getServerUrl()
                + (vault.hasGeminiKey() ? " | ✅ Gemini محفوظ" : " | ⚠️ أضف مفتاح Gemini من الإعدادات/QR"));
        statusText.setPadding(4, 4, 4, 8);
        root.addView(statusText);

        chatScroll = new ScrollView(this);
        TvUiHelper.prepareTvScrollView(chatScroll);
        chatContainer = new LinearLayout(this);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        chatScroll.addView(chatContainer);
        root.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout inputBar = new LinearLayout(this);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setGravity(Gravity.CENTER_VERTICAL);
        inputBar.setPadding(0, 10, 0, 0);

        micButton = TvUiHelper.createTvButton(this, "🎤 تحدث", "#22C55E", "#0F172A");
        micButton.setOnClickListener(v -> toggleVoice());
        inputBar.addView(micButton);

        promptInput = new EditText(this);
        promptInput.setHint("اكتب سؤالك هنا...");
        TvUiHelper.styleTvEditText(promptInput);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ep.setMargins(8, 0, 8, 0);
        inputBar.addView(promptInput, ep);

        Button sendBtn = TvUiHelper.createTvButton(this, "إرسال", "#38BDF8", "#0F172A");
        sendBtn.setOnClickListener(v -> {
            String txt = promptInput.getText().toString().trim();
            if (!txt.isEmpty()) {
                promptInput.setText("");
                sendTextCommand(txt);
            }
        });
        inputBar.addView(sendBtn);
        root.addView(inputBar);

        setContentView(root);
        appendBotBubble("مرحباً بك في Kikont TV Manager!", null, null);
        phoneModeBtn.requestFocus();
    }

    private void addReceivedFileBanner(File file, String name) {
        Button openFileBtn = TvUiHelper.createTvButton(
                this, "📥 وصلك ملف من الهاتف: " + name + " — اضغط OK للفتح/التثبيت", "#14532D", "#FFFFFF");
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
        statusText.setText("⏳ جارٍ المعالجة...");
        executor.execute(() -> {
            AssistantBrain.BrainResponse res = brain.processText(text, null, null);
            mainHandler.post(() -> {
                statusText.setText("📱 IP التلفاز: " + qrServer.getServerUrl());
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
                micButton.setText("⏹️ إيقاف");
                statusText.setText("🎙️ أستمع إليك...");
            } else {
                Toast.makeText(this, "لا يوجد ميكروفون؛ استخدم وضع الهاتف!", Toast.LENGTH_SHORT).show();
            }
        } else {
            File audioFile = voice.stopRecording();
            micButton.setText("🎤 تحدث");
            if (audioFile == null) return;
            statusText.setText("⏳ جارٍ تحليل الصوت...");
            executor.execute(() -> {
                AssistantBrain.BrainResponse res = brain.processVoiceFile(audioFile, "audio/mp4");
                //noinspection ResultOfMethodCallIgnored
                audioFile.delete();
                mainHandler.post(() -> {
                    statusText.setText("📱 IP التلفاز: " + qrServer.getServerUrl());
                    appendBotBubble(res.replyText, res.images, res.generatedImage);
                    if (vault.isTtsEnabled()) voice.speak(res.replyText);
                });
            });
        }
    }

    private void handlePickedImage(Uri uri) {
        appendUserBubble("🖼️ تم اختيار صورة للتحليل");
        statusText.setText("⏳ جارٍ تحليل الصورة...");
        executor.execute(() -> {
            byte[] imgBytes = readScaledImageBytes(uri);
            if (imgBytes == null) {
                mainHandler.post(() -> appendBotBubble("تعذر فتح الصورة.", null, null));
                return;
            }
            AssistantBrain.BrainResponse res = brain.processText(
                    "حلّل هذه الصورة واشرح تفاصيلها بالعربية.", imgBytes, "image/jpeg");
            mainHandler.post(() -> {
                statusText.setText("📱 IP التلفاز: " + qrServer.getServerUrl());
                appendBotBubble(res.replyText, null, null);
            });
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
        chatContainer.addView(makeBubble("أنت: " + text, true));
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void appendBotBubble(String text, List<ImageSearchManager.ImageItem> imgs, byte[] genImg) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView tv = makeBubble(text, false);
        tv.setOnClickListener(v -> voice.speak(text));
        box.addView(tv);

        if (genImg != null && genImg.length > 0) {
            Bitmap bmp = BitmapFactory.decodeByteArray(genImg, 0, genImg.length);
            if (bmp != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                iv.setAdjustViewBounds(true);
                iv.setMaxHeight(360);
                TvUiHelper.applyTvFocusStyle(iv, "#1E293B", "#334155", "#FACC15", 10f);
                iv.setOnClickListener(v -> showZoomDialog(bmp, "صورة مولدة بالذكاء الاصطناعي"));
                box.addView(iv);
            }
        }

        if (imgs != null && !imgs.isEmpty()) {
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            int limit = Math.min(4, imgs.size());
            for (int i = 0; i < limit; i++) {
                ImageSearchManager.ImageItem item = imgs.get(i);
                ImageView iv = new ImageView(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(200, 140);
                lp.setMargins(6, 6, 6, 6);
                iv.setLayoutParams(lp);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                TvUiHelper.applyTvFocusStyle(iv, "#1E293B", "#334155", "#FACC15", 8f);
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
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, vault.getFontSizeSp());
        TvUiHelper.applyTvFocusStyle(tv, user ? "#1D4ED8" : "#1E293B", user ? "#2563EB" : "#334155", "#FACC15", 14f);
        tv.setPadding(18, 14, 18, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 6, 0, 6);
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
        voice.destroy();
        super.onDestroy();
    }
}
