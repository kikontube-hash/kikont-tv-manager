package com.kikont.tvmanager.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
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
import com.kikont.tvmanager.tv.TvRemoteNavigator;
import com.kikont.tvmanager.tv.TvUiHelper;

public class SettingsActivity extends AppCompatActivity {

    private KeyVault vault;
    private QrCompanionServer qrServer;
    private TextView liveSyncBanner;
    private EditText geminiEdit, serperEdit, groqEdit, cityEdit, nameEdit;

    private final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (QrCompanionServer.ACTION_REMOTE_DPAD.equals(action)) {
                TvRemoteNavigator.handleDpadOnActivity(SettingsActivity.this,
                        intent.getStringExtra(QrCompanionServer.EXTRA_DPAD_KEY));
            } else if (QrCompanionServer.ACTION_KEYS_UPDATED.equals(action)) {
                refreshKeyHints();
                String status = intent.getStringExtra(QrCompanionServer.EXTRA_STATUS_TEXT);
                if (status != null) liveSyncBanner.setText(status);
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
        header.setText("🔑 إدارة المفاتيح وإعدادات الصديق الذكي");
        header.setTextColor(Color.parseColor("#38BDF8"));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        root.addView(header);

        liveSyncBanner = new TextView(this);
        liveSyncBanner.setBackgroundColor(Color.parseColor("#14532D"));
        liveSyncBanner.setTextColor(Color.WHITE);
        liveSyncBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        liveSyncBanner.setPadding(16, 12, 16, 12);
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbp.setMargins(0, 10, 0, 10);
        root.addView(liveSyncBanner, sbp);

        // بطاقة QR
        LinearLayout qrBox = new LinearLayout(this);
        qrBox.setOrientation(LinearLayout.VERTICAL);
        qrBox.setBackgroundColor(Color.parseColor("#1E293B"));
        qrBox.setPadding(18, 18, 18, 18);

        TextView qrInfo = new TextView(this);
        qrInfo.setText("📱 رابط الهاتف: " + qrServer.getServerUrl() + " | PIN: " + qrServer.getPinCode());
        qrInfo.setTextColor(Color.parseColor("#22C55E"));
        qrInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        qrBox.addView(qrInfo);

        ImageView qrImg = new ImageView(this);
        Bitmap qrBmp = qrServer.generateQrBitmap(260);
        if (qrBmp != null) qrImg.setImageBitmap(qrBmp);
        LinearLayout.LayoutParams qip = new LinearLayout.LayoutParams(260, 260);
        qip.gravity = Gravity.CENTER_HORIZONTAL;
        qrBox.addView(qrImg, qip);
        root.addView(qrBox);

        // إضافة مفاتيح متعددة
        geminiEdit = addInput(root, "", true);
        groqEdit = addInput(root, "", true);
        serperEdit = addInput(root, "", true);
        nameEdit = addInput(root, "", false);
        cityEdit = addInput(root, "", false);
        refreshKeyHints();

        LinearLayout keyBtns = new LinearLayout(this);
        keyBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button saveKeysBtn = TvUiHelper.createTvButton(this, "➕ إضافة وحفظ المفاتيح", "#22C55E", "#0F172A");
        saveKeysBtn.setOnClickListener(v -> {
            if (!geminiEdit.getText().toString().trim().isEmpty()) {
                vault.addGeminiKey(geminiEdit.getText().toString().trim());
                geminiEdit.setText("");
            }
            if (!groqEdit.getText().toString().trim().isEmpty()) {
                vault.addGroqKey(groqEdit.getText().toString().trim());
                groqEdit.setText("");
            }
            if (!serperEdit.getText().toString().trim().isEmpty()) {
                vault.setSerperKey(serperEdit.getText().toString().trim());
                serperEdit.setText("");
            }
            vault.setUserName(nameEdit.getText().toString().trim());
            if (!cityEdit.getText().toString().trim().isEmpty()) {
                vault.setCity(cityEdit.getText().toString().trim());
            }
            refreshKeyHints();
            Toast.makeText(this, "تمت الإضافة والحفظ في Keystore ✓", Toast.LENGTH_SHORT).show();
        });
        keyBtns.addView(saveKeysBtn);

        Button rotateBtn = TvUiHelper.createTvButton(this, "🔄 التبديل للمفتاح التالي", "#38BDF8", "#0F172A");
        rotateBtn.setOnClickListener(v -> {
            vault.rotateGeminiKey();
            vault.rotateGroqKey();
            refreshKeyHints();
            Toast.makeText(this, "تم التبديل للمفتاح التالي ✓", Toast.LENGTH_SHORT).show();
        });
        keyBtns.addView(rotateBtn);
        root.addView(keyBtns);

        LinearLayout clearBtns = new LinearLayout(this);
        clearBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button clrGem = TvUiHelper.createTvButton(this, "🗑️ مسح مفاتيح Gemini", "#7F1D1D", "#FFFFFF");
        clrGem.setOnClickListener(v -> { vault.clearGeminiKeys(); refreshKeyHints(); });
        clearBtns.addView(clrGem);

        Button clrGroq = TvUiHelper.createTvButton(this, "🗑️ مسح مفاتيح Groq", "#7F1D1D", "#FFFFFF");
        clrGroq.setOnClickListener(v -> { vault.clearGroqKeys(); refreshKeyHints(); });
        clearBtns.addView(clrGroq);
        root.addView(clearBtns);

        CheckBox friendCb = makeCheckBox("شخصية الصديق الودود بالدارجة (للشعر والقصص والدردشة)", vault.isFriendlyCompanionMode());
        friendCb.setOnCheckedChangeListener((b, c) -> vault.setFriendlyCompanionMode(c));
        root.addView(friendCb);

        CheckBox contCb = makeCheckBox("تفعيل المحادثة المستمرة (تذكر السياق)", vault.isContinuousChat());
        contCb.setOnCheckedChangeListener((b, c) -> vault.setContinuousChat(c));
        root.addView(contCb);

        CheckBox ttsCb = makeCheckBox("قراءة الردود صوتياً تلقائياً", vault.isTtsEnabled());
        ttsCb.setOnCheckedChangeListener((b, c) -> vault.setTtsEnabled(c));
        root.addView(ttsCb);

        Button accBtn = TvUiHelper.createTvButton(this,
                RemoteAccessibilityService.isServiceEnabled() ? "✅ التحكم العام بالريموت مفعّل" : "🔓 تفعيل التحكم العام من الهاتف (Accessibility)",
                "#334155", "#FFFFFF");
        accBtn.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { Toast.makeText(this, "افتح إمكانية الوصول يدوياً من النظام", Toast.LENGTH_LONG).show(); }
        });
        root.addView(accBtn);

        Button clearMemBtn = TvUiHelper.createTvButton(this, "🧹 مسح ذاكرة الصديق", "#7F1D1D", "#FFFFFF");
        clearMemBtn.setOnClickListener(v -> {
            vault.clearMemories();
            Toast.makeText(this, "تم مسح الذاكرة.", Toast.LENGTH_SHORT).show();
        });
        root.addView(clearMemBtn);

        scroll.addView(root);
        setContentView(scroll);
        saveKeysBtn.requestFocus();
    }

    private void refreshKeyHints() {
        int gCount = vault.getGeminiKeys().size();
        int qCount = vault.getGroqKeys().size();
        geminiEdit.setHint("أضف مفتاح Gemini جديد (المحفوظ: " + gCount + " | النشط #" + (gCount > 0 ? vault.getActiveGeminiIndex() + 1 : 0) + ")");
        groqEdit.setHint("أضف مفتاح Groq جديد (المحفوظ: " + qCount + ")");
        serperEdit.setHint("مفتاح Serper للصور (اختياري)" + (vault.hasSerperKey() ? " — [محفوظ ✓]" : ""));
        nameEdit.setHint("اسمك الشخصي ليناديك به الصديق (اختياري)");
        nameEdit.setText(vault.getUserName());
        cityEdit.setText(vault.getCity());
        liveSyncBanner.setText("🔑 Gemini: " + gCount + " مفاتيح (النشط #" + (gCount > 0 ? vault.getActiveGeminiIndex() + 1 : 0)
                + ") | ⚡ Groq: " + qCount + " مفاتيح | التبديل تلقائي عند انتهاء الرصيد ✓");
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

    @Override
    protected void onResume() {
        super.onResume();
        TvRemoteNavigator.setAppInForeground(true);
        IntentFilter f = new IntentFilter();
        f.addAction(QrCompanionServer.ACTION_REMOTE_DPAD);
        f.addAction(QrCompanionServer.ACTION_KEYS_UPDATED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(syncReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(syncReceiver, f);
        }
    }

    @Override
    protected void onPause() {
        TvRemoteNavigator.setAppInForeground(false);
        try { unregisterReceiver(syncReceiver); } catch (Exception ignored) {}
        super.onPause();
    }
}
