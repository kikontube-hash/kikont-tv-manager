package com.kikont.tvmanager.tools;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Environment;
import android.provider.Settings;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class TvBoxTools {

    public static class AppItem {
        public final String label;
        public final String packageName;

        public AppItem(String label, String packageName) {
            this.label = label;
            this.packageName = packageName;
        }
    }

    private static final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build();

    public static String boostBoxRam(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(before);
            long beforeFreeMb = before.availMem / (1024 * 1024);

            PackageManager pm = ctx.getPackageManager();
            List<PackageInfo> pkgs = pm.getInstalledPackages(0);
            int closedCount = 0;
            String myPkg = ctx.getPackageName();
            for (PackageInfo pi : pkgs) {
                if (pi.packageName.equals(myPkg)) continue;
                boolean isSystem = (pi.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                if (!isSystem) {
                    try {
                        am.killBackgroundProcesses(pi.packageName);
                        closedCount++;
                    } catch (Exception ignored) {}
                }
            }

            cleanDir(ctx.getCacheDir());

            ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(after);
            long afterFreeMb = after.availMem / (1024 * 1024);
            long gained = Math.max(0, afterFreeMb - beforeFreeMb);

            return "🧹 تم تنشيط الصندوق وتنظيف الكاش:\n"
                    + "• تطبيقات الخلفية المفحوصة: " + closedCount + "\n"
                    + "• الرام المتاح قبل التنظيف: " + beforeFreeMb + " MB\n"
                    + "• الرام المتاح الآن: " + afterFreeMb + " MB (تحرير " + gained + " MB)";
        } catch (Exception e) {
            return "تعذر تنظيف الرام: " + e.getMessage();
        }
    }

    private static void cleanDir(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) cleanDir(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    public static String testInternetSpeed() {
        try {
            long t0 = System.currentTimeMillis();
            Request req = new Request.Builder()
                    .url("https://speed.cloudflare.com/__down?bytes=2000000")
                    .get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    return "تعذر قياس السرعة (HTTP " + resp.code() + ")";
                }
                long ttfb = System.currentTimeMillis() - t0;
                InputStream is = resp.body().byteStream();
                byte[] buf = new byte[16384];
                long totalBytes = 0;
                int n;
                long dlStart = System.currentTimeMillis();
                while ((n = is.read(buf)) != -1) {
                    totalBytes += n;
                }
                long dlMs = Math.max(1, System.currentTimeMillis() - dlStart);
                double mbps = (totalBytes * 8.0) / (dlMs * 1000.0);
                String quality = mbps >= 25 ? "ممتازة (4K بدون تقطيع)"
                        : (mbps >= 10 ? "جيدة جداً (HD/FHD)"
                        : (mbps >= 4 ? "متوسطة (SD/HD)" : "ضعيفة (قد يسبب تقطيعاً)"));
                return String.format(Locale.US,
                        "🚀 نتيجة فحص سرعة الإنترنت:\n• سرعة التحميل: %.2f Mbps\n• زمن الاستجابة (Ping): %d ms\n• التقييم للبث وIPTV: %s",
                        mbps, ttfb, quality);
            }
        } catch (Exception e) {
            return "فشل فحص السرعة (تأكد من الاتصال بالإنترنت): " + e.getMessage();
        }
    }

    public static List<AppItem> getInstalledUserApps(Context ctx) {
        List<AppItem> list = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        for (ApplicationInfo ai : apps) {
            if (ai.packageName.equals(ctx.getPackageName())) continue;
            boolean hasLauncher = pm.getLaunchIntentForPackage(ai.packageName) != null
                    || pm.getLeanbackLaunchIntentForPackage(ai.packageName) != null;
            if (hasLauncher) {
                list.add(new AppItem(ai.loadLabel(pm).toString(), ai.packageName));
            }
        }
        Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return list;
    }

    public static File getReceivedFilesDir(Context ctx) {
        File base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (base == null) base = ctx.getFilesDir();
        File dir = new File(base, "KikontReceived");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static String openOrInstallFile(Context ctx, File file) {
        try {
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", file);
            String name = file.getName().toLowerCase(Locale.ROOT);
            String mime = "*/*";
            if (name.endsWith(".apk")) {
                mime = "application/vnd.android.package-archive";
            } else {
                int dot = name.lastIndexOf('.');
                if (dot >= 0) {
                    String ext = name.substring(dot + 1);
                    String guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                    if (guessed != null) mime = guessed;
                }
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mime);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(intent);
            return "تم فتح: " + file.getName();
        } catch (Exception e) {
            return "تعذر فتح الملف (" + file.getName() + "): " + e.getMessage();
        }
    }

    public static String openSystemSettingsShortcut(Context ctx, String type) {
        try {
            String action = Settings.ACTION_SETTINGS;
            if ("wifi".equalsIgnoreCase(type)) action = Settings.ACTION_WIFI_SETTINGS;
            else if ("display".equalsIgnoreCase(type)) action = Settings.ACTION_DISPLAY_SETTINGS;
            else if ("storage".equalsIgnoreCase(type)) action = Settings.ACTION_INTERNAL_STORAGE_SETTINGS;
            else if ("apps".equalsIgnoreCase(type)) action = Settings.ACTION_APPLICATION_SETTINGS;

            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return "تم فتح إعدادات النظام.";
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
                return "تم فتح الإعدادات العامة.";
            } catch (Exception ex) {
                return "لم يسمح النظام الصيني بفتح هذه القائمة مباشرة.";
            }
        }
    }

    public static String getWeather(String city) {
        try {
            String target = (city == null || city.trim().isEmpty()) ? "Casablanca" : city.trim();
            String geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name="
                    + URLEncoder.encode(target, "UTF-8") + "&count=1&language=ar";
            Request req1 = new Request.Builder().url(geoUrl).get().build();
            double lat = 33.5731, lon = -7.5898;
            String resolvedName = target;
            try (Response r1 = client.newCall(req1).execute()) {
                if (r1.isSuccessful() && r1.body() != null) {
                    JSONObject g = new JSONObject(r1.body().string());
                    JSONArray res = g.optJSONArray("results");
                    if (res != null && res.length() > 0) {
                        JSONObject item = res.getJSONObject(0);
                        lat = item.getDouble("latitude");
                        lon = item.getDouble("longitude");
                        resolvedName = item.optString("name", target);
                    }
                }
            }

            String wUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                    + "&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code&timezone=auto";
            Request req2 = new Request.Builder().url(wUrl).get().build();
            try (Response r2 = client.newCall(req2).execute()) {
                if (!r2.isSuccessful() || r2.body() == null) return "تعذر جلب حالة الطقس.";
                JSONObject w = new JSONObject(r2.body().string()).getJSONObject("current");
                double temp = w.optDouble("temperature_2m", 0);
                int hum = w.optInt("relative_humidity_2m", 0);
                double wind = w.optDouble("wind_speed_10m", 0);
                int code = w.optInt("weather_code", 0);
                return "🌤️ الطقس في " + resolvedName + ":\n"
                        + "• الحالة: " + weatherCodeToArabic(code) + "\n"
                        + "• الحرارة: " + temp + "°C\n"
                        + "• الرطوبة: " + hum + "% | الرياح: " + wind + " كم/س";
            }
        } catch (Exception e) {
            return "تعذر جلب الطقس: " + e.getMessage();
        }
    }

    private static String weatherCodeToArabic(int code) {
        if (code == 0) return "سماء صافية";
        if (code <= 3) return "غائم جزئياً";
        if (code <= 48) return "ضباب";
        if (code <= 67) return "أمطار";
        if (code <= 77) return "ثلوج";
        if (code <= 82) return "زخات مطرية";
        return "عواصف رعدية";
    }
}
