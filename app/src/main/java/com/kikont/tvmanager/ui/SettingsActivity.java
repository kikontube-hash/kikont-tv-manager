package com.kikont.tvmanager.ui;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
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

public class SettingsActivity extends AppCompatActivity {

    private KeyVault vault;
    private QrCompanionServer qrServer;
    private boolean localKeyCapture = false;
    private TextView remoteKeyStatus;
    private EditText geminiEdit, serperEdit, groqEdit, cityEdit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        vault = new KeyVault(this);
        qrServer = new QrCompanionServer(this);
        qrServer.start();
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 24, 28, 28);

        TextView header = new TextView(this);
        header.setText("⚙️ إعدادات Kikont TV Manager");
        header.setTextColor(Color.parseColor("#38BDF8"));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        root.addView(header);

        // قسم رمز QR ورفيق الهاتف
        LinearLayout qrBox = new LinearLayout(this);
        qrBox.setOrientation(LinearLayout.VERTICAL);
        qrBox.setBackgroundColor(Color.parseColor("#1E293B"));
        qrBox.setPadding(20, 20, 20, 20);
        LinearLayout.LayoutParams qbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qbp.setMargins(0, 14, 0, 14);

        TextView qrTitle = new TextView(this);
        qrTitle.setText("📱 إدخال المفاتيح والتحكم من الهاتف عبر QR (نفس الواي فاي)");
        qrTitle.setTextColor(Color.WHITE);
        qrTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        qrBox.addView(qrTitle);

        TextView qrInfo = new TextView(this);
        qrInfo.setText("الرابط: " + qrServer.getServerUrl() + "\nرمز الحماية (PIN): " + qrServer.getPinCode());
        qrInfo.setTextColor(Color.parseColor("#22C55E"));
        qrInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        qrInfo.setPadding(0, 8, 0, 12);
        qrBox.addView(qrInfo);

        Bitmap qrBmp = qrServer.generateQrBitmap(340);
        if (qrBmp != null) {
            ImageView qrImg = new ImageView(this);
            qrImg.setImageBitmap(qrBmp);
            LinearLayout.LayoutParams qip = new LinearLayout.LayoutParams(340, 340);
            qip.gravity = Gravity.CENTER_HORIZONTAL;
            qrBox.addView(qrImg, qip);
        }
        root.addView(qrBox, qbp);

        // حقول المفاتيح اليدوية
        geminiEdit = addInput(root, "مفتاح Gemini (أساسي)" + (vault.hasGeminiKey() ? " — [محفوظ ✓]" : ""), true);
        serperEdit = addInput(root, "مفتاح Serper لصور Google (اختياري)" + (vault.hasSerperKey() ? " — [محفوظ ✓]" : ""), true);
        groqEdit = addInput(root, "مفتاح Groq للصور والصوت (اختياري)" + (vault.hasGroqKey() ? " — [محفوظ ✓]" : ""), true);
        cityEdit = addInput(root, "المدينة للطقس والصلاة (الحالية: " + vault.getCity() + ")", false);
        cityEdit.setText(vault.getCity());

        Button saveKeysBtn = makeBtn("💾 حفظ المفاتيح والإعدادات مشفرة", "#22C55E", "#0F172A");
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

        // خيارات المحادثة والصوت
        CheckBox contCb = makeCheckBox("تفعيل المحادثة المستمرة (تذكر السياق)", vault.isContinuousChat());
        contCb.setOnCheckedChangeListener((b, c) -> vault.setContinuousChat(c));
        root.addView(contCb);

        CheckBox ttsCb = makeCheckBox("قراءة الردود صوتياً تلقائياً", vault.isTtsEnabled());
        ttsCb.setOnCheckedChangeListener((b, c) -> vault.setTtsEnabled(c));
        root.addView(ttsCb);

        CheckBox dblCb = makeCheckBox("فتح النافذة بضغطتين سريعتين على زر الريموت", vault.isDoublePressMode());
        dblCb.setOnCheckedChangeListener((b, c) -> vault.setDoublePressMode(c));
        root.addView(dblCb);

        // تخصيص حجم الخط
        TextView fontLbl = new TextView(this);
        fontLbl.setText("حجم الخط (الحالي: " + vault.getFontSizeSp() + "sp):");
        fontLbl.setTextColor(Color.WHITE);
        fontLbl.setPadding(0, 14, 0, 6);
        root.addView(fontLbl);

        LinearLayout fontRow = new LinearLayout(this);
        for (int sz : new int[]{16, 18, 22, 25}) {
            Button fb = makeBtn(sz + "", "#1E293B", "#FFFFFF");
            fb.setOnClickListener(v -> {
                vault.setFontSizeSp(sz);
                fontLbl.setText("حجم الخط (الحالي: " + sz + "sp):");
            });
            fontRow.addView(fb);
        }
        root.addView(fontRow);

        // تخصيص لون الخلفية
        TextView bgLbl = new TextView(this);
        bgLbl.setText("لون خلفية المحادثة:");
        bgLbl.setTextColor(Color.WHITE);
        bgLbl.setPadding(0, 14, 0, 6);
        root.addView(bgLbl);

        LinearLayout bgRow = new LinearLayout(this);
        String[][] colors = {{"كحلي", "#0F172A"}, {"أسود OLED", "#000000"}, {"رمادي", "#1B262C"}, {"بنفسجي", "#1A1025"}};
        for (String[] c : colors) {
            Button cb = makeBtn(c[0], c[1], "#FFFFFF");
            cb.setOnClickListener(v -> {
                vault.setBgColorHex(c[1]);
                Toast.makeText(this, "تم اختيار لون: " + c[0], Toast.LENGTH_SHORT).show();
            });
            bgRow.addView(cb);
        }
        root.addView(bgRow);

        // إعداد زر الريموت والصلاحيات للتلفاز الصيني
        remoteKeyStatus = new TextView(this);
        remoteKeyStatus.setText("🎮 زر الريموت الحالي: " + KeyEvent.keyCodeToString(vault.getRemoteKeyCode())
                + " (" + vault.getRemoteKeyCode() + ")");
        remoteKeyStatus.setTextColor(Color.parseColor("#38BDF8"));
        remoteKeyStatus.setPadding(0, 18, 0, 8);
        root.addView(remoteKeyStatus);

        Button mapKeyBtn = makeBtn("🎯 تعيين زر الريموت الآن", "#38BDF8", "#0F172A");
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

        Button accBtn = makeBtn("🔓 تفعيل خدمة زر الريموت (Accessibility)", "#334155", "#FFFFFF");
        accBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "افتح إعدادات إمكانية الوصول يدوياً من النظام", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(accBtn);

        Button overlayBtn = makeBtn("🪟 منح إذن النافذة المنبثقة فوق التطبيقات", "#334155", "#FFFFFF");
        overlayBtn.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, "هذا الصندوق يستخدم النافذة البديلة تلقائياً ✓", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(overlayBtn);

        Button clearMemBtn = makeBtn("🧹 مسح الذاكرة الدائمة", "#7F1D1D", "#FFFFFF");
        clearMemBtn.setOnClickListener(v -> {
            vault.clearMemories();
            Toast.makeText(this, "تم مسح الذاكرة.", Toast.LENGTH_SHORT).show();
        });
        root.addView(clearMemBtn);

        scroll.addView(root);
        setContentView(scroll);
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
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(Color.parseColor("#94A3B8"));
        et.setBackgroundColor(Color.parseColor("#1E293B"));
        et.setPadding(16, 14, 16, 14);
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
        cb.setTextColor(Color.WHITE);
        cb.setChecked(checked);
        cb.setPadding(8, 10, 8, 10);
        return cb;
    }

    private Button makeBtn(String text, String bgHex, String txtHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setBackgroundColor(Color.parseColor(bgHex));
        b.setTextColor(Color.parseColor(txtHex));
        b.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(6, 8, 6, 8);
        b.setLayoutParams(lp);
        return b;
    }

    @Override
    protected void onDestroy() {
        RemoteAccessibilityService.setKeyCaptureListener(null);
        if (qrServer != null) qrServer.stop();
        super.onDestroy();
    }
}
