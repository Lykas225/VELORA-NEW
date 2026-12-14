package org.webrtc.audio;

import java.nio.ByteBuffer;

/** Lets CHaGRAM listen to the same PCM WebRTC writes to the call speaker, for call recording. */
public final class ChagramPlayoutTap {
    public interface Listener {
        void onPlayout(ByteBuffer data, int size, int sampleRate, int channels);
    }

    public static volatile Listener listener;

    private ChagramPlayoutTap() {
    }
}
