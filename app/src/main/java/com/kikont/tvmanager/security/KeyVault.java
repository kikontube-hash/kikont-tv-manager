package com.kikont.tvmanager.security;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public class KeyVault {
    private static final String PREFS_NAME = "kikont_vault_prefs";
    private static final String KEY_ALIAS = "KikontTvManagerMasterKey";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private static final String KEY_GEMINI = "enc_gemini_key";
    private static final String KEY_GEMINI_LIST = "enc_gemini_list";
    private static final String KEY_SERPER = "enc_serper_key";
    private static final String KEY_GROQ = "enc_groq_key";
    private static final String KEY_GROQ_LIST = "enc_groq_list";

    private static final String PREF_GEMINI_IDX = "pref_gemini_idx";
    private static final String PREF_GROQ_IDX = "pref_groq_idx";
    private static final String PREF_FONT_SIZE = "pref_font_size";
    private static final String PREF_BG_COLOR = "pref_bg_color";
    private static final String PREF_REMOTE_KEYCODE = "pref_remote_keycode";
    private static final String PREF_DOUBLE_PRESS = "pref_double_press";
    private static final String PREF_CONTINUOUS_CHAT = "pref_continuous_chat";
    private static final String PREF_TTS_ENABLED = "pref_tts_enabled";
    private static final String PREF_MEMORY_LIST = "pref_memory_list";
    private static final String PREF_CITY = "pref_city";
    private static final String PREF_PAIRING_TOKEN = "pref_pairing_token";
    private static final String PREF_PAIRED_TV_IP = "pref_paired_tv_ip";
    private static final String PREF_PAIRED_TV_TOKEN = "pref_paired_tv_token";
    private static final String PREF_FRIENDLY_MODE = "pref_friendly_mode";
    private static final String PREF_USER_NAME = "pref_user_name";

    private final SharedPreferences prefs;

    public KeyVault(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            KeyStore.SecretKeyEntry entry = (KeyStore.SecretKeyEntry) keyStore.getEntry(KEY_ALIAS, null);
            if (entry != null) {
                return entry.getSecretKey();
            }
        }
        KeyGenerator keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        keyGenerator.init(spec);
        return keyGenerator.generateKey();
    }

    private void saveEncrypted(String prefKey, String plainValue) {
        if (plainValue == null || plainValue.trim().isEmpty()) {
            prefs.edit().remove(prefKey).apply();
            return;
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
            byte[] iv = cipher.getIV();
            byte[] encrypted = cipher.doFinal(plainValue.trim().getBytes(StandardCharsets.UTF_8));
            ByteBuffer buffer = ByteBuffer.allocate(4 + iv.length + encrypted.length);
            buffer.putInt(iv.length);
            buffer.put(iv);
            buffer.put(encrypted);
            String encoded = Base64.encodeToString(buffer.array(), Base64.NO_WRAP);
            prefs.edit().putString(prefKey, encoded).apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private String readDecrypted(String prefKey) {
        String encoded = prefs.getString(prefKey, null);
        if (encoded == null || encoded.isEmpty()) return "";
        try {
            byte[] raw = Base64.decode(encoded, Base64.NO_WRAP);
            ByteBuffer buffer = ByteBuffer.wrap(raw);
            int ivLen = buffer.getInt();
            if (ivLen < 12 || ivLen > 16) return "";
            byte[] iv = new byte[ivLen];
            buffer.get(iv);
            byte[] encrypted = new byte[buffer.remaining()];
            buffer.get(encrypted);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
            byte[] plain = cipher.doFinal(encrypted);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    // --- إدارة تعدد مفاتيح Gemini ---
    public synchronized void addGeminiKey(String rawInput) {
        addKeysToList(KEY_GEMINI_LIST, KEY_GEMINI, rawInput);
    }

    public synchronized void setGeminiKey(String rawInput) {
        addGeminiKey(rawInput);
    }

    public synchronized List<String> getGeminiKeys() {
        return getKeysList(KEY_GEMINI_LIST, KEY_GEMINI);
    }

    public synchronized String getGeminiKey() {
        List<String> keys = getGeminiKeys();
        if (keys.isEmpty()) return "";
        int idx = Math.abs(prefs.getInt(PREF_GEMINI_IDX, 0)) % keys.size();
        return keys.get(idx);
    }

    public synchronized int getActiveGeminiIndex() {
        List<String> keys = getGeminiKeys();
        if (keys.isEmpty()) return 0;
        return Math.abs(prefs.getInt(PREF_GEMINI_IDX, 0)) % keys.size();
    }

    public synchronized String rotateGeminiKey() {
        List<String> keys = getGeminiKeys();
        if (keys.isEmpty()) return "";
        int next = (getActiveGeminiIndex() + 1) % keys.size();
        prefs.edit().putInt(PREF_GEMINI_IDX, next).apply();
        return keys.get(next);
    }

    public synchronized void setActiveGeminiIndex(int idx) {
        prefs.edit().putInt(PREF_GEMINI_IDX, Math.max(0, idx)).apply();
    }

    public synchronized void clearGeminiKeys() {
        prefs.edit().remove(KEY_GEMINI_LIST).remove(KEY_GEMINI).putInt(PREF_GEMINI_IDX, 0).apply();
    }

    public boolean hasGeminiKey() {
        return !getGeminiKeys().isEmpty();
    }

    // --- إدارة تعدد مفاتيح Groq ---
    public synchronized void addGroqKey(String rawInput) {
        addKeysToList(KEY_GROQ_LIST, KEY_GROQ, rawInput);
    }

    public synchronized void setGroqKey(String rawInput) {
        addGroqKey(rawInput);
    }

    public synchronized List<String> getGroqKeys() {
        return getKeysList(KEY_GROQ_LIST, KEY_GROQ);
    }

    public synchronized String getGroqKey() {
        List<String> keys = getGroqKeys();
        if (keys.isEmpty()) return "";
        int idx = Math.abs(prefs.getInt(PREF_GROQ_IDX, 0)) % keys.size();
        return keys.get(idx);
    }

    public synchronized int getActiveGroqIndex() {
        List<String> keys = getGroqKeys();
        if (keys.isEmpty()) return 0;
        return Math.abs(prefs.getInt(PREF_GROQ_IDX, 0)) % keys.size();
    }

    public synchronized String rotateGroqKey() {
        List<String> keys = getGroqKeys();
        if (keys.isEmpty()) return "";
        int next = (getActiveGroqIndex() + 1) % keys.size();
        prefs.edit().putInt(PREF_GROQ_IDX, next).apply();
        return keys.get(next);
    }

    public synchronized void clearGroqKeys() {
        prefs.edit().remove(KEY_GROQ_LIST).remove(KEY_GROQ).putInt(PREF_GROQ_IDX, 0).apply();
    }

    public boolean hasGroqKey() {
        return !getGroqKeys().isEmpty();
    }

    private void addKeysToList(String listPref, String legacyPref, String rawInput) {
        if (rawInput == null || rawInput.trim().isEmpty()) return;
        List<String> current = getKeysList(listPref, legacyPref);
        String[] parts = rawInput.split("[\\r\\n,;\\s]+");
        for (String p : parts) {
            String clean = p.trim();
            if (!clean.isEmpty() && !current.contains(clean)) {
                current.add(clean);
            }
        }
        JSONArray arr = new JSONArray();
        for (String k : current) arr.put(k);
        saveEncrypted(listPref, arr.toString());
        if (!current.isEmpty()) saveEncrypted(legacyPref, current.get(0));
    }

    private List<String> getKeysList(String listPref, String legacyPref) {
        List<String> list = new ArrayList<>();
        String jsonStr = readDecrypted(listPref);
        if (!jsonStr.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(jsonStr);
                for (int i = 0; i < arr.length(); i++) {
                    String k = arr.optString(i, "").trim();
                    if (!k.isEmpty() && !list.contains(k)) list.add(k);
                }
            } catch (Exception ignored) {}
        }
        if (list.isEmpty()) {
            String legacy = readDecrypted(legacyPref);
            if (!legacy.isEmpty()) list.add(legacy);
        }
        return list;
    }

    // Serper
    public void setSerperKey(String key) { saveEncrypted(KEY_SERPER, key); }
    public String getSerperKey() { return readDecrypted(KEY_SERPER); }
    public boolean hasSerperKey() { return !getSerperKey().isEmpty(); }

    // الاقتران
    public String getOrCreatePairingToken() {
        String token = prefs.getString(PREF_PAIRING_TOKEN, "");
        if (token.isEmpty()) {
            token = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            prefs.edit().putString(PREF_PAIRING_TOKEN, token).apply();
        }
        return token;
    }

    public void resetPairingToken() {
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        prefs.edit().putString(PREF_PAIRING_TOKEN, token).apply();
    }

    public void setPairedTvInfo(String ip, String token) {
        prefs.edit().putString(PREF_PAIRED_TV_IP, ip == null ? "" : ip.trim())
                .putString(PREF_PAIRED_TV_TOKEN, token == null ? "" : token.trim())
                .apply();
    }
    public String getPairedTvIp() { return prefs.getString(PREF_PAIRED_TV_IP, ""); }
    public String getPairedTvToken() { return prefs.getString(PREF_PAIRED_TV_TOKEN, ""); }

    // التفضيلات والشخصية
    public int getFontSizeSp() { return prefs.getInt(PREF_FONT_SIZE, 18); }
    public void setFontSizeSp(int sp) { prefs.edit().putInt(PREF_FONT_SIZE, Math.max(14, Math.min(28, sp))).apply(); }

    public String getBgColorHex() { return prefs.getString(PREF_BG_COLOR, "#0F172A"); }
    public void setBgColorHex(String hex) { prefs.edit().putString(PREF_BG_COLOR, hex).apply(); }

    public int getRemoteKeyCode() { return prefs.getInt(PREF_REMOTE_KEYCODE, KeyEvent.KEYCODE_PROG_BLUE); }
    public void setRemoteKeyCode(int keyCode) { prefs.edit().putInt(PREF_REMOTE_KEYCODE, keyCode).apply(); }

    public boolean isDoublePressMode() { return prefs.getBoolean(PREF_DOUBLE_PRESS, false); }
    public void setDoublePressMode(boolean enabled) { prefs.edit().putBoolean(PREF_DOUBLE_PRESS, enabled).apply(); }

    public boolean isContinuousChat() { return prefs.getBoolean(PREF_CONTINUOUS_CHAT, true); }
    public void setContinuousChat(boolean enabled) { prefs.edit().putBoolean(PREF_CONTINUOUS_CHAT, enabled).apply(); }

    public boolean isTtsEnabled() { return prefs.getBoolean(PREF_TTS_ENABLED, true); }
    public void setTtsEnabled(boolean enabled) { prefs.edit().putBoolean(PREF_TTS_ENABLED, enabled).apply(); }

    public boolean isFriendlyCompanionMode() { return prefs.getBoolean(PREF_FRIENDLY_MODE, true); }
    public void setFriendlyCompanionMode(boolean enabled) { prefs.edit().putBoolean(PREF_FRIENDLY_MODE, enabled).apply(); }

    public String getUserName() { return prefs.getString(PREF_USER_NAME, ""); }
    public void setUserName(String name) { prefs.edit().putString(PREF_USER_NAME, name == null ? "" : name.trim()).apply(); }

    public String getCity() { return prefs.getString(PREF_CITY, "Casablanca"); }
    public void setCity(String city) { prefs.edit().putString(PREF_CITY, city).apply(); }

    public void addMemory(String note) {
        if (note == null || note.trim().isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(prefs.getString(PREF_MEMORY_LIST, "[]"));
            arr.put(note.trim());
            while (arr.length() > 30) arr.remove(0);
            prefs.edit().putString(PREF_MEMORY_LIST, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public String getMemoriesSummary() {
        try {
            JSONArray arr = new JSONArray(prefs.getString(PREF_MEMORY_LIST, "[]"));
            if (arr.length() == 0) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) {
                sb.append("- ").append(arr.getString(i)).append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public void clearMemories() {
        prefs.edit().remove(PREF_MEMORY_LIST).apply();
    }

    public String exportSettingsJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("fontSizeSp", getFontSizeSp());
            obj.put("bgColorHex", getBgColorHex());
            obj.put("remoteKeyCode", getRemoteKeyCode());
            obj.put("doublePress", isDoublePressMode());
            obj.put("continuousChat", isContinuousChat());
            obj.put("ttsEnabled", isTtsEnabled());
            obj.put("city", getCity());
            obj.put("memories", new JSONArray(prefs.getString(PREF_MEMORY_LIST, "[]")));
            return obj.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }
}
