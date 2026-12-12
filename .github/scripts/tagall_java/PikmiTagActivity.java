package org.telegram.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.PikmiTagAll;
import org.telegram.messenger.PikmiTagNative;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

/** Тегалка одного чата: отдельно экран запуска и экран настроек. */
public class PikmiTagActivity extends BaseFragment {

    private static final int ROW_ENABLED = 0;
    private static final int ROW_PER = 1;
    private static final int ROW_DELAY = 2;
    private static final int ROW_TEXT = 3;
    private static final int ROW_RUN = 4;
    private static final int ROW_INFO = 5;
    private static final int ROW_STATUS = 6;
    private static final int ROW_OPEN_SETTINGS = 7;

    private static final int[] SETTINGS_ROWS = {ROW_ENABLED, ROW_PER, ROW_DELAY, ROW_TEXT, ROW_INFO};
    private static final int[] LAUNCH_ROWS = {ROW_STATUS, ROW_RUN, ROW_OPEN_SETTINGS, ROW_INFO};

    private final long dialogId;
    private final int threadId;
    private final boolean settings;
    private ListAdapter adapter;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            if (adapter != null) {
                adapter.notifyDataSetChanged();
                AndroidUtilities.runOnUIThread(this, 1000);
            }
        }
    };

    public PikmiTagActivity(long dialogId, int threadId, boolean settings) {
        this.settings = settings;
        this.dialogId = dialogId;
        this.threadId = threadId;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(settings ? "Настройки тегалки" : "Тегалка");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        fragmentView = frame;

        RecyclerListView listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setItemAnimator(null);
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        adapter = new ListAdapter(context);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, index) -> {
            int position = rows()[index];
            String key = PikmiTagAll.key(currentAccount, dialogId);
            if (position == ROW_ENABLED) {
                boolean value = !PikmiTagAll.isEnabled(currentAccount, dialogId);
                PikmiTagAll.setEnabled(currentAccount, dialogId, value);
                ((TextCheckCell) view).setChecked(value);
            } else if (position == ROW_PER) {
                int per = PikmiTagAll.prefs().getInt("per_" + key, 0);
                edit("Людей в сообщении (1–50)", per > 0 ? String.valueOf(per) : "5", value -> {
                    JSONObject args = parse("-n " + value.trim());
                    if (args != null) {
                        PikmiTagAll.prefs().edit().putInt("per_" + key, args.optInt("per")).apply();
                    }
                });
            } else if (position == ROW_DELAY) {
                edit("Пауза в секундах, например 2-6", delayText(key), value -> {
                    JSONObject args = parse("-d " + value.replace(" ", ""));
                    if (args != null) {
                        PikmiTagAll.prefs().edit().putLong("min_" + key, args.optLong("min_ms"))
                                .putLong("max_" + key, args.optLong("max_ms")).apply();
                    }
                });
            } else if (position == ROW_TEXT) {
                edit("Текст перед тегами", PikmiTagAll.prefs().getString("text_" + key, ""), value -> {
                    if (value.trim().length() > 500) {
                        toast("Не больше 500 символов");
                    } else {
                        PikmiTagAll.prefs().edit().putString("text_" + key, value.trim()).apply();
                    }
                });
            } else if (position == ROW_RUN) {
                if (PikmiTagAll.job(currentAccount, dialogId) != null) {
                    PikmiTagAll.stop(currentAccount, dialogId);
                } else if (PikmiTagAll.isEnabled(currentAccount, dialogId)) {
                    PikmiTagAll.start(currentAccount, dialogId, threadId);
                } else {
                    toast("Сначала включите тегалку в настройках");
                }
            } else if (position == ROW_OPEN_SETTINGS) {
                presentFragment(new PikmiTagActivity(dialogId, threadId, true));
            }
            adapter.notifyDataSetChanged();
        });
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        AndroidUtilities.cancelRunOnUIThread(refresh);
        refresh.run();
    }

    @Override
    public void onPause() {
        super.onPause();
        AndroidUtilities.cancelRunOnUIThread(refresh);
    }

    private int[] rows() {
        return settings ? SETTINGS_ROWS : LAUNCH_ROWS;
    }

    private interface Result {
        void apply(String value);
    }

    private void edit(String title, String current, Result result) {
        if (getParentActivity() == null) {
            return;
        }
        EditText input = new EditText(getParentActivity());
        input.setText(current);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setSelection(input.length());
        FrameLayout container = new FrameLayout(getParentActivity());
        container.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 20, 0, 20, 0));
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        builder.setView(container);
        builder.setPositiveButton("OK", (dialog, which) -> {
            result.apply(input.getText().toString());
            adapter.notifyDataSetChanged();
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private JSONObject parse(String body) {
        if (!PikmiTagNative.load()) {
            toast("Тегалка недоступна: не загрузилась библиотека");
            return null;
        }
        try {
            JSONObject parsed = new JSONObject(PikmiTagNative.parse(body));
            if (parsed.has("error")) {
                toast(parsed.getString("error"));
                return null;
            }
            return parsed.getJSONObject("args");
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    private String delayText(String key) {
        long min = PikmiTagAll.prefs().getLong("min_" + key, 1500);
        long max = PikmiTagAll.prefs().getLong("max_" + key, 4000);
        return seconds(min) + (min == max ? "" : "-" + seconds(max));
    }

    private static String seconds(long ms) {
        return ms % 1000 == 0 ? String.valueOf(ms / 1000) : String.valueOf(ms / 1000.0);
    }

    private void toast(String text) {
        if (getParentActivity() != null) {
            Toast.makeText(getParentActivity(), text, Toast.LENGTH_LONG).show();
        }
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {
        private final Context context;

        ListAdapter(Context context) {
            this.context = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int type = holder.getItemViewType();
            return type != 2 && rows()[holder.getAdapterPosition()] != ROW_STATUS;
        }

        @Override
        public int getItemCount() {
            return rows().length;
        }

        @Override
        public int getItemViewType(int position) {
            int row = rows()[position];
            return row == ROW_ENABLED ? 0 : row == ROW_INFO ? 2 : 1;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view = viewType == 0 ? new TextCheckCell(context)
                    : viewType == 1 ? new TextSettingsCell(context) : new TextInfoPrivacyCell(context);
            if (viewType != 2) {
                view.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            }
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int index) {
            int position = rows()[index];
            String key = PikmiTagAll.key(currentAccount, dialogId);
            if (position == ROW_ENABLED) {
                ((TextCheckCell) holder.itemView).setTextAndCheck("Включить в этом чате", PikmiTagAll.isEnabled(currentAccount, dialogId), true);
            } else if (position == ROW_INFO) {
                ((TextInfoPrivacyCell) holder.itemView).setText(settings
                        ? "Настройки действуют только в этом чате. Частые массовые теги Telegram может счесть спамом."
                        : "Участники тегаются в случайном порядке. Теги продолжаются, даже если закрыть этот экран.");
            } else {
                TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                if (position == ROW_PER) {
                    int per = PikmiTagAll.prefs().getInt("per_" + key, 0);
                    cell.setTextAndValue("Людей в сообщении", String.valueOf(per > 0 ? per : 5), true);
                } else if (position == ROW_DELAY) {
                    cell.setTextAndValue("Пауза, с", delayText(key), true);
                } else if (position == ROW_TEXT) {
                    String text = PikmiTagAll.prefs().getString("text_" + key, "");
                    cell.setTextAndValue("Текст", text.length() == 0 ? "нет" : text.length() > 20 ? text.substring(0, 20) + "…" : text, true);
                } else if (position == ROW_OPEN_SETTINGS) {
                    cell.setText("Настройки тегалки", false);
                } else {
                    PikmiTagAll.Job job = PikmiTagAll.job(currentAccount, dialogId);
                    if (position == ROW_STATUS) {
                        String status = !PikmiTagAll.isEnabled(currentAccount, dialogId) ? "выключена"
                                : job == null ? "не запущены" : job.total == 0 ? "собираю участников" : job.sent + " из " + job.total;
                        cell.setTextAndValue("Теги", status, true);
                    } else {
                        cell.setText(job == null ? "Запустить" : "Остановить", true);
                    }
                }
            }
        }
    }
}
