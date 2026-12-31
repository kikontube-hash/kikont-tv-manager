package com.kikont.tvmanager.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.kikont.tvmanager.ai.AssistantBrain;
import com.kikont.tvmanager.search.ImageSearchManager;
import com.kikont.tvmanager.security.KeyVault;
import com.kikont.tvmanager.tools.VoiceRecorderHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class ChatViewHelper {

    public interface CloseCallback {
        void onCloseRequested();
    }

    private static class ChatEntry {
        final String text;
        final boolean isUser;
        final List<ImageSearchManager.ImageItem> images;
        final byte[] generatedImage;

        ChatEntry(String text, boolean isUser, List<ImageSearchManager.ImageItem> images, byte[] generatedImage) {
            this.text = text;
            this.isUser = isUser;
            this.images = images;
            this.generatedImage = generatedImage;
        }
    }

    private final Context ctx;
    private final KeyVault vault;
    private final AssistantBrain brain;
    private final VoiceRecorderHelper voice;
    private final CloseCallback closeCallback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final OkHttpClient imgClient = new OkHttpClient();

    private FrameLayout rootContainer;
    private LinearLayout chatPanel;
    private LinearLayout messagesList;
    private ScrollView scrollView;
    private EditText inputEdit;
    private Button micBtn;
    private TextView statusBar;

    // عارض الصور بالزوم
    private FrameLayout imageViewerOverlay;
    private ImageView fullImageView;
    private TextView imageCaption;
    private boolean inImageViewer = false;
    private boolean zoomed = false;
    private final List<Bitmap> viewerBitmaps = new ArrayList<>();
    private final List<String> viewerTitles = new ArrayList<>();
    private int viewerIndex = 0;

    private final List<ChatEntry> entries = new ArrayList<>();
    private int focusedEntryIndex = -1;

    public ChatViewHelper(Context ctx, CloseCallback closeCallback) {
        this.ctx = ctx;
        this.vault = new KeyVault(ctx);
        this.brain = new AssistantBrain(ctx);
        this.voice = new VoiceRecorderHelper(ctx);
        this.closeCallback = closeCallback;
    }

    public View buildView() {
        rootContainer = new FrameLayout(ctx) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && handleRemoteKey(event.getKeyCode())) {
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        rootContainer.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootContainer.setBackgroundColor(Color.parseColor("#B3000000"));
        rootContainer.setPadding(36, 28, 36, 28);

        int bgColor;
        try {
            bgColor = Color.parseColor(vault.getBgColorHex());
        } catch (Exception e) {
            bgColor = Color.parseColor("#0F172A");
        }

        chatPanel = new LinearLayout(ctx);
        chatPanel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(bgColor);
        panelBg.setCornerRadius(24f);
        panelBg.setStroke(3, Color.parseColor("#38BDF8"));
        chatPanel.setBackground(panelBg);
        chatPanel.setPadding(24, 20, 24, 20);

        // الشريط العلوي
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(ctx);
        title.setText("📺 Kikont TV Manager");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(title, tp);

        Button newChatBtn = makeTvButton("محادثة جديدة ◀", "#334155");
        newChatBtn.setOnClickListener(v -> startNewChat());
        topBar.addView(newChatBtn);

        Button closeBtn = makeTvButton("إغلاق ✖", "#7F1D1D");
        closeBtn.setOnClickListener(v -> closeCallback.onCloseRequested());
        topBar.addView(closeBtn);
        chatPanel.addView(topBar);

        statusBar = new TextView(ctx);
        statusBar.setText("▲▼ تنقل | OK قراءة/فتح صورة | ◀ محادثة جديدة | رجوع إغلاق");
        statusBar.setTextColor(Color.parseColor("#94A3B8"));
        statusBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusBar.setPadding(0, 6, 0, 10);
        chatPanel.addView(statusBar);

        // منطقة الرسائل
        scrollView = new ScrollView(ctx);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        messagesList = new LinearLayout(ctx);
        messagesList.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(messagesList);
        chatPanel.addView(scrollView, sp);

        // شريط الإدخال والميكروفون
        LinearLayout inputBar = new LinearLayout(ctx);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setGravity(Gravity.CENTER_VERTICAL);
        inputBar.setPadding(0, 12, 0, 0);

        micBtn = makeTvButton("🎤 تحدث", "#22C55E");
        micBtn.setTextColor(Color.parseColor("#0F172A"));
        micBtn.setOnClickListener(v -> toggleVoiceRecording());
        inputBar.addView(micBtn);

        inputEdit = new EditText(ctx);
        inputEdit.setHint("اكتب سؤالك أو أمرك للتلفاز...");
        inputEdit.setTextColor(Color.WHITE);
        inputEdit.setHintTextColor(Color.parseColor("#64748B"));
        inputEdit.setBackgroundColor(Color.parseColor("#1E293B"));
        inputEdit.setPadding(16, 12, 16, 12);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ep.setMargins(10, 0, 10, 0);
        inputBar.addView(inputEdit, ep);

        Button sendBtn = makeTvButton("إرسال", "#38BDF8");
        sendBtn.setTextColor(Color.parseColor("#0F172A"));
        sendBtn.setOnClickListener(v -> sendCurrentInput());
        inputBar.addView(sendBtn);

        chatPanel.addView(inputBar);
        rootContainer.addView(chatPanel);

        // بناء طبقة عارض الصور
        buildImageViewerOverlay();
        rootContainer.addView(imageViewerOverlay);

        addBotMessage("أهلاً بك في Kikont TV Manager! كيف يمكنني مساعدتك اليوم؟", null, null);
        micBtn.requestFocus();
        return rootContainer;
    }

    private void buildImageViewerOverlay() {
        imageViewerOverlay = new FrameLayout(ctx);
        imageViewerOverlay.setBackgroundColor(Color.parseColor("#F0000000"));
        imageViewerOverlay.setVisibility(View.GONE);

        fullImageView = new ImageView(ctx);
        fullImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imageViewerOverlay.addView(fullImageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        imageCaption = new TextView(ctx);
        imageCaption.setTextColor(Color.WHITE);
        imageCaption.setBackgroundColor(Color.parseColor("#99000000"));
        imageCaption.setPadding(20, 12, 20, 12);
        imageCaption.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        imageViewerOverlay.addView(imageCaption, cp);
    }

    private Button makeTvButton(String text, String colorHex) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setFocusable(true);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(colorHex));
        gd.setCornerRadius(12f);
        b.setBackground(gd);
        b.setPadding(20, 10, 20, 10);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(6, 0, 6, 0);
        b.setLayoutParams(lp);
        return b;
    }

    public boolean handleRemoteKey(int keyCode) {
        if (inImageViewer) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                closeImageViewer();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                zoomed = !zoomed;
                fullImageView.setScaleX(zoomed ? 2.2f : 1.0f);
                fullImageView.setScaleY(zoomed ? 2.2f : 1.0f);
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && viewerIndex > 0) {
                viewerIndex--;
                showCurrentViewerImage();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && viewerIndex < viewerBitmaps.size() - 1) {
                viewerIndex++;
                showCurrentViewerImage();
                return true;
            }
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            closeCallback.onCloseRequested();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && !entries.isEmpty() && !inputEdit.isFocused()) {
            focusedEntryIndex = Math.max(0, (focusedEntryIndex == -1 ? entries.size() - 1 : focusedEntryIndex - 1));
            highlightFocusedEntry();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && !entries.isEmpty() && !inputEdit.isFocused()) {
            focusedEntryIndex = Math.min(entries.size() - 1, focusedEntryIndex + 1);
            highlightFocusedEntry();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && !inputEdit.isFocused()) {
            startNewChat();
            return true;
        }
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                && focusedEntryIndex >= 0 && focusedEntryIndex < entries.size()
                && !inputEdit.isFocused() && !micBtn.isFocused()) {
            ChatEntry e = entries.get(focusedEntryIndex);
            if ((e.images != null && !e.images.isEmpty()) || e.generatedImage != null) {
                openImageViewerForEntry(e);
            } else {
                voice.speak(e.text);
            }
            return true;
        }
        return false;
    }

    private void highlightFocusedEntry() {
        for (int i = 0; i < messagesList.getChildCount(); i++) {
            View child = messagesList.getChildAt(i);
            boolean active = (i == focusedEntryIndex);
            child.setAlpha(active ? 1.0f : 0.85f);
            if (active) {
                scrollView.smoothScrollTo(0, child.getTop());
            }
        }
    }

    private void startNewChat() {
        voice.stopSpeaking();
        brain.resetConversation();
        entries.clear();
        messagesList.removeAllViews();
        focusedEntryIndex = -1;
        addBotMessage("تم بدء محادثة جديدة. تفضل بسؤالك!", null, null);
    }

    public void executeExternalCommand(String text) {
        if (text == null || text.trim().isEmpty()) return;
        addUserMessage(text);
        statusBar.setText("⏳ جارٍ التنفيذ...");
        executor.execute(() -> {
            AssistantBrain.BrainResponse res = brain.processText(text, null, null);
            mainHandler.post(() -> {
                statusBar.setText("▲▼ تنقل | OK قراءة/فتح صورة | ◀ محادثة جديدة | رجوع إغلاق");
                addBotMessage(res.replyText, res.images, res.generatedImage);
                if (vault.isTtsEnabled()) voice.speak(res.replyText);
            });
        });
    }

    private void sendCurrentInput() {
        String txt = inputEdit.getText().toString().trim();
        if (txt.isEmpty()) return;
        inputEdit.setText("");
        executeExternalCommand(txt);
    }

    private void toggleVoiceRecording() {
        voice.stopSpeaking();
        if (!voice.isRecording()) {
            if (voice.startRecording()) {
                micBtn.setText("⏹️ إيقاف");
                statusBar.setText("🎙️ أتحدث الآن... اضغط إيقاف عند الانتهاء");
            } else {
                statusBar.setText("⚠️ تأكد من إذن الميكروفون من الإعدادات");
            }
        } else {
            File file = voice.stopRecording();
            micBtn.setText("🎤 تحدث");
            if (file == null) return;
            statusBar.setText("⏳ جارٍ فهم الصوت...");
            executor.execute(() -> {
                AssistantBrain.BrainResponse res = brain.processVoiceFile(file, "audio/mp4");
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                mainHandler.post(() -> {
                    statusBar.setText("▲▼ تنقل | OK قراءة/فتح صورة | ◀ محادثة جديدة | رجوع إغلاق");
                    addBotMessage(res.replyText, res.images, res.generatedImage);
                    if (vault.isTtsEnabled()) voice.speak(res.replyText);
                });
            });
        }
    }

    private void addUserMessage(String text) {
        ChatEntry entry = new ChatEntry("أنت: " + text, true, null, null);
        entries.add(entry);
        TextView tv = createBubble(entry.text, true);
        messagesList.addView(tv);
        focusedEntryIndex = entries.size() - 1;
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private void addBotMessage(String text, List<ImageSearchManager.ImageItem> imgs, byte[] genImg) {
        ChatEntry entry = new ChatEntry(text, false, imgs, genImg);
        entries.add(entry);

        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView tv = createBubble(text, false);
        box.addView(tv);

        if (genImg != null && genImg.length > 0) {
            Bitmap bmp = BitmapFactory.decodeByteArray(genImg, 0, genImg.length);
            if (bmp != null) {
                ImageView iv = new ImageView(ctx);
                iv.setImageBitmap(bmp);
                iv.setAdjustViewBounds(true);
                iv.setMaxHeight(300);
                iv.setOnClickListener(v -> openImageViewerForEntry(entry));
                box.addView(iv);
            }
        }

        if (imgs != null && !imgs.isEmpty()) {
            TextView hint = new TextView(ctx);
            hint.setText("🖼️ تم العثور على " + imgs.size() + " صور (اضغط OK أو انقر للتكبير):");
            hint.setTextColor(Color.parseColor("#38BDF8"));
            hint.setPadding(8, 6, 8, 6);
            hint.setOnClickListener(v -> openImageViewerForEntry(entry));
            box.addView(hint);

            LinearLayout strip = new LinearLayout(ctx);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            int limit = Math.min(4, imgs.size());
            for (int i = 0; i < limit; i++) {
                ImageSearchManager.ImageItem item = imgs.get(i);
                ImageView thumb = new ImageView(ctx);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(180, 120);
                lp.setMargins(6, 4, 6, 4);
                thumb.setLayoutParams(lp);
                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb.setOnClickListener(v -> openImageViewerForEntry(entry));
                strip.addView(thumb);
                loadThumbnailAsync(item.imageUrl, thumb);
            }
            box.addView(strip);
        }

        messagesList.addView(box);
        focusedEntryIndex = entries.size() - 1;
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private TextView createBubble(String text, boolean isUser) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, vault.getFontSizeSp());
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(isUser ? "#1D4ED8" : "#1E293B"));
        bg.setCornerRadius(14f);
        tv.setBackground(bg);
        tv.setPadding(18, 12, 18, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 6, 0, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void loadThumbnailAsync(String url, ImageView target) {
        executor.execute(() -> {
            Bitmap bmp = fetchBitmap(url, 400);
            if (bmp != null) mainHandler.post(() -> target.setImageBitmap(bmp));
        });
    }

    private void openImageViewerForEntry(ChatEntry entry) {
        viewerBitmaps.clear();
        viewerTitles.clear();
        viewerIndex = 0;
        zoomed = false;
        fullImageView.setScaleX(1.0f);
        fullImageView.setScaleY(1.0f);

        if (entry.generatedImage != null) {
            Bitmap b = BitmapFactory.decodeByteArray(entry.generatedImage, 0, entry.generatedImage.length);
            if (b != null) {
                viewerBitmaps.add(b);
                viewerTitles.add("صورة مولدة بالذكاء الاصطناعي");
            }
        }
        if (entry.images != null && !entry.images.isEmpty()) {
            inImageViewer = true;
            imageViewerOverlay.setVisibility(View.VISIBLE);
            imageCaption.setText("⏳ جارٍ تحميل الصور...");
            executor.execute(() -> {
                for (ImageSearchManager.ImageItem item : entry.images) {
                    Bitmap b = fetchBitmap(item.imageUrl, 1280);
                    if (b != null) {
                        viewerBitmaps.add(b);
                        viewerTitles.add(item.title + " (" + item.source + ")");
                    }
                }
                mainHandler.post(this::showCurrentViewerImage);
            });
            return;
        }
        if (!viewerBitmaps.isEmpty()) {
            inImageViewer = true;
            imageViewerOverlay.setVisibility(View.VISIBLE);
            showCurrentViewerImage();
        }
    }

    private void showCurrentViewerImage() {
        if (viewerBitmaps.isEmpty()) {
            imageCaption.setText("تعذر تحميل الصورة. اضغط رجوع للعودة.");
            return;
        }
        fullImageView.setImageBitmap(viewerBitmaps.get(viewerIndex));
        imageCaption.setText((viewerIndex + 1) + "/" + viewerBitmaps.size() + " — "
                + viewerTitles.get(viewerIndex) + "\nOK: تكبير/تصغير | ◀ ▶: التنقل | رجوع: عودة");
    }

    private void closeImageViewer() {
        inImageViewer = false;
        imageViewerOverlay.setVisibility(View.GONE);
    }

    private Bitmap fetchBitmap(String url, int maxDim) {
        try {
            Request req = new Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", "KikontTvManager/1.0")
                    .get().build();
            try (Response resp = imgClient.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return null;
                byte[] bytes = resp.body().bytes();
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                int sample = 1;
                while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
                    sample *= 2;
                }
                BitmapFactory.Options opts2 = new BitmapFactory.Options();
                opts2.inSampleSize = sample;
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts2);
            }
        } catch (Exception e) {
            return null;
        }
    }

    public void destroy() {
        voice.destroy();
    }
}
