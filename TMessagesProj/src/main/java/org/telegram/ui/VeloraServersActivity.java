package org.telegram.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.VeloraBackup;
import org.telegram.messenger.VeloraServers;
import org.telegram.messenger.VeloraVless;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BackDrawable;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.List;

/** VLESS servers: list with ping, add by link / QR / subscription, encrypted backup. */
public class VeloraServersActivity extends BaseFragment {

    private static final int TYPE_SHADOW = 0, TYPE_TEXT = 1, TYPE_HEADER = 2, TYPE_INFO = 3;

    private RecyclerListView listView;
    private ListAdapter adapter;
    private List<VeloraServers.Entry> entries = new ArrayList<>();

    private int rowCount;
    private int serversHeaderRow, serversStartRow, emptyRow, measureRow, addRow, scanRow, serversShadowRow;
    private int subHeaderRow, subUrlRow, subRefreshRow, subInfoRow;
    private int backupHeaderRow, backupExportRow, backupImportRow, backupInfoRow;
    private boolean busy;
    private String subStatus = "";

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    private void updateRows() {
        entries = VeloraServers.list();
        rowCount = 0;
        serversHeaderRow = rowCount++;
        serversStartRow = rowCount;
        rowCount += entries.size();
        emptyRow = entries.isEmpty() ? rowCount++ : -1;
        measureRow = rowCount++;
        addRow = rowCount++;
        scanRow = rowCount++;
        serversShadowRow = rowCount++;
        subHeaderRow = rowCount++;
        subUrlRow = rowCount++;
        subRefreshRow = rowCount++;
        subInfoRow = rowCount++;
        backupHeaderRow = rowCount++;
        backupExportRow = rowCount++;
        backupImportRow = rowCount++;
        backupInfoRow = rowCount++;
    }

    private void refreshList() {
        updateRows();
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    @Override
    public boolean onFragmentCreate() {
        updateRows();
        return super.onFragmentCreate();
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        simpleActionBar.setBackButtonDrawable(new BackDrawable(false));
        simpleActionBar.setTitle("Серверы VLESS");
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        adapter = new ListAdapter(context);
        fragmentView = new FrameLayout(context);
        final FrameLayout frameLayout = (FrameLayout) fragmentView;

        listView = new RecyclerListView(context);
        listView.setSections();
        final DefaultItemAnimator itemAnimator = new DefaultItemAnimator();
        itemAnimator.setDurations(350);
        itemAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        itemAnimator.setDelayAnimations(false);
        itemAnimator.setSupportsChangeAnimations(false);
        listView.setItemAnimator(itemAnimator);
        listView.setSectionsDrawBackground(true);
        listView.setVerticalScrollBarEnabled(false);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        frameLayout.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP | Gravity.LEFT));
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> onRowClick(position));
        return fragmentView;
    }

    // ------------------------------------------------------------------ actions

    private void toast(String text) {
        if (getParentActivity() != null) {
            Toast.makeText(getParentActivity(), text, Toast.LENGTH_LONG).show();
        }
    }

    private final VeloraVless.Callback afterChange = (success, message) -> {
        toast(message);
        refreshList();
    };

    private void onRowClick(int position) {
        if (position >= serversStartRow && position < serversStartRow + entries.size()) {
            showServerMenu(position - serversStartRow);
        } else if (position == measureRow) {
            measure();
        } else if (position == addRow) {
            importFromClipboard();
        } else if (position == scanRow) {
            openScanner();
        } else if (position == subUrlRow) {
            askText("Адрес подписки", "https://…", VeloraServers.subscriptionUrl(), false, value -> {
                VeloraServers.setSubscriptionUrl(value);
                refreshList();
            });
        } else if (position == subRefreshRow) {
            refreshSubscription();
        } else if (position == backupExportRow) {
            exportBackup();
        } else if (position == backupImportRow) {
            importBackup();
        }
    }

    private void showServerMenu(int index) {
        if (getParentActivity() == null) {
            return;
        }
        final BottomSheet.Builder builder = new BottomSheet.Builder(getParentActivity());
        builder.setTitle(entries.get(index).name);
        builder.setItems(new CharSequence[]{"Использовать этот сервер", "Удалить"}, (dialog, which) -> {
            if (which == 0) {
                toast("Переключаю…");
                VeloraServers.use(index, afterChange);
            } else {
                VeloraServers.remove(index, afterChange);
                refreshList();
            }
        });
        showDialog(builder.create());
    }

    private void measure() {
        if (busy) {
            return;
        }
        busy = true;
        toast("Проверяю задержки…");
        VeloraServers.measureAll(() -> {
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
        }, () -> {
            busy = false;
            refreshList();
        });
    }

    private void refreshSubscription() {
        if (busy) {
            return;
        }
        busy = true;
        subStatus = "обновляю…";
        adapter.notifyItemChanged(subRefreshRow);
        VeloraServers.refreshSubscription((success, message) -> {
            busy = false;
            subStatus = success ? "обновлено" : "ошибка";
            toast(message);
            refreshList();
        });
    }

    private void importFromClipboard() {
        try {
            final ClipboardManager clipboard = (ClipboardManager) getParentActivity().getSystemService(Context.CLIPBOARD_SERVICE);
            final ClipData data = clipboard == null ? null : clipboard.getPrimaryClip();
            if (data == null || data.getItemCount() == 0) {
                toast("Буфер обмена пуст");
                return;
            }
            importText(String.valueOf(data.getItemAt(0).coerceToText(getParentActivity())));
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private void importText(String text) {
        final String error = VeloraServers.importText(text, afterChange);
        toast(error != null ? error : "Принято, подключаю…");
        refreshList();
    }

    private void openScanner() {
        final android.app.Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 23
                && activity.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{android.Manifest.permission.CAMERA}, ActionIntroActivity.CAMERA_PERMISSION_REQUEST_CODE);
            return;
        }
        CameraScanActivity.showAsSheet(this, false, CameraScanActivity.TYPE_QR, new CameraScanActivity.CameraScanActivityDelegate() {
            @Override
            public void didFindQr(String text) {
                importText(text);
            }

            @Override
            public String getSubtitleText() {
                return "Наведите камеру на QR-код с vless:// или адресом подписки";
            }
        });
    }

    @Override
    public void onRequestPermissionsResultFragment(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == ActionIntroActivity.CAMERA_PERMISSION_REQUEST_CODE && grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            openScanner();
        } else if (requestCode == ActionIntroActivity.CAMERA_PERMISSION_REQUEST_CODE) {
            toast("Для сканирования нужен доступ к камере");
        }
    }

    private interface TextCallback {
        void onText(String value);
    }

    private void askText(String title, String hint, String initial, boolean password, TextCallback callback) {
        if (getParentActivity() == null) {
            return;
        }
        final EditText input = new EditText(getParentActivity());
        input.setHint(hint);
        input.setText(initial == null ? "" : initial);
        input.setSingleLine(true);
        input.setInputType(password ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD) : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        final FrameLayout container = new FrameLayout(getParentActivity());
        container.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), 0);
        container.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        builder.setView(container);
        builder.setPositiveButton("ОК", (dialog, which) -> callback.onText(input.getText().toString().trim()));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void exportBackup() {
        askText("Пароль для копии", "придумайте пароль", "", true, password -> {
            if (password.length() < 6) {
                toast("Пароль слишком короткий (от 6 символов)");
                return;
            }
            new Thread(() -> {
                String result;
                try {
                    result = VeloraBackup.export(password);
                } catch (Throwable e) {
                    result = null;
                }
                final String blob = result;
                AndroidUtilities.runOnUIThread(() -> {
                    if (blob == null) {
                        toast("Не удалось создать копию");
                    } else {
                        AndroidUtilities.addToClipboard(blob);
                        toast("Зашифрованная копия скопирована. Сохраните её, например, в «Избранное»");
                    }
                });
            }, "velora-backup-export").start();
        });
    }

    private void importBackup() {
        try {
            final ClipboardManager clipboard = (ClipboardManager) getParentActivity().getSystemService(Context.CLIPBOARD_SERVICE);
            final ClipData data = clipboard == null ? null : clipboard.getPrimaryClip();
            final String text = data == null || data.getItemCount() == 0 ? "" : String.valueOf(data.getItemAt(0).coerceToText(getParentActivity()));
            if (!text.contains("VELORA1:")) {
                toast("Скопируйте копию VELORA в буфер обмена и повторите");
                return;
            }
            askText("Пароль от копии", "пароль", "", true, password -> new Thread(() -> {
                final String error = VeloraBackup.restore(text, password, afterChange);
                AndroidUtilities.runOnUIThread(() -> {
                    toast(error != null ? error : "Копия восстановлена, подключаю…");
                    refreshList();
                });
            }, "velora-backup-import").start());
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    // ------------------------------------------------------------------ adapter

    private String delayText(String link) {
        final long d = VeloraServers.delayOf(link);
        return d == -2 ? "—" : d < 0 ? "не отвечает" : d + " мс";
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {
        private final Context context;

        ListAdapter(Context context) {
            this.context = context;
        }

        @Override
        public int getItemCount() {
            return rowCount;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return holder.getItemViewType() == TYPE_TEXT;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getItemViewType(int position) {
            if (position == serversHeaderRow || position == subHeaderRow || position == backupHeaderRow) {
                return TYPE_HEADER;
            } else if (position == emptyRow || position == subInfoRow || position == backupInfoRow) {
                return TYPE_INFO;
            } else if (position == serversShadowRow) {
                return TYPE_SHADOW;
            }
            return TYPE_TEXT;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            final View view;
            switch (viewType) {
                case TYPE_SHADOW:
                    view = new ShadowSectionCell(context);
                    break;
                case TYPE_HEADER:
                    view = new HeaderCell(context);
                    ThemeBind.backgroundColor(view, Theme.key_windowBackgroundWhite);
                    break;
                case TYPE_INFO:
                    view = new TextInfoPrivacyCell(context);
                    break;
                case TYPE_TEXT:
                default:
                    view = new TextSettingsCell(context);
                    ThemeBind.backgroundColor(view, Theme.key_windowBackgroundWhite);
                    break;
            }
            view.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            switch (holder.getItemViewType()) {
                case TYPE_HEADER: {
                    final HeaderCell cell = (HeaderCell) holder.itemView;
                    cell.setText(position == serversHeaderRow ? "Серверы" : position == subHeaderRow ? "Подписка" : "Резервная копия");
                    break;
                }
                case TYPE_INFO: {
                    final TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                    if (position == emptyRow) {
                        cell.setText("Серверов пока нет. Добавьте ссылку vless://, отсканируйте QR или укажите адрес подписки.");
                    } else if (position == subInfoRow) {
                        cell.setText("Подписка даёт сразу много серверов. Приложение выберет самый быстрый и сменит сервер сам, если текущий перестанет отвечать. Список обновляется раз в 12 часов.");
                    } else {
                        cell.setText("Копия шифруется вашим паролем (AES-256). Без пароля её не прочитать, поэтому её можно хранить в «Избранном». Пароль не восстанавливается.");
                    }
                    break;
                }
                case TYPE_TEXT: {
                    final TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                    if (position >= serversStartRow && position < serversStartRow + entries.size()) {
                        final VeloraServers.Entry e = entries.get(position - serversStartRow);
                        final boolean active = e.link.equals(VeloraVless.activeRaw());
                        cell.setTextAndValue((active ? "✓ " : "") + e.name, delayText(e.link), true);
                    } else if (position == measureRow) {
                        cell.setText("Проверить задержки", true);
                    } else if (position == addRow) {
                        cell.setText("Добавить из буфера обмена", true);
                    } else if (position == scanRow) {
                        cell.setText("Сканировать QR-код", false);
                    } else if (position == subUrlRow) {
                        cell.setTextAndValue("Адрес подписки", VeloraServers.subscriptionHost(), true);
                    } else if (position == subRefreshRow) {
                        cell.setTextAndValue("Обновить подписку", subStatus, false);
                    } else if (position == backupExportRow) {
                        cell.setText("Скопировать зашифрованную копию", true);
                    } else if (position == backupImportRow) {
                        cell.setText("Восстановить из копии в буфере", false);
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }
}
