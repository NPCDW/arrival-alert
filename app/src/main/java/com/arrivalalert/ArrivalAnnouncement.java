package com.arrivalalert;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** One prepared phrase per ride. No TTS or media calls run on the sensor/service thread. */
final class ArrivalAnnouncement implements AutoCloseable {
    private static final String TAG = "ArrivalAnnouncement";
    private static final String UTTERANCE = "arrival";
    private static final int MAX_PCM_BYTES = 8 * 1024 * 1024;

    private final HandlerThread thread = new HandlerThread("Ride announcement");
    private final AtomicBoolean attempted = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Runnable timeout = this::close;
    private Handler worker;
    private volatile boolean ready;
    // Except for the cancellation/ready flags, resources belong to the worker.
    private Context app;
    private TextToSpeech tts;
    private File scratch;
    private AnnouncementPlayback playback;

    ArrivalAnnouncement(Context context, String phrase) {
        try {
            thread.start();
            worker = new Handler(thread.getLooper());
            post(() -> {
                app = context.getApplicationContext();
                worker.postDelayed(timeout, 30_000);
                tts = new TextToSpeech(app, status -> post(() -> synthesize(status, phrase)));
            });
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not initialize announcement worker", e);
            close();
        }
    }

    private void synthesize(int status, String phrase) throws IOException {
        Voice voice = status == TextToSpeech.SUCCESS ? offlineVoice(tts.getVoices()) : null;
        if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS
                || tts.setOnUtteranceProgressListener(new Synthesis()) != TextToSpeech.SUCCESS) {
            close();
            return;
        }
        // Unlike speak(), this request cannot play through the engine's own audio output.
        scratch = File.createTempFile("ride-speech-", ".wav", app.getCacheDir());
        if (tts.synthesizeToFile(phrase, new Bundle(), scratch, UTTERANCE) != TextToSpeech.SUCCESS) close();
    }

    private static Voice offlineVoice(Set<Voice> voices) {
        Voice candidate = null;
        if (voices != null) for (Voice v : voices) {
            if (v == null || !installedChinese(v.getLocale(), v.isNetworkConnectionRequired(), v.getFeatures())) continue;
            candidate = v;
            if (Locale.CHINA.getCountry().equals(v.getLocale().getCountry())) break;
        }
        return candidate;
    }

    static boolean installedChinese(Locale locale, boolean needsNetwork, Set<String> features) {
        return locale != null && Locale.CHINESE.getLanguage().equals(locale.getLanguage()) && !needsNetwork
                && features != null && !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
    }

    // synthesizeToFile also delivers the raw PCM through this listener (API 24+).
    // Collect it here rather than parsing WAV headers or depending on a media decoder.
    private final class Synthesis extends UtteranceProgressListener {
        private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        private int rate, encoding, channels;

        @Override public void onStart(String id) {}

        @Override public synchronized void onBeginSynthesis(String id, int rate, int encoding, int channels) {
            this.rate = rate;
            this.encoding = encoding;
            this.channels = channels;
        }

        @Override public synchronized void onAudioAvailable(String id, byte[] audio) {
            if (closed.get()) return;
            if (audio == null || audio.length > MAX_PCM_BYTES - pcm.size()) close();
            else pcm.write(audio, 0, audio.length);
        }

        @Override public synchronized void onDone(String id) {
            if (closed.get()) return;
            if (pcm.size() == 0) { close(); return; }
            byte[] clip = pcm.toByteArray();
            post(() -> {
                playback = new AnnouncementPlayback(app, worker, closed, ArrivalAnnouncement.this::close,
                        clip, rate, encoding, channels);
                releaseSynthesis();
                worker.removeCallbacks(timeout);
                ready = true;
            });
        }

        @SuppressWarnings("deprecation") // Still abstract on UtteranceProgressListener.
        @Override public void onError(String id) { close(); }
        @Override public void onError(String id, int errorCode) { close(); }
        @Override public void onStop(String id, boolean interrupted) { close(); }
    }

    /** The playback worker closes itself on completion, timeout or route loss, even after monitoring ends. */
    void playAndClose() {
        if (closed.get() || !attempted.compareAndSet(false, true)) return;
        if (!ready) close();
        else post(() -> playback.start());
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (worker == null) { quietly(thread::quit); return; }
        if (Looper.myLooper() == worker.getLooper()) dispose();
        else worker.postAtFrontOfQueue(this::dispose);
    }

    private interface Work { void run() throws IOException; }

    private void post(Work work) {
        if (closed.get()) return;
        worker.post(() -> {
            if (closed.get()) return;
            try { work.run(); }
            catch (IOException | RuntimeException e) {
                Log.w(TAG, "Skipping arrival announcement", e);
                close();
            }
        });
    }

    private void releaseSynthesis() {
        if (tts != null) {
            if (closed.get()) quietly(tts::stop);
            quietly(tts::shutdown);
            tts = null;
        }
        if (scratch != null) {
            quietly(() -> { if (!scratch.delete() && scratch.exists()) Log.w(TAG, "Could not delete speech cache"); });
            scratch = null;
        }
    }

    private void dispose() {
        worker.removeCallbacksAndMessages(null);
        if (playback != null) { playback.release(); playback = null; }
        releaseSynthesis();
        thread.quit();
    }

    static void quietly(Runnable cleanup) {
        try { cleanup.run(); } catch (RuntimeException e) { Log.w(TAG, "Audio cleanup failed", e); }
    }
}
