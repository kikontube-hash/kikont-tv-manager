package com.kikont.tvmanager.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.kikont.tvmanager.ai.GeminiClient;
import com.kikont.tvmanager.ai.GroqClient;
import com.kikont.tvmanager.search.ImageSearchManager;
import com.kikont.tvmanager.security.KeyVault;
import com.kikont.tvmanager.security.QrCompanionServer;
import com.kikont.tvmanager.tools.BoxDoctorTool;
import com.kikont.tvmanager.tools.VoiceRecorderHelper;
import com.kikont.tvmanager.tv.RemoteAccessibilityService;
import com.kikont.tvmanager.tv.TvUiHelper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DiagnosticsActivity extends AppCompatActivity {

    private KeyVault vault;
    private VoiceRecorderHelper voice;
    private TextView reportView, remoteTestView;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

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
        voice = new VoiceRecorderHelper(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));
        TvUiHelper.prepareTvScrollView(scroll);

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

        Button runBtn = TvUiHelper.createTvButton(this, "▶️ تشغيل الفحص الشامل", "#22C55E", "#0F172A");
        runBtn.setOnClickListener(v -> runDiagnostics(false));
        btnRow.addView(runBtn);

        Button serperBtn = TvUiHelper.createTvButton(this, "🖼️ فحص Serper (1 رصيد)", "#38BDF8", "#0F172A");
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
        runBtn.requestFocus();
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
                sb.append("🖼️ مفتاح Serper: ").append(vault.hasSerperKey() ? "محفوظ (اضغط زر فحص Serper لاختباره)" : "غير مضبوط (اختياري)").append("\n");
            }
            sb.append("🎤 الميكروفون: ").append(voice.testMicrophone()).append("\n");
            sb.append("🎮 خدمة زر الريموت (Accessibility): ")
                    .append(RemoteAccessibilityService.isServiceEnabled() ? "مفعّلة ✓" : "غير مفعّلة")
                    .append("\n");
            sb.append("🪟 إذن النافذة المنبثقة (Overlay): ")
                    .append(Settings.canDrawOverlays(this) ? "ممنوح ✓" : "غير ممنوح (تُستخدم النافذة البديلة تلقائياً)");

            String result = sb.toString();
            mainHandler.post(() -> reportView.setText(result));
        });
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event);
        String match = (keyCode == vault.getRemoteKeyCode()) ? " ✅ [يطابق زر المساعد]" : "";
        remoteTestView.setText("🎮 تم الضغط على الزر: " + KeyEvent.keyCodeToString(keyCode)
                + " (رقم: " + keyCode + ")" + match);
        return super.onKeyDown(keyCode, event);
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
        voice.destroy();
        super.onDestroy();
    }
}
