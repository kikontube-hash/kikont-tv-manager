package com.kikont.tvmanager.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class WeatherPrayerPdfTool {

    private static final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build();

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

    public static String getPrayerTimes(Context ctx, String city) {
        String target = (city == null || city.trim().isEmpty()) ? "Casablanca" : city.trim();
        SharedPreferences cache = ctx.getSharedPreferences("kikont_prayer_cache", Context.MODE_PRIVATE);
        try {
            String url = "https://api.aladhan.com/v1/timingsByCity?city="
                    + URLEncoder.encode(target, "UTF-8") + "&country=&method=3";
            Request req = new Request.Builder().url(url).get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    JSONObject data = new JSONObject(resp.body().string()).getJSONObject("data");
                    JSONObject t = data.getJSONObject("timings");
                    String out = "🕌 أوقات الصلاة (" + target + "):\n"
                            + "• الفجر: " + t.optString("Fajr") + "\n"
                            + "• الشروق: " + t.optString("Sunrise") + "\n"
                            + "• الظهر: " + t.optString("Dhuhr") + "\n"
                            + "• العصر: " + t.optString("Asr") + "\n"
                            + "• المغرب: " + t.optString("Maghrib") + "\n"
                            + "• العشاء: " + t.optString("Isha");
                    cache.edit().putString("last_prayer_" + target.toLowerCase(), out).apply();
                    return out;
                }
            }
        } catch (Exception ignored) {}
        String cached = cache.getString("last_prayer_" + target.toLowerCase(), "");
        return cached.isEmpty() ? "تعذر جلب أوقات الصلاة لمدينة " + target : cached + "\n(من الذاكرة المحلية)";
    }

    public static List<byte[]> renderPdfPagesToJpeg(Context ctx, Uri pdfUri, int maxPages) {
        List<byte[]> pages = new ArrayList<>();
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(pdfUri, "r")) {
            if (pfd == null) return pages;
            try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                int count = Math.min(renderer.getPageCount(), maxPages);
                for (int i = 0; i < count; i++) {
                    try (PdfRenderer.Page page = renderer.openPage(i)) {
                        int targetW = Math.min(1200, page.getWidth() * 2);
                        int targetH = (int) (page.getHeight() * ((float) targetW / page.getWidth()));
                        Bitmap bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
                        bmp.eraseColor(Color.WHITE);
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
                        pages.add(baos.toByteArray());
                        bmp.recycle();
                    }
                }
            }
        } catch (Exception ignored) {}
        return pages;
    }

    public static String readTextFile(Context ctx, Uri uri) {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return "";
            BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null && sb.length() < 12000) {
                sb.append(line).append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
