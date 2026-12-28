package org.telegram.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.VeloraIconSchedule;
import org.telegram.messenger.VeloraRoute;
import org.telegram.messenger.VeloraServers;
import org.telegram.messenger.VeloraUpdater;
import org.telegram.messenger.VeloraVless;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BackDrawable;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.ShadowSectionCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

/** VELORA's own settings: connection route and self-test, automatic switching, icon schedule, updates. */
public class VeloraSettingsActivity extends BaseFragment {

    private RecyclerListView listView;
    private ListAdapter adapter;

    private int rowCount;
    private int connHeaderRow, routeRow, testRow, proxiesRow, serversRow, rotationRow, connInfoRow;
    private int lookHeaderRow, iconRow, lookShadowRow;
    private int voiceHeaderRow, voiceRow, voiceInfoRow;
    private int updHeaderRow, versionRow, updateRow, updInfoRow;

    private String routeText = "…";
    private String updateText = "";
    private boolean busy;

    private void updateRows() {
        rowCount = 0;
        connHeaderRow = rowCount++;
        routeRow = rowCount++;
        testRow = rowCount++;
        proxiesRow = rowCount++;
        serversRow = rowCount++;
        rotationRow = rowCount++;
        connInfoRow = rowCount++;
        lookHeaderRow = rowCount++;
        iconRow = rowCount++;
        lookShadowRow = rowCount++;
        voiceHeaderRow = rowCount++;
        voiceRow = rowCount++;
        voiceInfoRow = rowCount++;
        updHeaderRow = rowCount++;
        versionRow = rowCount++;
        updateRow = rowCount++;
        updInfoRow = rowCount++;
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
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
        simpleActionBar.setTitle("VELORA");
        if (parentLayout != null && parentLayout.isLayersLayout()) {
            simpleActionBar.setOccupyStatusBar(false);
        }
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
        // RecyclerListView has no item animator by default: create one (same as the other settings screens)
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
        listView.setOnItemClickListener((view, position) -> {
            if (position == routeRow) {
                refreshRoute();
            } else if (position == testRow) {
                runTest();
            } else if (position == proxiesRow) {
                presentFragment(new ProxyListActivity());
            } else if (position == serversRow) {
                presentFragment(new VeloraServersActivity());
            } else if (position == rotationRow) {
                SharedConfig.proxyRotationEnabled = !SharedConfig.proxyRotationEnabled;
                SharedConfig.saveConfig();
                ((TextCheckCell) view).setChecked(SharedConfig.proxyRotationEnabled);
            } else if (position == iconRow) {
                final boolean auto = !VeloraIconSchedule.isAuto();
                VeloraIconSchedule.setAuto(auto);
                ((TextCheckCell) view).setChecked(auto);
            } else if (position == voiceRow) {
                final boolean on = !org.telegram.messenger.VeloraAudioFx.isEnabled();
                org.telegram.messenger.VeloraAudioFx.setEnabled(on);
                ((TextCheckCell) view).setChecked(on);
            } else if (position == updateRow) {
                checkUpdates();
            }
        });
        refreshRoute();
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (adapter != null) {
            refreshRoute();
        }
    }

    private void notifyRow(int row) {
        if (adapter != null) {
            adapter.notifyItemChanged(row);
        }
    }

    private void refreshRoute() {
        try {
            routeText = VeloraRoute.describe(currentAccount);
        } catch (Throwable e) {
            routeText = "нет данных";
            org.telegram.messenger.FileLog.e(e);
        }
        notifyRow(routeRow);
        if ("VLESS".equals(VeloraRoute.routeKind()) && VeloraVless.isRunning()) {
            new Thread(() -> {
                final long ms = VeloraVless.measureDelay();
                AndroidUtilities.runOnUIThread(() -> {
                    if (ms >= 0) {
                        routeText = VeloraRoute.describe(currentAccount) + " · " + ms + " мс";
                        notifyRow(routeRow);
                    }
                });
            }, "velora-route-delay").start();
        }
    }

    private void runTest() {
        if (busy || getParentActivity() == null) {
            return;
        }
        busy = true;
        Toast.makeText(getParentActivity(), "Проверяю соединение…", Toast.LENGTH_SHORT).show();
        VeloraRoute.runDiagnostics(currentAccount, report -> {
            busy = false;
            if (getParentActivity() == null) {
                return;
            }
            final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
            builder.setTitle("Проверка соединения");
            builder.setMessage(report);
            builder.setPositiveButton("Скопировать", (dialog, which) -> AndroidUtilities.addToClipboard(report));
            builder.setNegativeButton("Закрыть", null);
            showDialog(builder.create());
            refreshRoute();
        });
    }

    private void checkUpdates() {
        if (busy || getParentActivity() == null) {
            return;
        }
        busy = true;
        updateText = "проверяю…";
        notifyRow(updateRow);
        VeloraUpdater.check((info, error) -> {
            busy = false;
            if (error != null) {
                updateText = "не удалось: " + error;
            } else if (info == null) {
                updateText = "у вас последняя версия";
            } else {
                updateText = "доступна сборка " + info.build;
                showUpdateDialog(info);
            }
            notifyRow(updateRow);
        });
    }

    private void showUpdateDialog(VeloraUpdater.Info info) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Доступна новая сборка " + info.build);
        final String notes = info.notes == null ? "" : info.notes.trim();
        builder.setMessage((notes.isEmpty() ? info.name : notes) + "\n\nРазмер: " + (info.size / (1024 * 1024)) + " МБ");
        builder.setPositiveButton("Скачать и установить", (dialog, which) -> {
            busy = true;
            updateText = "загрузка 0%";
            notifyRow(updateRow);
            VeloraUpdater.downloadAndInstall(getParentActivity(), info, new VeloraUpdater.DownloadCallback() {
                @Override
                public void onProgress(int percent) {
                    updateText = "загрузка " + percent + "%";
                    notifyRow(updateRow);
                }

                @Override
                public void onDone(String error) {
                    busy = false;
                    updateText = error == null ? "загружено, подтвердите установку" : "ошибка: " + error;
                    notifyRow(updateRow);
                }
            });
        });
        builder.setNegativeButton("Позже", null);
        showDialog(builder.create());
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {
        private static final int TYPE_SHADOW = 0, TYPE_TEXT = 1, TYPE_HEADER = 2, TYPE_CHECK = 3, TYPE_INFO = 4;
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
            final int type = holder.getItemViewType();
            return type == TYPE_TEXT || type == TYPE_CHECK;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getItemViewType(int position) {
            if (position == connHeaderRow || position == lookHeaderRow || position == updHeaderRow || position == voiceHeaderRow) {
                return TYPE_HEADER;
            } else if (position == rotationRow || position == iconRow || position == voiceRow) {
                return TYPE_CHECK;
            } else if (position == connInfoRow || position == updInfoRow || position == voiceInfoRow) {
                return TYPE_INFO;
            } else if (position == lookShadowRow) {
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
                case TYPE_CHECK:
                    view = new TextCheckCell(context);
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
                    cell.setText(position == connHeaderRow ? "Подключение" : position == lookHeaderRow ? "Внешний вид" : position == voiceHeaderRow ? "Голосовые сообщения" : "Обновления");
                    break;
                }
                case TYPE_CHECK: {
                    final TextCheckCell cell = (TextCheckCell) holder.itemView;
                    if (position == rotationRow) {
                        cell.setTextAndCheck("Автопереключение маршрутов", SharedConfig.proxyRotationEnabled, true);
                    } else if (position == voiceRow) {
                        cell.setTextAndCheck("Шумоподавление при записи", org.telegram.messenger.VeloraAudioFx.isEnabled(), false);
                    } else {
                        cell.setTextAndCheck("Менять иконку днём и ночью", VeloraIconSchedule.isAuto(), false);
                    }
                    break;
                }
                case TYPE_INFO: {
                    final TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                    if (position == voiceInfoRow) {
                        cell.setText("Приглушает фоновый шум при записи голосовых: работает и с микрофоном телефона, и с гарнитурой. "
                                + "Действует на следующую запись.");
                    } else if (position == connInfoRow) {
                        cell.setText("Если выбранный маршрут перестаёт отвечать, приложение само переключится на другой из списка. "
                                + "Туннель VLESS проверяется каждые 30 секунд и перезапускается при сбое.");
                    } else {
                        cell.setText("Обновления берутся из раздела Releases проекта на GitHub. Android установит сборку только если она подписана тем же ключом, что и текущая.");
                    }
                    break;
                }
                case TYPE_TEXT: {
                    final TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                    if (position == routeRow) {
                        cell.setTextAndValue("Маршрут", routeText, true);
                    } else if (position == testRow) {
                        cell.setText("Проверить соединение", true);
                    } else if (position == proxiesRow) {
                        cell.setText("Прокси и VLESS-туннель", true);
                    } else if (position == serversRow) {
                        cell.setTextAndValue("Серверы VLESS и подписка", String.valueOf(VeloraServers.list().size()), true);
                    } else if (position == versionRow) {
                        cell.setTextAndValue("Версия", "сборка " + VeloraUpdater.currentBuild(), true);
                    } else if (position == updateRow) {
                        cell.setTextAndValue("Проверить обновления", updateText, false);
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }
}
