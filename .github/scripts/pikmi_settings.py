#!/usr/bin/env python3
"""Раздел "Настройки Pikmi" в настройках клиента:

- уведомления без задержки для выбранных аккаунтов: их соединения не засыпают в фоне,
  они запускаются первыми, а служба уведомлений становится foreground-службой;
- полноэкранный режим (скрывает верхнюю и нижнюю системные панели).

Запускать ПОСЛЕДНИМ из патчей (после pikmi_accounts.py и pikmi_ghost.py). Идемпотентен.
"""
import sys
from pathlib import Path

ROOT = Path("TMessagesProj/src/main")
J = ROOT / "java/org/telegram"
MARK = "PG_SETTINGS"

NOTIFY = r'''package org.telegram.messenger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.telegram.tgnet.ConnectionsManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Аккаунты, уведомления которых должны приходить без задержки. Хранятся по user id, а не по номеру слота. */
public class PikmiNotify {

    private static final String PREFS = "pikmi_notify";
    private static final String KEY_ACCOUNTS = "accounts";
    private static final String KEY_FOREGROUND = "foreground";
    private static final String CHANNEL = "pikmi_background";
    private static final int NOTIFICATION_ID = 731001;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static long userId(int account) {
        UserConfig config = UserConfig.getInstance(account);
        config.loadConfig();
        return config.getClientUserId();
    }

    public static boolean isPriority(int account) {
        long id = userId(account);
        return id != 0 && prefs().getStringSet(KEY_ACCOUNTS, new HashSet<String>()).contains(String.valueOf(id));
    }

    /** Выбранный аккаунт, который сейчас не открыт: держит соединение, но не должен показываться "в сети". */
    public static boolean isPriorityBackground(int account) {
        return account != UserConfig.selectedAccount && isPriority(account);
    }

    public static int count() {
        int result = 0;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (isPriority(a)) {
                result++;
            }
        }
        return result;
    }

    public static void setPriority(int account, boolean value) {
        long id = userId(account);
        if (id == 0) {
            return;
        }
        Set<String> set = new HashSet<>(prefs().getStringSet(KEY_ACCOUNTS, new HashSet<String>()));
        if (value) {
            set.add(String.valueOf(id));
        } else {
            set.remove(String.valueOf(id));
        }
        prefs().edit().putStringSet(KEY_ACCOUNTS, set).commit();
        ConnectionsManager.getInstance(account).pgApplyPriority(value);
        ApplicationLoader.startPushService();
    }

    /** Порядок запуска аккаунтов: открытый, затем выбранные для уведомлений, затем остальные. */
    public static int[] startOrder() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            UserConfig.getInstance(a).loadConfig();
        }
        ArrayList<Integer> order = new ArrayList<>();
        int selected = UserConfig.selectedAccount;
        if (selected >= 0 && selected < UserConfig.MAX_ACCOUNT_COUNT) {
            order.add(selected);
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (a != selected && isPriority(a)) {
                order.add(a);
            }
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!order.contains(a)) {
                order.add(a);
            }
        }
        int[] result = new int[order.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = order.get(i);
        }
        return result;
    }

    public static boolean isForegroundAllowed() {
        return prefs().getBoolean(KEY_FOREGROUND, true);
    }

    public static void setForegroundAllowed(boolean value) {
        prefs().edit().putBoolean(KEY_FOREGROUND, value).commit();
        ApplicationLoader.startPushService();
    }

    public static boolean keepForeground() {
        try {
            return isForegroundAllowed() && count() > 0;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    public static void updateForeground(Service service) {
        try {
            if (!keepForeground()) {
                service.stopForeground(true);
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager manager = (NotificationManager) service.getSystemService(Context.NOTIFICATION_SERVICE);
                NotificationChannel channel = new NotificationChannel(CHANNEL, "Фоновая работа", NotificationManager.IMPORTANCE_MIN);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
            NotificationCompat.Builder builder = new NotificationCompat.Builder(service, CHANNEL)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle("Уведомления без задержки")
                    .setContentText("Аккаунтов на связи: " + count())
                    .setPriority(NotificationCompat.PRIORITY_MIN)
                    .setShowWhen(false)
                    .setOngoing(true);
            Intent open = service.getPackageManager().getLaunchIntentForPackage(service.getPackageName());
            if (open != null) {
                builder.setContentIntent(PendingIntent.getActivity(service, 0, open, PendingIntent.FLAG_IMMUTABLE));
            }
            Notification notification = builder.build();
            if (Build.VERSION.SDK_INT >= 34) {
                service.startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                service.startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    public static void startService(Context context) {
        Intent intent = new Intent(context, NotificationsService.class);
        try {
            context.startService(intent);
        } catch (Throwable e) {
            // из фона (после перезагрузки телефона) обычный запуск службы запрещён
            if (Build.VERSION.SDK_INT >= 26 && keepForeground()) {
                try {
                    context.startForegroundService(intent);
                } catch (Throwable e2) {
                    FileLog.e(e2);
                }
            }
        }
    }
}
'''

FULLSCREEN = r'''package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.Window;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/** Полноэкранный режим: строка состояния и панель навигации скрыты, появляются по свайпу от края. */
public class PikmiFullscreen {

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("pikmi_ui", Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        try {
            return prefs().getBoolean("fullscreen", false);
        } catch (Throwable e) {
            return false;
        }
    }

    public static void setEnabled(Activity activity, boolean value) {
        prefs().edit().putBoolean("fullscreen", value).apply();
        if (activity == null) {
            return;
        }
        Window window = activity.getWindow();
        if (value) {
            apply(window);
        } else {
            controller(window).show(WindowInsetsCompat.Type.systemBars());
        }
        ViewCompat.requestApplyInsets(window.getDecorView());
    }

    public static void apply(Window window) {
        if (window == null || !isEnabled()) {
            return;
        }
        try {
            WindowInsetsControllerCompat controller = controller(window);
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** Возвращает скрытый режим, если другой экран приложения показал панели обратно. */
    @SuppressWarnings("deprecation")
    public static void install(Activity activity) {
        final Window window = activity.getWindow();
        final View decor = window.getDecorView();
        decor.setOnSystemUiVisibilityChangeListener(visibility -> {
            if ((visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
                decor.postDelayed(() -> apply(window), 300);
            }
        });
        apply(window);
    }

    private static WindowInsetsControllerCompat controller(Window window) {
        return WindowCompat.getInsetsController(window, window.getDecorView());
    }
}
'''

SETTINGS = r'''package org.telegram.ui;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.ContactsController;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.PikmiFullscreen;
import org.telegram.messenger.PikmiNotify;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;

public class PikmiSettingsActivity extends BaseFragment {

    private static final int TYPE_HEADER = 0;
    private static final int TYPE_CHECK = 1;
    private static final int TYPE_BUTTON = 2;
    private static final int TYPE_INFO = 3;

    private static final int ID_FULLSCREEN = 1;
    private static final int ID_ACCOUNT = 2;
    private static final int ID_FOREGROUND = 3;
    private static final int ID_BATTERY = 4;

    private static class Row {
        int type;
        int id;
        int account;
        String text;

        Row(int type, int id, int account, String text) {
            this.type = type;
            this.id = id;
            this.account = account;
            this.text = text;
        }
    }

    private final ArrayList<Row> rows = new ArrayList<>();
    private ListAdapter adapter;

    private void updateRows() {
        rows.clear();
        rows.add(new Row(TYPE_HEADER, 0, 0, "Экран"));
        rows.add(new Row(TYPE_CHECK, ID_FULLSCREEN, 0, "Полноэкранный режим"));
        rows.add(new Row(TYPE_INFO, 0, 0, "Скрывает верхнюю и нижнюю панели телефона. Чтобы ненадолго показать их, проведите от края экрана."));
        rows.add(new Row(TYPE_HEADER, 0, 0, "Уведомления без задержки"));
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) {
                TLRPC.User user = UserConfig.getInstance(a).getCurrentUser();
                String name = user == null ? "Аккаунт " + (a + 1) : ContactsController.formatName(user.first_name, user.last_name);
                rows.add(new Row(TYPE_CHECK, ID_ACCOUNT, a, name));
            }
        }
        rows.add(new Row(TYPE_INFO, 0, 0, "Выбранные аккаунты загружаются первыми и остаются на связи в фоне. Каждый из них расходует батарею и трафик, поэтому отмечайте только нужные."));
        rows.add(new Row(TYPE_CHECK, ID_FOREGROUND, 0, "Постоянная работа в фоне"));
        rows.add(new Row(TYPE_BUTTON, ID_BATTERY, 0, "Ограничения батареи"));
        rows.add(new Row(TYPE_INFO, 0, 0, "Чтобы Android не усыплял приложение, оставьте постоянную работу включённой и снимите ограничения батареи. На части телефонов нужно ещё разрешить автозапуск. Пока есть выбранные аккаунты, в шторке висит служебное уведомление."));
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle("Настройки Pikmi");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        updateRows();
        FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        fragmentView = frame;

        RecyclerListView listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setVerticalScrollBarEnabled(false);
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        adapter = new ListAdapter(context);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> {
            if (position < 0 || position >= rows.size()) {
                return;
            }
            Row row = rows.get(position);
            if (row.id == ID_BATTERY) {
                openBatterySettings();
                return;
            }
            if (!(view instanceof TextCheckCell)) {
                return;
            }
            boolean value = !isChecked(row);
            if (row.id == ID_FULLSCREEN) {
                PikmiFullscreen.setEnabled(getParentActivity(), value);
            } else if (row.id == ID_ACCOUNT) {
                PikmiNotify.setPriority(row.account, value);
            } else if (row.id == ID_FOREGROUND) {
                PikmiNotify.setForegroundAllowed(value);
            }
            ((TextCheckCell) view).setChecked(value);
        });
        return fragmentView;
    }

    private boolean isChecked(Row row) {
        if (row.id == ID_FULLSCREEN) {
            return PikmiFullscreen.isEnabled();
        } else if (row.id == ID_ACCOUNT) {
            return PikmiNotify.isPriority(row.account);
        }
        return PikmiNotify.isForegroundAllowed();
    }

    private void openBatterySettings() {
        if (getParentActivity() == null || Build.VERSION.SDK_INT < 23) {
            return;
        }
        try {
            PowerManager pm = (PowerManager) getParentActivity().getSystemService(Context.POWER_SERVICE);
            Intent intent;
            if (pm.isIgnoringBatteryOptimizations(getParentActivity().getPackageName())) {
                intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            } else {
                intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getParentActivity().getPackageName()));
            }
            getParentActivity().startActivity(intent);
        } catch (Exception e) {
            FileLog.e(e);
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
            return type == TYPE_CHECK || type == TYPE_BUTTON;
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view;
            if (viewType == TYPE_HEADER) {
                view = new HeaderCell(context);
            } else if (viewType == TYPE_CHECK) {
                view = new TextCheckCell(context);
            } else if (viewType == TYPE_BUTTON) {
                view = new TextSettingsCell(context);
            } else {
                view = new TextInfoPrivacyCell(context);
            }
            if (viewType != TYPE_INFO) {
                view.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            }
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            Row row = rows.get(position);
            if (row.type == TYPE_HEADER) {
                ((HeaderCell) holder.itemView).setText(row.text);
            } else if (row.type == TYPE_CHECK) {
                ((TextCheckCell) holder.itemView).setTextAndCheck(row.text, isChecked(row), true);
            } else if (row.type == TYPE_BUTTON) {
                ((TextSettingsCell) holder.itemView).setText(row.text, false);
            } else {
                ((TextInfoPrivacyCell) holder.itemView).setText(row.text);
            }
        }
    }
}
'''


def die(msg):
    print("ОШИБКА: " + msg)
    sys.exit(1)


def patch(path, old, new, count=1, marker=None):
    """Заменяет old на new ровно count раз. Повторный запуск ничего не меняет."""
    if not path.exists():
        die("не найден %s" % path)
    text = path.read_text(encoding="utf-8")
    if (marker or new) in text:
        return
    found = text.count(old)
    if found != count:
        die("%s: ожидалось совпадений %d, найдено %d для:\n%s" % (path.name, count, found, old))
    path.write_text(text.replace(old, new), encoding="utf-8")


def main():
    (J / "messenger/PikmiNotify.java").write_text(NOTIFY, encoding="utf-8")
    (J / "messenger/PikmiFullscreen.java").write_text(FULLSCREEN, encoding="utf-8")
    (J / "ui/PikmiSettingsActivity.java").write_text(SETTINGS, encoding="utf-8")

    # ---------- соединения выбранных аккаунтов не засыпают ----------
    cm = J / "tgnet/ConnectionsManager.java"
    patch(cm,
          "            native_pauseNetwork(currentAccount);\n",
          "            if (!org.telegram.messenger.PikmiNotify.isPriority(currentAccount)) native_pauseNetwork(currentAccount); // PG_SETTINGS_PAUSE\n",
          marker="PG_SETTINGS_PAUSE")
    patch(cm,
          "    public boolean isPushConnectionEnabled() {\n",
          "    public void pgApplyPriority(boolean priority) { // PG_SETTINGS_APPLY\n"
          "        setPushConnectionEnabled(isPushConnectionEnabled());\n"
          "        if (priority) {\n"
          "            native_resumeNetwork(currentAccount, false);\n"
          "        } else if (appResumeCount == 0) {\n"
          "            native_pauseNetwork(currentAccount);\n"
          "        }\n"
          "    }\n\n"
          "    public boolean isPushConnectionEnabled() {\n"
          "        if (org.telegram.messenger.PikmiNotify.isPriority(currentAccount)) return true;\n",
          marker="PG_SETTINGS_APPLY")
    patch(cm,
          "enablePushConnection, ApplicationLoader.isNetworkOnline(), ApplicationLoader.getCurrentNetworkType(), SharedConfig.measureDevicePerformanceClass());\n",
          "enablePushConnection, ApplicationLoader.isNetworkOnline(), ApplicationLoader.getCurrentNetworkType(), SharedConfig.measureDevicePerformanceClass());\n"
          "        if (org.telegram.messenger.PikmiNotify.isPriority(currentAccount)) native_resumeNetwork(currentAccount, false); // PG_SETTINGS_INIT\n",
          marker="PG_SETTINGS_INIT")

    # фоновый аккаунт на связи не должен показываться "в сети"
    patch(J / "messenger/MessagesController.java",
          "if (!ignoreSetOnline && ",
          "if (!ignoreSetOnline && !org.telegram.messenger.PikmiNotify.isPriorityBackground(currentAccount) && ",
          marker="PikmiNotify.isPriorityBackground")

    # ---------- выбранные аккаунты запускаются первыми ----------
    al = J / "messenger/ApplicationLoader.java"
    patch(al,
          "        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) { //TODO improve account\n"
          "            UserConfig.getInstance(a).loadConfig();\n",
          "        for (int a : PikmiNotify.startOrder()) { // PG_SETTINGS_ORDER\n"
          "            UserConfig.getInstance(a).loadConfig();\n",
          marker="PG_SETTINGS_ORDER")

    # ---------- foreground-служба ----------
    patch(al,
          "        if (enabled) {\n"
          "            try {\n"
          "                applicationContext.startService(new Intent(applicationContext, NotificationsService.class));\n"
          "            } catch (Throwable ignore) {\n"
          "\n"
          "            }\n",
          "        if (enabled || PikmiNotify.keepForeground()) { // PG_SETTINGS_SERVICE\n"
          "            PikmiNotify.startService(applicationContext);\n",
          marker="PG_SETTINGS_SERVICE")
    ns = J / "messenger/NotificationsService.java"
    patch(ns,
          "        super.onCreate();\n        ApplicationLoader.postInitApplication();\n",
          "        super.onCreate();\n"
          "        PikmiNotify.updateForeground(this); // PG_SETTINGS_FG_CREATE: до долгой инициализации\n"
          "        ApplicationLoader.postInitApplication();\n",
          marker="PG_SETTINGS_FG_CREATE")
    patch(ns,
          "    public int onStartCommand(Intent intent, int flags, int startId) {\n",
          "    public int onStartCommand(Intent intent, int flags, int startId) {\n"
          "        PikmiNotify.updateForeground(this); // PG_SETTINGS_FG_START\n",
          marker="PG_SETTINGS_FG_START")

    manifest = ROOT / "AndroidManifest.xml"
    patch(manifest,
          '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n',
          '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n'
          '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />\n'
          '    <uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />\n',
          marker="FOREGROUND_SERVICE_SPECIAL_USE")
    patch(manifest,
          'android:name=".NotificationsService"\n'
          '            android:enabled="true"\n'
          '            android:exported="true"\n'
          '            android:foregroundServiceType="dataSync"\n'
          '        />\n',
          'android:name=".NotificationsService"\n'
          '            android:enabled="true"\n'
          '            android:exported="true"\n'
          '            android:foregroundServiceType="specialUse">\n'
          '            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"\n'
          '                android:value="Persistent connection for instant message notifications" />\n'
          '        </service>\n',
          marker="PROPERTY_SPECIAL_USE_FGS_SUBTYPE")

    # ---------- полноэкранный режим ----------
    launch = J / "ui/LaunchActivity.java"
    patch(launch,
          "        org.telegram.messenger.PikmiUpdater.autoCheck(this);\n",
          "        org.telegram.messenger.PikmiUpdater.autoCheck(this);\n"
          "        org.telegram.messenger.PikmiFullscreen.install(this); // PG_SETTINGS_FULLSCREEN\n",
          marker="PG_SETTINGS_FULLSCREEN") if "PikmiUpdater.autoCheck(this);" in launch.read_text(encoding="utf-8") else patch(
          launch,
          "    protected void onResume() {\n        super.onResume();\n",
          "    protected void onResume() {\n        super.onResume();\n"
          "        org.telegram.messenger.PikmiFullscreen.install(this); // PG_SETTINGS_FULLSCREEN\n",
          marker="PG_SETTINGS_FULLSCREEN")
    patch(launch,
          "    protected void onResume() {\n",
          "    public void onWindowFocusChanged(boolean hasFocus) { // PG_SETTINGS_FOCUS\n"
          "        super.onWindowFocusChanged(hasFocus);\n"
          "        if (hasFocus) org.telegram.messenger.PikmiFullscreen.apply(getWindow());\n"
          "    }\n\n"
          "    @Override\n"
          "    protected void onResume() {\n",
          marker="PG_SETTINGS_FOCUS")

    # нижние шторки и диалоги открываются в своих окнах
    patch(J / "ui/ActionBar/BottomSheet.java",
          "            super.show();\n        }\n        setShowing(true);\n",
          "            super.show();\n"
          "            org.telegram.messenger.PikmiFullscreen.apply(getWindow()); // PG_SETTINGS_SHEET\n"
          "        }\n        setShowing(true);\n",
          marker="PG_SETTINGS_SHEET")
    patch(J / "ui/ActionBar/AlertDialog.java",
          "        dismissed = false;\n        super.show();\n",
          "        dismissed = false;\n        super.show();\n"
          "        org.telegram.messenger.PikmiFullscreen.apply(getWindow()); // PG_SETTINGS_DIALOG\n",
          marker="PG_SETTINGS_DIALOG")

    # не оставлять пустые полосы на месте скрытых панелей (вырез камеры при этом учитывается)
    patch(J / "messenger/AndroidUtilities.java",
          "        final Insets systemInsets = Insets.max(\n"
          "            insets.getInsetsIgnoringVisibility(insetsType),\n",
          "        final Insets systemInsets = Insets.max( // PG_SETTINGS_INSETS\n"
          "            PikmiFullscreen.isEnabled() ? Insets.NONE : insets.getInsetsIgnoringVisibility(insetsType),\n",
          marker="PG_SETTINGS_INSETS")
    patch(J / "ui/Components/inset/WindowInsetsStateHolder.java",
          "            insets.getInsetsIgnoringVisibility(insetsType)\n",
          "            org.telegram.messenger.PikmiFullscreen.isEnabled() ? Insets.NONE : insets.getInsetsIgnoringVisibility(insetsType)\n",
          marker="PikmiFullscreen.isEnabled")

    # ---------- пункт "Настройки Pikmi" в настройках ----------
    sa = J / "ui/SettingsActivity.java"
    patch(sa,
          "        items.add(SettingCell.Factory.of(10, IconBackgroundColors.PURPLE.top,",
          "        items.add(SettingCell.Factory.of(9001, IconBackgroundColors.PURPLE.top, IconBackgroundColors.PURPLE.bottom, R.drawable.settings_features, \"Настройки Pikmi\", \"Уведомления и полноэкранный режим\")); // PG_SETTINGS_ROW\n"
          "        items.add(SettingCell.Factory.of(10, IconBackgroundColors.PURPLE.top,",
          marker="PG_SETTINGS_ROW")
    patch(sa,
          "            case 10:\n                presentSettingFragment(new LanguageSelectActivity());\n",
          "            case 9001: // PG_SETTINGS_OPEN\n"
          "                presentSettingFragment(new PikmiSettingsActivity());\n"
          "                break;\n"
          "            case 10:\n                presentSettingFragment(new LanguageSelectActivity());\n",
          marker="PG_SETTINGS_OPEN")

    print("Готово: раздел \"Настройки Pikmi\" добавлен")


if __name__ == "__main__":
    main()
