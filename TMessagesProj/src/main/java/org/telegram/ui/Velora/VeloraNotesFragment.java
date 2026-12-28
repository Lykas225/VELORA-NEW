package org.telegram.ui.Velora;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class VeloraNotesFragment extends BaseFragment {
    private RecyclerListView listView;
    private ListAdapter adapter;
    private final ArrayList<VeloraNotesStore.Note> notes = new ArrayList<>();

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle("Локальные заметки");
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        fragmentView = new FrameLayout(context);
        fragmentView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        listView = new RecyclerListView(context);
        listView.setVerticalScrollBarEnabled(false);
        listView.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(context));
        listView.setAdapter(adapter = new ListAdapter());
        ((FrameLayout) fragmentView).addView(listView,
                LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        listView.setOnItemClickListener((view, position) -> {
            if (position == 0) {
                showEditor(null);
            } else if (position - 1 < notes.size()) {
                showEditor(notes.get(position - 1));
            }
        });
        listView.setOnItemLongClickListener((view, position) -> {
            if (position > 0 && position - 1 < notes.size()) {
                confirmDelete(notes.get(position - 1));
                return true;
            }
            return false;
        });
        updateList();
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        updateList();
    }

    private void updateList() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        notes.clear();
        notes.addAll(VeloraNotesStore.getNotes(context));
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private String preview(String body) {
        if (body == null || body.trim().isEmpty()) {
            return "Пустая заметка";
        }
        String value = body.replace('\n', ' ').replace('\r', ' ').trim();
        return value.length() > 90 ? value.substring(0, 87) + "…" : value;
    }

    private void showEditor(@Nullable VeloraNotesStore.Note note) {
        final Context context = getParentActivity();
        if (context == null) {
            return;
        }

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(8));

        EditText title = new EditText(context);
        title.setSingleLine(true);
        title.setTextSize(16);
        title.setHint("Название заметки");
        title.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        title.setText(note == null ? "" : note.title);
        content.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        EditText body = new EditText(context);
        body.setTextSize(16);
        body.setGravity(Gravity.TOP | Gravity.START);
        body.setHint("Текст заметки");
        body.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        body.setMinLines(7);
        body.setPadding(dp(12), dp(10), dp(12), dp(10));
        body.setText(note == null ? "" : note.body);
        content.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220)));

        final AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(note == null ? "Новая заметка" : "Редактирование заметки");
        builder.setView(content);
        builder.setPositiveButton("Сохранить", (dialog, which) -> {
            String savedId = VeloraNotesStore.save(context,
                    note == null ? null : note.id,
                    title.getText().toString(),
                    body.getText().toString());
            if (savedId == null) {
                Toast.makeText(context, "Не удалось сохранить заметку", Toast.LENGTH_LONG).show();
            } else {
                updateList();
            }
        });
        builder.setNegativeButton("Отмена", null);

        if (note != null) {
            TextView history = new TextView(context);
            history.setText("История версий (" + note.revisionCount + ")");
            history.setTextSize(14);
            history.setTextColor(0xff3988d6);
            history.setPadding(0, dp(12), 0, dp(8));
            history.setOnClickListener(v -> {
                AlertDialog dialog = (AlertDialog) v.getTag();
                if (dialog != null) {
                    dialog.dismiss();
                }
                showHistory(note);
            });
            content.addView(history, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView delete = new TextView(context);
            delete.setText("Удалить заметку");
            delete.setTextSize(14);
            delete.setTextColor(Color.RED);
            delete.setPadding(0, dp(8), 0, dp(8));
            delete.setOnClickListener(v -> {
                AlertDialog dialog = (AlertDialog) v.getTag();
                if (dialog != null) {
                    dialog.dismiss();
                }
                confirmDelete(note);
            });
            content.addView(delete, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        AlertDialog dialog = builder.create();
        if (note != null) {
            for (int i = 0; i < content.getChildCount(); i++) {
                View child = content.getChildAt(i);
                if (child instanceof TextView && child != title && child != body) {
                    child.setTag(dialog);
                }
            }
        }
        showDialog(dialog);
    }

    private void showHistory(VeloraNotesStore.Note note) {
        final Context context = getParentActivity();
        if (context == null) {
            return;
        }
        ArrayList<VeloraNotesStore.Revision> history = VeloraNotesStore.getHistory(context, note.id);
        if (history.isEmpty()) {
            Toast.makeText(context, "Для этой заметки пока нет сохранённых версий", Toast.LENGTH_SHORT).show();
            return;
        }

        CharSequence[] labels = new CharSequence[history.size()];
        SimpleDateFormat format = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
        for (int i = 0; i < history.size(); i++) {
            VeloraNotesStore.Revision revision = history.get(i);
            labels[i] = format.format(new Date(revision.savedAt)) + " · " + revision.title;
        }

        new AlertDialog.Builder(context)
                .setTitle("История версий")
                .setItems(labels, (dialog, which) -> new AlertDialog.Builder(context)
                        .setTitle("Восстановить версию?")
                        .setMessage(labels[which])
                        .setPositiveButton("Восстановить", (d, w) -> {
                            if (VeloraNotesStore.restoreRevision(context, note.id, which)) {
                                updateList();
                                Toast.makeText(context, "Версия восстановлена", Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(context, "Не удалось восстановить версию", Toast.LENGTH_LONG).show();
                            }
                        })
                        .setNegativeButton("Отмена", null)
                        .show())
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void confirmDelete(VeloraNotesStore.Note note) {
        final Context context = getParentActivity();
        if (context == null) {
            return;
        }
        new AlertDialog.Builder(context)
                .setTitle("Удалить заметку?")
                .setMessage(note.title)
                .setPositiveButton("Удалить", (dialog, which) -> {
                    VeloraNotesStore.delete(context, note.id);
                    updateList();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {
        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            TextCell cell = new TextCell(parent.getContext());
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            TextCell cell = (TextCell) holder.itemView;
            boolean divider = position + 1 < getItemCount();
            if (position == 0) {
                cell.setTextAndValue("Создать заметку", "Сохранить только на этом устройстве", divider);
            } else {
                VeloraNotesStore.Note note = notes.get(position - 1);
                cell.setTextAndValue(note.title, preview(note.body), divider);
            }
        }

        @Override
        public int getItemCount() {
            return notes.size() + 1;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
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
