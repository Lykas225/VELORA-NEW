package org.telegram.ui.Velora;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.velora.VeloraTurnConfig;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.CacheControlActivity;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ListView.AdapterWithDiffUtils;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.Objects;

/**
 * VELORA. Экран раздела «VELORA».
 *
 * Написан в стиле этого форка (см. ArchiveSettingsActivity):
 * simpleActionBar, RecyclerListView, AdapterWithDiffUtils, TextCell / TextCheckCell.
 */
public class VeloraSettingsFragment extends BaseFragment {

    private RecyclerListView listView;
    private ListAdapter adapter;

    private final ArrayList<ItemInner> oldItems = new ArrayList<>(), items = new ArrayList<>();

    private static final int VIEW_TYPE_HEADER = 0;
    private static final int VIEW_TYPE_CHECK = 1;
    private static final int VIEW_TYPE_SHADOW = 2;
    private static final int VIEW_TYPE_TEXT = 3;

    private static final int ID_SCENARIO = 100;
    private static final int ID_QUIET_HOURS = 101;
    private static final int ID_QUIET_FAVORITES = 102;
    private static final int ID_COMPACT_NOTIFY = 103;
    private static final int ID_TILE = 104;
    private static final int ID_HUB = 105;
    private static final int ID_HUB_DOUBLE_TAP = 106;
    private static final int ID_FOLDERS_BOTTOM = 107;
    private static final int ID_HIDE_PREVIEW = 108;
    private static final int ID_COMPACT_DIVIDERS = 109;
    private static final int ID_QUICK_REPLIES = 110;
    private static final int ID_MESSAGE_MENU = 111;
    private static final int ID_PHOTO_QUALITY = 112;
    private static final int ID_CACHE = 113;
    private static final int ID_EXPORT = 114;
    private static final int ID_RESET = 115;
    private static final int ID_TURN_CONFIG = 116;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);

        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(LocaleController.getString(R.string.VeloraTitle));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        fragmentView = new FrameLayout(context);
        FrameLayout frameLayout = (FrameLayout) fragmentView;

        listView = new RecyclerListView(context);
        listView.setSections();
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false) {
            @Override
            public boolean supportsPredictiveItemAnimations() {
                return false;
            }
        });
        listView.setVerticalScrollBarEnabled(false);
        listView.setSectionsDrawBackground(true);
        listView.setLayoutAnimation(null);
        listView.setAdapter(adapter = new ListAdapter());
        DefaultItemAnimator itemAnimator = new DefaultItemAnimator();
        itemAnimator.setDurations(350);
        itemAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        itemAnimator.setDelayAnimations(false);
        itemAnimator.setSupportsChangeAnimations(false);
        listView.setItemAnimator(itemAnimator);
        frameLayout.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        listView.setOnItemClickListener((view, position) -> onItemClick(view, position));

        updateItems(false);
        return fragmentView;
    }

    // ---------- Действия ----------

    private void onItemClick(View view, int position) {
        if (position < 0 || position >= items.size()) {
            return;
        }
        final Context context = getContext();
        if (context == null) {
            return;
        }
        final ItemInner item = items.get(position);
        switch (item.id) {
            case ID_SCENARIO:
                showScenariosDialog(context);
                break;
            case ID_QUIET_HOURS:
                toggleCheck(view, context, VeloraConfig.QUIET_HOURS);
                break;
            case ID_QUIET_FAVORITES:
                toggleCheck(view, context, VeloraConfig.QUIET_ONLY_FAVORITES);
                break;
            case ID_COMPACT_NOTIFY:
                toggleCheck(view, context, VeloraConfig.COMPACT_NOTIFICATIONS);
                break;
            case ID_TILE:
                toggleCheck(view, context, VeloraConfig.QS_TILE);
                break;
            case ID_HUB:
                toggleCheck(view, context, VeloraConfig.HUB_ENABLED);
                break;
            case ID_HUB_DOUBLE_TAP:
                toggleCheck(view, context, VeloraConfig.HUB_DOUBLE_TAP);
                break;
            case ID_FOLDERS_BOTTOM:
                toggleCheck(view, context, VeloraConfig.FOLDERS_AT_BOTTOM);
                break;
            case ID_HIDE_PREVIEW:
                toggleCheck(view, context, VeloraConfig.HIDE_DIALOG_PREVIEW);
                break;
            case ID_COMPACT_DIVIDERS:
                toggleCheck(view, context, VeloraConfig.COMPACT_DIVIDERS);
                break;
            case ID_QUICK_REPLIES:
            case ID_MESSAGE_MENU:
            case ID_PHOTO_QUALITY:
                showSoon(context);
                break;
            case ID_CACHE:
                presentFragment(new CacheControlActivity());
                break;
            case ID_EXPORT: {
                String json = VeloraConfig.snapshot(context).toString();
                ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("VELORA", json));
                }
                Toast.makeText(context, LocaleController.getString(R.string.VeloraExportDone), Toast.LENGTH_SHORT).show();
                break;
            }
            case ID_TURN_CONFIG:
                showTurnConfigDialog(context);
                break;
            case ID_RESET:
                VeloraConfig.resetAll(context);
                VeloraApplier.apply(context);
                updateItems(true);
                Toast.makeText(context, LocaleController.getString(R.string.VeloraResetDone), Toast.LENGTH_SHORT).show();
                break;
            default:
                break;
        }
    }

    private void toggleCheck(View view, Context context, String key) {
        boolean value = !VeloraConfig.getBoolean(context, key, false);
        VeloraConfig.setBoolean(context, key, value);
        if (view instanceof TextCheckCell) {
            ((TextCheckCell) view).setChecked(value);
        }
        VeloraApplier.apply(context);
    }

    private void showScenariosDialog(Context context) {
        final String[] ids = VeloraScenarioManager.BUILT_IN;
        CharSequence[] titles = new CharSequence[ids.length];
        for (int i = 0; i < ids.length; i++) {
            titles[i] = VeloraScenarioManager.BUILT_IN_TITLES[i];
        }
        new AlertDialog.Builder(context)
                .setTitle(LocaleController.getString(R.string.VeloraSectionScenarios))
                .setItems(titles, (dialog, which) -> {
                    VeloraScenarioManager.apply(context, ids[which]);
                    updateItems(true);
                })
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show();
    }

    private void showSoon(Context context) {
        Toast.makeText(context, LocaleController.getString(R.string.VeloraSoon), Toast.LENGTH_SHORT).show();
    }

    private void showTurnConfigDialog(Context context) {
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        int horizontal = AndroidUtilities.dp(24);
        form.setPadding(horizontal, AndroidUtilities.dp(8), horizontal, 0);

        EditText host = new EditText(context);
        host.setSingleLine(true);
        host.setHint("TURN host (например, free.expressturn.com)");
        host.setText(VeloraTurnConfig.getHost());
        form.addView(host, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(48)));

        EditText port = new EditText(context);
        port.setSingleLine(true);
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        port.setHint("Порт (3478)");
        port.setText(String.valueOf(VeloraTurnConfig.getPort()));
        form.addView(port, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(48)));

        EditText username = new EditText(context);
        username.setSingleLine(true);
        username.setHint("TURN username");
        username.setText(VeloraTurnConfig.getUsername());
        form.addView(username, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(48)));

        EditText password = new EditText(context);
        password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setHint("TURN password (пусто — оставить прежний)");
        form.addView(password, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(48)));

        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle("TURN для личных звонков")
                .setView(form)
                .setPositiveButton(LocaleController.getString(R.string.Save), (d, which) -> {
                    String error = VeloraTurnConfig.save(host.getText().toString(),
                            port.getText().toString(), username.getText().toString(),
                            password.getText().toString());
                    if (error != null) {
                        Toast.makeText(context, error, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(context,
                                "TURN сохранён. Он будет использован в следующем личном звонке.",
                                Toast.LENGTH_LONG).show();
                        updateItems(true);
                    }
                })
                .setNeutralButton("Удалить", (d, which) -> {
                    VeloraTurnConfig.clear();
                    Toast.makeText(context, "TURN-настройки удалены.", Toast.LENGTH_SHORT).show();
                    updateItems(true);
                })
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create();
        dialog.show();
    }

    // ---------- Список ----------

    private boolean isChecked(Context context, int id) {
        switch (id) {
            case ID_QUIET_HOURS:
                return VeloraConfig.getBoolean(context, VeloraConfig.QUIET_HOURS, false);
            case ID_QUIET_FAVORITES:
                return VeloraConfig.getBoolean(context, VeloraConfig.QUIET_ONLY_FAVORITES, false);
            case ID_COMPACT_NOTIFY:
                return VeloraConfig.getBoolean(context, VeloraConfig.COMPACT_NOTIFICATIONS, false);
            case ID_TILE:
                return VeloraConfig.getBoolean(context, VeloraConfig.QS_TILE, false);
            case ID_HUB:
                return VeloraConfig.getBoolean(context, VeloraConfig.HUB_ENABLED, true);
            case ID_HUB_DOUBLE_TAP:
                return VeloraConfig.getBoolean(context, VeloraConfig.HUB_DOUBLE_TAP, true);
            case ID_FOLDERS_BOTTOM:
                return VeloraConfig.getBoolean(context, VeloraConfig.FOLDERS_AT_BOTTOM, false);
            case ID_HIDE_PREVIEW:
                return VeloraConfig.getBoolean(context, VeloraConfig.HIDE_DIALOG_PREVIEW, false);
            case ID_COMPACT_DIVIDERS:
                return VeloraConfig.getBoolean(context, VeloraConfig.COMPACT_DIVIDERS, false);
            default:
                return false;
        }
    }

    private void updateItems(boolean animated) {
        final Context context = getContext();
        if (context == null) {
            return;
        }
        oldItems.clear();
        oldItems.addAll(items);
        items.clear();

        items.add(new ItemInner(VIEW_TYPE_HEADER, 0, LocaleController.getString(R.string.VeloraSectionScenarios), null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_SCENARIO,
                LocaleController.getString(R.string.VeloraCurrentScenario),
                VeloraScenarioManager.getTitle(context, VeloraScenarioManager.getActive(context))));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 1, LocaleController.getString(R.string.VeloraScenariosInfo), null));

        items.add(new ItemInner(VIEW_TYPE_HEADER, 2, LocaleController.getString(R.string.VeloraSectionQuiet), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_QUIET_HOURS, LocaleController.getString(R.string.VeloraQuietHours), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_QUIET_FAVORITES, LocaleController.getString(R.string.VeloraQuietFavorites), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_COMPACT_NOTIFY, LocaleController.getString(R.string.VeloraCompactNotifications), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_TILE, LocaleController.getString(R.string.VeloraTile), null));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 3, LocaleController.getString(R.string.VeloraQuietInfo), null));

        items.add(new ItemInner(VIEW_TYPE_HEADER, 4, LocaleController.getString(R.string.VeloraSectionHub), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_HUB, LocaleController.getString(R.string.VeloraHubPanel), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_HUB_DOUBLE_TAP, LocaleController.getString(R.string.VeloraHubDoubleTap), null));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 5, LocaleController.getString(R.string.VeloraHubInfo), null));

        items.add(new ItemInner(VIEW_TYPE_HEADER, 6, LocaleController.getString(R.string.VeloraSectionAppearance), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_FOLDERS_BOTTOM, LocaleController.getString(R.string.VeloraFoldersBottom), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_HIDE_PREVIEW, LocaleController.getString(R.string.VeloraHidePreview), null));
        items.add(new ItemInner(VIEW_TYPE_CHECK, ID_COMPACT_DIVIDERS, LocaleController.getString(R.string.VeloraCompactDividers), null));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 7, LocaleController.getString(R.string.VeloraAppearanceInfo), null));

        items.add(new ItemInner(VIEW_TYPE_HEADER, 8, LocaleController.getString(R.string.VeloraSectionChats), null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_QUICK_REPLIES, LocaleController.getString(R.string.VeloraQuickReplies), null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_MESSAGE_MENU, LocaleController.getString(R.string.VeloraMessageMenu), null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_PHOTO_QUALITY, LocaleController.getString(R.string.VeloraPhotoQuality), null));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 9, LocaleController.getString(R.string.VeloraChatsInfo), null));

        items.add(new ItemInner(VIEW_TYPE_HEADER, 10, LocaleController.getString(R.string.VeloraSectionData), null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_CACHE, LocaleController.getString(R.string.VeloraCache), null));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 11, LocaleController.getString(R.string.VeloraCacheInfo), null));

        items.add(new ItemInner(VIEW_TYPE_HEADER, 12, LocaleController.getString(R.string.VeloraSectionAbout), null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_TURN_CONFIG, "TURN для личных звонков",
                VeloraTurnConfig.isConfigured() ? VeloraTurnConfig.describe() : "не настроен"));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 14,
                "Дополнительный TURN relay используется только в личных звонках по прямому UDP-маршруту. Учётные данные хранятся зашифрованными на устройстве.", null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_EXPORT, LocaleController.getString(R.string.VeloraExport), null));
        items.add(new ItemInner(VIEW_TYPE_TEXT, ID_RESET, LocaleController.getString(R.string.VeloraReset), null));
        items.add(new ItemInner(VIEW_TYPE_SHADOW, 13, LocaleController.getString(R.string.VeloraAboutInfo), null));

        if (adapter == null) {
            return;
        }
        if (animated) {
            adapter.setItems(oldItems, items);
        } else {
            adapter.notifyDataSetChanged();
        }
    }

    private static class ItemInner extends AdapterWithDiffUtils.Item {
        public CharSequence text;
        public CharSequence value;
        public int id;

        public ItemInner(int viewType, int id, CharSequence text, CharSequence value) {
            super(viewType, false);
            this.id = id;
            this.text = text;
            this.value = value;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            ItemInner item = (ItemInner) o;
            return id == item.id && Objects.equals(text, item.text) && Objects.equals(value, item.value);
        }
    }

    private class ListAdapter extends AdapterWithDiffUtils {

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view;
            if (viewType == VIEW_TYPE_HEADER) {
                view = new HeaderCell(getContext());
            } else if (viewType == VIEW_TYPE_CHECK) {
                view = new TextCheckCell(getContext());
            } else if (viewType == VIEW_TYPE_TEXT) {
                view = new TextCell(getContext());
            } else {
                view = new TextInfoPrivacyCell(getContext());
            }
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (position < 0 || position >= items.size()) {
                return;
            }
            ItemInner item = items.get(position);
            final boolean divider = position + 1 < items.size() && items.get(position + 1).viewType == item.viewType;
            if (holder.getItemViewType() == VIEW_TYPE_HEADER) {
                ((HeaderCell) holder.itemView).setText(item.text);
            } else if (holder.getItemViewType() == VIEW_TYPE_SHADOW) {
                TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                if (TextUtils.isEmpty(item.text)) {
                    cell.setFixedSize(12);
                    cell.setText(null);
                } else {
                    cell.setFixedSize(0);
                    cell.setText(item.text);
                }
            } else if (holder.getItemViewType() == VIEW_TYPE_CHECK) {
                ((TextCheckCell) holder.itemView).setTextAndCheck(item.text, isChecked(getContext(), item.id), divider);
            } else if (holder.getItemViewType() == VIEW_TYPE_TEXT) {
                TextCell cell = (TextCell) holder.itemView;
                if (item.value != null) {
                    cell.setTextAndValue(item.text, item.value, divider);
                } else {
                    cell.setText(item.text, divider);
                }
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return holder.getItemViewType() != VIEW_TYPE_SHADOW && holder.getItemViewType() != VIEW_TYPE_HEADER;
        }

        @Override
        public int getItemViewType(int position) {
            if (position < 0 || position >= items.size()) {
                return 0;
            }
            return items.get(position).viewType;
        }
    }

    @Nullable
    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }
}
