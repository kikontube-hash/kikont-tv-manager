package com.kikont.tvmanager.ui;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.kikont.tvmanager.ai.GeminiClient;
import com.kikont.tvmanager.ai.GroqClient;
import com.kikont.tvmanager.search.ImageSearchManager;
import com.kikont.tvmanager.security.KeyVault;
import com.kikont.tvmanager.tools.BoxDoctorTool;
import com.kikont.tvmanager.tools.VoiceRecorderHelper;
import com.kikont.tvmanager.tv.RemoteAccessibilityService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DiagnosticsActivity extends AppCompatActivity {

    private KeyVault vault;
    private VoiceRecorderHelper voice;
    private TextView reportView, remoteTestView;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        vault = new KeyVault(this);
        voice = new VoiceRecorderHelper(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 24, 28, 28);

        TextView title = new TextView(this);
        title.setText("🔍 التشخيص وفحص الصندوق والمفاتيح");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        root.addView(title);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, 12, 0, 12);

        Button runBtn = new Button(this);
        runBtn.setText("▶️ تشغيل الفحص الشامل");
        runBtn.setBackgroundColor(Color.parseColor("#22C55E"));
        runBtn.setTextColor(Color.parseColor("#0F172A"));
        runBtn.setFocusable(true);
        runBtn.setOnClickListener(v -> runDiagnostics(false));
        btnRow.addView(runBtn);

        Button serperBtn = new Button(this);
        serperBtn.setText("🖼️ فحص Serper (يستهلك 1 رصيد)");
        serperBtn.setBackgroundColor(Color.parseColor("#38BDF8"));
        serperBtn.setTextColor(Color.parseColor("#0F172A"));
        serperBtn.setFocusable(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(12, 0, 0, 0);
        serperBtn.setLayoutParams(slp);
        serperBtn.setOnClickListener(v -> runDiagnostics(true));
        btnRow.addView(serperBtn);
        root.addView(btnRow);

        remoteTestView = new TextView(this);
        remoteTestView.setText("🎮 اختبار زر الريموت: اضغط أي زر على الريموت لرؤية رمزه هنا.");
        remoteTestView.setTextColor(Color.parseColor("#FACC15"));
        remoteTestView.setBackgroundColor(Color.parseColor("#1E293B"));
        remoteTestView.setPadding(16, 14, 16, 14);
        root.addView(remoteTestView);

        reportView = new TextView(this);
        reportView.setTextColor(Color.WHITE);
        reportView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        reportView.setPadding(8, 16, 8, 16);
        root.addView(reportView);

        scroll.addView(root);
        setContentView(scroll);

        runDiagnostics(false);
    }

    private void runDiagnostics(boolean includeSerper) {
        reportView.setText("⏳ جارٍ الفحص...");
        executor.execute(() -> {
            GeminiClient gemini = new GeminiClient();
            GroqClient groq = new GroqClient();
            ImageSearchManager search = new ImageSearchManager();

            StringBuilder sb = new StringBuilder();
            sb.append(BoxDoctorTool.getDeviceHealthReport(this)).append("\n\n");
            sb.append("🔑 مفتاح Gemini: ").append(gemini.testKey(vault.getGeminiKey())).append("\n");
            sb.append("⚡ مفتاح Groq: ").append(groq.testKey(vault.getGroqKey())).append("\n");
            if (includeSerper) {
                sb.append("🖼️ مفتاح Serper: ").append(search.testSerperKey(vault.getSerperKey())).append("\n");
            } else {
                sb.append("🖼️ مفتاح Serper: ").append(vault.hasSerperKey() ? "محفوظ (اضغط زر فحص Serper لاختباره — يستهلك 1 رصيد)" : "غير مضبوط (اختياري)").append("\n");
            }
            sb.append("🎤 الميكروفون: ").append(voice.testMicrophone()).append("\n");
            sb.append("🎮 خدمة زر الريموت (Accessibility): ")
                    .append(RemoteAccessibilityService.isServiceEnabled() ? "مفعّلة ✓" : "غير مفعّلة (فعّلها من الإعدادات)")
                    .append("\n");
            sb.append("🪟 إذن النافذة المنبثقة (Overlay): ")
                    .append(Settings.canDrawOverlays(this) ? "ممنوح ✓" : "غير ممنوح (تُستخدم النافذة البديلة تلقائياً)");

            String result = sb.toString();
            mainHandler.post(() -> reportView.setText(result));
        });
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            return super.onKeyDown(keyCode, event);
        }
        String match = (keyCode == vault.getRemoteKeyCode()) ? " ✅ [يطابق زر المساعد المحفوظ]" : "";
        remoteTestView.setText("🎮 تم الضغط على الزر: " + KeyEvent.keyCodeToString(keyCode)
                + " (رقم: " + keyCode + ")" + match);
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        voice.destroy();
        super.onDestroy();
    }
}
