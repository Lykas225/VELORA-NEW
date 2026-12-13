package org.telegram.ui;

import static org.telegram.messenger.ChagramStrings.tr;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.View;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.warp.WarpManager;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

public class WarpSettingsActivity extends UniversalFragment {

    private static final int REQUEST_CONSENT = 9302;
    private static final int REQUEST_CONFIG = 9303;
    private static final int ID_SWITCH = 1;
    private static final int ID_PORT = 2;
    private static final int ID_IMPORT = 3;
    private static final int ID_RESET = 4;
    private static final int ID_PROXY = 5;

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
        WarpManager.getInstance().setListener(null);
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
            status = tr("النفق مفعّل لهذا التطبيق فقط.", "The tunnel is on, for this app only.");
        } else {
            status = tr("يمرر اتصال هذا التطبيق فقط عبر Cloudflare WARP. قد يكون WARP نفسه محظوراً في بعض الدول؛ جرّب منفذاً آخر.",
                    "Routes only this app through Cloudflare WARP. Some countries block WARP itself; try another port.");
        }
        items.add(UItem.asCheck(ID_SWITCH, tr("الاتصال عبر WARP", "Connect through WARP")).setChecked(warp.isUp()));
        items.add(UItem.asShadow(status));
        if (!warp.usesImportedConfig()) {
            items.add(UItem.asButton(ID_PORT, tr("المنفذ", "Port"), String.valueOf(warp.getPort())));
        }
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
            if (warp.isUp()) {
                warp.disconnect();
            } else {
                Intent consent = warp.consentIntent();
                if (consent != null) {
                    startActivityForResult(consent, REQUEST_CONSENT);
                } else {
                    warp.connect();
                }
            }
        } else if (item.id == ID_PORT) {
            warp.nextPort();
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
            if (warp.isUp()) {
                warp.disconnect();
            }
            presentFragment(new ProxyListActivity());
        }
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
        if (requestCode == REQUEST_CONSENT) {
            WarpManager.getInstance().connect();
        } else if (requestCode == REQUEST_CONFIG && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                WarpManager.getInstance().importConfig(ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri));
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }
}
