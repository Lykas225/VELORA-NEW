package org.telegram.ui;

import static org.telegram.messenger.ChagramStrings.tr;

import android.view.View;

import org.telegram.messenger.GhostMode;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

public class GhostSettingsActivity extends UniversalFragment {

    private static final String[] KEYS = {GhostMode.READ, GhostMode.TYPING, GhostMode.ONLINE, GhostMode.STORIES};

    @Override
    protected CharSequence getTitle() {
        return tr("وضع الشبح", "Ghost mode");
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        String[] titles = {
                tr("إخفاء قراءة الرسائل", "Don't send read receipts"),
                tr("إخفاء «يكتب الآن»", "Don't send typing"),
                tr("إخفاء الاتصال (متصل الآن)", "Don't show as online"),
                tr("مشاهدة القصص دون علم صاحبها", "View stories unseen")
        };
        for (int i = 0; i < KEYS.length; i++) {
            items.add(UItem.asCheck(i + 1, titles[i]).setChecked(GhostMode.isOn(KEYS[i])));
        }
        items.add(UItem.asShadow(tr("إرسال رسالة أو تفاعل قد يُظهرك متصلاً. شروط واجهة تلجرام تمنع إخفاء القراءة والاتصال، وقد يؤدي ذلك إلى حظر api_id.",
                "Sending a message or reacting may still show you online. Telegram's API terms forbid hiding read and online status; it can get the api_id banned.")));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id >= 1 && item.id <= KEYS.length) {
            GhostMode.toggle(KEYS[item.id - 1]);
            listView.adapter.update(true);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
