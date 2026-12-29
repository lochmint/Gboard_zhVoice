package io.github.lochmint.gbzhvoice.sogouvoice;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.SystemClock;

import io.github.lochmint.gbzhvoice.sogou.SogouAsrClient;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** In-process microphone capture and Sogou streaming ASR session running inside Gboard. */
public final class SogouVoiceSession {

    public interface Callback {
        void onState(String status);

        void onPartial(String text);

        void onFinal(String text);

        void onEnded();
    }

    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK_BYTES = 3200; // 100 ms of 16 kHz 16-bit mono PCM
    private static final long MAX_DURATION_MS = 60000L;
    private static final long FINAL_WAIT_MS = 800L;

    private final Context context;
    private final Callback callback;
    private final CountDownLatch finalLatch = new CountDownLatch(1);

    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile SogouAsrClient client;
    private Thread worker;

    public SogouVoiceSession(Context context, Callback callback) {
        this.context = context;
        this.callback = callback;
    }

    public synchronized void start() {
        if (worker != null || cancelled) {
            return;
        }
        running = true;
        worker = new Thread(this::recordLoop, "sogou-voice-rec");
        worker.start();
    }

    /** Stops recording gracefully and waits briefly for the final transcript. */
    public void requestStop() {
        running = false;
    }

    /** Aborts the session immediately without doing network I/O on the caller thread. */
    public void cancel() {
        cancelled = true;
        running = false;
        finalLatch.countDown();
        SogouAsrClient active = client;
        if (active != null) {
            Thread closer = new Thread(active::close, "sogou-asr-close");
            closer.setDaemon(true);
            closer.start();
        }
    }

    private void recordLoop() {
        AudioRecord recorder = null;
        SogouAsrClient asr = new SogouAsrClient();
        client = asr;
        try {
            if (!running || cancelled) {
                return;
            }
            recorder = createRecorder();
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                callback.onState("无法打开麦克风");
                return;
            }
            recorder.startRecording();
            byte[] audio = new byte[CHUNK_BYTES];
            int count = readAudio(recorder, audio);
            if (Build.VERSION.SDK_INT >= 29) {
                AudioRecordingConfiguration config = recorder.getActiveRecordingConfiguration();
                if (config != null && config.isClientSilenced()) {
                    callback.onState("系统已静音，请检查 Gboard 麦克风权限或是否被其他应用占用");
                    return;
                }
            }
            if (!running || cancelled) {
                return;
            }

            asr.start(new SogouAsrClient.Listener() {
                @Override
                public void onPartial(String text) {
                    if (client == asr && running && !cancelled) {
                        callback.onPartial(text);
                    }
                }

                @Override
                public void onFinal(String text) {
                    if (client == asr && !cancelled) {
                        callback.onFinal(text);
                        running = false;
                        finalLatch.countDown();
                    }
                }

                @Override
                public void onError(Throwable t) {
                    if (client == asr && running && !cancelled) {
                        callback.onState("识别失败：" + formatError(t));
                        running = false;
                    }
                    finalLatch.countDown();
                }

                @Override
                public void onEndOfSpeech() {
                    // The final transcript may still arrive after this signal.
                }
            });
            if (!running || cancelled) {
                return;
            }

            callback.onState("正在聆听…");
            long deadline = SystemClock.elapsedRealtime() + MAX_DURATION_MS;
            while (running && !cancelled) {
                asr.feed(count == audio.length ? audio : Arrays.copyOf(audio, count));
                if (!running || cancelled || SystemClock.elapsedRealtime() >= deadline) {
                    break;
                }
                count = readAudio(recorder, audio);
            }
            if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop();
            }
            if (!cancelled && !asr.isFinished()) {
                asr.finish();
                finalLatch.await(FINAL_WAIT_MS, TimeUnit.MILLISECONDS);
            }
        } catch (Exception e) {
            if (running && !cancelled) {
                callback.onState("录音异常：" + formatError(e));
            }
        } finally {
            if (recorder != null) {
                try {
                    if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop();
                    }
                } catch (RuntimeException ignored) {
                }
                try {
                    recorder.release();
                } catch (RuntimeException ignored) {
                }
            }
            running = false;
            client = null;
            asr.close();
            callback.onEnded();
        }
    }

    private AudioRecord createRecorder() {
        int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(SAMPLE_RATE, minBuf > 0 ? minBuf * 2 : SAMPLE_RATE);
        AudioRecord.Builder builder = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setBufferSizeInBytes(bufSize);
        if (Build.VERSION.SDK_INT >= 31 && context != null) {
            builder.setContext(context);
        }
        return builder.build();
    }

    private static int readAudio(AudioRecord recorder, byte[] audio) {
        int count = recorder.read(audio, 0, audio.length);
        if (count <= 0) {
            throw new IllegalStateException("无法读取麦克风，错误 " + count);
        }
        return count;
    }

    private static String formatError(Throwable t) {
        String msg = t == null ? null : t.getMessage();
        if (msg != null && !msg.isEmpty()) {
            return msg;
        }
        return t == null ? "未知错误" : t.getClass().getSimpleName();
    }
}
