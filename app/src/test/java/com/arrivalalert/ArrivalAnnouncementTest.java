package com.arrivalalert;

import android.media.AudioDeviceInfo;
import android.speech.tts.TextToSpeech;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ArrivalAnnouncementTest {
    @Test public void bluetoothOutputsNeedNoHeadsetClassification() {
        for (int type : new int[] { AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST }) {
            assertTrue(AnnouncementRoute.allowsType(type));
        }
    }

    @Test public void otherOutputsAreNotLimitedToHeadphones() {
        for (int type : new int[] { AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_HEARING_AID,
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }) {
            assertTrue(AnnouncementRoute.allowsType(type));
        }
    }

    @Test public void phoneLoudspeakersAndUnknownOutputStaySilent() {
        assertFalse(AnnouncementRoute.allowsType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER));
        assertFalse(AnnouncementRoute.allowsType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE));
        assertFalse(AnnouncementRoute.allowsType(AudioDeviceInfo.TYPE_UNKNOWN));
    }

    private static final class Output {
        final int port, type;
        Output(int port, int type) { this.port = port; this.type = type; }
    }

    private static boolean permits(Output actual, Output... outputs) {
        return AnnouncementRoute.permitsOutputs(actual, outputs == null ? null : Arrays.asList(outputs),
                device -> device.port, device -> AnnouncementRoute.allowsType(device.type));
    }

    @Test public void actualPortMustBePresentAndNoMirrorMayUseThePhoneSpeaker() {
        Output actual = new Output(10, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP);
        Output samePort = new Output(10, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP);
        Output other = new Output(20, AudioDeviceInfo.TYPE_USB_DEVICE);
        Output speaker = new Output(30, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
        assertTrue(permits(actual, samePort, other)); // Different objects can describe the same port.
        assertFalse(permits(actual, samePort, speaker));
        assertFalse(permits(speaker, actual, speaker));
        assertFalse(permits(actual, samePort, new Output(40, AudioDeviceInfo.TYPE_UNKNOWN)));
        assertFalse(permits(actual, other));
        assertFalse(permits(actual, samePort, null));
        assertFalse(permits(actual));
        assertFalse(permits(null, actual));
        assertFalse(permits(actual, (Output[]) null));
    }

    @Test public void useOnlyInstalledOfflineChineseVoices() {
        assertTrue(ArrivalAnnouncement.installedChinese(Locale.CHINA, false, Collections.emptySet()));
        assertTrue(ArrivalAnnouncement.installedChinese(Locale.TAIWAN, false, Collections.emptySet()));
        assertFalse(ArrivalAnnouncement.installedChinese(Locale.CHINA, true, Collections.emptySet()));
        assertFalse(ArrivalAnnouncement.installedChinese(Locale.CHINA, false,
                Collections.singleton(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)));
        assertFalse(ArrivalAnnouncement.installedChinese(Locale.ENGLISH, false, Collections.emptySet()));
        assertFalse(ArrivalAnnouncement.installedChinese(null, false, Collections.emptySet()));
        assertFalse(ArrivalAnnouncement.installedChinese(Locale.CHINA, false, null));
    }
}
