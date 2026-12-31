package com.kikont.tvmanager.tools;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.os.Build;
import android.speech.tts.TextToSpeech;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.Locale;

public class VoiceRecorderHelper {

    private final Context ctx;
    private MediaRecorder recorder;
    private File currentFile;
    private boolean recording = false;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    public VoiceRecorderHelper(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        initTts();
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(ctx, status -> {
                if (status == TextToSpeech.SUCCESS) {
                    int res = tts.setLanguage(new Locale("ar"));
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.getDefault());
                    }
                    ttsReady = true;
                }
            });
        } catch (Exception ignored) {}
    }

    public void speak(String text) {
        if (ttsReady && tts != null && text != null && !text.trim().isEmpty()) {
            String clean = text.replaceAll("[📺🎤🔊📱▶️⏱️🌤️🕌🧠🎨•]", "");
            if (clean.length() > 800) clean = clean.substring(0, 800);
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "kikont_tts");
        }
    }

    public void stopSpeaking() {
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) {}
        }
    }

    public boolean hasMicPermission() {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    public boolean isRecording() {
        return recording;
    }

    public boolean startRecording() {
        if (!hasMicPermission() || recording) return false;
        try {
            currentFile = new File(ctx.getCacheDir(), "voice_cmd_" + System.currentTimeMillis() + ".m4a");
            recorder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    ? new MediaRecorder(ctx)
                    : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(16000);
            recorder.setAudioEncodingBitRate(48000);
            recorder.setOutputFile(currentFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            return true;
        } catch (Exception e) {
            stopAndDiscard();
            return false;
        }
    }

    public File stopRecording() {
        if (!recording || recorder == null) return null;
        try {
            recorder.stop();
        } catch (Exception ignored) {}
        try {
            recorder.release();
        } catch (Exception ignored) {}
        recorder = null;
        recording = false;
        return currentFile;
    }

    public void stopAndDiscard() {
        File f = stopRecording();
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    public String testMicrophone() {
        if (!hasMicPermission()) return "مرفوض: لم يتم منح إذن الميكروفون.";
        if (!ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) {
            return "تحذير: لا يظهر ميكروفون مدمج (تأكد من توصيل ريموت بميكروفون أو ميكروفون USB).";
        }
        boolean ok = startRecording();
        if (!ok) return "فشل: تعذر فتح الميكروفون (قد يكون مستخدماً من تطبيق آخر).";
        stopAndDiscard();
        return "يعمل بنجاح (التسجيل المباشر جاهز للصناديق الصينية).";
    }

    public void destroy() {
        stopAndDiscard();
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {}
        }
    }
}
