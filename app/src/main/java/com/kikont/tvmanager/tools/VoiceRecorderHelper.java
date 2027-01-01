package com.kikont.tvmanager.tools;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Build;
import android.speech.tts.TextToSpeech;

import androidx.core.content.ContextCompat;

import com.kikont.tvmanager.ai.GeminiClient;
import com.kikont.tvmanager.security.KeyVault;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class VoiceRecorderHelper {

    private final Context ctx;
    private final KeyVault vault;
    private final GeminiClient gemini = new GeminiClient();
    private final ExecutorService ttsExecutor = Executors.newSingleThreadExecutor();

    private MediaRecorder recorder;
    private File currentFile;
    private boolean recording = false;
    private TextToSpeech tts;
    private boolean arabicTtsSupported = false;
    private volatile AudioTrack activeTrack;
    private volatile boolean stopRequested = false;

    public VoiceRecorderHelper(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.vault = new KeyVault(this.ctx);
        initTts();
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(ctx, status -> {
                if (status == TextToSpeech.SUCCESS) {
                    int res = tts.setLanguage(new Locale("ar"));
                    arabicTtsSupported = (res != TextToSpeech.LANG_MISSING_DATA
                            && res != TextToSpeech.LANG_NOT_SUPPORTED);
                }
            });
        } catch (Exception ignored) {}
    }

    public void speak(String text) {
        if (text == null || text.trim().isEmpty()) return;
        String clean = cleanForSpeech(text);
        if (clean.isEmpty()) return;

        stopSpeaking();
        stopRequested = false;

        if (vault.hasGeminiKey()) {
            ttsExecutor.execute(() -> {
                if (stopRequested) return;
                GeminiClient.Result res = gemini.generateSpeech(vault.getGeminiKey(), clean);
                if (!stopRequested && res.success && res.imageBytes != null && res.imageBytes.length > 44) {
                    playPcmAudio(res.imageBytes, parseSampleRate(res.text));
                } else if (!stopRequested && arabicTtsSupported && tts != null) {
                    tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "kikont_tts");
                }
            });
        } else if (arabicTtsSupported && tts != null) {
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "kikont_tts");
        }
    }

    private String cleanForSpeech(String raw) {
        String clean = raw.replaceAll("🎤 «.*?»", "").trim();
        clean = clean.replaceAll("[📺🎤🔊📱▶️⏱️🌤️🧠🎨🧹🩺🚀📦📥•✅❌⚠️]", " ").trim();
        if (clean.length() > 450) clean = clean.substring(0, 450);
        return clean;
    }

    private int parseSampleRate(String mime) {
        try {
            if (mime != null && mime.contains("rate=")) {
                String part = mime.substring(mime.indexOf("rate=") + 5).replaceAll("[^0-9].*", "");
                int r = Integer.parseInt(part);
                if (r >= 8000 && r <= 48000) return r;
            }
        } catch (Exception ignored) {}
        return 24000;
    }

    private void playPcmAudio(byte[] pcm, int sampleRate) {
        if (pcm == null || pcm.length <= 44) return;
        AudioTrack track = null;
        try {
            int offset = (pcm[0] == 'R' && pcm[1] == 'I' && pcm[2] == 'F' && pcm[3] == 'F') ? 44 : 0;
            int minBuf = AudioTrack.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = 8192;

            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(Math.max(minBuf, 8192))
                    .build();

            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                return;
            }

            activeTrack = track;
            track.play();
            int pos = offset;
            while (pos < pcm.length && !stopRequested) {
                int len = Math.min(4096, pcm.length - pos);
                track.write(pcm, pos, len);
                pos += len;
            }
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop();
            }
            track.release();
        } catch (Exception ignored) {
            if (track != null) {
                try { track.release(); } catch (Exception ignored2) {}
            }
        } finally {
            activeTrack = null;
        }
    }

    public void stopSpeaking() {
        stopRequested = true;
        AudioTrack t = activeTrack;
        if (t != null) {
            try {
                if (t.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                    t.pause();
                    t.flush();
                    t.stop();
                }
                t.release();
            } catch (Exception ignored) {}
            activeTrack = null;
        }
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
        try { recorder.stop(); } catch (Exception ignored) {}
        try { recorder.release(); } catch (Exception ignored) {}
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
            return "تحذير: لا يظهر ميكروفون مدمج (يمكنك التحدث عبر الهاتف).";
        }
        boolean ok = startRecording();
        if (!ok) return "فشل: تعذر فتح الميكروفون.";
        stopAndDiscard();
        return "يعمل بنجاح (التسجيل المباشر جاهز).";
    }

    public void destroy() {
        stopSpeaking();
        stopAndDiscard();
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {}
        }
    }
}
