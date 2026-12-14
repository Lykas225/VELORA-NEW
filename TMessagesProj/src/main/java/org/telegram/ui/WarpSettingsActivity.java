package org.telegram.ui;

import static org.telegram.messenger.ChagramStrings.tr;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.warp.WarpManager;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;
import java.util.function.Consumer;

public class WarpSettingsActivity extends UniversalFragment {

    private static final int REQUEST_CONFIG = 9303;
    private static final int ID_SWITCH = 1;
    private static final int ID_PORT = 2;
    private static final int ID_IMPORT = 3;
    private static final int ID_RESET = 4;
    private static final int ID_PROXY = 5;
    private static final int ID_ENDPOINT = 6;
    private static final int ID_DNS = 7;
    private static final int ID_MTU = 8;

    private final Runnable update = () -> {
        if (listView != null) {
            listView.adapter.update(true);
        }
    };

    @Override
    public boolean onFragmentCreate() {
        WarpManager.getInstance().setListener(update);
        return super.onFragmentCreate();
    }

    @Override
    public void onResume() {
        super.onResume();
        WarpManager.getInstance().setListener(update);
        update.run();
    }

    @Override
    public void onFragmentDestroy() {
        WarpManager.getInstance().clearListener(update);
        super.onFragmentDestroy();
    }

    @Override
    protected CharSequence getTitle() {
        return "WARP";
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        WarpManager warp = WarpManager.getInstance();
        String status;
        if (warp.isBusy()) {
            status = tr("جارٍ الاتصال…", "Connecting…");
        } else if (warp.getError() != null) {
            status = tr("تعذر التنفيذ: ", "Failed: ") + warp.getError();
        } else if (warp.isUp()) {
            status = tr("متصل. اتصال تلجرام في هذا التطبيق يمر عبر WARP، دون VPN على الجهاز.", "Connected. Telegram in this app goes through WARP, without a device VPN.");
        } else {
            status = tr("يعمل تلقائياً داخل التطبيق فقط، دون VPN على الجهاز. لا يشمل المكالمات وصفحات الويب.",
                    "Works automatically inside this app only, without a device VPN. Calls and web pages are not covered.");
        }
        items.add(UItem.asCheck(ID_SWITCH, tr("WARP تلقائياً داخل التطبيق", "Automatic in-app WARP")).setChecked(warp.isEnabled()));
        items.add(UItem.asShadow(status));
        if (!warp.usesImportedConfig()) {
            items.add(UItem.asButton(ID_PORT, tr("المنفذ", "Port"), String.valueOf(warp.getPort())));
        }
        items.add(UItem.asButton(ID_ENDPOINT, tr("الخادم (endpoint)", "Endpoint"), warp.getEndpoint().isEmpty() ? tr("تلقائي", "Auto") : warp.getEndpoint()));
        items.add(UItem.asButton(ID_DNS, "DNS", warp.getDns()));
        items.add(UItem.asButton(ID_MTU, "MTU", String.valueOf(warp.getMtu())));
        items.add(UItem.asButton(ID_IMPORT, tr("استيراد ملف WireGuard (.conf)", "Import a WireGuard .conf"),
                warp.usesImportedConfig() ? tr("مُستورد", "Imported") : ""));
        items.add(UItem.asButton(ID_RESET, tr("إعادة ضبط WARP", "Reset WARP")));
        items.add(UItem.asShadow(tr("بالتشغيل أنت توافق على شروط خدمة Cloudflare WARP.", "By turning it on you accept the Cloudflare WARP terms of service.")));
        items.add(UItem.asButton(ID_PROXY, tr("بروكسي يدوي (بديل)", "Manual proxy (fallback)")));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        WarpManager warp = WarpManager.getInstance();
        if (warp.isBusy()) {
            return;
        }
        if (item.id == ID_SWITCH) {
            if (warp.isEnabled()) {
                warp.disconnect();
            } else {
                warp.connect();
            }
        } else if (item.id == ID_PORT) {
            warp.nextPort();
        } else if (item.id == ID_ENDPOINT) {
            edit(tr("الخادم host:port (فارغ = تلقائي)", "Endpoint host:port (empty = auto)"), warp.getEndpoint(), warp::setEndpoint);
        } else if (item.id == ID_DNS) {
            edit("DNS", warp.getDns(), warp::setDns);
        } else if (item.id == ID_MTU) {
            edit("MTU", String.valueOf(warp.getMtu()), value -> {
                try {
                    warp.setMtu(Integer.parseInt(value.trim()));
                } catch (NumberFormatException e) {
                    FileLog.e(e);
                }
            });
        } else if (item.id == ID_IMPORT) {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            try {
                startActivityForResult(intent, REQUEST_CONFIG);
            } catch (ActivityNotFoundException e) {
                FileLog.e(e);
            }
        } else if (item.id == ID_RESET) {
            warp.reset();
        } else if (item.id == ID_PROXY) {
            if (warp.isEnabled()) {
                warp.disconnect();
            }
            presentFragment(new ProxyListActivity());
        }
    }

    private void edit(String title, String current, Consumer<String> save) {
        Activity context = getParentActivity();
        if (context == null) {
            return;
        }
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setText(current);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        LinearLayout layout = new LinearLayout(context);
        layout.setPadding(AndroidUtilities.dp(20), 0, AndroidUtilities.dp(20), 0);
        layout.addView(input, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(title);
        builder.setView(layout);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), (dialog, which) -> {
            save.accept(input.getText().toString());
            update.run();
        });
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK) {
            return;
        }
        if (requestCode == REQUEST_CONFIG && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                WarpManager.getInstance().importConfig(ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri));
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }
}
