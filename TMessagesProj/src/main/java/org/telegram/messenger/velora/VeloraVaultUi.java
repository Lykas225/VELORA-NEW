package org.telegram.messenger.velora;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.text.DateFormat;
import java.util.Date;
import java.io.File;
import java.util.List;

/** Initial native UI for VELORA's encrypted, on-device notes and edit history. */
public final class VeloraVaultUi {
    private VeloraVaultUi() { }

    private static Activity activity(BaseFragment fragment) {
        return fragment == null ? null : fragment.getParentActivity();
    }

    public static void showMessageNote(BaseFragment fragment, MessageObject message, Runnable onSaved) {
        if (message == null || message.messageOwner == null || message.isEphemeral()) return;
        showBoundNoteEditor(fragment, message.getDialogId(), message.getId(), onSaved);
    }

    public static void showChatNote(BaseFragment fragment, long dialogId, Runnable onSaved) {
        if (dialogId != 0) showBoundNoteEditor(fragment, dialogId, 0, onSaved);
    }

    private static void showBoundNoteEditor(BaseFragment fragment, long dialogId, int messageId, Runnable onSaved) {
        Activity activity = activity(fragment);
        if (activity == null || dialogId == 0) return;
        VeloraVaultStorage storage = VeloraVaultStorage.getInstance(fragment.getCurrentAccount());
        VeloraVaultStorage.DossierNote existing = storage.getDossierNoteRecord(dialogId, messageId);
        EditText input = createEditor(activity, existing == null ? "" : existing.text);
        String title = messageId == 0 ? "Заметка к чату" : (existing == null ? "Заметка к сообщению" : "Изменить заметку");
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(input)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    storage.setDossierNote(dialogId, messageId, input.getText().toString());
                    if (onSaved != null) onSaved.run();
                })
                .setNegativeButton("Отмена", null);
        if (existing != null) {
            builder.setNeutralButton("Удалить", (dialog, which) -> {
                storage.deleteNoteById(existing.id);
                if (onSaved != null) onSaved.run();
            });
        }
        fragment.showDialog(builder.create());
    }

    public static void showNotesList(BaseFragment fragment) {
        showNotesList(fragment, "", VeloraVaultStorage.FILTER_ALL);
    }

    private static void showNotesList(BaseFragment fragment, String query) {
        showNotesList(fragment, query, VeloraVaultStorage.FILTER_ALL);
    }

    private static void showNotesList(BaseFragment fragment, String query, int filter) {
        Activity activity = activity(fragment);
        if (activity == null) return;
        VeloraVaultStorage storage = VeloraVaultStorage.getInstance(fragment.getCurrentAccount());
        List<VeloraVaultStorage.DossierNote> notes = storage.searchNotes(query, filter);
        String[] labels = new String[notes.size()];
        for (int i = 0; i < notes.size(); i++) {
            VeloraVaultStorage.DossierNote note = notes.get(i);
            String body = !TextUtils.isEmpty(note.text) ? note.text : "[Вложение: " + note.mediaKind + "]";
            if (body.length() > 72) body = body.substring(0, 69) + "…";
            String prefix = note.pinned ? "★ " : "";
            if (note.isMessageNote()) prefix += "Сообщение · ";
            else if (note.isChatNote()) prefix += "Чат · ";
            labels[i] = prefix + body;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(TextUtils.isEmpty(query) ? "Локальные заметки" : "Поиск заметок")
                .setItems(labels, (dialog, which) -> showNoteActions(fragment, notes.get(which)))
                .setPositiveButton("Новая заметка", (dialog, which) -> showStandaloneEditor(fragment, null))
                .setNeutralButton("Фильтр и поиск", (dialog, which) -> showNoteFilterDialog(fragment, query))
                .setNegativeButton("Закрыть", null);
        if (notes.isEmpty()) builder.setMessage(TextUtils.isEmpty(query) ? "Пока нет сохранённых заметок." : "Ничего не найдено.");
        fragment.showDialog(builder.create());
    }


    private static void showNoteFilterDialog(BaseFragment fragment, String query) {
        Activity activity = activity(fragment);
        if (activity == null) return;
        String[] labels = {
                "Поиск", "Все заметки", "К заметкам сообщений", "Отдельные записи",
                "Со спойлером", "Медиа", "Файлы", "Голосовые"
        };
        int[] filters = {
                VeloraVaultStorage.FILTER_ALL,
                VeloraVaultStorage.FILTER_MESSAGES,
                VeloraVaultStorage.FILTER_STANDALONE,
                VeloraVaultStorage.FILTER_SPOILER,
                VeloraVaultStorage.FILTER_MEDIA,
                VeloraVaultStorage.FILTER_FILES,
                VeloraVaultStorage.FILTER_VOICE
        };
        new AlertDialog.Builder(activity)
                .setTitle("Фильтр заметок")
                .setItems(labels, (dialog, which) -> {
                    if (which == 0) {
                        showSearchDialog(fragment);
                    } else {
                        showNotesList(fragment, query, filters[which - 1]);
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private static void showSearchDialog(BaseFragment fragment) {
        Activity activity = activity(fragment);
        if (activity == null) return;
        EditText input = createEditor(activity, "");
        input.setSingleLine(true);
        input.setHint("Текст заметки");
        new AlertDialog.Builder(activity)
                .setTitle("Поиск заметок")
                .setView(input)
                .setPositiveButton("Найти", (dialog, which) -> showNotesList(fragment, input.getText().toString()))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private static void showNoteActions(BaseFragment fragment, VeloraVaultStorage.DossierNote note) {
        Activity activity = activity(fragment);
        if (activity == null || note == null) return;
        String title = note.isStandaloneNote() ? "Заметка" : (note.isChatNote() ? "Заметка к чату" : "Заметка к сообщению");
        String message = !TextUtils.isEmpty(note.text) ? note.text : "Вложение: " + note.mediaKind;
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Изменить", (dialog, which) -> showStandaloneEditor(fragment, note))
                .setNeutralButton(note.pinned ? "Открепить" : "Закрепить", (dialog, which) -> {
                    VeloraVaultStorage.getInstance(fragment.getCurrentAccount()).toggleNotePinned(note.id);
                    showNotesList(fragment);
                })
                .setNegativeButton("Удалить", (dialog, which) -> new AlertDialog.Builder(activity)
                        .setTitle("Удалить заметку?")
                        .setMessage("Заметка будет удалена только с этого устройства.")
                        .setPositiveButton("Удалить", (d, w) -> {
                            VeloraVaultStorage.getInstance(fragment.getCurrentAccount()).deleteNoteById(note.id);
                            showNotesList(fragment);
                        })
                        .setNegativeButton("Отмена", null).show())
                .show();
    }

    private static void showStandaloneEditor(BaseFragment fragment, VeloraVaultStorage.DossierNote existing) {
        Activity activity = activity(fragment);
        if (activity == null) return;
        EditText input = createEditor(activity, existing == null ? "" : existing.text);
        new AlertDialog.Builder(activity)
                .setTitle(existing == null ? "Новая заметка" : "Изменить заметку")
                .setView(input)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String text = input.getText().toString();
                    VeloraVaultStorage storage = VeloraVaultStorage.getInstance(fragment.getCurrentAccount());
                    if (existing == null) storage.createStandaloneNote(text, false);
                    else storage.updateNoteById(existing.id, text, existing.spoiler);
                    showNotesList(fragment);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }


    /** Saves a text, caption, or already-cached media message into the encrypted notes vault. */
    public static void saveMessageAsNote(BaseFragment fragment, MessageObject message) {
        Activity activity = activity(fragment);
        if (activity == null || message == null || message.messageOwner == null || message.isEphemeral()) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final VeloraVaultStorage storage = VeloraVaultStorage.getInstance(account);
        final TLRPC.Message owner = message.messageOwner;
        final TLRPC.MessageMedia media = owner.media;
        final String text = owner.message != null ? owner.message
                : (message.messageText != null ? message.messageText.toString() : "");
        final String entities = VeloraVaultStorage.encodeEntities(owner.entities);
        String mediaKind = VeloraVaultStorage.MEDIA_NONE;
        String mimeType = "";
        int mediaSize = 0;
        TLRPC.Document document = null;
        if (media instanceof TLRPC.TL_messageMediaPhoto) {
            mediaKind = VeloraVaultStorage.MEDIA_PHOTO;
        } else if (media instanceof TLRPC.TL_messageMediaDocument) {
            document = media.document;
            if (document != null) {
                mimeType = document.mime_type != null ? document.mime_type : "";
                mediaSize = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, document.size));
                if (MessageObject.isRoundVideoDocument(document)) {
                    mediaKind = VeloraVaultStorage.MEDIA_ROUND;
                } else if (MessageObject.isVoiceDocument(document)) {
                    mediaKind = VeloraVaultStorage.MEDIA_VOICE;
                } else if (MessageObject.isStickerDocument(document)) {
                    mediaKind = VeloraVaultStorage.MEDIA_STICKER;
                } else if (MessageObject.isGifDocument(document, owner.grouped_id != 0)) {
                    mediaKind = VeloraVaultStorage.MEDIA_GIF;
                } else if (MessageObject.isVideoDocument(document)) {
                    mediaKind = VeloraVaultStorage.MEDIA_VIDEO;
                } else if (MessageObject.isMusicDocument(document)) {
                    mediaKind = VeloraVaultStorage.MEDIA_AUDIO;
                } else {
                    mediaKind = VeloraVaultStorage.MEDIA_DOCUMENT;
                }
            }
        } else if (media instanceof TLRPC.TL_messageMediaGeo || media instanceof TLRPC.TL_messageMediaVenue) {
            mediaKind = VeloraVaultStorage.MEDIA_GEO;
        } else if (media instanceof TLRPC.TL_messageMediaContact) {
            mediaKind = VeloraVaultStorage.MEDIA_CONTACT;
        } else if (media instanceof TLRPC.TL_messageMediaPoll) {
            mediaKind = VeloraVaultStorage.MEDIA_POLL;
        }

        if (TextUtils.isEmpty(text) && media == null) {
            Toast.makeText(activity, "В сообщении нет текста или вложения для сохранения.", Toast.LENGTH_SHORT).show();
            return;
        }
        final String resolvedKind = mediaKind;
        final String resolvedMime = mimeType;
        final int resolvedSize = mediaSize;
        final String serializedMedia = VeloraVaultStorage.encodeMedia(media);
        final long groupedId = owner.grouped_id;
        final Activity hostActivity = activity;
        Utilities.globalQueue.postRunnable(() -> {
            String localMediaPath = "";
            if (!TextUtils.isEmpty(resolvedKind) && media != null) {
                String sourcePath = owner.attachPath != null ? owner.attachPath : "";
                File source = !TextUtils.isEmpty(sourcePath) ? new File(sourcePath) : null;
                if (source == null || !source.isFile()) {
                    File cached = FileLoader.getInstance(account).getPathToMessage(owner);
                    if (cached != null && cached.isFile()) {
                        source = cached;
                    }
                }
                if (source != null && source.isFile()) {
                    localMediaPath = storage.copyFileToNotesMedia(source.getAbsolutePath(), null, "velora_note", null);
                }
            }
            VeloraVaultStorage.DossierNote saved = storage.createRichStandaloneNote(
                    text, entities, false, resolvedKind, localMediaPath, "", serializedMedia,
                    "", resolvedMime, 0, resolvedSize, 0, 0, groupedId
            );
            if (saved != null) {
                AndroidUtilities.runOnUIThread(() ->
                        Toast.makeText(hostActivity, "Сохранено в локальные заметки.", Toast.LENGTH_SHORT).show());
            }
        });
    }

    public static void showEditHistory(BaseFragment fragment, MessageObject message) {
        Activity activity = activity(fragment);
        if (activity == null || message == null) return;
        List<VeloraVaultStorage.EditRevision> revisions = VeloraVaultStorage.getInstance(fragment.getCurrentAccount())
                .getEditHistory(message.getDialogId(), message.getId());
        if (revisions.isEmpty()) {
            new AlertDialog.Builder(activity).setTitle("История изменений")
                    .setMessage("Для этого сообщения пока нет сохранённых версий.")
                    .setPositiveButton("ОК", null).show();
            return;
        }
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        String[] labels = new String[revisions.size()];
        for (int i = 0; i < revisions.size(); i++) {
            VeloraVaultStorage.EditRevision revision = revisions.get(i);
            String preview = revision.text.replace('\n', ' ');
            if (preview.length() > 76) preview = preview.substring(0, 73) + "…";
            labels[i] = (revision.isOriginal ? "Исходный текст" : "Версия") + " · "
                    + format.format(new Date(revision.timestamp * 1000L)) + "\n" + preview;
        }
        new AlertDialog.Builder(activity)
                .setTitle("История изменений (" + revisions.size() + ")")
                .setItems(labels, (dialog, which) -> showRevision(activity, revisions.get(which)))
                .setNegativeButton("Закрыть", null).show();
    }

    private static void showRevision(Activity activity, VeloraVaultStorage.EditRevision revision) {
        new AlertDialog.Builder(activity)
                .setTitle(revision.isOriginal ? "Исходный текст" : "Предыдущая версия")
                .setMessage(revision.text)
                .setPositiveButton("Копировать", (dialog, which) -> {
                    ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (manager != null) manager.setPrimaryClip(ClipData.newPlainText("VELORA message revision", revision.text));
                })
                .setNegativeButton("Закрыть", null).show();
    }

    public static void showStorageSettings(BaseFragment fragment) {
        Activity activity = activity(fragment);
        if (activity == null) return;
        VeloraVaultStorage storage = VeloraVaultStorage.getInstance(fragment.getCurrentAccount());
        boolean enabled = VeloraVaultStorage.isEditHistoryEnabled();
        new AlertDialog.Builder(activity)
                .setTitle("Локальное хранилище")
                .setMessage("Сохранение истории правок: " + (enabled ? "включено" : "выключено")
                        + "\nЗаметок: " + storage.getNotesCount()
                        + "\nСообщений с историей: " + storage.getEditHistoryMessagesCount())
                .setPositiveButton(enabled ? "Выключить историю" : "Включить историю",
                        (dialog, which) -> VeloraVaultStorage.setEditHistoryEnabled(!enabled))
                .setNeutralButton("Очистить историю", (dialog, which) -> new AlertDialog.Builder(activity)
                        .setTitle("Очистить историю правок?")
                        .setMessage("Заметки останутся без изменений.")
                        .setPositiveButton("Очистить", (d, w) -> storage.clearEditHistory())
                        .setNegativeButton("Отмена", null).show())
                .setNegativeButton("Закрыть", null).show();
    }

    private static EditText createEditor(Activity activity, String text) {
        EditText input = new EditText(activity);
        input.setText(text == null ? "" : text);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setPadding(24, 16, 24, 16);
        input.setHint("Текст заметки");
        return input;
    }
}
