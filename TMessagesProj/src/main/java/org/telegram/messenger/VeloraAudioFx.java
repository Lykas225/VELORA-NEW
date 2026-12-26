package org.telegram.messenger;

import android.app.Activity;
import android.content.SharedPreferences;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.NoiseSuppressor;

/**
 * Noise suppression for voice-message recording. Uses the platform NoiseSuppressor effect (works with
 * the phone microphone and with wired/headset microphones alike) and falls back to the
 * VOICE_COMMUNICATION source, which has processing enabled on most devices.
 */
public final class VeloraAudioFx {

    private static final String PREF = "velora_voice_ns";
    private static NoiseSuppressor suppressor;

    private VeloraAudioFx() {
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        return prefs().getBoolean(PREF, true);
    }

    public static void setEnabled(boolean enabled) {
        prefs().edit().putBoolean(PREF, enabled).apply();
    }

    /** Audio source for recording: the platform default unless noise suppression is on. */
    public static int source(int fallback) {
        try {
            if (!isEnabled()) {
                return fallback;
            }
            return NoiseSuppressor.isAvailable() ? MediaRecorder.AudioSource.MIC : MediaRecorder.AudioSource.VOICE_COMMUNICATION;
        } catch (Throwable e) {
            return fallback;
        }
    }

    /** Call right after a successful AudioRecord creation. */
    public static synchronized void attach(AudioRecord record) {
        release();
        try {
            if (record == null || !isEnabled() || !NoiseSuppressor.isAvailable()) {
                VeloraProxy.log("voice: noise suppressor not used (enabled=" + isEnabled() + ", available=" + NoiseSuppressor.isAvailable() + ")");
                return;
            }
            suppressor = NoiseSuppressor.create(record.getAudioSessionId());
            if (suppressor != null) {
                suppressor.setEnabled(true);
            }
            VeloraProxy.log("voice: noise suppressor " + (suppressor != null && suppressor.getEnabled() ? "on" : "failed"));
        } catch (Throwable e) {
            VeloraProxy.log("voice: noise suppressor error: " + e);
        }
    }

    public static synchronized void release() {
        try {
            if (suppressor != null) {
                suppressor.release();
            }
        } catch (Throwable ignored) {
        }
        suppressor = null;
    }
}
