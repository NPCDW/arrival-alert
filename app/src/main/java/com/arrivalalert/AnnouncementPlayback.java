package com.arrivalalert;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRouting;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Streams short PCM writes on the announcement worker; never sets a preferred output device. */
final class AnnouncementPlayback {
    private final Context app;
    private final Handler worker;
    private final AtomicBoolean cancelled;
    private final Runnable finish;
    private final AnnouncementRoute route;
    private final ByteBuffer pcm;
    private final int rate, encoding, channelMask, frameBytes;
    private AudioTrack track;
    private AudioAttributes media;
    private boolean audible;
    private long probeUntil, finishBy, framesWritten;
    private boolean listening;

    private final Runnable pump = this::pump;
    private final AudioRouting.OnRoutingChangedListener routeChanged = routing -> pump();
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { finish.run(); }
    };

    AnnouncementPlayback(Context app, Handler worker, AtomicBoolean cancelled, Runnable finish, byte[] clip,
                      int rate, int encoding, int channels) {
        this.app = app;
        this.worker = worker;
        this.cancelled = cancelled;
        this.finish = finish;
        this.route = new AnnouncementRoute(app);
        this.rate = rate;
        this.encoding = encoding;
        int sampleBytes = encoding == AudioFormat.ENCODING_PCM_16BIT ? 2
                : encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : 0;
        if (rate < 4000 || rate > 192000 || (channels != 1 && channels != 2) || sampleBytes == 0) {
            throw new IllegalArgumentException("Unsupported synthesized PCM format");
        }
        channelMask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        frameBytes = channels * sampleBytes;
        if (clip.length == 0 || clip.length % frameBytes != 0) throw new IllegalArgumentException("Incomplete PCM");
        pcm = ByteBuffer.wrap(clip);
    }

    void start() {
        AudioAttributes.Builder attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
        if (Build.VERSION.SDK_INT >= 29) attributes.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE);
        media = attributes.build();
        int min = AudioTrack.getMinBufferSize(rate, channelMask, encoding);
        if (min <= 0) { finish.run(); return; }
        track = new AudioTrack.Builder().setAudioAttributes(media)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(channelMask)
                        .setEncoding(encoding).build())
                .setBufferSizeInBytes(min).setTransferMode(AudioTrack.MODE_STREAM).build();
        if (track.setVolume(0f) != AudioTrack.SUCCESS) { finish.run(); return; }
        track.addOnRoutingChangedListener(routeChanged, worker);
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(noisy, filter, null, worker, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(noisy, filter, null, worker);
        listening = true;

        // A stopped/empty track need not have a route. Prime *only silence*, never the phrase.
        byte[] silence = new byte[track.getBufferSizeInFrames() * frameBytes];
        if (encoding == AudioFormat.ENCODING_PCM_8BIT) Arrays.fill(silence, (byte) 0x80);
        int n = track.write(ByteBuffer.wrap(silence), silence.length, AudioTrack.WRITE_NON_BLOCKING);
        if (n <= 0 || cancelled.get()) { finish.run(); return; }
        framesWritten = n / frameBytes;
        long now = SystemClock.uptimeMillis();
        probeUntil = now + 300;
        finishBy = now + Math.min(60_000L, 3000L + 1000L * pcm.remaining() / (frameBytes * rate));
        track.play();
        pump();
    }

    private void pump() {
        worker.removeCallbacks(pump); // Route notifications and the periodic guard share one check.
        if (track == null || cancelled.get()) return;
        try {
            if (writeIfSafe()) { worker.postDelayed(pump, 15); return; }
        } catch (RuntimeException e) {
            Log.w("ArrivalAnnouncement", "Output no longer available", e);
        }
        finish.run();
    }

    private boolean writeIfSafe() {
        long now = SystemClock.uptimeMillis();
        if (now >= finishBy) return false;
        AudioDeviceInfo actual = track.getRoutedDevice();
        if (actual == null) return !audible && now < probeUntil;
        if (!route.permits(actual, media) || cancelled.get()) return false;
        if (!audible) {
            if (track.setVolume(1f) != AudioTrack.SUCCESS) return false;
            audible = true;
        }
        if (pcm.hasRemaining()) {
            int count = Math.min(pcm.remaining(), frameBytes * (rate / 25)); // At most 40 ms per check.
            int n = track.write(pcm, count, AudioTrack.WRITE_NON_BLOCKING);
            if (n < 0) return false;
            framesWritten += n / frameBytes;
        }
        return pcm.hasRemaining() || Integer.toUnsignedLong(track.getPlaybackHeadPosition()) < framesWritten;
    }

    void release() {
        if (track != null) {
            ArrivalAnnouncement.quietly(() -> track.setVolume(0f));
            ArrivalAnnouncement.quietly(track::pause);
            ArrivalAnnouncement.quietly(track::flush); // stop() alone would drain queued speech.
            ArrivalAnnouncement.quietly(() -> track.removeOnRoutingChangedListener(routeChanged));
            ArrivalAnnouncement.quietly(track::release);
            track = null;
        }
        if (listening) ArrivalAnnouncement.quietly(() -> app.unregisterReceiver(noisy));
        worker.removeCallbacks(pump);
    }
}
