package org.telegram.ui;

import static org.telegram.messenger.ChagramStrings.tr;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.AppFont;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

public class FontSettingsActivity extends UniversalFragment {

    private static final int REQUEST_PICK = 9301;
    private static final int ID_PICK = 1;
    private static final int ID_DEFAULT = 2;
    private static final int ID_FIRST_FONT = 100;

    private ArrayList<String> fonts = new ArrayList<>();

    @Override
    protected CharSequence getTitle() {
        return tr("خط التطبيق", "App font");
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        fonts = AppFont.installed();
        String current = AppFont.currentName();
        items.add(UItem.asHeader(tr("الخط", "Font")));
        items.add(UItem.asRadio(ID_DEFAULT, tr("الخط الافتراضي", "Default font")).setChecked(current == null));
        for (int i = 0; i < fonts.size(); i++) {
            items.add(UItem.asRadio(ID_FIRST_FONT + i, fonts.get(i)).setChecked(fonts.get(i).equals(current)));
        }
        items.add(UItem.asButton(ID_PICK, tr("إضافة خط من ملفات الهاتف", "Add a font from your files")));
        items.add(UItem.asShadow(tr("يمكنك أيضاً الضغط على أي ملف خط ttf أو otf داخل المحادثات ليُطبَّق مباشرة.",
                "You can also tap any ttf or otf file in a chat to apply it.")));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_PICK) {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            try {
                startActivityForResult(intent, REQUEST_PICK);
            } catch (ActivityNotFoundException e) {
                FileLog.e(e);
            }
        } else if (item.id == ID_DEFAULT) {
            AppFont.apply(null);
        } else if (item.id >= ID_FIRST_FONT && item.id - ID_FIRST_FONT < fonts.size()) {
            if (!AppFont.apply(fonts.get(item.id - ID_FIRST_FONT))) {
                showError();
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_PICK || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        try {
            String name = null;
            try (Cursor cursor = ApplicationLoader.applicationContext.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    name = cursor.getString(0);
                }
            }
            if (!AppFont.install(ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri), name)) {
                showError();
            }
        } catch (Exception e) {
            FileLog.e(e);
            showError();
        }
    }

    private void showError() {
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext,
                tr("هذا الملف ليس خطاً صالحاً", "This file is not a valid font"), Toast.LENGTH_SHORT).show());
    }
}
