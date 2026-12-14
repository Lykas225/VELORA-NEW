package org.telegram.chagram.calls;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.BulletinFactory;
import org.webrtc.audio.ChagramPlayoutTap;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Records both sides of a voice/video call to a high-quality AAC file: the mic from the
 * ADM record callback and the remote side from the playout write loop, each levelled with a
 * slow automatic-gain and a soft-knee limiter, resampled to a shared 48 kHz timeline and
 * mixed in step with the wall clock so the result lasts exactly as long as the call.
 * After CallRecorder.kt in wwgtr/android (entinyGram), ported to Java for CHaGRAM.
 */
public final class CallRecorder {

    private static final int OUT_RATE = 48_000;
    private static final int CHUNK = OUT_RATE / 100;
    private static final int LATENCY_SAMPLES = OUT_RATE * 80 / 1000;
    private static final int MAX_BACKLOG = OUT_RATE * 160 / 1000;
    private static final float NOISE_RMS = 350f;
    private static final float TARGET_RMS = 4_000f;
    private static final float MIN_GAIN = 0.4f;
    private static final float MAX_GAIN = 4f;
    private static final float FULL = 32_767f;
    private static final float KNEE = 24_000f;
    /** Stereo, 256 kbps total: mic and the other side each keep their own channel at full quality. */
    private static final int BITRATE_PER_CHANNEL = 128_000;

    private CallRecorder() {
    }

    private static volatile Session session;

    public static File dir() {
        File dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "call_recordings");
        dir.mkdirs();
        return dir;
    }

    public static List<File> recordings() {
        File[] files = dir().listFiles((d, name) -> name.endsWith(".m4a"));
        List<File> list = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                list.add(f);
            }
        }
        list.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return list;
    }

    public static void delete(File file) {
        file.delete();
        new File(file.getPath() + ".json").delete();
    }

    public static boolean isRecording() {
        return session != null;
    }

    private static android.content.SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("chagram_calls", Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        return prefs().getBoolean("enabled", true);
    }

    public static void setEnabled(boolean value) {
        prefs().edit().putBoolean("enabled", value).apply();
    }

    public static boolean recordsGroupCalls() {
        return prefs().getBoolean("groups", true);
    }

    public static void setRecordsGroupCalls(boolean value) {
        prefs().edit().putBoolean("groups", value).apply();
    }

    public static void onState(VoIPService service, int state) {
        boolean groupCall = service.groupCall != null;
        if (groupCall && !recordsGroupCalls()) {
            return;
        }
        if (state == VoIPService.STATE_ESTABLISHED) {
            if (isEnabled() && session == null) {
                start(service);
            }
        } else if (state == VoIPService.STATE_ENDED || state == VoIPService.STATE_HANGING_UP
                || state == VoIPService.STATE_FAILED || state == VoIPService.STATE_BUSY) {
            stop();
        }
    }

    public static void onMic(byte[] data, int rate, int channels) {
        Session s = session;
        if (data == null || s == null) {
            return;
        }
        s.queue.offer(new Frame(true, toMono(data, data.length, channels), rate));
    }

    private static final ChagramPlayoutTap.Listener playoutListener = (buffer, size, rate, channels) -> {
        Session s = session;
        if (s == null) {
            return;
        }
        byte[] bytes = new byte[size];
        ByteBuffer dup = buffer.duplicate();
        dup.position(0);
        dup.get(bytes, 0, size);
        s.queue.offer(new Frame(false, toMono(bytes, size, channels), rate));
    };

    private static short[] toMono(byte[] bytes, int size, int channels) {
        java.nio.ShortBuffer shorts = ByteBuffer.wrap(bytes, 0, size).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int total = shorts.remaining();
        if (channels <= 1) {
            short[] out = new short[total];
            shorts.get(out);
            return out;
        }
        short[] all = new short[total];
        shorts.get(all);
        short[] out = new short[total / channels];
        for (int i = 0; i < out.length; i++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                sum += all[i * channels + c];
            }
            out[i] = (short) (sum / channels);
        }
        return out;
    }

    private static void start(VoIPService service) {
        TLRPC.User user = service.getUser();
        String rawName = user != null ? UserObject.getUserName(user) : (service.groupCall != null ? "group_call" : "call");
        String name = Pattern.compile("[^\\p{L}\\p{N} _-]").matcher(rawName).replaceAll("").trim();
        if (name.isEmpty()) {
            name = "call";
        }
        String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date());
        File file = new File(dir(), name + "_" + stamp + ".m4a");
        try {
            org.json.JSONObject meta = new org.json.JSONObject();
            meta.put("peer", user != null ? user.id : 0L);
            meta.put("name", user != null ? UserObject.getUserName(user) : "");
            meta.put("username", user != null && user.username != null ? user.username : "");
            meta.put("group", service.groupCall != null);
            meta.put("started", System.currentTimeMillis());
            meta.put("account", service.getAccount());
            try (java.io.FileWriter writer = new java.io.FileWriter(file.getPath() + ".json")) {
                writer.write(meta.toString());
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        Session s = new Session(file);
        session = s;
        ChagramPlayoutTap.listener = playoutListener;
        s.start();
        AndroidUtilities.runOnUIThread(() -> {
            try {
                BulletinFactory.global().createSimpleBulletin(org.telegram.messenger.R.raw.voip_record_start,
                        org.telegram.messenger.ChagramStrings.tr("بدأ تسجيل المكالمة", "Call recording started")).show();
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    public static void stop() {
        Session s = session;
        if (s == null) {
            return;
        }
        session = null;
        ChagramPlayoutTap.listener = null;
        try {
            File meta = new File(s.file.getPath() + ".json");
            if (meta.exists()) {
                String text = new String(java.nio.file.Files.readAllBytes(meta.toPath()), "UTF-8");
                org.json.JSONObject json = new org.json.JSONObject(text).put("ended", System.currentTimeMillis());
                try (java.io.FileWriter writer = new java.io.FileWriter(meta)) {
                    writer.write(json.toString());
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        s.finish();
    }

    private static final class Frame {
        final boolean mic;
        final short[] pcm;
        final int rate;

        Frame(boolean mic, short[] pcm, int rate) {
            this.mic = mic;
            this.pcm = pcm;
            this.rate = rate;
        }
    }

    /** A growable ring buffer of PCM samples. */
    private static final class Fifo {
        private short[] buf = new short[OUT_RATE];
        private int head;
        private int size;

        void push(short[] src) {
            if (size + src.length > buf.length) {
                short[] grown = new short[Math.max(buf.length * 2, size + src.length)];
                for (int k = 0; k < size; k++) {
                    grown[k] = buf[(head + k) % buf.length];
                }
                buf = grown;
                head = 0;
            }
            for (short v : src) {
                buf[(head + size) % buf.length] = v;
                size++;
            }
        }

        void take(float[] out) {
            for (int k = 0; k < out.length; k++) {
                if (size > 0) {
                    out[k] = buf[head];
                    head = (head + 1) % buf.length;
                    size--;
                } else {
                    out[k] = 0f;
                }
            }
        }

        void drop(int n) {
            int d = Math.min(n, size);
            head = (head + d) % buf.length;
            size -= d;
        }
    }

    /** Linear resampling that keeps its fractional position across chunks. */
    private static final class Resampler {
        private int from;
        private double pos;
        private float last;

        short[] run(short[] src, int rate) {
            if (rate <= 0) {
                return src;
            }
            if (rate != from) {
                from = rate;
                pos = 0;
            }
            if (rate == OUT_RATE) {
                return src;
            }
            double step = (double) rate / OUT_RATE;
            java.util.List<Short> out = new ArrayList<>(src.length * OUT_RATE / rate + 2);
            while (pos < src.length) {
                int a = (int) pos;
                float t = (float) (pos - a);
                float s0 = a == 0 ? last : src[a - 1];
                float s1 = src[a];
                out.add((short) (s0 + (s1 - s0) * t));
                pos += step;
            }
            pos -= src.length;
            if (src.length > 0) {
                last = src[src.length - 1];
            }
            short[] array = new short[out.size()];
            for (int i = 0; i < array.length; i++) {
                array[i] = out.get(i);
            }
            return array;
        }
    }

    /** Slow automatic gain toward a common speech level; only moved while there is real speech. */
    private static final class Leveler {
        float gain = 1f;

        void update(float rms) {
            if (rms < NOISE_RMS) {
                return;
            }
            float target = Math.max(MIN_GAIN, Math.min(MAX_GAIN, TARGET_RMS / rms));
            gain += (target - gain) * (target < gain ? 0.25f : 0.03f);
        }
    }

    private static float rms(float[] x) {
        double sum = 0;
        for (float v : x) {
            sum += (double) v * v;
        }
        return (float) Math.sqrt(sum / x.length);
    }

    /** Below the knee the signal passes untouched; above it, bent smoothly toward full scale instead of clipped. */
    private static short limit(float v) {
        float a = Math.abs(v);
        if (a <= KNEE) {
            return (short) v;
        }
        float over = a - KNEE;
        float room = FULL - KNEE;
        float bent = KNEE + room * over / (over + room);
        return (short) (v < 0 ? -bent : bent);
    }

    private static boolean speakerOn() {
        try {
            AudioManager am = (AudioManager) ApplicationLoader.applicationContext.getSystemService(Context.AUDIO_SERVICE);
            if (Build.VERSION.SDK_INT >= 31) {
                AudioDeviceInfo device = am.getCommunicationDevice();
                return device != null && device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
            }
            return am.isSpeakerphoneOn();
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class Session extends Thread {
        final File file;
        final LinkedBlockingQueue<Frame> queue = new LinkedBlockingQueue<>();
        volatile boolean running = true;
        MediaCodec codec;
        MediaMuxer muxer;
        int track = -1;
        boolean muxing;
        long framesWritten;
        final int channels = 2;
        final int bitrate = BITRATE_PER_CHANNEL * channels;
        final Fifo micFifo = new Fifo();
        final Fifo peerFifo = new Fifo();
        final Resampler micResampler = new Resampler();
        final Resampler peerResampler = new Resampler();
        final Leveler micLevel = new Leveler();
        final Leveler peerLevel = new Leveler();
        float duck = 1f;
        int echoCheck;
        boolean speaker;
        final float[] micChunk = new float[CHUNK];
        final float[] peerChunk = new float[CHUNK];
        long startedAt;
        long emitted;

        Session(File file) {
            super("ChagramCallRecorder");
            this.file = file;
        }

        void finish() {
            running = false;
            interrupt();
        }

        @Override
        public void run() {
            try {
                open();
                while (running || !queue.isEmpty()) {
                    Frame frame;
                    try {
                        frame = queue.poll(5, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        frame = null;
                    }
                    if (frame != null) {
                        if (startedAt == 0) {
                            startedAt = System.nanoTime();
                        }
                        if (frame.mic) {
                            micFifo.push(micResampler.run(frame.pcm, frame.rate));
                        } else {
                            peerFifo.push(peerResampler.run(frame.pcm, frame.rate));
                        }
                    }
                    pump(false);
                }
                pump(true);
            } catch (Throwable e) {
                FileLog.e(e);
            } finally {
                close();
            }
        }

        private void pump(boolean flush) {
            if (startedAt == 0) {
                return;
            }
            long due = flush ? emitted + Math.max(micFifo.size, peerFifo.size)
                    : (System.nanoTime() - startedAt) * OUT_RATE / 1_000_000_000L - LATENCY_SAMPLES;
            if (micFifo.size > MAX_BACKLOG) {
                micFifo.drop(micFifo.size - LATENCY_SAMPLES);
            }
            if (peerFifo.size > MAX_BACKLOG) {
                peerFifo.drop(peerFifo.size - LATENCY_SAMPLES);
            }
            while (emitted + CHUNK <= due || flush && emitted < due) {
                micFifo.take(micChunk);
                peerFifo.take(peerChunk);
                emitted += CHUNK;
                mix();
            }
        }

        private void mix() {
            float micRms = rms(micChunk);
            float peerRms = rms(peerChunk);
            micLevel.update(micRms);
            peerLevel.update(peerRms);
            if (echoCheck-- <= 0) {
                speaker = speakerOn();
                echoCheck = 50;
            }
            float target = speaker && peerRms > 900f && micRms < peerRms * 1.6f ? 0.2f : 1f;
            duck += (target - duck) * (target < duck ? 0.5f : 0.08f);
            float gm = micLevel.gain * duck;
            float gp = peerLevel.gain;
            short[] out = new short[CHUNK * channels];
            for (int k = 0; k < CHUNK; k++) {
                out[k * 2] = limit(micChunk[k] * gm);
                out[k * 2 + 1] = limit(peerChunk[k] * gp);
            }
            encode(out, false);
        }

        private void open() throws IOException {
            MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, OUT_RATE, channels);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        private void encode(short[] pcm, boolean end) {
            MediaCodec c = codec;
            if (c == null) {
                return;
            }
            ByteBuffer bytes = ByteBuffer.allocate(pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
            bytes.asShortBuffer().put(pcm);
            byte[] data = bytes.array();
            int offset = 0;
            int tries = 0;
            do {
                int index = c.dequeueInputBuffer(10_000);
                if (index < 0) {
                    drain(false);
                    if (++tries > 200) {
                        return;
                    }
                    continue;
                }
                ByteBuffer input = c.getInputBuffer(index);
                if (input == null) {
                    return;
                }
                input.clear();
                int length = Math.min(data.length - offset, input.remaining());
                input.put(data, offset, length);
                long pts = framesWritten * 1_000_000L / OUT_RATE;
                framesWritten += length / (2L * channels);
                offset += length;
                boolean last = end && offset >= data.length;
                c.queueInputBuffer(index, 0, length, pts, last ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                drain(false);
            } while (offset < data.length);
            if (end) {
                drain(true);
            }
        }

        private void drain(boolean end) {
            MediaCodec c = codec;
            MediaMuxer m = muxer;
            if (c == null || m == null) {
                return;
            }
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int idle = 0;
            while (true) {
                int out = c.dequeueOutputBuffer(info, end ? 10_000 : 0);
                if (out == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!end || ++idle > 100) {
                        return;
                    }
                } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxing) {
                        track = m.addTrack(c.getOutputFormat());
                        m.start();
                        muxing = true;
                    }
                } else if (out >= 0) {
                    ByteBuffer buffer = c.getOutputBuffer(out);
                    if (buffer != null && muxing && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        buffer.position(info.offset);
                        buffer.limit(info.offset + info.size);
                        m.writeSampleData(track, buffer, info);
                    }
                    c.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        return;
                    }
                }
            }
        }

        private void close() {
            try {
                if (codec != null) {
                    encode(new short[0], true);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            try {
                if (codec != null) {
                    codec.stop();
                    codec.release();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            try {
                if (muxing && muxer != null) {
                    muxer.stop();
                }
                if (muxer != null) {
                    muxer.release();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            if (!muxing || framesWritten == 0) {
                file.delete();
                return;
            }
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    BulletinFactory.global().createSimpleBulletin(org.telegram.messenger.R.raw.voip_record_saved,
                            org.telegram.messenger.ChagramStrings.tr("تم حفظ تسجيل المكالمة", "Call recording saved")).show();
                } catch (Exception e) {
                    FileLog.e(e);
                }
            });
        }
    }

}
