/*
 * This is the source code of Telegram for Android.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 */

package org.telegram.messenger;

import android.os.SystemClock;

import java.util.HashMap;

/**
 * Speaks the real progress of uploads and downloads for people who use a screen reader
 * (TalkBack or any other service with touch exploration). Blind users otherwise have no
 * way to know how far a file has gone, because the progress is only drawn as a ring.
 *
 * Only files that a visible UI element is tracking are announced, files under
 * {@link #MIN_FILE_SIZE} are skipped, progress is spoken in {@link #STEP_PERCENT}% steps,
 * and announcements are spaced at least {@link #MIN_INTERVAL_MS} apart so speech is never flooded.
 * Numbers are formatted with the app's current locale, so they are read with the digits
 * of the user's language.
 */
public class AccessibilityProgressAnnouncer {

    private static final int STEP_PERCENT = 10;
    private static final long MIN_INTERVAL_MS = 1500;
    private static final long MIN_FILE_SIZE = 256 * 1024;

    private final HashMap<String, Integer> lastAnnouncedStep = new HashMap<>();
    private long lastAnnounceTime;

    public void onProgress(String fileName, long loadedSize, long totalSize, boolean upload) {
        if (fileName == null || totalSize < MIN_FILE_SIZE || loadedSize < 0) {
            return;
        }
        if (!AndroidUtilities.isAccessibilityScreenReaderEnabled()) {
            return;
        }
        int percent = (int) Math.min(100, Math.max(0, loadedSize * 100 / totalSize));
        int step = percent / STEP_PERCENT;
        Integer last = lastAnnouncedStep.get(fileName);
        if (last == null) {
            // first event for this file: remember where it starts, speak from the next step
            lastAnnouncedStep.put(fileName, step);
            if (step == 0) {
                return;
            }
        } else if (step <= last) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (percent < 100 && now - lastAnnounceTime < MIN_INTERVAL_MS) {
            return;
        }
        lastAnnouncedStep.put(fileName, step);
        lastAnnounceTime = now;
        if (percent >= 100) {
            lastAnnouncedStep.remove(fileName);
            AndroidUtilities.makeAccessibilityAnnouncement(LocaleController.getString(upload ? R.string.AccDescrUploadComplete : R.string.AccDescrDownloadComplete));
        } else {
            AndroidUtilities.makeAccessibilityAnnouncement(LocaleController.formatString(upload ? R.string.AccDescrUploadProgress : R.string.AccDescrDownloadProgress, step * STEP_PERCENT));
        }
    }

    public void onFinished(String fileName, boolean upload, boolean success) {
        if (fileName == null) {
            return;
        }
        Integer last = lastAnnouncedStep.remove(fileName);
        if (last == null || !AndroidUtilities.isAccessibilityScreenReaderEnabled()) {
            return;
        }
        lastAnnounceTime = SystemClock.elapsedRealtime();
        if (success) {
            AndroidUtilities.makeAccessibilityAnnouncement(LocaleController.getString(upload ? R.string.AccDescrUploadComplete : R.string.AccDescrDownloadComplete));
        }
    }
}
