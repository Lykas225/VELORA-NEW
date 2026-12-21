/*
 * This is the source code of Telegram for Android.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 */

package org.telegram.messenger;

import android.os.SystemClock;
import android.text.TextUtils;

import java.io.File;
import java.util.HashMap;

/**
 * Tells screen reader users when a long upload or download ends, wherever they are in the app.
 *
 * Progress on a single message is the job of the message itself while it has accessibility focus.
 * This class covers the other case: the user starts sending or saving a large file, moves on to
 * read another chat, and has no way to know when the transfer finished or failed, because the
 * only signal is a ring drawn on a message they are no longer looking at.
 *
 * Rules:
 * - Only runs while a screen reader is on.
 * - A transfer is announced only when it has been running for at least {@link #MIN_DURATION_MS},
 *   so quick transfers (thumbnails, stickers, short voice messages) never speak, whatever their size.
 * - The end of a transfer is spoken from the real success or failure event, never from a 100% progress
 *   sample, and only once per transfer. A download cancelled by the user is silent.
 * - Every announcement names the file ("report.pdf", or "Video", "Voice message" and so on),
 *   so two transfers running at the same time can be told apart.
 * - For very long transfers a short milestone (25%, 50%, 75%) is spoken at most every
 *   {@link #MIN_MILESTONE_INTERVAL_MS}. A milestone is only marked as spoken when it was spoken.
 * - Numbers are formatted with the app's locale, so they are read with the digits of the user's language.
 */
public class AccessibilityProgressAnnouncer {

    private static final long MIN_DURATION_MS = 4000;
    private static final long MILESTONE_AFTER_MS = 10000;
    private static final long MIN_MILESTONE_INTERVAL_MS = 5000;
    private static final int MILESTONE_STEP = 25;

    private static class Transfer {
        final boolean upload;
        final long startTime;
        String name;
        int spokenMilestone;
        long lastMilestoneTime;

        Transfer(boolean upload, long startTime) {
            this.upload = upload;
            this.startTime = startTime;
        }
    }

    private final HashMap<String, Transfer> transfers = new HashMap<>();
    private long lastMilestoneTime;

    /**
     * Called for every progress sample of a tracked transfer.
     */
    public void onProgress(String key, long loadedSize, long totalSize, boolean upload, MessageObject messageObject) {
        if (key == null || totalSize <= 0 || loadedSize < 0 || !AndroidUtilities.isAccessibilityScreenReaderEnabled()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        Transfer transfer = transfers.get(key);
        if (transfer == null) {
            transfer = new Transfer(upload, now);
            transfers.put(key, transfer);
        }
        if (transfer.name == null) {
            transfer.name = describe(key, upload, messageObject);
        }
        if (now - transfer.startTime < MILESTONE_AFTER_MS) {
            return;
        }
        int percent = (int) Math.min(100, Math.max(0, loadedSize * 100 / totalSize));
        int milestone = percent / MILESTONE_STEP * MILESTONE_STEP;
        if (milestone <= transfer.spokenMilestone || milestone <= 0 || milestone >= 100) {
            return;
        }
        if (now - lastMilestoneTime < MIN_MILESTONE_INTERVAL_MS || now - transfer.lastMilestoneTime < MIN_MILESTONE_INTERVAL_MS) {
            // not spoken now: the milestone stays open and is spoken by a later sample
            return;
        }
        transfer.spokenMilestone = milestone;
        transfer.lastMilestoneTime = now;
        lastMilestoneTime = now;
        AndroidUtilities.makeAccessibilityAnnouncement(LocaleController.formatString(
                upload ? R.string.AccDescrTransferUploadMilestone : R.string.AccDescrTransferDownloadMilestone,
                transfer.name, milestone));
    }

    /**
     * Called from the real end event of a transfer: fileLoaded / fileUploaded on success,
     * fileLoadFailed / fileUploadFailed otherwise.
     */
    public void onFinished(String key, boolean upload, boolean success, boolean canceled) {
        if (key == null) {
            return;
        }
        Transfer transfer = transfers.remove(key);
        if (transfer == null || canceled || !AndroidUtilities.isAccessibilityScreenReaderEnabled()) {
            return;
        }
        if (SystemClock.elapsedRealtime() - transfer.startTime < MIN_DURATION_MS) {
            return;
        }
        int res;
        if (upload) {
            res = success ? R.string.AccDescrTransferUploadDone : R.string.AccDescrTransferUploadFailed;
        } else {
            res = success ? R.string.AccDescrTransferDownloadDone : R.string.AccDescrTransferDownloadFailed;
        }
        AndroidUtilities.makeAccessibilityAnnouncement(LocaleController.formatString(res, transfer.name));
    }

    private static String describe(String key, boolean upload, MessageObject messageObject) {
        if (messageObject != null) {
            if (messageObject.isRoundVideo()) {
                return LocaleController.getString(R.string.AttachRound);
            } else if (messageObject.isVoice()) {
                return LocaleController.getString(R.string.AttachAudio);
            } else if (messageObject.isGif()) {
                return LocaleController.getString(R.string.AttachGif);
            } else if (messageObject.isPhoto()) {
                return LocaleController.getString(R.string.AttachPhoto);
            }
            String documentName = messageObject.getDocumentName();
            if (!TextUtils.isEmpty(documentName)) {
                return documentName;
            }
            if (messageObject.isVideo()) {
                return LocaleController.getString(R.string.AttachVideo);
            } else if (messageObject.isMusic()) {
                return LocaleController.getString(R.string.AttachMusic);
            }
        }
        if (upload) {
            String name = new File(key).getName();
            if (!TextUtils.isEmpty(name)) {
                return name;
            }
        }
        return LocaleController.getString(R.string.AttachDocument);
    }
}
