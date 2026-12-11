package com.arrivalalert;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Checks where the playing track is routed, not which devices happen to be connected. */
final class AnnouncementRoute {
    private final AudioManager audio;

    AnnouncementRoute(Context app) {
        audio = app.getSystemService(AudioManager.class);
    }

    boolean permits(AudioDeviceInfo actual, AudioAttributes media) {
        if (Build.VERSION.SDK_INT < 33) return allowsOutput(actual);
        // A mirrored route must not also send the announcement to the phone's speaker.
        return audio != null && permitsOutputs(actual, audio.getAudioDevicesForAttributes(media),
                AudioDeviceInfo::getId, AnnouncementRoute::allowsOutput);
    }

    static <T> boolean permitsOutputs(T actual, List<T> outputs, ToIntFunction<T> portId, Predicate<T> allowed) {
        if (actual == null || !allowed.test(actual) || outputs == null) return false;
        int actualId = portId.applyAsInt(actual);
        boolean found = false;
        for (T output : outputs) {
            if (output == null || !allowed.test(output)) return false;
            if (portId.applyAsInt(output) == actualId) found = true;
        }
        return found;
    }

    private static boolean allowsOutput(AudioDeviceInfo output) {
        return output != null && output.isSink() && allowsType(output.getType());
    }

    @SuppressLint("InlinedApi") // Older versions simply never report the safe-volume speaker type.
    static boolean allowsType(int type) {
        return type != AudioDeviceInfo.TYPE_UNKNOWN && type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                && type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE;
    }
}
