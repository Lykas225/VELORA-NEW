package org.telegram.messenger;

import android.os.Build;
import android.os.SystemClock;
import android.util.SparseArray;

import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

import java.io.File;
import java.util.ArrayList;

/**
 * Saves the files selected in shared media, downloading those not yet downloaded
 * (after SaveSelectedFilesHelper in wwgtr/android). Protected and self-destructing media is skipped.
 */
public class FileSaver {

    public static void save(BaseFragment fragment, SparseArray<MessageObject>[] selected) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        ArrayList<MessageObject> messages = new ArrayList<>();
        for (SparseArray<MessageObject> array : selected) {
            for (int i = 0; i < array.size(); i++) {
                MessageObject message = array.valueAt(i);
                if (isAllowed(message)) {
                    messages.add(message);
                }
            }
        }
        if (Build.VERSION.SDK_INT < 29 && fragment.getParentActivity().checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            fragment.getParentActivity().requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 4);
            return;
        }
        new Thread(() -> {
            int saved = 0;
            long deadline = SystemClock.elapsedRealtime() + 15 * 60 * 1000L;
            for (MessageObject message : messages) {
                try {
                    if (saveOne(message, deadline)) {
                        saved++;
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
            final int count = saved;
            AndroidUtilities.runOnUIThread(() -> {
                if (fragment.getParentActivity() == null) {
                    return;
                }
                if (count > 0) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.ic_download, ChagramStrings.tr("تم الحفظ: ", "Saved: ") + count).show();
                } else {
                    BulletinFactory.of(fragment).createErrorBulletin(ChagramStrings.tr("لا توجد ملفات يمكن حفظها", "Nothing could be saved")).show();
                }
            });
        }).start();
    }

    private static boolean isAllowed(MessageObject message) {
        TLRPC.Message owner = message.messageOwner;
        if (owner == null || owner.noforwards || owner.ttl != 0 || message.isSecretMedia()) {
            return false;
        }
        return !MessagesController.getInstance(message.currentAccount).isPeerNoForwards(message.getDialogId());
    }

    private static boolean saveOne(MessageObject message, long deadline) throws InterruptedException {
        TLRPC.Document document = message.getDocument();
        TLRPC.MessageMedia media = MessageObject.getMedia(message.messageOwner);
        FileLoader loader = FileLoader.getInstance(message.currentAccount);
        File file = loader.getPathToMessage(message.messageOwner);
        if (file == null || !file.exists()) {
            if (document != null) {
                loader.loadFile(document, message, FileLoader.PRIORITY_NORMAL, 0);
            } else if (media instanceof TLRPC.TL_messageMediaPhoto && media.photo != null) {
                TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, AndroidUtilities.getPhotoSize(true));
                loader.loadFile(ImageLocation.getForPhoto(size, media.photo), message, "jpg", FileLoader.PRIORITY_NORMAL, 0);
            } else {
                return false;
            }
            while ((file == null || !file.exists()) && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(500);
                file = loader.getPathToMessage(message.messageOwner);
            }
            if (file == null || !file.exists()) {
                return false;
            }
        }
        int type = document == null ? 0 : message.isVideo() ? 1 : 2;
        String name = document == null ? null : FileLoader.getDocumentFileName(document);
        if (name == null || name.isEmpty()) {
            name = file.getName();
        }
        if (Build.VERSION.SDK_INT >= 29) {
            return MediaController.saveFileInternal(type, file, name) != null;
        }
        final String path = file.getAbsolutePath();
        final String saveName = name;
        AndroidUtilities.runOnUIThread(() -> MediaController.saveFile(path, ApplicationLoader.applicationContext, type, saveName, document == null ? null : document.mime_type));
        return true;
    }
}
