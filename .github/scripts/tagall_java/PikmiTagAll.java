package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

/** Тегалка: включается отдельно в каждом чате. Все методы вызываются из UI-потока. */
public class PikmiTagAll {

    private static final int PAGE = 200;
    private static final int MAX_MEMBERS = 10000;
    private static final int MAX_FLOOD_SECONDS = 30;
    private static final int FLOOD_RETRIES = 5;

    public static class Job {
        public int sent;
        public int total;
        private int account;
        private long userId;
        private long dialogId;
        private int threadId;
        private int replyId;
        private int floods;
        private int index;
        private boolean cancelled;
        private JSONArray messages;
        private final ArrayList<TLRPC.User> members = new ArrayList<>();
        private final HashSet<Long> seen = new HashSet<>();
    }

    private static final HashMap<String, Job> jobs = new HashMap<>();

    // ---------------------------------------------------------------- настройки чата

    public static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("pikmi_tagall", Context.MODE_PRIVATE);
    }

    public static String key(int account, long dialogId) {
        return UserConfig.getInstance(account).getClientUserId() + "_" + dialogId;
    }

    public static boolean isEnabled(int account, long dialogId) {
        return prefs().getBoolean("on_" + key(account, dialogId), false);
    }

    public static void setEnabled(int account, long dialogId, boolean value) {
        prefs().edit().putBoolean("on_" + key(account, dialogId), value).apply();
        if (!value) {
            stop(account, dialogId);
        }
    }

    public static Job job(int account, long dialogId) {
        return jobs.get(key(account, dialogId));
    }

    public static boolean stop(int account, long dialogId) {
        Job job = jobs.remove(key(account, dialogId));
        if (job == null) {
            return false;
        }
        job.cancelled = true;
        return true;
    }

    // ---------------------------------------------------------------- команды в поле ввода

    /** «.tag …» и «.tagstop» в чатах, где тегалка включена. true — это команда, отправлять её не нужно. */
    public static boolean handleCommand(int account, long dialogId, MessageObject thread, MessageObject reply, CharSequence text) {
        if (text == null || !isEnabled(account, dialogId)) {
            return false;
        }
        String s = text.toString().trim();
        String[] parts = s.split("\\s", 2);
        String command = parts[0].toLowerCase();
        if (command.equals(".tagstop")) {
            toast(stop(account, dialogId) ? "Теги остановлены" : "Сейчас нечего останавливать");
            return true;
        }
        if (!command.equals(".tag")) {
            return false;
        }
        int threadId = thread == null ? 0 : thread.getId();
        int replyId = reply == null || reply.getId() == threadId ? 0 : reply.getId();
        start(account, dialogId, threadId, replyId, parts.length > 1 ? parts[1] : "");
        return true;
    }

    // ---------------------------------------------------------------- запуск

    /** body — то, что после «.tag»; чего там нет, берётся из настроек чата. */
    public static void start(int account, long dialogId, int threadId, int replyId, String body) {
        if (!PikmiTagNative.load()) {
            toast("Тегалка недоступна: не загрузилась библиотека");
            return;
        }
        String key = key(account, dialogId);
        if (jobs.containsKey(key)) {
            toast("В этом чате уже идут теги. Остановить: .tagstop");
            return;
        }
        final Job job = new Job();
        job.account = account;
        job.userId = UserConfig.getInstance(account).getClientUserId();
        job.dialogId = dialogId;
        job.threadId = threadId;
        job.replyId = replyId;
        final JSONObject request = new JSONObject();
        try {
            JSONObject parsed = new JSONObject(PikmiTagNative.parse(body));
            if (parsed.has("error")) {
                toast(parsed.getString("error"));
                return;
            }
            JSONObject args = parsed.getJSONObject("args");
            SharedPreferences p = prefs();
            int per = args.getInt("per");
            long min = args.getLong("min_ms");
            long max = args.getLong("max_ms");
            String header = args.getString("header");
            request.put("per", per > 0 ? per : p.getInt("per_" + key, 0));
            request.put("min_ms", min > 0 ? min : p.getLong("min_" + key, 0));
            request.put("max_ms", max > 0 ? max : p.getLong("max_" + key, 0));
            request.put("header", header.length() > 0 ? header : p.getString("text_" + key, ""));
        } catch (Exception e) {
            FileLog.e(e);
            toast("Не удалось разобрать команду");
            return;
        }
        jobs.put(key, job);
        toast("Теги: собираю участников…");
        if (ChatObject.isChannel(MessagesController.getInstance(account).getChat(-dialogId))) {
            loadSupergroup(job, request, 0);
        } else {
            loadGroup(job, request);
        }
    }

    private static boolean alive(Job job) {
        return !job.cancelled && UserConfig.getInstance(job.account).getClientUserId() == job.userId;
    }

    private static void finish(Job job, String reason) {
        String key = job.userId + "_" + job.dialogId;
        if (jobs.get(key) == job) {
            jobs.remove(key);
        }
        toast("Теги: тегнуто " + job.sent + " из " + job.total + (reason == null ? "" : "\n" + reason));
    }

    private static void addMember(Job job, TLRPC.User user) {
        if (user == null || user.bot || user.self || user.id == job.userId || UserObject.isDeleted(user) || !job.seen.add(user.id)) {
            return;
        }
        job.members.add(user);
    }

    private static void loadGroup(Job job, JSONObject request) {
        TLRPC.TL_messages_getFullChat req = new TLRPC.TL_messages_getFullChat();
        req.chat_id = -job.dialogId;
        ConnectionsManager.getInstance(job.account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!alive(job)) {
                return;
            }
            if (!(response instanceof TLRPC.TL_messages_chatFull)) {
                finish(job, "Не получил список участников: " + (error == null ? "" : error.text));
                return;
            }
            TLRPC.TL_messages_chatFull full = (TLRPC.TL_messages_chatFull) response;
            MessagesController.getInstance(job.account).putUsers(full.users, false);
            if (full.full_chat.participants != null) {
                for (TLRPC.ChatParticipant participant : full.full_chat.participants.participants) {
                    addMember(job, MessagesController.getInstance(job.account).getUser(participant.user_id));
                }
            }
            prepare(job, request);
        }));
    }

    private static void loadSupergroup(Job job, JSONObject request, int offset) {
        TLRPC.TL_channels_getParticipants req = new TLRPC.TL_channels_getParticipants();
        req.channel = MessagesController.getInstance(job.account).getInputChannel(-job.dialogId);
        req.filter = new TLRPC.TL_channelParticipantsRecent();
        req.offset = offset;
        req.limit = PAGE;
        ConnectionsManager.getInstance(job.account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!alive(job)) {
                return;
            }
            if (!(response instanceof TLRPC.TL_channels_channelParticipants)) {
                finish(job, "Не получил список участников: " + (error == null ? "" : error.text));
                return;
            }
            TLRPC.TL_channels_channelParticipants result = (TLRPC.TL_channels_channelParticipants) response;
            MessagesController.getInstance(job.account).putUsers(result.users, false);
            for (TLRPC.ChannelParticipant participant : result.participants) {
                long id = MessageObject.getPeerId(participant.peer);
                if (id > 0) {
                    addMember(job, MessagesController.getInstance(job.account).getUser(id));
                }
            }
            int next = offset + result.participants.size();
            if (!result.participants.isEmpty() && next < result.count && next < MAX_MEMBERS) {
                loadSupergroup(job, request, next);
            } else {
                prepare(job, request);
            }
        }));
    }

    private static void prepare(Job job, JSONObject request) {
        if (job.members.isEmpty()) {
            finish(job, "Некого тегать (нет доступных участников)");
            return;
        }
        try {
            JSONArray members = new JSONArray();
            for (TLRPC.User user : job.members) {
                String username = UserObject.getPublicUsername(user);
                String name = ((user.first_name == null ? "" : user.first_name) + " " + (user.last_name == null ? "" : user.last_name)).trim();
                members.put(new JSONObject().put("username", username == null ? "" : username).put("name", name));
            }
            request.put("members", members);
            JSONObject plan = new JSONObject(PikmiTagNative.plan(request.toString()));
            job.messages = plan.getJSONArray("messages");
            job.total = job.members.size();
        } catch (Exception e) {
            FileLog.e(e);
            finish(job, "Не удалось подготовить сообщения");
            return;
        }
        send(job);
    }

    private static void send(Job job) {
        if (!alive(job)) {
            return;
        }
        if (job.index >= job.messages.length()) {
            finish(job, null);
            return;
        }
        final TLRPC.TL_messages_sendMessage req = new TLRPC.TL_messages_sendMessage();
        final int people;
        final long delay;
        try {
            MessagesController controller = MessagesController.getInstance(job.account);
            JSONObject message = job.messages.getJSONObject(job.index);
            people = message.getInt("people");
            delay = message.getLong("delay_ms");
            req.peer = controller.getInputPeer(job.dialogId);
            req.message = message.getString("text");
            req.random_id = SendMessagesHelper.getInstance(job.account).getNextRandomId();
            JSONArray mentions = message.getJSONArray("mentions");
            for (int i = 0; i < mentions.length(); i++) {
                JSONObject mention = mentions.getJSONObject(i);
                TLRPC.TL_inputMessageEntityMentionName entity = new TLRPC.TL_inputMessageEntityMentionName();
                entity.offset = mention.getInt("offset");
                entity.length = mention.getInt("length");
                entity.user_id = controller.getInputUser(job.members.get(mention.getInt("member")));
                req.entities.add(entity);
            }
            if (!req.entities.isEmpty()) {
                req.flags |= 8;
            }
            if (job.replyId != 0 || job.threadId > 1) {
                TLRPC.TL_inputReplyToMessage reply = new TLRPC.TL_inputReplyToMessage();
                reply.reply_to_msg_id = job.replyId != 0 ? job.replyId : job.threadId;
                if (job.threadId > 1) {
                    reply.top_msg_id = job.threadId;
                    reply.flags |= 1;
                }
                req.reply_to = reply;
                req.flags |= 1;
            }
        } catch (Exception e) {
            FileLog.e(e);
            finish(job, "Не удалось отправить сообщение");
            return;
        }
        ConnectionsManager connections = ConnectionsManager.getInstance(job.account);
        connections.resumeNetworkMaybe();
        connections.sendRequest(req, (response, error) -> {
            if (response instanceof TLRPC.TL_updateShortSentMessage) {
                MessagesController.getInstance(job.account).getDifference();
            } else if (response instanceof TLRPC.Updates) {
                MessagesController.getInstance(job.account).processUpdates((TLRPC.Updates) response, false);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (error != null) {
                    int wait = floodSeconds(error.text);
                    if (wait >= 0 && wait <= MAX_FLOOD_SECONDS && job.floods < FLOOD_RETRIES) {
                        job.floods++;
                        AndroidUtilities.runOnUIThread(() -> send(job), (wait + 1) * 1000L);
                    } else if (alive(job)) {
                        finish(job, "Остановлено из-за ошибки Telegram: " + error.text);
                    }
                    return;
                }
                job.sent += people;
                job.index++;
                if (job.index >= job.messages.length()) {
                    send(job);
                } else {
                    AndroidUtilities.runOnUIThread(() -> send(job), delay);
                }
            });
        }, ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static int floodSeconds(String error) {
        if (error != null && (error.startsWith("FLOOD_WAIT_") || error.startsWith("SLOWMODE_WAIT_"))) {
            return Utilities.parseInt(error);
        }
        return -1;
    }

    private static void toast(String text) {
        Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_LONG).show();
    }
}
