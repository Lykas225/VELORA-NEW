package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.RequestDelegateTimestamp;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_stories;

/**
 * Ghost mode, after the one in wwgtr/android: what tells others that you read, type or are online
 * is not sent. Reports that make self-destructing and view-once media disappear are left alone.
 */
public class GhostMode {

    public static final String READ = "read";
    public static final String TYPING = "typing";
    public static final String ONLINE = "online";
    public static final String STORIES = "stories";

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("chagram_ghost", Context.MODE_PRIVATE);
    }

    public static boolean isOn(String key) {
        return prefs().getBoolean(key, false);
    }

    public static void toggle(String key) {
        prefs().edit().putBoolean(key, !isOn(key)).apply();
    }

    /** True if the request must not be sent; its callbacks are then completed with an error. */
    public static boolean intercept(TLObject request, RequestDelegate onComplete, RequestDelegateTimestamp onCompleteTimestamp) {
        if (request instanceof TL_account.updateStatus) {
            if (isOn(ONLINE)) {
                ((TL_account.updateStatus) request).offline = true;
            }
            return false;
        }
        boolean suppress =
                isOn(READ) && (request instanceof TLRPC.TL_messages_readHistory
                        || request instanceof TLRPC.TL_channels_readHistory
                        || request instanceof TLRPC.TL_messages_readDiscussion
                        || request instanceof TLRPC.TL_messages_readSavedHistory)
                || isOn(TYPING) && (request instanceof TLRPC.TL_messages_setTyping
                        || request instanceof TLRPC.TL_messages_setEncryptedTyping)
                || isOn(STORIES) && (request instanceof TL_stories.TL_stories_readStories
                        || request instanceof TL_stories.TL_stories_incrementStoryViews);
        if (!suppress) {
            return false;
        }
        // an error, not an empty answer: callers read the result only when there is none
        TLRPC.TL_error error = new TLRPC.TL_error();
        error.code = 400;
        error.text = "GHOST_MODE";
        Utilities.stageQueue.postRunnable(() -> {
            if (onComplete != null) {
                onComplete.run(null, error);
            } else if (onCompleteTimestamp != null) {
                onCompleteTimestamp.run(null, error, 0);
            }
        });
        return true;
    }
}
