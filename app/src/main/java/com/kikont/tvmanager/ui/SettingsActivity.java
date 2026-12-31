package com.kikont.tvmanager.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.kikont.tvmanager.security.KeyVault;
import com.kikont.tvmanager.security.QrCompanionServer;
import com.kikont.tvmanager.tv.RemoteAccessibilityService;
import com.kikont.tvmanager.tv.TvUiHelper;

public class SettingsActivity extends AppCompatActivity {

    private KeyVault vault;
    private QrCompanionServer qrServer;
    private boolean localKeyCapture = false;
    private TextView remoteKeyStatus;
    private EditText geminiEdit, serperEdit, groqEdit, cityEdit;

    private final BroadcastReceiver dpadReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String key = intent.getStringExtra(QrCompanionServer.EXTRA_DPAD_KEY);
            int code = mapKey(key);
            if (code != 0) {
                getWindow().getDecorView().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
                getWindow().getDecorView().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        vault = new KeyVault(this);
        qrServer = QrCompanionServer.getInstance(this);
        qrServer.start();
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));
        TvUiHelper.prepareTvScrollView(scroll);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 24, 28, 28);

        TextView header = new TextView(this);
        header.setText("⚙️ إعدادات Kikont TV Manager");
        header.setTextColor(Color.parseColor("#38BDF8"));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        root.addView(header);

        LinearLayout qrBox = new LinearLayout(this);
        qrBox.setOrientation(LinearLayout.VERTICAL);
        qrBox.setBackgroundColor(Color.parseColor("#1E293B"));
        qrBox.setPadding(20, 20, 20, 20);
        LinearLayout.LayoutParams qbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qbp.setMargins(0, 14, 0, 14);

        TextView qrTitle = new TextView(this);
        qrTitle.setText("📱 الاقتران الدائم بالهاتف (امسح QR للاقتران فوراً بدون إعادة كتابة PIN!)");
        qrTitle.setTextColor(Color.WHITE);
        qrTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        qrBox.addView(qrTitle);

        TextView qrInfo = new TextView(this);
        qrInfo.setText("الرابط: " + qrServer.getServerUrl() + "\nرمز PIN (للإدخال اليدوي مرة واحدة فقط): " + qrServer.getPinCode());
        qrInfo.setTextColor(Color.parseColor("#22C55E"));
        qrInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        qrInfo.setPadding(0, 8, 0, 12);
        qrBox.addView(qrInfo);

        ImageView qrImg = new ImageView(this);
        Bitmap qrBmp = qrServer.generateQrBitmap(320);
        if (qrBmp != null) qrImg.setImageBitmap(qrBmp);
        LinearLayout.LayoutParams qip = new LinearLayout.LayoutParams(320, 320);
        qip.gravity = Gravity.CENTER_HORIZONTAL;
        qrBox.addView(qrImg, qip);

        Button unlinkBtn = TvUiHelper.createTvButton(this, "🔓 إلغاء اقتران الهواتف السابقة وتجديد QR", "#7F1D1D", "#FFFFFF");
        unlinkBtn.setOnClickListener(v -> {
            vault.resetPairingToken();
            Bitmap fresh = qrServer.generateQrBitmap(320);
            if (fresh != null) qrImg.setImageBitmap(fresh);
            Toast.makeText(this, "تم تجديد رمز الاقتران بنجاح ✓", Toast.LENGTH_SHORT).show();
        });
        qrBox.addView(unlinkBtn);
        root.addView(qrBox, qbp);

        geminiEdit = addInput(root, "مفتاح Gemini (أساسي)" + (vault.hasGeminiKey() ? " — [محفوظ ✓]" : ""), true);
        serperEdit = addInput(root, "مفتاح Serper لصور Google (اختياري)" + (vault.hasSerperKey() ? " — [محفوظ ✓]" : ""), true);
        groqEdit = addInput(root, "مفتاح Groq للصور والصوت (اختياري)" + (vault.hasGroqKey() ? " — [محفوظ ✓]" : ""), true);
        cityEdit = addInput(root, "المدينة للطقس (الحالية: " + vault.getCity() + ")", false);
        cityEdit.setText(vault.getCity());

        Button saveKeysBtn = TvUiHelper.createTvButton(this, "💾 حفظ المفاتيح والإعدادات مشفرة", "#22C55E", "#0F172A");
        saveKeysBtn.setOnClickListener(v -> {
            if (!geminiEdit.getText().toString().trim().isEmpty()) {
                vault.setGeminiKey(geminiEdit.getText().toString().trim());
                geminiEdit.setText("");
            }
            if (!serperEdit.getText().toString().trim().isEmpty()) {
                vault.setSerperKey(serperEdit.getText().toString().trim());
                serperEdit.setText("");
            }
            if (!groqEdit.getText().toString().trim().isEmpty()) {
                vault.setGroqKey(groqEdit.getText().toString().trim());
                groqEdit.setText("");
            }
            if (!cityEdit.getText().toString().trim().isEmpty()) {
                vault.setCity(cityEdit.getText().toString().trim());
            }
            Toast.makeText(this, "تم الحفظ في Android Keystore بنجاح ✓", Toast.LENGTH_SHORT).show();
        });
        root.addView(saveKeysBtn);

        CheckBox contCb = makeCheckBox("تفعيل المحادثة المستمرة (تذكر السياق)", vault.isContinuousChat());
        contCb.setOnCheckedChangeListener((b, c) -> vault.setContinuousChat(c));
        root.addView(contCb);

        CheckBox ttsCb = makeCheckBox("قراءة الردود صوتياً تلقائياً", vault.isTtsEnabled());
        ttsCb.setOnCheckedChangeListener((b, c) -> vault.setTtsEnabled(c));
        root.addView(ttsCb);

        CheckBox dblCb = makeCheckBox("فتح النافذة بضغطتين سريعتين على زر الريموت", vault.isDoublePressMode());
        dblCb.setOnCheckedChangeListener((b, c) -> vault.setDoublePressMode(c));
        root.addView(dblCb);

        TextView fontLbl = new TextView(this);
        fontLbl.setText("حجم الخط (الحالي: " + vault.getFontSizeSp() + "sp):");
        fontLbl.setTextColor(Color.WHITE);
        fontLbl.setPadding(0, 14, 0, 6);
        root.addView(fontLbl);

        LinearLayout fontRow = new LinearLayout(this);
        for (int sz : new int[]{16, 18, 22, 25}) {
            Button fb = TvUiHelper.createTvButton(this, sz + "", "#1E293B", "#FFFFFF");
            fb.setOnClickListener(v -> {
                vault.setFontSizeSp(sz);
                fontLbl.setText("حجم الخط (الحالي: " + sz + "sp):");
            });
            fontRow.addView(fb);
        }
        root.addView(fontRow);

        TextView bgLbl = new TextView(this);
        bgLbl.setText("لون خلفية المحادثة:");
        bgLbl.setTextColor(Color.WHITE);
        bgLbl.setPadding(0, 14, 0, 6);
        root.addView(bgLbl);

        LinearLayout bgRow = new LinearLayout(this);
        String[][] colors = {{"كحلي", "#0F172A"}, {"أسود OLED", "#000000"}, {"رمادي", "#1B262C"}, {"بنفسجي", "#1A1025"}};
        for (String[] c : colors) {
            Button cb = TvUiHelper.createTvButton(this, c[0], c[1], "#FFFFFF");
            cb.setOnClickListener(v -> {
                vault.setBgColorHex(c[1]);
                Toast.makeText(this, "تم اختيار لون: " + c[0], Toast.LENGTH_SHORT).show();
            });
            bgRow.addView(cb);
        }
        root.addView(bgRow);

        remoteKeyStatus = new TextView(this);
        remoteKeyStatus.setText("🎮 زر الريموت الحالي: " + KeyEvent.keyCodeToString(vault.getRemoteKeyCode())
                + " (" + vault.getRemoteKeyCode() + ")");
        remoteKeyStatus.setTextColor(Color.parseColor("#38BDF8"));
        remoteKeyStatus.setPadding(0, 18, 0, 8);
        root.addView(remoteKeyStatus);

        Button mapKeyBtn = TvUiHelper.createTvButton(this, "🎯 تعيين زر الريموت الآن", "#38BDF8", "#0F172A");
        mapKeyBtn.setOnClickListener(v -> {
            localKeyCapture = true;
            remoteKeyStatus.setText("⏳ اضغط الآن على أي زر في الريموت لتعيينه...");
            RemoteAccessibilityService.setKeyCaptureListener(code -> runOnUiThread(() -> {
                localKeyCapture = false;
                vault.setRemoteKeyCode(code);
                remoteKeyStatus.setText("✅ تم التعيين: " + KeyEvent.keyCodeToString(code) + " (" + code + ")");
            }));
        });
        root.addView(mapKeyBtn);

        Button accBtn = TvUiHelper.createTvButton(this, "🔓 تفعيل خدمة زر الريموت (Accessibility)", "#334155", "#FFFFFF");
        accBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "افتح إعدادات إمكانية الوصول يدوياً من النظام", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(accBtn);

        Button overlayBtn = TvUiHelper.createTvButton(this, "🪟 منح إذن النافذة المنبثقة فوق التطبيقات", "#334155", "#FFFFFF");
        overlayBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                Toast.makeText(this, "هذا الصندوق يستخدم النافذة البديلة تلقائياً ✓", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(overlayBtn);

        Button clearMemBtn = TvUiHelper.createTvButton(this, "🧹 مسح الذاكرة الدائمة", "#7F1D1D", "#FFFFFF");
        clearMemBtn.setOnClickListener(v -> {
            vault.clearMemories();
            Toast.makeText(this, "تم مسح الذاكرة.", Toast.LENGTH_SHORT).show();
        });
        root.addView(clearMemBtn);

        scroll.addView(root);
        setContentView(scroll);
        unlinkBtn.requestFocus();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (localKeyCapture && keyCode != KeyEvent.KEYCODE_BACK) {
            localKeyCapture = false;
            RemoteAccessibilityService.setKeyCaptureListener(null);
            vault.setRemoteKeyCode(keyCode);
            remoteKeyStatus.setText("✅ تم التعيين: " + KeyEvent.keyCodeToString(keyCode) + " (" + keyCode + ")");
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private EditText addInput(LinearLayout parent, String hint, boolean secret) {
        EditText et = new EditText(this);
        et.setHint(hint);
        TvUiHelper.styleTvEditText(et);
        if (secret) {
            et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 8, 0, 8);
        parent.addView(et, lp);
        return et;
    }

    private CheckBox makeCheckBox(String text, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setChecked(checked);
        TvUiHelper.styleTvCheckBox(cb);
        return cb;
    }

    private int mapKey(String k) {
        if ("DPAD_UP".equals(k)) return KeyEvent.KEYCODE_DPAD_UP;
        if ("DPAD_DOWN".equals(k)) return KeyEvent.KEYCODE_DPAD_DOWN;
        if ("DPAD_LEFT".equals(k)) return KeyEvent.KEYCODE_DPAD_LEFT;
        if ("DPAD_RIGHT".equals(k)) return KeyEvent.KEYCODE_DPAD_RIGHT;
        if ("DPAD_CENTER".equals(k)) return KeyEvent.KEYCODE_DPAD_CENTER;
        if ("BACK".equals(k)) return KeyEvent.KEYCODE_BACK;
        return 0;
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(QrCompanionServer.ACTION_REMOTE_DPAD);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(dpadReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(dpadReceiver, f);
        }
    }

    @Override
    protected void onPause() {
        try { unregisterReceiver(dpadReceiver); } catch (Exception ignored) {}
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        RemoteAccessibilityService.setKeyCaptureListener(null);
        super.onDestroy();
    }
}
