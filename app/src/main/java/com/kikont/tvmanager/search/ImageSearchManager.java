package com.kikont.tvmanager.search;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class ImageSearchManager {

    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");
    private static final String USER_AGENT = "KikontTvManager/1.0 (Android TV Assistant)";

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build();

    public static class ImageItem {
        public final String title;
        public final String imageUrl;
        public final String source;

        public ImageItem(String title, String imageUrl, String source) {
            this.title = title;
            this.imageUrl = imageUrl;
            this.source = source;
        }
    }

    public List<ImageItem> searchImages(String query, String serperKey) {
        List<ImageItem> results = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return results;

        // 1. صور Google عبر Serper
        if (serperKey != null && !serperKey.trim().isEmpty()) {
            results = searchSerper(query.trim(), serperKey.trim());
            if (!results.isEmpty()) return results;
        }

        // 2. ويكيبيديا وويكيميديا
        results = searchWikipediaAndCommons(query.trim());
        if (!results.isEmpty()) return results;

        // 3. Openverse كخيار أخير
        return searchOpenverse(query.trim());
    }

    private List<ImageItem> searchSerper(String query, String serperKey) {
        List<ImageItem> list = new ArrayList<>();
        try {
            JSONObject body = new JSONObject()
                    .put("q", query)
                    .put("gl", "ma")
                    .put("hl", "ar")
                    .put("num", 8);
            Request req = new Request.Builder()
                    .url("https://google.serper.dev/images")
                    .addHeader("X-API-KEY", serperKey)
                    .post(RequestBody.create(body.toString(), JSON_TYPE))
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return list;
                JSONObject json = new JSONObject(resp.body().string());
                JSONArray imgs = json.optJSONArray("images");
                if (imgs != null) {
                    for (int i = 0; i < imgs.length() && list.size() < 8; i++) {
                        JSONObject item = imgs.getJSONObject(i);
                        String url = item.optString("imageUrl", "");
                        String title = item.optString("title", query);
                        if (!url.isEmpty()) list.add(new ImageItem(title, url, "Google (Serper)"));
                    }
                }
            }
        } catch (Exception ignored) {}
        return list;
    }

    private List<ImageItem> searchWikipediaAndCommons(String query) {
        List<ImageItem> list = new ArrayList<>();
        try {
            String encoded = URLEncoder.encode(query, "UTF-8");
            String wikiUrl = "https://ar.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch="
                    + encoded + "&gsrlimit=6&prop=pageimages&piprop=original&format=json";
            Request req = new Request.Builder()
                    .url(wikiUrl)
                    .addHeader("User-Agent", USER_AGENT)
                    .get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    JSONObject json = new JSONObject(resp.body().string());
                    JSONObject queryObj = json.optJSONObject("query");
                    if (queryObj != null && queryObj.has("pages")) {
                        JSONObject pages = queryObj.getJSONObject("pages");
                        Iterator<String> keys = pages.keys();
                        while (keys.hasNext()) {
                            JSONObject page = pages.getJSONObject(keys.next());
                            if (page.has("original")) {
                                String imgUrl = page.getJSONObject("original").optString("source", "");
                                String title = page.optString("title", query);
                                if (!imgUrl.isEmpty() && !imgUrl.endsWith(".svg")) {
                                    list.add(new ImageItem(title, imgUrl, "ويكيبيديا"));
                                }
                            }
                        }
                    }
                }
            }
            if (!list.isEmpty()) return list;

            String commonsUrl = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch="
                    + encoded + "&gsrlimit=6&prop=imageinfo&iiprop=url&iiurlwidth=1024&format=json";
            Request req2 = new Request.Builder()
                    .url(commonsUrl)
                    .addHeader("User-Agent", USER_AGENT)
                    .get().build();
            try (Response resp2 = client.newCall(req2).execute()) {
                if (resp2.isSuccessful() && resp2.body() != null) {
                    JSONObject json = new JSONObject(resp2.body().string());
                    JSONObject queryObj = json.optJSONObject("query");
                    if (queryObj != null && queryObj.has("pages")) {
                        JSONObject pages = queryObj.getJSONObject("pages");
                        Iterator<String> keys = pages.keys();
                        while (keys.hasNext()) {
                            JSONObject page = pages.getJSONObject(keys.next());
                            JSONArray info = page.optJSONArray("imageinfo");
                            if (info != null && info.length() > 0) {
                                String imgUrl = info.getJSONObject(0).optString("thumburl",
                                        info.getJSONObject(0).optString("url", ""));
                                if (!imgUrl.isEmpty() && !imgUrl.endsWith(".svg")) {
                                    list.add(new ImageItem(page.optString("title", query), imgUrl, "ويكيميديا"));
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return list;
    }

    private List<ImageItem> searchOpenverse(String query) {
        List<ImageItem> list = new ArrayList<>();
        try {
            String encoded = URLEncoder.encode(query, "UTF-8");
            String url = "https://api.openverse.org/v1/images/?q=" + encoded + "&page_size=6";
            Request req = new Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", USER_AGENT)
                    .get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return list;
                JSONObject json = new JSONObject(resp.body().string());
                JSONArray results = json.optJSONArray("results");
                if (results != null) {
                    for (int i = 0; i < results.length(); i++) {
                        JSONObject item = results.getJSONObject(i);
                        String imgUrl = item.optString("url", "");
                        String title = item.optString("title", query);
                        if (!imgUrl.isEmpty()) list.add(new ImageItem(title, imgUrl, "Openverse"));
                    }
                }
            }
        } catch (Exception ignored) {}
        return list;
    }

    public String testSerperKey(String serperKey) {
        if (serperKey == null || serperKey.trim().isEmpty()) return "غير مضبوط (اختياري)";
        try {
            JSONObject body = new JSONObject().put("q", "المغرب").put("num", 1);
            Request req = new Request.Builder()
                    .url("https://google.serper.dev/images")
                    .addHeader("X-API-KEY", serperKey.trim())
                    .post(RequestBody.create(body.toString(), JSON_TYPE))
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isSuccessful()) return "يعمل بنجاح (تم خصم 1 رصيد للفحص)";
                return "فشل (HTTP " + resp.code() + ")";
            }
        } catch (Exception e) {
            return "خطأ: " + e.getMessage();
        }
    }
}
