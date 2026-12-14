package org.telegram.ui;

import static org.telegram.messenger.ChagramStrings.tr;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.format.DateUtils;
import android.view.View;

import androidx.core.content.FileProvider;

import org.telegram.chagram.calls.CallRecorder;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Toggle automatic call recording and manage the saved files. */
public class CallRecordingsActivity extends UniversalFragment {

    private static final int ID_SWITCH = 1;
    private static final int ID_GROUPS = 2;
    private static final int FILE_BASE = 1000;

    @Override
    protected CharSequence getTitle() {
        return tr("تسجيل المكالمات", "Call recording");
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asCheck(ID_SWITCH, tr("تسجيل المكالمات تلقائياً", "Record calls automatically")).setChecked(CallRecorder.isEnabled()));
        items.add(UItem.asShadow(tr("يسجَّل الصوتان معاً بجودة عالية (AAC 48 كيلوهرتز، ستيريو) بلا VPN أو خادم، ويُحفظ على جهازك فقط.",
                "Both sides are mixed in high quality (48 kHz stereo AAC), with no VPN or server; saved on your device only.")));
        items.add(UItem.asCheck(ID_GROUPS, tr("تسجيل مكالمات المجموعات أيضاً", "Also record group calls")).setChecked(CallRecorder.recordsGroupCalls()));

        List<File> files = CallRecorder.recordings();
        items.add(UItem.asShadow(files.isEmpty() ? tr("لا توجد تسجيلات محفوظة بعد.", "No recordings saved yet.") : tr("التسجيلات المحفوظة", "Saved recordings")));
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            CharSequence subtitle = DateUtils.getRelativeTimeSpanString(f.lastModified()) + " · " + AndroidUtilities.formatFileSize(f.length());
            items.add(UItem.asButton(FILE_BASE + i, f.getName().replace(".m4a", ""), subtitle));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_SWITCH) {
            CallRecorder.setEnabled(!CallRecorder.isEnabled());
            listView.adapter.update(true);
        } else if (item.id == ID_GROUPS) {
            CallRecorder.setRecordsGroupCalls(!CallRecorder.recordsGroupCalls());
            listView.adapter.update(true);
        } else if (item.id >= FILE_BASE) {
            open(CallRecorder.recordings().get(item.id - FILE_BASE));
        }
    }

    private void open(File file) {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "audio/mp4");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(intent, file.getName()));
        } catch (Exception e) {
            FileLog.e(e);
            BulletinFactory.of(this).createErrorBulletin(tr("تعذر فتح الملف", "Couldn't open the file")).show();
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item.id < FILE_BASE) {
            return false;
        }
        File file = CallRecorder.recordings().get(item.id - FILE_BASE);
        Activity activity = getParentActivity();
        if (activity == null) {
            return false;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity, getResourceProvider());
        builder.setTitle(file.getName());
        builder.setItems(new CharSequence[]{
                tr("مشاركة", "Share"),
                tr("حذف", "Delete")
        }, (dialog, which) -> {
            if (which == 0) {
                share(file);
            } else {
                CallRecorder.delete(file);
                listView.adapter.update(true);
            }
        });
        builder.setNegativeButton(org.telegram.messenger.LocaleController.getString(R.string.Cancel), null);
        showDialog(builder.create());
        return true;
    }

    private void share(File file) {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("audio/mp4");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(intent, file.getName()));
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
