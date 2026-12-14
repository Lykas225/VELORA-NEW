package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.ChagramStrings.tr;

import android.app.Activity;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Turns an audio file into a real voice message: decoded to PCM, mixed to mono, resampled to
 * 48 kHz and written with Telegram's own Opus encoder. After VoiceNoteHelper in wwgtr/android.
 */
public class VoiceNote {

    private static final int RATE = 48000;
    private static final int FRAME_BYTES = 1920;

    /** Audio of an unprotected, ordinary message. */
    public static boolean canConvert(MessageObject message) {
        if (message == null || message.messageOwner == null || message.getDocument() == null || message.isVoice()) {
            return false;
        }
        String mime = message.getDocument().mime_type;
        if (!message.isMusic() && (mime == null || !mime.startsWith("audio/"))) {
            return false;
        }
        return !message.messageOwner.noforwards && message.messageOwner.ttl == 0 && !message.isSecretMedia()
                && !MessagesController.getInstance(message.currentAccount).isPeerNoForwards(message.getDialogId());
    }

    public static File fileOf(MessageObject message) {
        if (message.messageOwner.attachPath != null && message.messageOwner.attachPath.length() > 0) {
            File file = new File(message.messageOwner.attachPath);
            if (file.exists()) {
                return file;
            }
        }
        File file = FileLoader.getInstance(message.currentAccount).getPathToMessage(message.messageOwner);
        return file != null && file.exists() ? file : null;
    }

    /** Asked when a single audio file is attached: send it as it is, or as a voice message. */
    public static void askForAttachment(ChatActivity chat, File file, Runnable sendAsFile) {
        Activity context = chat.getParentActivity();
        if (context == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context, chat.getResourceProvider());
        builder.setTitle(tr("إرسال الملف الصوتي", "Send the audio file"));
        builder.setItems(new CharSequence[]{
                tr("كملف صوتي", "As a music file"),
                tr("كبصمة صوتية", "As a voice message"),
                tr("بصمة مع القص والسرعة", "Voice message with trim and speed")
        }, (dialog, which) -> {
            if (which == 0) {
                sendAsFile.run();
            } else if (which == 1) {
                convert(chat, file, 0, 0, 1f);
            } else {
                showOptions(chat, file);
            }
        });
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        chat.showDialog(builder.create());
    }

    /** Trim and speed, then send to this chat. */
    public static void showOptions(ChatActivity chat, File file) {
        Activity context = chat.getParentActivity();
        if (context == null) {
            return;
        }
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(22), 0, dp(22), 0);
        EditText start = field(context, tr("البداية بالثواني (اختياري)", "Start, seconds (optional)"));
        EditText end = field(context, tr("النهاية بالثواني (اختياري)", "End, seconds (optional)"));
        EditText speed = field(context, tr("السرعة من 0.5 إلى 2", "Speed, 0.5 to 2"));
        layout.addView(start);
        layout.addView(end);
        layout.addView(speed);
        AlertDialog.Builder builder = new AlertDialog.Builder(context, chat.getResourceProvider());
        builder.setTitle(tr("تحويل إلى بصمة", "Convert to voice message"));
        builder.setView(layout);
        builder.setPositiveButton(LocaleController.getString(R.string.Send), (dialog, which) -> convert(chat, file,
                (long) (number(start, 0) * 1000), (long) (number(end, 0) * 1000), Math.max(0.5f, Math.min(2f, number(speed, 1)))));
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        chat.showDialog(builder.create());
    }

    private static EditText field(Activity context, String hint) {
        EditText input = new EditText(context);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        return input;
    }

    private static float number(EditText input, float fallback) {
        try {
            return Float.parseFloat(input.getText().toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static void convert(ChatActivity chat, File source, long startMs, long endMs, float speed) {
        Activity context = chat.getParentActivity();
        if (context == null || MediaController.getInstance().isRecordingAudio()) {
            return;
        }
        final long dialogId = chat.getDialogId();
        final MessageObject replyTo = chat.getReplyMessage();
        final int account = chat.getCurrentAccount();
        AlertDialog progress = new AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER);
        progress.setCanCancel(false);
        progress.show();
        new Thread(() -> {
            File out = new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "voice_" + System.nanoTime() + ".ogg");
            long samples = encode(source, out, startMs, endMs, speed);
            byte[] waveform = samples > 0 ? MediaController.getWaveform(out.getAbsolutePath()) : null;
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Exception e) {
                    FileLog.e(e);
                }
                if (samples <= 0) {
                    BulletinFactory.of(chat).createErrorBulletin(tr("تعذر التحويل", "Conversion failed")).show();
                } else {
                    send(account, dialogId, replyTo, out, (int) Math.max(1, samples / RATE), waveform);
                }
            });
        }).start();
    }

    /** Returns the number of samples written, 0 on failure. */
    private static long encode(File source, File out, long startMs, long endMs, float speed) {
        MediaController controller = MediaController.getInstance();
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        boolean recording = false;
        long written = 0;
        try {
            extractor.setDataSource(source.getAbsolutePath());
            int track = -1;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    break;
                }
            }
            if (track < 0) {
                return 0;
            }
            extractor.selectTrack(track);
            if (startMs > 0) {
                extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            }
            MediaFormat format = extractor.getTrackFormat(track);
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            if (controller.startOpusFile(out.getAbsolutePath(), RATE) == 0) {
                return 0;
            }
            recording = true;

            int inRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            ByteBuffer frame = ByteBuffer.allocateDirect(FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN);
            double position = 0;
            float previous = 0;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            long startUs = startMs * 1000;
            long endUs = endMs > startMs ? endMs * 1000 : Long.MAX_VALUE;
            while (!outputDone) {
                if (!inputDone) {
                    int index = codec.dequeueInputBuffer(10000);
                    if (index >= 0) {
                        int size = extractor.readSampleData(codec.getInputBuffer(index), 0);
                        if (size < 0 || extractor.getSampleTime() > endUs) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 10000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    inRate = codec.getOutputFormat().getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = codec.getOutputFormat().getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (index >= 0) {
                    if (info.size > 0 && info.presentationTimeUs >= startUs && info.presentationTimeUs <= endUs) {
                        ByteBuffer pcm = codec.getOutputBuffer(index);
                        pcm.order(ByteOrder.LITTLE_ENDIAN);
                        pcm.position(info.offset);
                        pcm.limit(info.offset + info.size);
                        ShortBuffer shorts = pcm.asShortBuffer();
                        int frames = shorts.remaining() / Math.max(1, channels);
                        double step = (double) inRate * speed / RATE;
                        while (position < frames) {
                            int i = (int) position;
                            float current = mix(shorts, i, channels);
                            float before = i == 0 ? previous : mix(shorts, i - 1, channels);
                            float sample = before + (current - before) * (float) (position - i);
                            frame.putShort((short) Math.max(-32768, Math.min(32767, (int) sample)));
                            if (!frame.hasRemaining()) {
                                frame.flip();
                                if (controller.writeOpusFrame(frame, FRAME_BYTES) != 0) {
                                    written += FRAME_BYTES / 2;
                                }
                                frame.clear();
                            }
                            position += step;
                        }
                        position -= frames;
                        if (frames > 0) {
                            previous = mix(shorts, frames - 1, channels);
                        }
                    }
                    codec.releaseOutputBuffer(index, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
            if (frame.position() > 0) {
                int length = frame.position();
                frame.flip();
                if (controller.writeOpusFrame(frame, length) != 0) {
                    written += length / 2;
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
            return 0;
        } finally {
            if (recording) {
                controller.stopOpusFile();
            }
            if (codec != null) {
                codec.release();
            }
            extractor.release();
        }
        return out.exists() && out.length() > 0 ? written : 0;
    }

    private static float mix(ShortBuffer shorts, int frame, int channels) {
        float sum = 0;
        for (int c = 0; c < channels; c++) {
            sum += shorts.get(frame * channels + c);
        }
        return sum / Math.max(1, channels);
    }

    private static void send(int account, long dialogId, MessageObject replyTo, File file, int duration, byte[] waveform) {
        TLRPC.TL_document document = new TLRPC.TL_document();
        document.file_reference = new byte[0];
        document.dc_id = Integer.MIN_VALUE;
        document.id = SharedConfig.getLastLocalId();
        document.user_id = UserConfig.getInstance(account).getClientUserId();
        document.mime_type = "audio/ogg";
        document.date = ConnectionsManager.getInstance(account).getCurrentTime();
        document.size = file.length();
        SharedConfig.saveConfig();
        TLRPC.TL_documentAttributeAudio attribute = new TLRPC.TL_documentAttributeAudio();
        attribute.voice = true;
        attribute.duration = duration;
        attribute.waveform = waveform;
        if (waveform != null) {
            attribute.flags |= 4;
        }
        document.attributes.add(attribute);
        SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(
                document, null, file.getAbsolutePath(), dialogId, replyTo, null, null, null, null, null,
                true, 0, 0, 0, null, null, false));
    }
}
