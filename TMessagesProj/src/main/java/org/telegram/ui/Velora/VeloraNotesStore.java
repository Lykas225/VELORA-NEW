package org.telegram.ui.Velora;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.FileLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.UUID;

/**
 * Device-local notes and revision snapshots.
 *
 * The data is stored in this app's private SharedPreferences file. It is not
 * sent to Telegram servers and does not alter Telegram messages.
 */
public final class VeloraNotesStore {
    private static final String PREFS = "velora_local_notes";
    private static final String DATA_KEY = "notes_v1";
    private static final int MAX_REVISIONS = 30;

    private VeloraNotesStore() {
    }

    public static final class Note {
        public final String id;
        public final String title;
        public final String body;
        public final long updatedAt;
        public final int revisionCount;

        Note(String id, String title, String body, long updatedAt, int revisionCount) {
            this.id = id;
            this.title = title;
            this.body = body;
            this.updatedAt = updatedAt;
            this.revisionCount = revisionCount;
        }
    }

    public static final class Revision {
        public final String title;
        public final String body;
        public final long savedAt;

        Revision(String title, String body, long savedAt) {
            this.title = title;
            this.body = body;
            this.savedAt = savedAt;
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONObject readRoot(Context context) {
        try {
            String raw = preferences(context).getString(DATA_KEY, "{}");
            return new JSONObject(raw == null ? "{}" : raw);
        } catch (Throwable error) {
            FileLog.e(error);
            return new JSONObject();
        }
    }

    private static JSONArray readNotes(JSONObject root) {
        JSONArray notes = root.optJSONArray("notes");
        return notes == null ? new JSONArray() : notes;
    }

    private static void writeRoot(Context context, JSONObject root) {
        preferences(context).edit().putString(DATA_KEY, root.toString()).apply();
    }

    private static JSONObject makeRevision(String title, String body, long savedAt) {
        JSONObject revision = new JSONObject();
        try {
            revision.put("title", title);
            revision.put("body", body);
            revision.put("savedAt", savedAt);
        } catch (Exception error) {
            FileLog.e(error);
        }
        return revision;
    }

    private static JSONArray prependRevision(JSONObject note, String title, String body, long savedAt) {
        JSONArray history = new JSONArray();
        history.put(makeRevision(title, body, savedAt));
        JSONArray previous = note.optJSONArray("history");
        if (previous != null) {
            for (int i = 0; i < previous.length() && history.length() < MAX_REVISIONS; i++) {
                JSONObject item = previous.optJSONObject(i);
                if (item != null) {
                    history.put(item);
                }
            }
        }
        return history;
    }

    public static synchronized ArrayList<Note> getNotes(Context context) {
        ArrayList<Note> result = new ArrayList<>();
        if (context == null) {
            return result;
        }
        JSONArray notes = readNotes(readRoot(context));
        for (int i = 0; i < notes.length(); i++) {
            JSONObject item = notes.optJSONObject(i);
            if (item == null) {
                continue;
            }
            JSONArray history = item.optJSONArray("history");
            result.add(new Note(
                    item.optString("id", ""),
                    item.optString("title", "Без названия"),
                    item.optString("body", ""),
                    item.optLong("updatedAt", 0),
                    history == null ? 0 : history.length()
            ));
        }
        Collections.sort(result, (left, right) -> Long.compare(right.updatedAt, left.updatedAt));
        return result;
    }

    /**
     * Saves a note. The previous content is snapshotted only when it actually changes.
     * Returns the note ID, or null if persistence fails.
     */
    public static synchronized String save(Context context, String noteId, String title, String body) {
        if (context == null) {
            return null;
        }
        String id = noteId == null || noteId.trim().isEmpty()
                ? UUID.randomUUID().toString()
                : noteId;
        String cleanTitle = title == null || title.trim().isEmpty() ? "Без названия" : title.trim();
        String cleanBody = body == null ? "" : body;

        try {
            JSONObject root = readRoot(context);
            JSONArray oldNotes = readNotes(root);
            JSONArray newNotes = new JSONArray();
            JSONObject existing = null;

            for (int i = 0; i < oldNotes.length(); i++) {
                JSONObject item = oldNotes.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                if (id.equals(item.optString("id", ""))) {
                    existing = item;
                } else {
                    newNotes.put(item);
                }
            }

            long now = System.currentTimeMillis();
            JSONArray history = new JSONArray();
            long updatedAt = now;
            if (existing != null) {
                String oldTitle = existing.optString("title", "Без названия");
                String oldBody = existing.optString("body", "");
                long oldUpdatedAt = existing.optLong("updatedAt", now);
                boolean changed = !cleanTitle.equals(oldTitle) || !cleanBody.equals(oldBody);
                history = changed
                        ? prependRevision(existing, oldTitle, oldBody, oldUpdatedAt)
                        : existing.optJSONArray("history");
                if (history == null) {
                    history = new JSONArray();
                }
                updatedAt = changed ? now : oldUpdatedAt;
            }

            JSONObject note = new JSONObject();
            note.put("id", id);
            note.put("title", cleanTitle);
            note.put("body", cleanBody);
            note.put("updatedAt", updatedAt);
            note.put("history", history);
            newNotes.put(note);

            root.put("notes", newNotes);
            writeRoot(context, root);
            return id;
        } catch (Throwable error) {
            FileLog.e(error);
            return null;
        }
    }

    public static synchronized ArrayList<Revision> getHistory(Context context, String noteId) {
        ArrayList<Revision> result = new ArrayList<>();
        if (context == null || noteId == null) {
            return result;
        }
        JSONArray notes = readNotes(readRoot(context));
        for (int i = 0; i < notes.length(); i++) {
            JSONObject note = notes.optJSONObject(i);
            if (note == null || !noteId.equals(note.optString("id", ""))) {
                continue;
            }
            JSONArray history = note.optJSONArray("history");
            if (history != null) {
                for (int j = 0; j < history.length(); j++) {
                    JSONObject item = history.optJSONObject(j);
                    if (item != null) {
                        result.add(new Revision(
                                item.optString("title", "Без названия"),
                                item.optString("body", ""),
                                item.optLong("savedAt", 0)
                        ));
                    }
                }
            }
            break;
        }
        return result;
    }

    /** Restores one stored revision while preserving the content being replaced in history. */
    public static synchronized boolean restoreRevision(Context context, String noteId, int revisionIndex) {
        if (context == null || noteId == null || revisionIndex < 0) {
            return false;
        }
        try {
            JSONObject root = readRoot(context);
            JSONArray notes = readNotes(root);
            JSONArray result = new JSONArray();
            boolean restored = false;

            for (int i = 0; i < notes.length(); i++) {
                JSONObject note = notes.optJSONObject(i);
                if (note == null) {
                    continue;
                }
                if (!noteId.equals(note.optString("id", ""))) {
                    result.put(note);
                    continue;
                }

                JSONArray history = note.optJSONArray("history");
                JSONObject selected = history == null ? null : history.optJSONObject(revisionIndex);
                if (selected == null) {
                    return false;
                }

                String currentTitle = note.optString("title", "Без названия");
                String currentBody = note.optString("body", "");
                long currentUpdatedAt = note.optLong("updatedAt", System.currentTimeMillis());

                JSONObject updated = new JSONObject();
                updated.put("id", noteId);
                updated.put("title", selected.optString("title", "Без названия"));
                updated.put("body", selected.optString("body", ""));
                updated.put("updatedAt", System.currentTimeMillis());
                updated.put("history", prependRevision(note, currentTitle, currentBody, currentUpdatedAt));
                result.put(updated);
                restored = true;
            }

            if (restored) {
                root.put("notes", result);
                writeRoot(context, root);
            }
            return restored;
        } catch (Throwable error) {
            FileLog.e(error);
            return false;
        }
    }

    public static synchronized boolean delete(Context context, String noteId) {
        if (context == null || noteId == null) {
            return false;
        }
        JSONArray notes = readNotes(readRoot(context));
        JSONArray result = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < notes.length(); i++) {
            JSONObject item = notes.optJSONObject(i);
            if (item == null) {
                continue;
            }
            if (noteId.equals(item.optString("id", ""))) {
                removed = true;
            } else {
                result.put(item);
            }
        }
        if (removed) {
            try {
                JSONObject root = new JSONObject();
                root.put("notes", result);
                writeRoot(context, root);
            } catch (Exception error) {
                FileLog.e(error);
                return false;
            }
        }
        return removed;
    }
}
