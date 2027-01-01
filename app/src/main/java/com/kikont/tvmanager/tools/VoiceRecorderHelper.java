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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class VoiceRecorderHelper {

    private final Context ctx;
    private final KeyVault vault;
    private final GeminiClient gemini = new GeminiClient();
    private final ExecutorService ttsExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor();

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
                List<String> chunks = splitIntoSpeechChunks(clean, 340);
                speakChunksSequentially(chunks);
            });
        } else if (arabicTtsSupported && tts != null) {
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "kikont_tts");
        }
    }

    private void speakChunksSequentially(List<String> chunks) {
        if (chunks.isEmpty()) return;
        AudioTrack track = null;
        try {
            Future<GeminiClient.Result> nextFuture = prefetchExecutor.submit(
                    () -> gemini.generateSpeechWithRotation(vault, chunks.get(0)));

            for (int i = 0; i < chunks.size() && !stopRequested; i++) {
                GeminiClient.Result res = nextFuture.get();
                if (i + 1 < chunks.size() && !stopRequested) {
                    final String nextText = chunks.get(i + 1);
                    nextFuture = prefetchExecutor.submit(
                            () -> gemini.generateSpeechWithRotation(vault, nextText));
                }

                if (stopRequested) break;
                if (!res.success || res.imageBytes == null || res.imageBytes.length <= 44) {
                    if (arabicTtsSupported && tts != null) {
                        tts.speak(chunks.get(i), TextToSpeech.QUEUE_ADD, null, "kikont_tts_" + i);
                    }
                    continue;
                }

                byte[] pcm = res.imageBytes;
                int rate = parseSampleRate(res.text);
                if (track == null) {
                    track = createStreamTrack(rate);
                    if (track == null) return;
                    activeTrack = track;
                    track.play();
                }

                int offset = (pcm[0] == 'R' && pcm[1] == 'I' && pcm[2] == 'F' && pcm[3] == 'F') ? 44 : 0;
                int pos = offset;
                while (pos < pcm.length && !stopRequested) {
                    int len = Math.min(4096, pcm.length - pos);
                    track.write(pcm, pos, len);
                    pos += len;
                }
            }

            if (track != null) {
                if (!stopRequested && track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop();
                }
                track.release();
            }
        } catch (Exception ignored) {
            if (track != null) {
                try { track.release(); } catch (Exception ignored2) {}
            }
        } finally {
            activeTrack = null;
        }
    }

    private AudioTrack createStreamTrack(int sampleRate) {
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = 8192;
            AudioTrack track = new AudioTrack.Builder()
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
                    .setBufferSizeInBytes(Math.max(minBuf, 16384))
                    .build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                return null;
            }
            return track;
        } catch (Exception e) {
            return null;
        }
    }

    public static List<String> splitIntoSpeechChunks(String text, int maxChunkLen) {
        List<String> out = new ArrayList<>();
        String remaining = text.trim();
        while (!remaining.isEmpty()) {
            if (remaining.length() <= maxChunkLen) {
                out.add(remaining);
                break;
            }
            int cut = -1;
            String searchZone = remaining.substring(0, maxChunkLen);
            for (char sep : new char[]{'\n', '.', '؟', '!', '،'}) {
                int idx = searchZone.lastIndexOf(sep);
                if (idx > maxChunkLen / 3 && idx > cut) {
                    cut = idx + 1;
                }
            }
            if (cut <= 0) {
                int sp = searchZone.lastIndexOf(' ');
                cut = sp > 0 ? sp : maxChunkLen;
            }
            out.add(remaining.substring(0, cut).trim());
            remaining = remaining.substring(cut).trim();
        }
        return out;
    }

    private String cleanForSpeech(String raw) {
        String clean = raw.replaceAll("🎤 «.*?»", "").trim();
        clean = clean.replaceAll("[📺🎤🔊📱▶️⏱️🌤️🧠🎨🧹🩺🚀📦📥•✅❌⚠️📖🎬🌙⏰]", " ").trim();
        if (clean.length() > 4500) clean = clean.substring(0, 4500);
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
