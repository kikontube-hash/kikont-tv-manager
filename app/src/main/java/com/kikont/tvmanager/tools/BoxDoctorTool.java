package com.kikont.tvmanager.tools;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.view.KeyEvent;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class BoxDoctorTool {

    private static final Handler sleepHandler = new Handler(Looper.getMainLooper());
    private static Runnable pendingSleepTask = null;

    public static String getDeviceHealthReport(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long totalRamMb = mi.totalMem / (1024 * 1024);
            long availRamMb = mi.availMem / (1024 * 1024);
            long usedRamMb = totalRamMb - availRamMb;

            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            long totalGb = (stat.getBlockCountLong() * stat.getBlockSizeLong()) / (1024L * 1024L * 1024L);
            long freeGb = (stat.getAvailableBlocksLong() * stat.getBlockSizeLong()) / (1024L * 1024L * 1024L);

            AudioManager audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            int curVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            int maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int volPct = maxVol > 0 ? (curVol * 100 / maxVol) : 0;

            sb.append("📺 تقرير حالة الجهاز (").append(Build.MODEL).append("):\n");
            sb.append("• الذاكرة (RAM): مستعمل ").append(usedRamMb).append(" MB / متاح ").append(availRamMb)
                    .append(" MB (الإجمالي ").append(totalRamMb).append(" MB)\n");
            sb.append("• التخزين الداخلي: متاح ").append(freeGb).append(" GB من أصل ").append(totalGb).append(" GB\n");
            sb.append("• الشبكة: ").append(getNetworkType(ctx)).append(" | IP: ").append(getLocalIpAddress()).append("\n");
            sb.append("• مستوى الصوت: ").append(volPct).append("%\n");
            sb.append("• إصدار النظام: Android ").append(Build.VERSION.RELEASE);
        } catch (Exception e) {
            sb.append("تعذر قراءة بعض بيانات الجهاز: ").append(e.getMessage());
        }
        return sb.toString();
    }

    public static String getNetworkType(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network net = cm.getActiveNetwork();
            if (net == null) return "غير متصل";
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps == null) return "متصل";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "كابل إيثرنت (LAN)";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "واي فاي (Wi-Fi)";
            return "متصل بالإنترنت";
        } catch (Exception e) {
            return "غير معروف";
        }
    }

    public static String getLocalIpAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }

    public static String adjustVolume(Context ctx, String mode, int percentValue) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if ("mute".equalsIgnoreCase(mode)) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI);
                return "تم كتم الصوت.";
            } else if ("up".equalsIgnoreCase(mode)) {
                int step = Math.max(1, max / 8);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.min(max, cur + step), AudioManager.FLAG_SHOW_UI);
                return "تم رفع الصوت.";
            } else if ("down".equalsIgnoreCase(mode)) {
                int step = Math.max(1, max / 8);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, cur - step), AudioManager.FLAG_SHOW_UI);
                return "تم خفض الصوت.";
            } else if ("set".equalsIgnoreCase(mode)) {
                int target = Math.max(0, Math.min(max, (percentValue * max) / 100));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
                return "تم ضبط الصوت على " + percentValue + "%.";
            }
        } catch (Exception ignored) {}
        return "تعذر تعديل الصوت.";
    }

    public static String launchAppByName(Context ctx, String spokenName) {
        if (spokenName == null || spokenName.trim().isEmpty()) return "لم تحدد اسم التطبيق.";
        String target = normalizeAppAlias(spokenName.toLowerCase(Locale.ROOT).trim());
        PackageManager pm = ctx.getPackageManager();
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);

        Intent leanbackIntent = new Intent(Intent.ACTION_MAIN, null);
        leanbackIntent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        apps.addAll(pm.queryIntentActivities(leanbackIntent, 0));

        ResolveInfo best = null;
        for (ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString().toLowerCase(Locale.ROOT);
            String pkg = ri.activityInfo.packageName.toLowerCase(Locale.ROOT);
            if (label.equals(target) || label.contains(target) || pkg.contains(target)) {
                best = ri;
                break;
            }
        }
        if (best != null) {
            Intent launch = pm.getLaunchIntentForPackage(best.activityInfo.packageName);
            if (launch == null) {
                launch = pm.getLeanbackLaunchIntentForPackage(best.activityInfo.packageName);
            }
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(launch);
                return "تم فتح " + best.loadLabel(pm);
            }
        }
        return "لم أجد تطبيقاً باسم «" + spokenName + "» مثبتاً على الجهاز.";
    }

    private static String normalizeAppAlias(String raw) {
        if (raw.contains("يوتيوب") || raw.contains("youtube")) return "youtube";
        if (raw.contains("نيتفليكس") || raw.contains("نتفليكس")) return "netflix";
        if (raw.contains("شاهد")) return "shahid";
        if (raw.contains("تيك توك") || raw.contains("tiktok")) return "tiktok";
        if (raw.contains("اعدادات") || raw.contains("إعدادات") || raw.contains("settings")) return "settings";
        if (raw.contains("متجر") || raw.contains("play")) return "vending";
        if (raw.contains("كروم") || raw.contains("متصفح")) return "chrome";
        return raw;
    }

    public static String openYouTubeSearch(Context ctx, String query) {
        try {
            String q = URLEncoder.encode(query == null ? "" : query, "UTF-8");
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.youtube.com/results?search_query=" + q));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            return "تم فتح البحث في يوتيوب عن: " + query;
        } catch (Exception e) {
            return "تعذر فتح يوتيوب: " + e.getMessage();
        }
    }

    public static String getInstalledAppsSummary(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN, null);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(i, 0);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (ResolveInfo ri : apps) {
            if (count >= 35) break;
            if (count > 0) sb.append(", ");
            sb.append(ri.loadLabel(pm).toString());
            count++;
        }
        return sb.toString();
    }

    public static String scheduleSleepTimer(Context ctx, int minutes) {
        if (pendingSleepTask != null) {
            sleepHandler.removeCallbacks(pendingSleepTask);
        }
        if (minutes <= 0) {
            pendingSleepTask = null;
            return "تم إلغاء مؤقت النوم.";
        }
        Context appCtx = ctx.getApplicationContext();
        pendingSleepTask = () -> {
            try {
                AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);

                Intent home = new Intent(Intent.ACTION_MAIN);
                home.addCategory(Intent.CATEGORY_HOME);
                home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appCtx.startActivity(home);
            } catch (Exception ignored) {}
        };
        sleepHandler.postDelayed(pendingSleepTask, minutes * 60L * 1000L);
        return "تم ضبط مؤقت النوم الذكي: سيتم إيقاف التشغيل وكتم الصوت والعودة للرئيسية بعد " + minutes + " دقيقة.";
    }
}
