package cn.littlefox.reader;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.FileOutputStream;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

final class OfflineVoice {
    private final Context context;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile int request;
    private OfflineTts engine;

    OfflineVoice(Context context) { this.context = context.getApplicationContext(); }

    void speak(String text, float speed, Runnable done, Runnable failed) {
        int id = ++request;
        worker.execute(() -> {
            if (id != request) return;
            try {
                if (engine == null) engine = createEngine();
                GeneratedAudio audio = engine.generate(text, 0, speed);
                if (id != request) return;
                boolean completed = play(audio, id);
                if (!completed) return;
                deliver(id, done);
            } catch (RuntimeException | LinkageError | InterruptedException | IOException error) {
                Log.w("LittleFoxVoice", "Offline playback failed", error);
                deliver(id, failed);
            }
        });
    }

    private OfflineTts createEngine() throws IOException {
        OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
        vits.setModel("offline-voice/en_US-ljspeech-medium.onnx");
        vits.setTokens("offline-voice/tokens.txt");
        vits.setDataDir(prepareDictionary(context).getAbsolutePath());
        OfflineTtsModelConfig model = new OfflineTtsModelConfig();
        model.setVits(vits);
        model.setNumThreads(2);
        OfflineTtsConfig config = new OfflineTtsConfig();
        config.setModel(model);
        return new OfflineTts(context.getAssets(), config);
    }

    private static synchronized File prepareDictionary(Context context) throws IOException {
        File directory = new File(context.getFilesDir(), "voice-ljspeech-v1");
        File marker = new File(directory, "ready");
        if (!marker.isFile()) {
            copyAssets(context, "offline-voice/espeak-ng-data", new File(directory, "espeak-ng-data"));
            if (!marker.createNewFile()) throw new IOException("Cannot save voice dictionary marker");
        }
        return new File(directory, "espeak-ng-data");
    }

    private static void copyAssets(Context context, String path, File target) throws IOException {
        String[] children = context.getAssets().list(path);
        if (children != null && children.length > 0) {
            if (!target.isDirectory() && !target.mkdirs()) throw new IOException("Cannot create voice directory");
            for (String child : children) copyAssets(context, path + "/" + child, new File(target, child));
            return;
        }
        try (InputStream input = context.getAssets().open(path); FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            for (int size; (size = input.read(buffer)) != -1;) output.write(buffer, 0, size);
        }
    }

    private boolean play(GeneratedAudio audio, int id) throws InterruptedException {
        int rate = audio.getSampleRate();
        float[] samples = audio.getSamples();
        if (rate <= 0 || samples.length == 0) throw new IllegalStateException("No synthesized audio");
        if (id != request) return false;
        AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        AudioFormat format = new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
        int chunk = Math.min(samples.length, 2048);
        AudioTrack track = new AudioTrack.Builder()
            .setAudioAttributes(attributes).setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(Math.max(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), chunk * 4)).build();
        try {
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.w("LittleFoxVoice", "Float audio track unavailable, state=" + track.getState() + " rate=" + rate + " samples=" + samples.length);
                track.release();
                short[] pcm = new short[samples.length];
                for (int i = 0; i < samples.length; i++) pcm[i] = (short) (Math.max(-1f, Math.min(1f, samples[i])) * 32767);
                int bufferBytes = Math.max(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), chunk * 2);
                AudioFormat pcmFormat = new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
                track = new AudioTrack(attributes, pcmFormat, bufferBytes, AudioTrack.MODE_STREAM, 0);
                if (track.getState() != AudioTrack.STATE_INITIALIZED) throw new IllegalStateException("Audio output unavailable, state=" + track.getState());
                if (id != request) return false;
                track.play();
                Log.d("LittleFoxVoice", "Started offline playback, pcm16, samples=" + pcm.length);
                int offset = 0;
                while (offset < pcm.length) {
                    if (id != request) return false;
                    int written = track.write(pcm, offset, Math.min(chunk, pcm.length - offset), AudioTrack.WRITE_BLOCKING);
                    if (written <= 0) throw new IllegalStateException("Audio output write failed: " + written);
                    offset += written;
                }
            } else {
            if (id != request) return false;
            track.play();
            Log.d("LittleFoxVoice", "Started offline playback, pcm float, samples=" + samples.length);
            int offset = 0;
            while (offset < samples.length) {
                if (id != request) return false;
                int written = track.write(samples, offset, Math.min(chunk, samples.length - offset), AudioTrack.WRITE_BLOCKING);
                if (written <= 0) throw new IllegalStateException("Audio output write failed: " + written);
                offset += written;
            }
            }
            int totalFrames = samples.length;
            long deadline = android.os.SystemClock.elapsedRealtime() + (samples.length * 1000L / rate) + 8000;
            while (id == request && track.getPlaybackHeadPosition() < totalFrames) {
                if (android.os.SystemClock.elapsedRealtime() > deadline) throw new IllegalStateException("Playback timed out");
                Thread.sleep(25);
            }
            if (id != request) return false;
            Log.d("LittleFoxVoice", "Finished offline playback");
            return true;
        } finally { track.release(); }
    }

    private void deliver(int id, Runnable callback) {
        if (callback != null) main.post(() -> { if (id == request) callback.run(); });
    }

    void stop() { ++request; }

    void close() {
        stop();
        worker.execute(() -> { if (engine != null) engine.free(); });
        worker.shutdown();
    }
}
