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
import android.graphics.drawable.GradientDrawable;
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
import com.kikont.tvmanager.tools.VoiceRecorderHelper;
import com.kikont.tvmanager.tools.WeatherPrayerPdfTool;
import com.kikont.tvmanager.tv.TvOverlayService;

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
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final OkHttpClient imgClient = new OkHttpClient();

    private LinearLayout chatContainer;
    private ScrollView chatScroll;
    private EditText promptInput;
    private Button micButton;
    private TextView statusText;

    private final BroadcastReceiver remoteCmdReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String cmd = intent.getStringExtra(QrCompanionServer.EXTRA_COMMAND_TEXT);
            if (cmd != null && !cmd.trim().isEmpty()) {
                sendTextCommand(cmd.trim());
            }
        }
    };

    private final ActivityResultLauncher<String> micPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    Toast.makeText(this, "تم تفعيل إذن الميكروفون ✓", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "يمكنك استخدام الكتابة أو الهاتف عبر QR", Toast.LENGTH_SHORT).show();
                }
            });

    private final ActivityResultLauncher<String[]> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) handlePickedFile(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        vault = new KeyVault(this);
        brain = new AssistantBrain(this);
        voice = new VoiceRecorderHelper(this);

        buildUi();
        requestMicIfNeeded();

        IntentFilter filter = new IntentFilter(QrCompanionServer.ACTION_REMOTE_COMMAND);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(remoteCmdReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(remoteCmdReceiver, filter);
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        try {
            root.setBackgroundColor(Color.parseColor(vault.getBgColorHex()));
        } catch (Exception e) {
            root.setBackgroundColor(Color.parseColor("#0F172A"));
        }

        // الشريط العلوي
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("📺 Kikont TV Manager");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button popupBtn = makeBtn("النافذة المنبثقة", "#1E293B");
        popupBtn.setOnClickListener(v -> TvOverlayService.togglePopup(this));
        header.addView(popupBtn);

        Button diagBtn = makeBtn("تشخيص", "#1E293B");
        diagBtn.setOnClickListener(v -> startActivity(new Intent(this, DiagnosticsActivity.class)));
        header.addView(diagBtn);

        Button settingsBtn = makeBtn("⚙️ الإعدادات / QR", "#38BDF8");
        settingsBtn.setTextColor(Color.parseColor("#0F172A"));
        settingsBtn.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        header.addView(settingsBtn);
        root.addView(header);

        // أزرار سريعة للتلفاز والصناديق الصينية
        LinearLayout quickBar = new LinearLayout(this);
        quickBar.setOrientation(LinearLayout.HORIZONTAL);
        quickBar.setPadding(0, 10, 0, 10);

        Button healthBtn = makeBtn("🩺 فحص الصندوق", "#1E293B");
        healthBtn.setOnClickListener(v -> appendBotBubble(BoxDoctorTool.getDeviceHealthReport(this), null, null));
        quickBar.addView(healthBtn);

        Button fileBtn = makeBtn("📎 صورة / PDF", "#1E293B");
        fileBtn.setOnClickListener(v -> filePickerLauncher.launch(new String[]{"image/*", "application/pdf", "text/*"}));
        quickBar.addView(fileBtn);

        Button newChatBtn = makeBtn("🗑️ محادثة جديدة", "#1E293B");
        newChatBtn.setOnClickListener(v -> {
            voice.stopSpeaking();
            brain.resetConversation();
            chatContainer.removeAllViews();
            appendBotBubble("تم بدء محادثة جديدة. اسألني أي شيء أو اطلب التحكم في التلفاز!", null, null);
        });
        quickBar.addView(newChatBtn);
        root.addView(quickBar);

        statusText = new TextView(this);
        statusText.setTextColor(Color.parseColor("#94A3B8"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusText.setText(vault.hasGeminiKey() || vault.hasGroqKey()
                ? "✅ المساعد جاهز — اضغط «تحدث» أو اكتب أمرك"
                : "⚠️ أضف مفتاح Gemini من «الإعدادات / QR» للبدء");
        statusText.setPadding(4, 0, 4, 8);
        root.addView(statusText);

        // منطقة المحادثة
        chatScroll = new ScrollView(this);
        chatContainer = new LinearLayout(this);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        chatScroll.addView(chatContainer);
        root.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // شريط الإدخال
        LinearLayout inputBar = new LinearLayout(this);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setGravity(Gravity.CENTER_VERTICAL);
        inputBar.setPadding(0, 12, 0, 0);

        micButton = makeBtn("🎤 تحدث", "#22C55E");
        micButton.setTextColor(Color.parseColor("#0F172A"));
        micButton.setOnClickListener(v -> toggleVoice());
        inputBar.addView(micButton);

        promptInput = new EditText(this);
        promptInput.setHint("اكتب سؤالك أو أمرك هنا...");
        promptInput.setTextColor(Color.WHITE);
        promptInput.setHintTextColor(Color.parseColor("#64748B"));
        promptInput.setBackgroundColor(Color.parseColor("#1E293B"));
        promptInput.setPadding(16, 12, 16, 12);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ep.setMargins(8, 0, 8, 0);
        inputBar.addView(promptInput, ep);

        Button sendBtn = makeBtn("إرسال", "#38BDF8");
        sendBtn.setTextColor(Color.parseColor("#0F172A"));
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
        appendBotBubble("مرحباً بك في Kikont TV Manager! أستطيع مساعدتك بالصوت والكتابة، تحليل الصور وملفات PDF، البحث عن الصور، الطقس وأوقات الصلاة، والتحكم في جهاز التلفاز.", null, null);
    }

    private Button makeBtn(String label, String bgHex) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setFocusable(true);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(12f);
        b.setBackground(gd);
        b.setPadding(18, 10, 18, 10);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(4, 0, 4, 0);
        b.setLayoutParams(lp);
        return b;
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
                statusText.setText("✅ جاهز");
                appendBotBubble(res.replyText, res.images, res.generatedImage);
                if (vault.isTtsEnabled()) voice.speak(res.replyText);
            });
        });
    }

    private void toggleVoice() {
        voice.stopSpeaking();
        if (!voice.isRecording()) {
            if (!voice.hasMicPermission()) {
                requestMicIfNeeded();
                return;
            }
            if (voice.startRecording()) {
                micButton.setText("⏹️ إيقاف");
                statusText.setText("🎙️ أستمع إليك... اضغط إيقاف عند الانتهاء");
            } else {
                Toast.makeText(this, "تعذر تشغيل الميكروفون", Toast.LENGTH_SHORT).show();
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
                    statusText.setText("✅ جاهز");
                    appendBotBubble(res.replyText, res.images, res.generatedImage);
                    if (vault.isTtsEnabled()) voice.speak(res.replyText);
                });
            });
        }
    }

    private void handlePickedFile(Uri uri) {
        String mime = getContentResolver().getType(uri);
        String path = uri.toString().toLowerCase();
        boolean isPdf = "application/pdf".equalsIgnoreCase(mime) || path.endsWith(".pdf");
        boolean isText = mime != null && mime.startsWith("text/");

        if (isPdf) {
            appendUserBubble("📄 تم اختيار ملف PDF للتلخيص");
            statusText.setText("⏳ جارٍ قراءة وتلخيص PDF...");
            executor.execute(() -> {
                List<byte[]> pages = WeatherPrayerPdfTool.renderPdfPagesToJpeg(this, uri, 2);
                if (pages.isEmpty()) {
                    mainHandler.post(() -> appendBotBubble("تعذر قراءة صفحات ملف PDF.", null, null));
                    return;
                }
                AssistantBrain.BrainResponse res = brain.processText(
                        "لخّص محتوى هذه الصفحة من ملف PDF بالعربية بوضوح ونقاط مرتبة.",
                        pages.get(0), "image/jpeg");
                mainHandler.post(() -> {
                    statusText.setText("✅ جاهز");
                    appendBotBubble(res.replyText, null, null);
                });
            });
        } else if (isText) {
            appendUserBubble("📝 تم اختيار مستند نصي للتلخيص");
            statusText.setText("⏳ جارٍ تلخيص المستند...");
            executor.execute(() -> {
                String content = WeatherPrayerPdfTool.readTextFile(this, uri);
                AssistantBrain.BrainResponse res = brain.processText(
                        "لخّص هذا المستند بالعربية:\n\n" + content, null, null);
                mainHandler.post(() -> {
                    statusText.setText("✅ جاهز");
                    appendBotBubble(res.replyText, null, null);
                });
            });
        } else {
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
                    statusText.setText("✅ جاهز");
                    appendBotBubble(res.replyText, null, null);
                });
            });
        }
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
        TextView tv = makeBubble("أنت: " + text, true);
        chatContainer.addView(tv);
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
                iv.setFocusable(true);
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
        tv.setFocusable(true);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(user ? "#1D4ED8" : "#1E293B"));
        gd.setCornerRadius(14f);
        tv.setBackground(gd);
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
        cap.setText(caption + " (انقر للتكبير أو اضغط رجوع)");
        cap.setTextColor(Color.WHITE);
        cap.setGravity(Gravity.CENTER);
        cap.setPadding(12, 12, 12, 12);
        wrap.addView(cap);

        dlg.setContentView(wrap);
        dlg.show();
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(remoteCmdReceiver); } catch (Exception ignored) {}
        voice.destroy();
        super.onDestroy();
    }
}
