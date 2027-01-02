package org.telegram.messenger.velora;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.text.TextUtils;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Per-account local vault for message edit history and offline notes.
 * Encrypted at rest via Android Keystore (AES-256-GCM) with user-ID binding
 * and automatic cleanup on message deletion and account logout.
 */
public final class VeloraVaultStorage {


    private static final String SETTINGS_PREFS = "velora_vault_settings";
    private static final String KEY_SAVE_EDIT_HISTORY = "save_edit_history";

    public static boolean isEditHistoryEnabled() {
        Context context = ApplicationLoader.applicationContext;
        return context != null && context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SAVE_EDIT_HISTORY, false);
    }

    public static void setEditHistoryEnabled(boolean enabled) {
        Context context = ApplicationLoader.applicationContext;
        if (context != null) {
            context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_SAVE_EDIT_HISTORY, enabled).apply();
        }
    }

    private static final String LEGACY_PREFS_NAME = "velora_legacy_vault_store";
    private static final String LEGACY_MEDIA_DIR_NAME = "mirrly_notes_media";
    private static final String VAULT_ROOT_DIR_NAME = "velora_vault";
    private static final String VAULT_FILE_NAME = "vault_v1.enc";
    private static final String VAULT_TMP_FILE_NAME = "vault_v1.enc.tmp";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEYSTORE_ALIAS_PREFIX = "velora_vault_key_v1_a";
    private static final String CIPHER_ALGORITHM = "AES/GCM/NoPadding";
    private static final byte VAULT_FORMAT_VERSION = 1;
    private static final int GCM_TAG_BITS = 128;
    private static final int MAX_VAULT_BYTES = 32 * 1024 * 1024;
    private static final int VAULT_SCHEMA_VERSION = 1;

    private static final String PREFIX_EDIT = "edit_";
    private static final String PREFIX_DOSSIER = "dossier_";
    private static final String PREFIX_DOSSIER_CHAT = "dossier_chat_";
    private static final String PREFIX_DOSSIER_QUICK = "dossier_quick_";
    private static final int MAX_REVISIONS_PER_MSG = 20;
    private static final int NOTE_SCHEMA_VERSION = 2;
    private static final int MAX_QUOTE_PREVIEW_LEN = 240;

    public static final int FILTER_ALL = 0;
    public static final int FILTER_MESSAGES = 1;
    public static final int FILTER_STANDALONE = 2;
    public static final int FILTER_SPOILER = 3;
    public static final int FILTER_MEDIA = 4;
    public static final int FILTER_FILES = 5;
    public static final int FILTER_VOICE = 6;

    public static final String MEDIA_NONE = "";
    public static final String MEDIA_PHOTO = "photo";
    public static final String MEDIA_VIDEO = "video";
    public static final String MEDIA_ROUND = "round";
    public static final String MEDIA_VOICE = "voice";
    public static final String MEDIA_AUDIO = "audio";
    public static final String MEDIA_DOCUMENT = "document";
    public static final String MEDIA_STICKER = "sticker";
    public static final String MEDIA_GIF = "gif";
    public static final String MEDIA_GEO = "geo";
    public static final String MEDIA_CONTACT = "contact";
    public static final String MEDIA_POLL = "poll";

    public static final class EditRevision {
        public final int timestamp;
        public final String text;
        public final boolean isOriginal;

        public EditRevision(int timestamp, String text) {
            this(timestamp, text, false);
        }

        public EditRevision(int timestamp, String text, boolean isOriginal) {
            this.timestamp = timestamp;
            this.text = text != null ? text : "";
            this.isOriginal = isOriginal;
        }
    }

    public static final class DossierNote {
        public final String id;
        public final String prefKey;
        public final long dialogId;
        public final int msgId;
        public final String text;
        public final int createdAt;
        public final int updatedAt;
        public final boolean spoiler;
        public final boolean pinned;
        public final String peerTitle;
        public final String authorName;
        public final String quotePreview;
        public final boolean secretChat;

        public final String mediaKind;
        public final String localMediaPath;
        public final String localThumbPath;
        public final String serializedMediaBase64;
        public final String serializedEntitiesBase64;
        public final String fileName;
        public final String mimeType;
        public final int mediaDuration;
        public final int mediaSize;
        public final int mediaWidth;
        public final int mediaHeight;
        public final long groupedId;

        public DossierNote(
                String id,
                String prefKey,
                long dialogId,
                int msgId,
                String text,
                int createdAt,
                int updatedAt,
                boolean spoiler,
                boolean pinned,
                String peerTitle,
                String authorName,
                String quotePreview,
                boolean secretChat
        ) {
            this(
                    id, prefKey, dialogId, msgId, text, createdAt, updatedAt, spoiler, pinned,
                    peerTitle, authorName, quotePreview, secretChat,
                    MEDIA_NONE, "", "", "", "", "", "", 0, 0, 0, 0, 0L
            );
        }

        public DossierNote(
                String id,
                String prefKey,
                long dialogId,
                int msgId,
                String text,
                int createdAt,
                int updatedAt,
                boolean spoiler,
                boolean pinned,
                String peerTitle,
                String authorName,
                String quotePreview,
                boolean secretChat,
                String mediaKind,
                String localMediaPath,
                String localThumbPath,
                String serializedMediaBase64,
                String serializedEntitiesBase64,
                String fileName,
                String mimeType,
                int mediaDuration,
                int mediaSize,
                int mediaWidth,
                int mediaHeight,
                long groupedId
        ) {
            this.id = id;
            this.prefKey = prefKey;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.text = text != null ? text : "";
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
            this.spoiler = spoiler;
            this.pinned = pinned;
            this.peerTitle = peerTitle != null ? peerTitle : "";
            this.authorName = authorName != null ? authorName : "";
            this.quotePreview = secretChat ? "" : (quotePreview != null ? quotePreview : "");
            this.secretChat = secretChat;
            this.mediaKind = mediaKind != null ? mediaKind : MEDIA_NONE;
            this.localMediaPath = localMediaPath != null ? localMediaPath : "";
            this.localThumbPath = localThumbPath != null ? localThumbPath : "";
            this.serializedMediaBase64 = serializedMediaBase64 != null ? serializedMediaBase64 : "";
            this.serializedEntitiesBase64 = serializedEntitiesBase64 != null ? serializedEntitiesBase64 : "";
            this.fileName = fileName != null ? fileName : "";
            this.mimeType = mimeType != null ? mimeType : "";
            this.mediaDuration = Math.max(0, mediaDuration);
            this.mediaSize = Math.max(0, mediaSize);
            this.mediaWidth = Math.max(0, mediaWidth);
            this.mediaHeight = Math.max(0, mediaHeight);
            this.groupedId = groupedId;
        }

        public boolean isMessageNote() {
            return dialogId != 0 && msgId != 0;
        }

        public boolean isChatNote() {
            return dialogId != 0 && msgId == 0;
        }

        public boolean isStandaloneNote() {
            return dialogId == 0;
        }

        public boolean isEdited() {
            return updatedAt > createdAt + 1;
        }

        public boolean hasMedia() {
            return !TextUtils.isEmpty(mediaKind);
        }

        public boolean hasContent() {
            return !TextUtils.isEmpty(text) || hasMedia();
        }

        public boolean isMediaFilterGroup() {
            return MEDIA_PHOTO.equals(mediaKind)
                    || MEDIA_VIDEO.equals(mediaKind)
                    || MEDIA_STICKER.equals(mediaKind)
                    || MEDIA_GIF.equals(mediaKind)
                    || MEDIA_GEO.equals(mediaKind)
                    || MEDIA_CONTACT.equals(mediaKind)
                    || MEDIA_POLL.equals(mediaKind);
        }

        public boolean isFilesFilterGroup() {
            return MEDIA_DOCUMENT.equals(mediaKind) || MEDIA_AUDIO.equals(mediaKind);
        }

        public boolean isVoiceFilterGroup() {
            return MEDIA_VOICE.equals(mediaKind) || MEDIA_ROUND.equals(mediaKind);
        }

        @Nullable
        public TLRPC.MessageMedia decodeMedia() {
            return VeloraVaultStorage.decodeMedia(serializedMediaBase64);
        }

        public ArrayList<TLRPC.MessageEntity> decodeEntities() {
            return VeloraVaultStorage.decodeEntities(serializedEntitiesBase64);
        }

        public DossierNote withUpdatedContent(String newText, String newEntitiesBase64, boolean newSpoiler, boolean touchTimestamp) {
            return new DossierNote(
                    id, prefKey, dialogId, msgId, newText,
                    createdAt, touchTimestamp ? nowSec() : updatedAt,
                    newSpoiler, pinned, peerTitle, authorName, quotePreview, secretChat,
                    mediaKind, localMediaPath, localThumbPath, serializedMediaBase64,
                    newEntitiesBase64 != null ? newEntitiesBase64 : serializedEntitiesBase64,
                    fileName, mimeType, mediaDuration, mediaSize, mediaWidth, mediaHeight, groupedId
            );
        }

        public DossierNote withPinned(boolean newPinned) {
            return new DossierNote(
                    id, prefKey, dialogId, msgId, text,
                    createdAt, updatedAt, spoiler, newPinned, peerTitle, authorName, quotePreview, secretChat,
                    mediaKind, localMediaPath, localThumbPath, serializedMediaBase64, serializedEntitiesBase64,
                    fileName, mimeType, mediaDuration, mediaSize, mediaWidth, mediaHeight, groupedId
            );
        }

        public DossierNote withMediaPaths(String newMediaPath, String newThumbPath) {
            return new DossierNote(
                    id, prefKey, dialogId, msgId, text,
                    createdAt, updatedAt, spoiler, pinned, peerTitle, authorName, quotePreview, secretChat,
                    mediaKind, newMediaPath, newThumbPath, serializedMediaBase64, serializedEntitiesBase64,
                    fileName, mimeType, mediaDuration, mediaSize, mediaWidth, mediaHeight, groupedId
            );
        }
    }

    private static final class PendingEditSnapshot {
        final String text;
        final int timestamp;
        final boolean isOriginal;
        final boolean excluded;

        PendingEditSnapshot(String text, int timestamp, boolean isOriginal, boolean excluded) {
            this.text = text;
            this.timestamp = timestamp;
            this.isOriginal = isOriginal;
            this.excluded = excluded;
        }
    }

    private static final VeloraVaultStorage[] INSTANCES = new VeloraVaultStorage[UserConfig.MAX_ACCOUNT_COUNT];
    private static final Object LEGACY_MIGRATION_LOCK = new Object();

    private final int currentAccount;
    private final String keyAlias;
    private final Object stateLock = new Object();
    private final Object ioLock = new Object();

    private final ConcurrentHashMap<String, List<EditRevision>> editCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PendingEditSnapshot> pendingEdits = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, DossierNote> notesById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, DossierNote> notesByPrefKey = new ConcurrentHashMap<>();
    private final AtomicInteger quickSeq = new AtomicInteger(1);

    private volatile long ownerUserId = 0L;
    private volatile boolean initialized = false;
    private volatile boolean warmupStarted = false;

    private VeloraVaultStorage(int account) {
        this.currentAccount = account;
        this.keyAlias = KEYSTORE_ALIAS_PREFIX + account;
    }

    public static VeloraVaultStorage getInstance(int account) {
        int idx = account >= 0 && account < INSTANCES.length ? account : 0;
        VeloraVaultStorage inst = INSTANCES[idx];
        if (inst == null) {
            synchronized (INSTANCES) {
                inst = INSTANCES[idx];
                if (inst == null) {
                    inst = new VeloraVaultStorage(idx);
                    INSTANCES[idx] = inst;
                }
            }
        }
        return inst;
    }

    public static void warmupAllAccountsAsync() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) {
                getInstance(a).warmupAsync();
            }
        }
    }

    public static void wipeAccount(int account) {
        getInstance(account).wipeAllAccountData();
    }

    private void ensureInit() {
        if (!initialized) {
            initInternal();
            return;
        }
        long activeUid = getActiveUserId();
        long knownOwner = ownerUserId;
        if (knownOwner != 0 && activeUid != 0 && knownOwner != activeUid) {
            synchronized (stateLock) {
                if (ownerUserId != 0 && activeUid != 0 && ownerUserId != activeUid) {
                    wipeAccountStateLocked();
                    ownerUserId = activeUid;
                }
            }
        }
    }

    private void initInternal() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        migrateLegacyPlaintextIfNeeded(context);
        synchronized (stateLock) {
            if (initialized) {
                return;
            }
            loadEncryptedVaultLocked();
            initialized = true;
        }
    }

    public void warmupAsync() {
        if (initialized || warmupStarted || ApplicationLoader.applicationContext == null) {
            return;
        }
        warmupStarted = true;
        Utilities.globalQueue.postRunnable(() -> {
            boolean wasInitialized = initialized;
            initInternal();
            if (!wasInitialized && initialized && (!notesByPrefKey.isEmpty() || !editCache.isEmpty())) {
                notifyNotesUpdated();
            }
        });
    }

    private long getActiveUserId() {
        try {
            return UserConfig.getInstance(currentAccount).getClientUserId();
        } catch (Throwable ignore) {
            return 0L;
        }
    }

    private File getAccountVaultDir() {
        File root = ApplicationLoader.getFilesDirFixed();
        File dir = new File(new File(root, VAULT_ROOT_DIR_NAME), "a" + currentAccount);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private File getVaultFile() {
        return new File(getAccountVaultDir(), VAULT_FILE_NAME);
    }

    private File getVaultTempFile() {
        return new File(getAccountVaultDir(), VAULT_TMP_FILE_NAME);
    }

    public File getNotesMediaDir() {
        File dir = new File(getAccountVaultDir(), "media");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private byte[] getAadBytes() {
        return ("VeloraVault:1:" + currentAccount).getBytes(StandardCharsets.UTF_8);
    }

    @Nullable
    private SecretKey getSecretKey(boolean createIfMissing) throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
        ks.load(null);
        if (ks.containsAlias(keyAlias)) {
            Key existing = ks.getKey(keyAlias, null);
            if (existing instanceof SecretKey) {
                return (SecretKey) existing;
            }
            return null;
        }
        if (!createIfMissing) {
            return null;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private boolean hasKeyStoreAlias() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            return ks.containsAlias(keyAlias);
        } catch (Throwable ignore) {
            return false;
        }
    }

    private void deleteKeyStoreAliasQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void resetUnrecoverableVaultLocked(@Nullable File quarantineSuffixTarget) {
        notesById.clear();
        notesByPrefKey.clear();
        editCache.clear();
        pendingEdits.clear();
        ownerUserId = getActiveUserId();
        deleteKeyStoreAliasQuietly();
        File vaultFile = getVaultFile();
        File tmpFile = getVaultTempFile();
        if (tmpFile.exists()) {
            tmpFile.delete();
        }
        if (quarantineSuffixTarget != null && vaultFile.exists()) {
            vaultFile.renameTo(quarantineSuffixTarget);
        } else if (vaultFile.exists()) {
            vaultFile.delete();
        }
        deleteDirectoryFilesQuietly(getNotesMediaDir());
    }

    private void loadEncryptedVaultLocked() {
        notesById.clear();
        notesByPrefKey.clear();
        editCache.clear();
        File vaultFile = getVaultFile();
        if (!vaultFile.exists() || vaultFile.length() == 0) {
            ownerUserId = getActiveUserId();
            return;
        }

        byte[] blob;
        synchronized (ioLock) {
            blob = readFileBytesBounded(vaultFile);
        }
        if (blob == null || blob.length < 3 || blob[0] != VAULT_FORMAT_VERSION) {
            FileLog.e("VeloraVaultStorage: invalid vault container header for account " + currentAccount);
            resetUnrecoverableVaultLocked(new File(getAccountVaultDir(), "vault_v1.corrupt"));
            return;
        }

        int ivLen = blob[1] & 0xFF;
        if (ivLen < 12 || 2 + ivLen >= blob.length) {
            FileLog.e("VeloraVaultStorage: invalid vault IV length for account " + currentAccount);
            resetUnrecoverableVaultLocked(new File(getAccountVaultDir(), "vault_v1.corrupt"));
            return;
        }

        byte[] iv = new byte[ivLen];
        byte[] ciphertext = new byte[blob.length - 2 - ivLen];
        System.arraycopy(blob, 2, iv, 0, ivLen);
        System.arraycopy(blob, 2 + ivLen, ciphertext, 0, ciphertext.length);

        try {
            SecretKey key = getSecretKey(false);
            if (key == null) {
                if (!hasKeyStoreAlias()) {
                    // Hardware Keystore key does not exist on this device (e.g., backup transfer); reset safely.
                    FileLog.w("VeloraVaultStorage: missing Keystore alias for account " + currentAccount + ", resetting unreadable vault");
                    resetUnrecoverableVaultLocked(null);
                }
                return;
            }
            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(getAadBytes());
            byte[] plain = cipher.doFinal(ciphertext);
            String jsonStr = new String(plain, StandardCharsets.UTF_8);
            parseVaultJsonLocked(jsonStr);
        } catch (KeyPermanentlyInvalidatedException e) {
            FileLog.e("VeloraVaultStorage: Keystore key invalidated for account " + currentAccount, e);
            resetUnrecoverableVaultLocked(null);
        } catch (GeneralSecurityException e) {
            FileLog.e("VeloraVaultStorage: failed to decrypt vault for account " + currentAccount, e);
            resetUnrecoverableVaultLocked(new File(getAccountVaultDir(), "vault_v1.corrupt"));
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void parseVaultJsonLocked(String jsonStr) {
        if (TextUtils.isEmpty(jsonStr)) {
            ownerUserId = getActiveUserId();
            return;
        }
        try {
            JSONObject root = new JSONObject(jsonStr);
            long storedOwner = root.optLong("owner_user_id", 0L);
            long activeUid = getActiveUserId();
            if (storedOwner != 0 && activeUid != 0 && storedOwner != activeUid) {
                FileLog.w("VeloraVaultStorage: userId mismatch on account " + currentAccount + ", wiping foreign vault");
                wipeAccountStateLocked();
                ownerUserId = activeUid;
                return;
            }
            ownerUserId = storedOwner != 0 ? storedOwner : activeUid;

            int now = nowSec();
            JSONObject notesObj = root.optJSONObject("notes");
            if (notesObj != null) {
                Iterator<String> keys = notesObj.keys();
                while (keys.hasNext()) {
                    String prefKey = keys.next();
                    if (TextUtils.isEmpty(prefKey) || !prefKey.startsWith(PREFIX_DOSSIER)) {
                        continue;
                    }
                    Object val = notesObj.opt(prefKey);
                    String raw = val != null ? val.toString() : null;
                    if (TextUtils.isEmpty(raw)) {
                        continue;
                    }
                    DossierNote parsed = parseNoteEntry(prefKey, raw, now);
                    if (parsed != null && parsed.hasContent()) {
                        notesById.put(parsed.id, parsed);
                        notesByPrefKey.put(parsed.prefKey, parsed);
                    }
                }
            }

            JSONObject editsObj = root.optJSONObject("edits");
            if (editsObj != null) {
                Iterator<String> keys = editsObj.keys();
                while (keys.hasNext()) {
                    String msgKey = keys.next();
                    JSONArray arr = editsObj.optJSONArray(msgKey);
                    if (TextUtils.isEmpty(msgKey) || arr == null || arr.length() == 0) {
                        continue;
                    }
                    if (isEncryptedMsgKey(msgKey)) {
                        continue;
                    }
                    List<EditRevision> list = parseEditArray(arr);
                    if (!list.isEmpty()) {
                        editCache.put(msgKey, list);
                    }
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private boolean persistVaultLocked() {
        if (ApplicationLoader.applicationContext == null) {
            return false;
        }
        long activeUid = getActiveUserId();
        if (ownerUserId == 0 && activeUid != 0) {
            ownerUserId = activeUid;
        }
        try {
            JSONObject root = new JSONObject();
            root.put("v", VAULT_SCHEMA_VERSION);
            root.put("account", currentAccount);
            root.put("owner_user_id", ownerUserId);

            JSONObject notesObj = new JSONObject();
            for (DossierNote note : notesByPrefKey.values()) {
                JSONObject noteJson = serializeNoteToJson(note);
                if (noteJson != null) {
                    notesObj.put(note.prefKey, noteJson);
                }
            }
            root.put("notes", notesObj);

            JSONObject editsObj = new JSONObject();
            for (Map.Entry<String, List<EditRevision>> entry : editCache.entrySet()) {
                List<EditRevision> list = entry.getValue();
                if (list == null || list.isEmpty()) {
                    continue;
                }
                editsObj.put(entry.getKey(), serializeEditArray(list));
            }
            root.put("edits", editsObj);

            byte[] plain = root.toString().getBytes(StandardCharsets.UTF_8);
            synchronized (ioLock) {
                SecretKey key = getSecretKey(true);
                if (key == null) {
                    FileLog.e("VeloraVaultStorage: unable to obtain AndroidKeyStore key for account " + currentAccount);
                    return false;
                }
                Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
                cipher.init(Cipher.ENCRYPT_MODE, key);
                cipher.updateAAD(getAadBytes());
                byte[] iv = cipher.getIV();
                byte[] ciphertext = cipher.doFinal(plain);
                if (iv == null || iv.length == 0 || iv.length > 255) {
                    throw new GeneralSecurityException("Invalid GCM IV length");
                }

                File tmpFile = getVaultTempFile();
                File dstFile = getVaultFile();
                try (FileOutputStream fos = new FileOutputStream(tmpFile, false)) {
                    fos.write(VAULT_FORMAT_VERSION);
                    fos.write(iv.length & 0xFF);
                    fos.write(iv);
                    fos.write(ciphertext);
                    fos.flush();
                    fos.getFD().sync();
                }
                if (dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                    if (!dstFile.delete() || !tmpFile.renameTo(dstFile)) {
                        throw new IOException("Unable to replace encrypted vault file");
                    }
                } else if (!dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                    throw new IOException("Unable to move encrypted vault file");
                }
            }
            return true;
        } catch (KeyPermanentlyInvalidatedException e) {
            FileLog.e("VeloraVaultStorage: Keystore key invalidated during persist", e);
            return false;
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }

    private static byte[] readFileBytesBounded(File file) {
        long len = file.length();
        if (len <= 0 || len > MAX_VAULT_BYTES) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream baos = new ByteArrayOutputStream((int) len)) {
            byte[] buf = new byte[8192];
            int read;
            while ((read = fis.read(buf)) != -1) {
                baos.write(buf, 0, read);
            }
            return baos.toByteArray();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static void migrateLegacyPlaintextIfNeeded(@NonNull Context context) {
        synchronized (LEGACY_MIGRATION_LOCK) {
            try {
                SharedPreferences legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE);
                Map<String, ?> all = legacyPrefs.getAll();
                if (all == null || all.isEmpty()) {
                    try {
                        context.deleteSharedPreferences(LEGACY_PREFS_NAME);
                    } catch (Throwable ignore) {
                    }
                    return;
                }

                int targetAccount = resolveLegacyMigrationTargetAccount();
                VeloraVaultStorage target = getInstance(targetAccount);
                synchronized (target.stateLock) {
                    if (!target.initialized) {
                        target.loadEncryptedVaultLocked();
                        target.initialized = true;
                    }
                    int now = nowSec();
                    File targetMediaDir = target.getNotesMediaDir();
                    for (Map.Entry<String, ?> entry : all.entrySet()) {
                        String key = entry.getKey();
                        Object rawVal = entry.getValue();
                        if (TextUtils.isEmpty(key) || !(rawVal instanceof String)) {
                            continue;
                        }
                        String strVal = (String) rawVal;
                        if (TextUtils.isEmpty(strVal)) {
                            continue;
                        }
                        if (key.startsWith(PREFIX_DOSSIER)) {
                            DossierNote parsed = parseNoteEntry(key, strVal, now);
                            if (parsed != null && parsed.hasContent() && !target.notesByPrefKey.containsKey(parsed.prefKey)) {
                                String newMediaPath = moveLegacyMediaFile(parsed.localMediaPath, targetMediaDir);
                                String newThumbPath = moveLegacyMediaFile(parsed.localThumbPath, targetMediaDir);
                                if (!TextUtils.equals(newMediaPath, parsed.localMediaPath)
                                        || !TextUtils.equals(newThumbPath, parsed.localThumbPath)) {
                                    parsed = parsed.withMediaPaths(newMediaPath, newThumbPath);
                                }
                                target.notesById.put(parsed.id, parsed);
                                target.notesByPrefKey.put(parsed.prefKey, parsed);
                            }
                        } else if (key.startsWith(PREFIX_EDIT)) {
                            String msgKey = key.substring(PREFIX_EDIT.length());
                            if (!TextUtils.isEmpty(msgKey) && !isEncryptedMsgKey(msgKey) && !target.editCache.containsKey(msgKey)) {
                                try {
                                    List<EditRevision> list = parseEditArray(new JSONArray(strVal));
                                    if (!list.isEmpty()) {
                                        target.editCache.put(msgKey, list);
                                    }
                                } catch (Throwable ignore) {
                                }
                            }
                        }
                    }
                    if (target.persistVaultLocked()) {
                        legacyPrefs.edit().clear().commit();
                        try {
                            context.deleteSharedPreferences(LEGACY_PREFS_NAME);
                        } catch (Throwable ignore) {
                        }
                        File legacyMediaDir = new File(ApplicationLoader.getFilesDirFixed(), LEGACY_MEDIA_DIR_NAME);
                        deleteDirectoryFilesQuietly(legacyMediaDir);
                        if (legacyMediaDir.exists()) {
                            legacyMediaDir.delete();
                        }
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    private static int resolveLegacyMigrationTargetAccount() {
        try {
            if (UserConfig.getInstance(0).isClientActivated()) {
                return 0;
            }
            if (UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated()) {
                return UserConfig.selectedAccount;
            }
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    return a;
                }
            }
        } catch (Throwable ignore) {
        }
        return 0;
    }

    private static String moveLegacyMediaFile(@Nullable String path, @NonNull File targetMediaDir) {
        if (TextUtils.isEmpty(path)) {
            return "";
        }
        File src = new File(path);
        if (!src.exists() || !src.isFile()) {
            return path;
        }
        if (src.getParentFile() != null && src.getParentFile().equals(targetMediaDir)) {
            return path;
        }
        File dst = new File(targetMediaDir, src.getName());
        if (src.renameTo(dst)) {
            return dst.getAbsolutePath();
        }
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            out.flush();
            src.delete();
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            FileLog.e(t);
            return path;
        }
    }

    private static void deleteDirectoryFilesQuietly(@Nullable File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f != null && f.isFile()) {
                    f.delete();
                }
            }
        }
    }

    private static boolean isEncryptedMsgKey(String msgKey) {
        int idx = msgKey.indexOf('_');
        if (idx <= 0) {
            return false;
        }
        try {
            long dialogId = Long.parseLong(msgKey.substring(0, idx));
            return DialogObject.isEncryptedDialog(dialogId);
        } catch (NumberFormatException ignore) {
            return false;
        }
    }

    private static String msgKey(long dialogId, int msgId) {
        return dialogId + "_" + msgId;
    }

    private static String prefKeyForTarget(long dialogId, int msgId) {
        return msgId != 0 ? (PREFIX_DOSSIER + dialogId + "_" + msgId) : (PREFIX_DOSSIER_CHAT + dialogId);
    }

    private static String idForTarget(long dialogId, int msgId) {
        return msgId != 0 ? ("msg_" + dialogId + "_" + msgId) : ("chat_" + dialogId);
    }

    private static int nowSec() {
        return (int) (System.currentTimeMillis() / 1000L);
    }

    private static String sanitizePreview(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return "";
        }
        String singleLine = raw.replace('\n', ' ').replace('\r', ' ').trim();
        if (singleLine.length() > MAX_QUOTE_PREVIEW_LEN) {
            return singleLine.substring(0, MAX_QUOTE_PREVIEW_LEN - 1) + "…";
        }
        return singleLine;
    }

    private static void notifyNotesUpdated() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.veloraNotesDidUpdate)
        );
    }

    private static boolean isJsonSchemaNote(String raw) {
        if (raw == null || !raw.startsWith("{")) {
            return false;
        }
        try {
            JSONObject obj = new JSONObject(raw);
            return obj.optInt("mirrly_note_v", 0) >= 1;
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static DossierNote parseNoteEntry(String prefKey, String raw, int fallbackTime) {
        if (isJsonSchemaNote(raw)) {
            try {
                JSONObject obj = new JSONObject(raw);
                String id = obj.optString("id", "");
                long dialogId = obj.optLong("dialog_id", 0L);
                int msgId = obj.optInt("msg_id", 0);
                String text = obj.optString("text", "");
                int createdAt = obj.optInt("created_at", fallbackTime);
                int updatedAt = obj.optInt("updated_at", createdAt);
                boolean spoiler = obj.optBoolean("spoiler", false);
                boolean pinned = obj.optBoolean("pinned", false);
                String peerTitle = obj.optString("peer_title", "");
                String authorName = obj.optString("author_name", "");
                boolean secretChat = obj.optBoolean("secret_chat", DialogObject.isEncryptedDialog(dialogId));
                String quotePreview = secretChat ? "" : obj.optString("quote_preview", "");
                String mediaKind = obj.optString("media_kind", MEDIA_NONE);
                String localMediaPath = obj.optString("local_media_path", "");
                String localThumbPath = obj.optString("local_thumb_path", "");
                String serializedMedia = obj.optString("media_tl_b64", "");
                String serializedEntities = obj.optString("entities_tl_b64", "");
                String fileName = obj.optString("file_name", "");
                String mimeType = obj.optString("mime_type", "");
                int mediaDuration = obj.optInt("media_duration", 0);
                int mediaSize = obj.optInt("media_size", 0);
                int mediaWidth = obj.optInt("media_w", 0);
                int mediaHeight = obj.optInt("media_h", 0);
                long groupedId = obj.optLong("grouped_id", 0L);
                if (TextUtils.isEmpty(id)) {
                    id = dialogId == 0 ? prefKey.substring(PREFIX_DOSSIER.length()) : idForTarget(dialogId, msgId);
                }
                return new DossierNote(
                        id, prefKey, dialogId, msgId, text, createdAt, updatedAt, spoiler, pinned,
                        peerTitle, authorName, quotePreview, secretChat,
                        mediaKind, localMediaPath, localThumbPath, serializedMedia, serializedEntities,
                        fileName, mimeType, mediaDuration, mediaSize, mediaWidth, mediaHeight, groupedId
                );
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }

        String trimmed = raw.trim();
        if (TextUtils.isEmpty(trimmed)) {
            return null;
        }
        long dialogId = 0L;
        int msgId = 0;
        String id;
        if (prefKey.startsWith(PREFIX_DOSSIER_CHAT)) {
            try {
                dialogId = Long.parseLong(prefKey.substring(PREFIX_DOSSIER_CHAT.length()));
            } catch (Throwable ignore) {
            }
            id = idForTarget(dialogId, 0);
        } else if (prefKey.startsWith(PREFIX_DOSSIER_QUICK)) {
            id = prefKey.substring(PREFIX_DOSSIER.length());
        } else {
            String suffix = prefKey.substring(PREFIX_DOSSIER.length());
            int sep = suffix.lastIndexOf('_');
            if (sep > 0) {
                try {
                    dialogId = Long.parseLong(suffix.substring(0, sep));
                    msgId = Integer.parseInt(suffix.substring(sep + 1));
                } catch (Throwable ignore) {
                }
            }
            id = idForTarget(dialogId, msgId);
        }
        boolean secretChat = dialogId != 0 && DialogObject.isEncryptedDialog(dialogId);
        return new DossierNote(id, prefKey, dialogId, msgId, trimmed, fallbackTime, fallbackTime, false, false, "", "", "", secretChat);
    }

    @Nullable
    private static JSONObject serializeNoteToJson(DossierNote note) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("mirrly_note_v", NOTE_SCHEMA_VERSION);
            obj.put("id", note.id);
            obj.put("dialog_id", note.dialogId);
            obj.put("msg_id", note.msgId);
            obj.put("text", note.text);
            obj.put("created_at", note.createdAt);
            obj.put("updated_at", note.updatedAt);
            obj.put("spoiler", note.spoiler);
            obj.put("pinned", note.pinned);
            obj.put("peer_title", note.peerTitle);
            obj.put("author_name", note.authorName);
            obj.put("secret_chat", note.secretChat);
            obj.put("quote_preview", note.secretChat ? "" : note.quotePreview);
            if (!TextUtils.isEmpty(note.mediaKind)) {
                obj.put("media_kind", note.mediaKind);
            }
            if (!TextUtils.isEmpty(note.localMediaPath)) {
                obj.put("local_media_path", note.localMediaPath);
            }
            if (!TextUtils.isEmpty(note.localThumbPath)) {
                obj.put("local_thumb_path", note.localThumbPath);
            }
            if (!TextUtils.isEmpty(note.serializedMediaBase64)) {
                obj.put("media_tl_b64", note.serializedMediaBase64);
            }
            if (!TextUtils.isEmpty(note.serializedEntitiesBase64)) {
                obj.put("entities_tl_b64", note.serializedEntitiesBase64);
            }
            if (!TextUtils.isEmpty(note.fileName)) {
                obj.put("file_name", note.fileName);
            }
            if (!TextUtils.isEmpty(note.mimeType)) {
                obj.put("mime_type", note.mimeType);
            }
            if (note.mediaDuration > 0) {
                obj.put("media_duration", note.mediaDuration);
            }
            if (note.mediaSize > 0) {
                obj.put("media_size", note.mediaSize);
            }
            if (note.mediaWidth > 0) {
                obj.put("media_w", note.mediaWidth);
            }
            if (note.mediaHeight > 0) {
                obj.put("media_h", note.mediaHeight);
            }
            if (note.groupedId != 0L) {
                obj.put("grouped_id", note.groupedId);
            }
            return obj;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static List<EditRevision> parseEditArray(JSONArray arr) {
        List<EditRevision> parsed = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null) {
                parsed.add(new EditRevision(obj.optInt("t", 0), obj.optString("v", ""), obj.optBoolean("o", false)));
            }
        }
        return parsed;
    }

    private static JSONArray serializeEditArray(List<EditRevision> list) {
        JSONArray arr = new JSONArray();
        try {
            for (int i = 0; i < list.size(); i++) {
                EditRevision rev = list.get(i);
                JSONObject obj = new JSONObject();
                obj.put("t", rev.timestamp);
                obj.put("v", rev.text);
                if (rev.isOriginal) {
                    obj.put("o", true);
                }
                arr.put(obj);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return arr;
    }

    public String copyFileToNotesMedia(
            @Nullable String srcPath,
            @Nullable Uri srcUri,
            String prefix,
            @Nullable String fallbackExt
    ) {
        try {
            File dir = getNotesMediaDir();
            String ext = fallbackExt != null ? fallbackExt : "";
            if (!TextUtils.isEmpty(srcPath)) {
                int dot = srcPath.lastIndexOf('.');
                if (dot >= 0 && dot < srcPath.length() - 1) {
                    String candidate = srcPath.substring(dot + 1).replaceAll("[^A-Za-z0-9]", "");
                    if (!TextUtils.isEmpty(candidate) && candidate.length() <= 8) {
                        ext = candidate;
                    }
                }
            }
            String safeExt = TextUtils.isEmpty(ext) ? "dat" : ext;
            File dst = new File(dir, prefix + "_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8) + "." + safeExt);
            InputStream in = null;
            if (!TextUtils.isEmpty(srcPath)) {
                File srcFile = new File(srcPath);
                if (srcFile.exists() && srcFile.isFile()) {
                    if (srcFile.getParentFile() != null && srcFile.getParentFile().equals(dir)) {
                        return srcFile.getAbsolutePath();
                    }
                    in = new FileInputStream(srcFile);
                }
            }
            if (in == null && srcUri != null && ApplicationLoader.applicationContext != null) {
                ContentResolver cr = ApplicationLoader.applicationContext.getContentResolver();
                if (cr != null) {
                    in = cr.openInputStream(srcUri);
                }
            }
            if (in == null) {
                return "";
            }
            try (InputStream streamIn = in; FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int read;
                while ((read = streamIn.read(buf)) != -1) {
                    out.write(buf, 0, read);
                }
                out.flush();
            }
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        }
    }

    public String saveBitmapToNotesThumb(@Nullable Bitmap bitmap, String prefix) {
        if (bitmap == null || bitmap.isRecycled()) {
            return "";
        }
        try {
            File dir = getNotesMediaDir();
            File dst = new File(dir, prefix + "_thumb_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 6) + ".jpg");
            try (FileOutputStream out = new FileOutputStream(dst)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out);
                out.flush();
            }
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        }
    }

    public static String encodeMedia(@Nullable TLRPC.MessageMedia media) {
        if (media == null) {
            return "";
        }
        SerializedData data = new SerializedData();
        try {
            media.serializeToStream(data);
            return Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        } finally {
            data.cleanup();
        }
    }

    @Nullable
    public static TLRPC.MessageMedia decodeMedia(@Nullable String base64) {
        if (TextUtils.isEmpty(base64)) {
            return null;
        }
        SerializedData data = null;
        try {
            byte[] bytes = Base64.decode(base64, Base64.NO_WRAP);
            data = new SerializedData(bytes);
            return TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false);
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
    }

    public static String encodeEntities(@Nullable ArrayList<TLRPC.MessageEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return "";
        }
        SerializedData data = new SerializedData();
        try {
            data.writeInt32(entities.size());
            for (int i = 0; i < entities.size(); i++) {
                entities.get(i).serializeToStream(data);
            }
            return Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        } finally {
            data.cleanup();
        }
    }

    public static ArrayList<TLRPC.MessageEntity> decodeEntities(@Nullable String base64) {
        ArrayList<TLRPC.MessageEntity> out = new ArrayList<>();
        if (TextUtils.isEmpty(base64)) {
            return out;
        }
        SerializedData data = null;
        try {
            byte[] bytes = Base64.decode(base64, Base64.NO_WRAP);
            data = new SerializedData(bytes);
            int count = data.readInt32(false);
            for (int i = 0; i < count; i++) {
                int constructor = data.readInt32(false);
                TLRPC.MessageEntity entity = TLRPC.MessageEntity.TLdeserialize(data, constructor, false);
                if (entity != null) {
                    out.add(entity);
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
        return out;
    }

    public void cleanupOrphanedMediaFiles() {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File dir = getNotesMediaDir();
                File[] files = dir.listFiles();
                if (files == null || files.length == 0) {
                    return;
                }
                ensureInit();
                HashSet<String> activePaths = new HashSet<>();
                for (DossierNote note : notesById.values()) {
                    if (!TextUtils.isEmpty(note.localMediaPath)) {
                        activePaths.add(note.localMediaPath);
                    }
                    if (!TextUtils.isEmpty(note.localThumbPath)) {
                        activePaths.add(note.localThumbPath);
                    }
                }
                long nowMs = System.currentTimeMillis();
                for (File f : files) {
                    if (f != null && f.isFile() && !activePaths.contains(f.getAbsolutePath())) {
                        // Spare files written in the last 30s so active Undo or in-flight capture is never disturbed.
                        if (nowMs - f.lastModified() > 30_000L) {
                            f.delete();
                        }
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private void deleteNoteMediaIfUnreferencedLocked(DossierNote removed) {
        if (removed == null) {
            return;
        }
        if (!TextUtils.isEmpty(removed.localMediaPath)) {
            deleteFileIfUnreferencedLocked(removed.localMediaPath);
        }
        if (!TextUtils.isEmpty(removed.localThumbPath)) {
            deleteFileIfUnreferencedLocked(removed.localThumbPath);
        }
    }

    private void deleteFileIfUnreferencedLocked(String path) {
        for (DossierNote other : notesById.values()) {
            if (path.equals(other.localMediaPath) || path.equals(other.localThumbPath)) {
                return;
            }
        }
        try {
            File f = new File(path);
            File mediaDir = getNotesMediaDir();
            if (f.exists() && f.isFile() && f.getParentFile() != null && f.getParentFile().equals(mediaDir)) {
                f.delete();
            }
        } catch (Throwable ignore) {
        }
    }

    private void persistNoteLocked(DossierNote note) {
        notesById.put(note.id, note);
        notesByPrefKey.put(note.prefKey, note);
        if (persistVaultLocked()) {
            JSONObject obj = serializeNoteToJson(note);
            if (obj != null) {
                
            }
        }
        notifyNotesUpdated();
    }

    public static boolean isMessageExcludedFromEditHistory(long dialogId, @Nullable TLRPC.Message msg) {
        if (dialogId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
            return true;
        }
        if (msg == null) {
            return false;
        }
        if (msg.ttl > 0 || msg.ttl_period > 0 || msg.destroyTime > 0 || msg.destroyTimeMillis > 0) {
            return true;
        }
        if (msg instanceof TLRPC.TL_message_secret) {
            return true;
        }
        if (msg.media != null && msg.media.ttl_seconds != 0) {
            return true;
        }
        return MessageObject.isEphemeral(msg);
    }

    public void stagePendingEditIfAbsent(long dialogId, int msgId, @Nullable TLRPC.Message preEditMessage) {
        if (!isEditHistoryEnabled() || dialogId == 0 || msgId == 0 || preEditMessage == null) {
            return;
        }
        if (preEditMessage.send_state == MessageObject.MESSAGE_SEND_STATE_EDITING) {
            return;
        }
        boolean excluded = isMessageExcludedFromEditHistory(dialogId, preEditMessage);
        String text = !excluded && preEditMessage.message != null ? preEditMessage.message : "";
        int ts = preEditMessage.edit_date != 0 ? preEditMessage.edit_date : preEditMessage.date;
        boolean isOriginal = preEditMessage.edit_date == 0;
        pendingEdits.putIfAbsent(msgKey(dialogId, msgId), new PendingEditSnapshot(text, ts, isOriginal, excluded));
    }

    public void clearPendingEdit(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return;
        }
        pendingEdits.remove(msgKey(dialogId, msgId));
    }

    public void commitEdit(long dialogId, int msgId, @Nullable TLRPC.Message oldMessage, @Nullable TLRPC.Message newMessage, boolean requireEditDate) {
        PendingEditSnapshot pending = (dialogId != 0 && msgId != 0) ? pendingEdits.remove(msgKey(dialogId, msgId)) : null;
        if (dialogId == 0 || msgId == 0 || newMessage == null) {
            return;
        }
        if ((pending != null && pending.excluded)
                || isMessageExcludedFromEditHistory(dialogId, oldMessage)
                || isMessageExcludedFromEditHistory(dialogId, newMessage)) {
            removeEditHistory(dialogId, msgId);
            return;
        }
        if (!isEditHistoryEnabled()) {
            return;
        }
        if (requireEditDate && newMessage.edit_date == 0 && pending == null) {
            return;
        }
        String prevText = null;
        int prevTime = 0;
        boolean isOriginal = false;
        if (pending != null && !TextUtils.isEmpty(pending.text)) {
            prevText = pending.text;
            prevTime = pending.timestamp;
            isOriginal = pending.isOriginal;
        } else if (oldMessage != null && !TextUtils.isEmpty(oldMessage.message)) {
            prevText = oldMessage.message;
            prevTime = oldMessage.edit_date != 0 ? oldMessage.edit_date : oldMessage.date;
            isOriginal = oldMessage.edit_date == 0;
        }
        if (TextUtils.isEmpty(prevText)) {
            return;
        }
        String newText = newMessage.message != null ? newMessage.message : "";
        if (!TextUtils.equals(prevText, newText)) {
            recordEdit(dialogId, msgId, prevText, prevTime, isOriginal);
        }
    }

    public void recordEdit(long dialogId, int msgId, String previousText, int timestampSec) {
        recordEdit(dialogId, msgId, previousText, timestampSec, false);
    }

    public void recordEdit(long dialogId, int msgId, String previousText, int timestampSec, boolean isOriginal) {
        if (TextUtils.isEmpty(previousText) || dialogId == 0 || msgId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
            return;
        }
        ensureInit();
        synchronized (stateLock) {
            String key = msgKey(dialogId, msgId);
            List<EditRevision> list = editCache.get(key);
            if (list == null) {
                list = Collections.emptyList();
            }
            if (!list.isEmpty()) {
                EditRevision last = list.get(list.size() - 1);
                if (TextUtils.equals(last.text, previousText)) {
                    return;
                }
                if (isOriginal) {
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).isOriginal) {
                            return;
                        }
                    }
                    if (TextUtils.equals(list.get(0).text, previousText)) {
                        return;
                    }
                }
            }
            List<EditRevision> updated = new ArrayList<>(list);
            EditRevision entry = new EditRevision(timestampSec > 0 ? timestampSec : nowSec(), previousText, isOriginal);
            if (isOriginal && !updated.isEmpty()) {
                updated.add(0, entry);
            } else {
                updated.add(entry);
            }
            if (updated.size() > MAX_REVISIONS_PER_MSG) {
                if (updated.get(0).isOriginal) {
                    List<EditRevision> trimmed = new ArrayList<>(MAX_REVISIONS_PER_MSG);
                    trimmed.add(updated.get(0));
                    trimmed.addAll(updated.subList(updated.size() - (MAX_REVISIONS_PER_MSG - 1), updated.size()));
                    updated = trimmed;
                } else {
                    updated = new ArrayList<>(updated.subList(updated.size() - MAX_REVISIONS_PER_MSG, updated.size()));
                }
            }
            editCache.put(key, updated);
            if (persistVaultLocked()) {
                JSONArray serialized = serializeEditArray(updated);
                
            }
        }
    }

    public void removeEditHistory(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return;
        }
        ensureInit();
        synchronized (stateLock) {
            String key = msgKey(dialogId, msgId);
            pendingEdits.remove(key);
            if (editCache.remove(key) != null) {
                persistVaultLocked();
            }
        }
    }

    public void removeVaultRecordsForMessages(long dialogId, @Nullable Collection<Integer> msgIds) {
        if (dialogId == 0 || msgIds == null || msgIds.isEmpty()) {
            return;
        }
        ensureInit();
        boolean vaultChanged = false;
        boolean notesChanged = false;
        synchronized (stateLock) {
            for (Integer msgId : msgIds) {
                if (msgId == null || msgId == 0) {
                    continue;
                }
                String key = msgKey(dialogId, msgId);
                pendingEdits.remove(key);
                if (editCache.remove(key) != null) {
                    vaultChanged = true;
                }
                DossierNote removed = notesByPrefKey.remove(prefKeyForTarget(dialogId, msgId));
                if (removed != null) {
                    notesById.remove(removed.id);
                    deleteNoteMediaIfUnreferencedLocked(removed);
                    vaultChanged = true;
                    notesChanged = true;
                }
            }
            if (vaultChanged) {
                persistVaultLocked();
            }
        }
        if (notesChanged) {
            notifyNotesUpdated();
        }
    }

    public void removeVaultRecordsUpTo(long dialogId, int maxMsgId, @Nullable Set<Integer> keepMids) {
        if (dialogId == 0) {
            return;
        }
        ensureInit();
        boolean vaultChanged = false;
        boolean notesChanged = false;
        String keyPrefix = dialogId + "_";
        synchronized (stateLock) {
            for (String key : new ArrayList<>(pendingEdits.keySet())) {
                if (shouldRemoveEditCacheKey(key, keyPrefix, true, maxMsgId, keepMids)) {
                    pendingEdits.remove(key);
                }
            }
            for (String key : new ArrayList<>(editCache.keySet())) {
                if (shouldRemoveEditCacheKey(key, keyPrefix, true, maxMsgId, keepMids)) {
                    if (editCache.remove(key) != null) {
                        vaultChanged = true;
                    }
                }
            }
            for (DossierNote note : new ArrayList<>(notesByPrefKey.values())) {
                if (note.dialogId == dialogId && note.msgId != 0 && note.msgId <= maxMsgId
                        && (keepMids == null || !keepMids.contains(note.msgId))) {
                    notesByPrefKey.remove(note.prefKey);
                    notesById.remove(note.id);
                    deleteNoteMediaIfUnreferencedLocked(note);
                    vaultChanged = true;
                    notesChanged = true;
                }
            }
            if (vaultChanged) {
                persistVaultLocked();
            }
        }
        if (notesChanged) {
            notifyNotesUpdated();
        }
    }

    public void removeVaultRecordsForDialog(long dialogId, @Nullable Set<Integer> keepMids) {
        if (dialogId == 0) {
            return;
        }
        ensureInit();
        boolean vaultChanged = false;
        boolean notesChanged = false;
        boolean fullDialogDelete = keepMids == null;
        String keyPrefix = dialogId + "_";
        synchronized (stateLock) {
            for (String key : new ArrayList<>(pendingEdits.keySet())) {
                if (shouldRemoveEditCacheKey(key, keyPrefix, false, 0, keepMids)) {
                    pendingEdits.remove(key);
                }
            }
            for (String key : new ArrayList<>(editCache.keySet())) {
                if (shouldRemoveEditCacheKey(key, keyPrefix, false, 0, keepMids)) {
                    if (editCache.remove(key) != null) {
                        vaultChanged = true;
                    }
                }
            }
            for (DossierNote note : new ArrayList<>(notesByPrefKey.values())) {
                if (note.dialogId != dialogId) {
                    continue;
                }
                boolean removeNote = fullDialogDelete || (note.msgId != 0 && !keepMids.contains(note.msgId));
                if (removeNote) {
                    notesByPrefKey.remove(note.prefKey);
                    notesById.remove(note.id);
                    deleteNoteMediaIfUnreferencedLocked(note);
                    vaultChanged = true;
                    notesChanged = true;
                }
            }
            if (vaultChanged) {
                persistVaultLocked();
            }
        }
        if (notesChanged) {
            notifyNotesUpdated();
        }
    }

    private static boolean shouldRemoveEditCacheKey(String key, String prefix, boolean checkMaxMid, int maxMsgId, @Nullable Set<Integer> keepMids) {
        if (!key.startsWith(prefix)) {
            return false;
        }
        try {
            int msgId = Integer.parseInt(key.substring(prefix.length()));
            if (keepMids != null && keepMids.contains(msgId)) {
                return false;
            }
            return !checkMaxMid || msgId <= maxMsgId;
        } catch (NumberFormatException ignore) {
            return false;
        }
    }

    public boolean hasEditHistory(long dialogId, int msgId) {
        return !getEditHistory(dialogId, msgId).isEmpty();
    }

    public List<EditRevision> getEditHistory(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
            return Collections.emptyList();
        }
        ensureInit();
        List<EditRevision> cached = editCache.get(msgKey(dialogId, msgId));
        return cached != null ? new ArrayList<>(cached) : Collections.emptyList();
    }

    public DossierNote getDossierNoteRecord(long dialogId, int msgId) {
        ensureInit();
        return notesByPrefKey.get(prefKeyForTarget(dialogId, msgId));
    }

    public DossierNote getDossierNoteById(String id) {
        if (TextUtils.isEmpty(id)) {
            return null;
        }
        ensureInit();
        return notesById.get(id);
    }

    public String getDossierNote(long dialogId, int msgId) {
        DossierNote record = getDossierNoteRecord(dialogId, msgId);
        return record != null ? record.text : "";
    }

    public void setDossierNote(long dialogId, int msgId, String note) {
        DossierNote existing = getDossierNoteRecord(dialogId, msgId);
        saveMessageOrChatNote(
                dialogId,
                msgId,
                note,
                existing != null && existing.spoiler,
                existing != null ? existing.peerTitle : "",
                existing != null ? existing.authorName : "",
                existing != null ? existing.quotePreview : "",
                existing != null ? existing.secretChat : DialogObject.isEncryptedDialog(dialogId)
        );
    }

    public DossierNote saveMessageOrChatNote(
            long dialogId,
            int msgId,
            String noteText,
            boolean spoiler,
            String peerTitle,
            String authorName,
            String quotePreview,
            boolean secretChat
    ) {
        ensureInit();
        synchronized (stateLock) {
            String prefKey = prefKeyForTarget(dialogId, msgId);
            String trimmed = noteText != null ? noteText.trim() : "";
            DossierNote existing = notesByPrefKey.get(prefKey);
            if (TextUtils.isEmpty(trimmed)) {
                if (existing != null) {
                    deleteNoteById(existing.id);
                }
                return null;
            }
            int now = nowSec();
            String resolvedId = existing != null ? existing.id : idForTarget(dialogId, msgId);
            int createdAt = existing != null ? existing.createdAt : now;
            boolean pinned = existing != null && existing.pinned;
            String resolvedPeerTitle = !TextUtils.isEmpty(peerTitle) ? peerTitle : (existing != null ? existing.peerTitle : "");
            String resolvedAuthorName = !TextUtils.isEmpty(authorName) ? authorName : (existing != null ? existing.authorName : "");
            String resolvedQuote = secretChat
                    ? ""
                    : (!TextUtils.isEmpty(quotePreview) ? sanitizePreview(quotePreview) : (existing != null ? existing.quotePreview : ""));
            DossierNote updated = new DossierNote(
                    resolvedId,
                    prefKey,
                    dialogId,
                    msgId,
                    trimmed,
                    createdAt,
                    now,
                    spoiler,
                    pinned,
                    resolvedPeerTitle,
                    resolvedAuthorName,
                    resolvedQuote,
                    secretChat,
                    existing != null ? existing.mediaKind : MEDIA_NONE,
                    existing != null ? existing.localMediaPath : "",
                    existing != null ? existing.localThumbPath : "",
                    existing != null ? existing.serializedMediaBase64 : "",
                    existing != null ? existing.serializedEntitiesBase64 : "",
                    existing != null ? existing.fileName : "",
                    existing != null ? existing.mimeType : "",
                    existing != null ? existing.mediaDuration : 0,
                    existing != null ? existing.mediaSize : 0,
                    existing != null ? existing.mediaWidth : 0,
                    existing != null ? existing.mediaHeight : 0,
                    existing != null ? existing.groupedId : 0L
            );
            persistNoteLocked(updated);
            return updated;
        }
    }

    public DossierNote createStandaloneNote(String noteText, boolean spoiler) {
        return createRichStandaloneNote(
                noteText, "", spoiler,
                MEDIA_NONE, "", "", "", "", "", 0, 0, 0, 0, 0L
        );
    }

    public DossierNote createRichStandaloneNote(
            @Nullable String noteText,
            @Nullable String serializedEntitiesBase64,
            boolean spoiler,
            @Nullable String mediaKind,
            @Nullable String localMediaPath,
            @Nullable String localThumbPath,
            @Nullable String serializedMediaBase64,
            @Nullable String fileName,
            @Nullable String mimeType,
            int mediaDuration,
            int mediaSize,
            int mediaWidth,
            int mediaHeight,
            long groupedId
    ) {
        ensureInit();
        synchronized (stateLock) {
            String trimmed = noteText != null ? noteText.trim() : "";
            String resolvedKind = mediaKind != null ? mediaKind : MEDIA_NONE;
            if (TextUtils.isEmpty(trimmed) && TextUtils.isEmpty(resolvedKind)) {
                return null;
            }
            int now = nowSec();
            String id = "quick_" + System.currentTimeMillis() + "_" + quickSeq.getAndIncrement();
            String prefKey = PREFIX_DOSSIER + id;
            DossierNote note = new DossierNote(
                    id, prefKey, 0L, 0, trimmed, now, now, spoiler, false, "", "", "", false,
                    resolvedKind,
                    localMediaPath != null ? localMediaPath : "",
                    localThumbPath != null ? localThumbPath : "",
                    serializedMediaBase64 != null ? serializedMediaBase64 : "",
                    serializedEntitiesBase64 != null ? serializedEntitiesBase64 : "",
                    fileName != null ? fileName : "",
                    mimeType != null ? mimeType : "",
                    mediaDuration, mediaSize, mediaWidth, mediaHeight, groupedId
            );
            persistNoteLocked(note);
            return note;
        }
    }

    public DossierNote updateNoteById(String id, String newText, boolean spoiler) {
        return updateNoteById(id, newText, null, spoiler);
    }

    public DossierNote updateNoteById(String id, String newText, @Nullable String newEntitiesBase64, boolean spoiler) {
        ensureInit();
        if (TextUtils.isEmpty(id)) {
            return null;
        }
        synchronized (stateLock) {
            DossierNote existing = notesById.get(id);
            if (existing == null) {
                return null;
            }
            String trimmed = newText != null ? newText.trim() : "";
            if (TextUtils.isEmpty(trimmed) && !existing.hasMedia()) {
                deleteNoteById(id);
                return null;
            }
            DossierNote updated = existing.withUpdatedContent(trimmed, newEntitiesBase64, spoiler, true);
            persistNoteLocked(updated);
            return updated;
        }
    }

    public DossierNote toggleNoteSpoiler(String id) {
        ensureInit();
        synchronized (stateLock) {
            DossierNote existing = TextUtils.isEmpty(id) ? null : notesById.get(id);
            if (existing == null) {
                return null;
            }
            DossierNote updated = existing.withUpdatedContent(existing.text, existing.serializedEntitiesBase64, !existing.spoiler, false);
            persistNoteLocked(updated);
            return updated;
        }
    }

    public DossierNote toggleNotePinned(String id) {
        ensureInit();
        synchronized (stateLock) {
            DossierNote existing = TextUtils.isEmpty(id) ? null : notesById.get(id);
            if (existing == null) {
                return null;
            }
            DossierNote updated = existing.withPinned(!existing.pinned);
            persistNoteLocked(updated);
            return updated;
        }
    }

    public void deleteNotesByIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        ensureInit();
        boolean changed = false;
        synchronized (stateLock) {
            for (int i = 0; i < ids.size(); i++) {
                DossierNote removed = notesById.remove(ids.get(i));
                if (removed != null) {
                    notesByPrefKey.remove(removed.prefKey);
                    changed = true;
                }
            }
            if (changed) {
                persistVaultLocked();
            }
        }
        if (changed) {
            notifyNotesUpdated();
        }
    }

    public DossierNote deleteNoteById(String id) {
        ensureInit();
        if (TextUtils.isEmpty(id)) {
            return null;
        }
        DossierNote removed;
        synchronized (stateLock) {
            removed = notesById.remove(id);
            if (removed != null) {
                notesByPrefKey.remove(removed.prefKey);
                persistVaultLocked();
            }
        }
        if (removed != null) {
            notifyNotesUpdated();
        }
        return removed;
    }

    public void restoreNote(DossierNote note) {
        if (note == null || !note.hasContent()) {
            return;
        }
        ensureInit();
        synchronized (stateLock) {
            persistNoteLocked(note);
        }
    }

    public boolean hasDossierNote(long dialogId, int msgId) {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return false;
        }
        DossierNote record = getDossierNoteRecord(dialogId, msgId);
        return record != null && record.hasContent();
    }

    @Nullable
    public DossierNote getLatestPinnedNote() {
        ensureInit();
        DossierNote best = null;
        for (DossierNote note : notesById.values()) {
            if (note.pinned && note.hasContent()) {
                if (best == null || note.updatedAt > best.updatedAt || (note.updatedAt == best.updatedAt && note.createdAt > best.createdAt)) {
                    best = note;
                }
            }
        }
        return best;
    }

    public int getNotesCount() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return 0;
        }
        ensureInit();
        return notesById.size();
    }

    public int getEditHistoryMessagesCount() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return 0;
        }
        ensureInit();
        return editCache.size();
    }

    public List<DossierNote> getAllNotes() {
        return searchNotes(null, FILTER_ALL);
    }

    public List<DossierNote> searchNotes(String query, int filter) {
        ensureInit();
        String normalizedQuery = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        boolean hasQuery = !TextUtils.isEmpty(normalizedQuery);
        List<DossierNote> result = new ArrayList<>();
        for (DossierNote note : notesById.values()) {
            if (filter == FILTER_MESSAGES && note.isStandaloneNote()) {
                continue;
            } else if (filter == FILTER_STANDALONE && (!note.isStandaloneNote() || note.hasMedia())) {
                continue;
            } else if (filter == FILTER_SPOILER && !note.spoiler) {
                continue;
            } else if (filter == FILTER_MEDIA && !note.isMediaFilterGroup()) {
                continue;
            } else if (filter == FILTER_FILES && !note.isFilesFilterGroup()) {
                continue;
            } else if (filter == FILTER_VOICE && !note.isVoiceFilterGroup()) {
                continue;
            }
            if (hasQuery) {
                boolean matches = note.text.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                        || note.peerTitle.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                        || note.authorName.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                        || note.fileName.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                        || note.mediaKind.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                        || (!note.secretChat && note.quotePreview.toLowerCase(Locale.ROOT).contains(normalizedQuery));
                if (!matches) {
                    continue;
                }
            }
            result.add(note);
        }
        // Newest first so reverseLayout RecyclerView shows latest notes at the bottom like a Telegram chat.
        Collections.sort(result, new Comparator<DossierNote>() {
            @Override
            public int compare(DossierNote a, DossierNote b) {
                int byTime = Integer.compare(b.createdAt, a.createdAt);
                if (byTime != 0) {
                    return byTime;
                }
                return b.id.compareTo(a.id);
            }
        });
        return result;
    }

    public void clearEditHistory() {
        ensureInit();
        synchronized (stateLock) {
            pendingEdits.clear();
            editCache.clear();
            persistVaultLocked();
        }
    }

    public void clearDossierNotes() {
        ensureInit();
        synchronized (stateLock) {
            notesById.clear();
            notesByPrefKey.clear();
            persistVaultLocked();
        }
        cleanupAllMediaFilesNow();
        notifyNotesUpdated();
    }

    private void cleanupAllMediaFilesNow() {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                deleteDirectoryFilesQuietly(getNotesMediaDir());
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    public void clearAllVaultData() {
        ensureInit();
        synchronized (stateLock) {
            pendingEdits.clear();
            editCache.clear();
            notesById.clear();
            notesByPrefKey.clear();
            persistVaultLocked();
        }
        cleanupAllMediaFilesNow();
        notifyNotesUpdated();
    }

    public void wipeAllAccountData() {
        synchronized (stateLock) {
            wipeAccountStateLocked();
            initialized = false;
            warmupStarted = false;
        }
        notifyNotesUpdated();
    }

    private void wipeAccountStateLocked() {
        pendingEdits.clear();
        editCache.clear();
        notesById.clear();
        notesByPrefKey.clear();
        ownerUserId = 0L;
        if (ApplicationLoader.applicationContext != null) {
            synchronized (ioLock) {
                deleteKeyStoreAliasQuietly();
                File tmp = getVaultTempFile();
                if (tmp.exists()) {
                    tmp.delete();
                }
                File vaultFile = getVaultFile();
                if (vaultFile.exists()) {
                    vaultFile.delete();
                }
                deleteDirectoryFilesQuietly(getNotesMediaDir());
            }
        }
    }
}
