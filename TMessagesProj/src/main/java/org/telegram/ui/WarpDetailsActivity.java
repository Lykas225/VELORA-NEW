package org.telegram.ui;

import static org.telegram.messenger.ChagramStrings.tr;

import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.warp.WarpManager;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Map;

/** Live state of the in-app WARP tunnel; tapping a row copies its value. */
public class WarpDetailsActivity extends UniversalFragment {

    private static final int ID_SETTINGS = 100;
    private static final int ID_REFRESH = 101;

    private Map<String, String> info;
    private boolean visible;

    private final Runnable update = () -> {
        if (listView != null) {
            listView.adapter.update(true);
        }
    };

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!visible) {
                return;
            }
            WarpManager.getInstance().requestInfo(values -> {
                info = values;
                update.run();
            });
            update.run();
            AndroidUtilities.runOnUIThread(this, 3000);
        }
    };

    @Override
    public void onResume() {
        super.onResume();
        visible = true;
        WarpManager.getInstance().setListener(update);
        AndroidUtilities.cancelRunOnUIThread(poll);
        poll.run();
    }

    @Override
    public void onPause() {
        visible = false;
        AndroidUtilities.cancelRunOnUIThread(poll);
        WarpManager.getInstance().clearListener(update);
        super.onPause();
    }

    @Override
    protected CharSequence getTitle() {
        return tr("تفاصيل WARP", "WARP details");
    }

    private String value(String key) {
        String value = info == null ? null : info.get(key);
        return value == null || value.isEmpty() ? "—" : value;
    }

    private long number(String key) {
        try {
            return Long.parseLong(value(key));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void row(ArrayList<UItem> items, int id, String name, String value) {
        items.add(UItem.asButton(id, name, value));
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        WarpManager warp = WarpManager.getInstance();
        boolean up = warp.isUp();
        String status = warp.isBusy() ? tr("جارٍ الاتصال", "Connecting")
                : up ? tr("متصل", "Connected")
                : warp.isEnabled() ? tr("غير متصل", "Not connected") : tr("متوقف", "Off");
        row(items, 1, tr("الحالة", "Status"), status);
        if (warp.getError() != null) {
            items.add(UItem.asShadow(warp.getError()));
        }
        if (up) {
            long handshake = number("last_handshake_time_sec");
            row(items, 2, tr("عنوان IP الخارجي", "Exit IP"), value("ip"));
            row(items, 3, tr("مركز البيانات", "Data center"), value("colo"));
            row(items, 4, tr("الدولة", "Country"), value("loc"));
            row(items, 5, "WARP", value("warp"));
            row(items, 6, tr("زمن الاستجابة", "Latency"), info != null && info.containsKey("latency_ms") ? value("latency_ms") + " ms" : "—");
            row(items, 7, tr("الخادم", "Endpoint"), value("endpoint"));
            row(items, 8, tr("آخر مصافحة", "Last handshake"), handshake > 0 ? DateFormat.getTimeInstance().format(new Date(handshake * 1000)) : "—");
            row(items, 9, tr("المستلَم", "Received"), info == null ? "—" : AndroidUtilities.formatFileSize(number("rx_bytes")));
            row(items, 10, tr("المرسَل", "Sent"), info == null ? "—" : AndroidUtilities.formatFileSize(number("tx_bytes")));
        }
        row(items, 11, tr("المنفذ المحدد", "Chosen port"), String.valueOf(warp.getPort()));
        row(items, 12, "DNS", warp.getDns());
        row(items, 13, "MTU", String.valueOf(warp.getMtu()));
        if (!warp.getTunnelAddresses().isEmpty()) {
            row(items, 14, tr("عناوين النفق", "Tunnel addresses"), warp.getTunnelAddresses());
        }
        items.add(UItem.asShadow(tr("اضغط على أي سطر لنسخ قيمته. تتحدث القيم كل 3 ثوان.", "Tap a row to copy its value. Values refresh every 3 seconds.")));
        items.add(UItem.asButton(ID_REFRESH, R.drawable.msg_retry, tr("إعادة الاتصال", "Reconnect")));
        items.add(UItem.asButton(ID_SETTINGS, R.drawable.msg_settings, tr("إعدادات WARP", "WARP settings")));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_SETTINGS) {
            presentFragment(new WarpSettingsActivity());
        } else if (item.id == ID_REFRESH) {
            if (!WarpManager.getInstance().isBusy()) {
                info = null;
                WarpManager.getInstance().connect();
            }
        } else if (item.textValue != null) {
            AndroidUtilities.addToClipboard(item.textValue);
            BulletinFactory.of(this).createCopyBulletin(tr("تم النسخ", "Copied")).show();
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
