package com.kikont.tvmanager.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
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

import com.kikont.tvmanager.security.QrCompanionServer;
import com.kikont.tvmanager.tools.BoxDoctorTool;
import com.kikont.tvmanager.tools.TvBoxTools;
import com.kikont.tvmanager.tv.TvUiHelper;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TvToolsActivity extends AppCompatActivity {

    private TextView resultBox;
    private LinearLayout filesListContainer;
    private LinearLayout appsListContainer;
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

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));
        TvUiHelper.prepareTvScrollView(scroll);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 24, 28, 28);

        TextView title = new TextView(this);
        title.setText("🧰 مركز أدوات الصندوق (Kikont Box Manager)");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        root.addView(title);

        // أزرار الأداء
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button boostBtn = TvUiHelper.createTvButton(this, "🧹 تسريع الرام والكاش", "#22C55E", "#0F172A");
        boostBtn.setOnClickListener(v -> resultBox.setText(TvBoxTools.boostBoxRam(this)));
        row1.addView(boostBtn);

        Button speedBtn = TvUiHelper.createTvButton(this, "🚀 فحص سرعة الإنترنت", "#38BDF8", "#0F172A");
        speedBtn.setOnClickListener(v -> {
            resultBox.setText("⏳ جارٍ قياس سرعة الإنترنت للبث...");
            executor.execute(() -> {
                String r = TvBoxTools.testInternetSpeed();
                mainHandler.post(() -> resultBox.setText(r));
            });
        });
        row1.addView(speedBtn);

        Button healthBtn = TvUiHelper.createTvButton(this, "🩺 حالة الجهاز", "#1E293B", "#FFFFFF");
        healthBtn.setOnClickListener(v -> resultBox.setText(BoxDoctorTool.getDeviceHealthReport(this)));
        row1.addView(healthBtn);
        root.addView(row1);

        // مؤقت النوم واختصارات النظام
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button sleepBtn = TvUiHelper.createTvButton(this, "⏱️ مؤقت نوم (30 د)", "#1E293B", "#FFFFFF");
        sleepBtn.setOnClickListener(v -> resultBox.setText(BoxDoctorTool.scheduleSleepTimer(this, 30)));
        row2.addView(sleepBtn);

        Button wifiBtn = TvUiHelper.createTvButton(this, "📶 إعدادات الواي فاي", "#1E293B", "#FFFFFF");
        wifiBtn.setOnClickListener(v -> TvBoxTools.openSystemSettingsShortcut(this, "wifi"));
        row2.addView(wifiBtn);

        Button dispBtn = TvUiHelper.createTvButton(this, "🖥️ إعدادات الشاشة", "#1E293B", "#FFFFFF");
        dispBtn.setOnClickListener(v -> TvBoxTools.openSystemSettingsShortcut(this, "display"));
        row2.addView(dispBtn);
        root.addView(row2);

        resultBox = new TextView(this);
        resultBox.setText("اختر أي أداة بالأسهم واضغط OK للتنفيذ.");
        resultBox.setTextColor(Color.WHITE);
        resultBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        resultBox.setBackgroundColor(Color.parseColor("#1E293B"));
        resultBox.setPadding(18, 14, 18, 14);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, 12, 0, 16);
        root.addView(resultBox, rlp);

        // الملفات المرسلة من الهاتف
        TextView filesTitle = new TextView(this);
        filesTitle.setText("📥 الملفات والتطبيقات المستلمة من الهاتف (اضغط OK للفتح/التثبيت):");
        filesTitle.setTextColor(Color.parseColor("#FACC15"));
        filesTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        root.addView(filesTitle);

        filesListContainer = new LinearLayout(this);
        filesListContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(filesListContainer);
        loadReceivedFiles();

        // مدير التطبيقات
        TextView appsTitle = new TextView(this);
        appsTitle.setText("📦 التطبيقات المثبتة (OK لفتح التطبيق | زر إعدادات التطبيق للكاش/الحذف):");
        appsTitle.setTextColor(Color.parseColor("#38BDF8"));
        appsTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        appsTitle.setPadding(0, 18, 0, 8);
        root.addView(appsTitle);

        appsListContainer = new LinearLayout(this);
        appsListContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(appsListContainer);
        loadInstalledApps();

        scroll.addView(root);
        setContentView(scroll);
        boostBtn.requestFocus();
    }

    private void loadReceivedFiles() {
        filesListContainer.removeAllViews();
        File[] files = TvBoxTools.getReceivedFilesDir(this).listFiles();
        if (files == null || files.length == 0) {
            TextView empty = new TextView(this);
            empty.setText("لا توجد ملفات مستلمة بعد. أرسل ملفاً أو APK من صفحة الهاتف!");
            empty.setTextColor(Color.parseColor("#94A3B8"));
            empty.setPadding(8, 8, 8, 8);
            filesListContainer.addView(empty);
            return;
        }
        for (File f : files) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button openBtn = TvUiHelper.createTvButton(this, "📄 " + f.getName(), "#1E293B", "#FFFFFF");
            openBtn.setOnClickListener(v -> resultBox.setText(TvBoxTools.openOrInstallFile(this, f)));
            row.addView(openBtn);

            Button delBtn = TvUiHelper.createTvButton(this, "🗑️ حذف", "#7F1D1D", "#FFFFFF");
            delBtn.setOnClickListener(v -> {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                loadReceivedFiles();
            });
            row.addView(delBtn);
            filesListContainer.addView(row);
        }
    }

    private void loadInstalledApps() {
        appsListContainer.removeAllViews();
        List<TvBoxTools.AppItem> apps = TvBoxTools.getInstalledUserApps(this);
        for (TvBoxTools.AppItem item : apps) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            Button launchBtn = TvUiHelper.createTvButton(this, "▶️ " + item.label, "#1E293B", "#FFFFFF");
            launchBtn.setOnClickListener(v -> resultBox.setText(BoxDoctorTool.launchAppByName(this, item.label)));
            row.addView(launchBtn);

            Button infoBtn = TvUiHelper.createTvButton(this, "⚙️ إدارة / كاش", "#334155", "#FFFFFF");
            infoBtn.setOnClickListener(v -> {
                try {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", item.packageName, null));
                    startActivity(i);
                } catch (Exception e) {
                    resultBox.setText("تعذر فتح صفحة التطبيق.");
                }
            });
            row.addView(infoBtn);
            appsListContainer.addView(row);
        }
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
}
