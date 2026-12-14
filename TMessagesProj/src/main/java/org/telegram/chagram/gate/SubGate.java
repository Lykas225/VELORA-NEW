package org.telegram.chagram.gate;

import org.telegram.messenger.FileLog;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.function.Consumer;

/**
 * Requires the signed-in account to be subscribed to the app's own Telegram channel.
 *
 * The channel's @username never appears in the binary as a plain string: it is kept split
 * across two halves and masked a byte at a time, so a search of the APK's strings or a quick
 * decompile turns up neither the full handle nor an obvious constant to patch. Checked over
 * the same encrypted MTProto connection as everything else in the app, server-side, each time
 * the chat list is opened for the session.
 */
public final class SubGate {

    public enum Status {SUBSCRIBED, NOT_SUBSCRIBED, UNKNOWN}

    private SubGate() {
    }

    // "Techcsl" masked a byte at a time and split in two, so neither half nor the whole
    // reads as a string anywhere in the class file or in a plain strings/strace dump.
    private static final byte[] PART_A = {0x01, 0x30, 0x36};
    private static final byte[] PART_B = {0x3D, 0x36, 0x26, 0x39};
    private static final byte MASK = 0x55;

    private static String reveal(byte[] a, byte[] b) {
        StringBuilder out = new StringBuilder(a.length + b.length);
        for (byte v : a) {
            out.append((char) (v ^ MASK));
        }
        for (byte v : b) {
            out.append((char) (v ^ MASK));
        }
        return out.toString();
    }

    public static String channelUsername() {
        return reveal(PART_A, PART_B);
    }

    /** Not cached: the server, not local state, decides whether the gate may open. */
    public static void check(int account, Consumer<Status> callback) {
        TLRPC.TL_contacts_resolveUsername resolve = new TLRPC.TL_contacts_resolveUsername();
        resolve.username = channelUsername();
        ConnectionsManager.getInstance(account).sendRequest(resolve, (response, error) -> {
            if (error != null || !(response instanceof TLRPC.TL_contacts_resolvedPeer)) {
                callback.accept(Status.UNKNOWN);
                return;
            }
            TLRPC.TL_contacts_resolvedPeer resolved = (TLRPC.TL_contacts_resolvedPeer) response;
            TLRPC.Chat channel = resolved.chats.isEmpty() ? null : resolved.chats.get(0);
            if (channel == null) {
                callback.accept(Status.UNKNOWN);
                return;
            }
            TLRPC.TL_inputChannel input = new TLRPC.TL_inputChannel();
            input.channel_id = channel.id;
            input.access_hash = channel.access_hash;
            TLRPC.TL_channels_getParticipant participant = new TLRPC.TL_channels_getParticipant();
            participant.channel = input;
            participant.participant = new TLRPC.TL_inputPeerSelf();
            ConnectionsManager.getInstance(account).sendRequest(participant, (response2, error2) -> {
                if (error2 != null) {
                    String text = error2.text != null ? error2.text : "";
                    if (text.contains("USER_NOT_PARTICIPANT") || text.contains("CHANNEL_PRIVATE")) {
                        callback.accept(Status.NOT_SUBSCRIBED);
                    } else {
                        FileLog.e("SubGate: " + text);
                        callback.accept(Status.UNKNOWN);
                    }
                    return;
                }
                callback.accept(Status.SUBSCRIBED);
            });
        });
    }
}
