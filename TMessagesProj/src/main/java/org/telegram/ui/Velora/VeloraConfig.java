package org.telegram.ui.Velora;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.Iterator;
import java.util.Map;

/**
 * VELORA / каркас. Единое хранилище настроек модификации.
 *
 * Все параметры VELORA лежат в отдельном SharedPreferences-файле "velora",
 * ключи имеют префикс "velora.". Это даёт три плюса:
 *   1) обновления Telegram не конфликтуют с нашими данными — свои файлы и свои ключи;
 *   2) «сценарий» — это просто снимок всего файла (JSONObject), его легко сохранить и применить;
 *   3) сброс всех настроек VELORA — один вызов resetAll().
 *
 * ВАЖНО: файл не собирался и не проверялся в этом окружении.
 * Имена Telegram-классов используйте по вашей ветке (см. VELORA_INTEGRATION.md).
 */
public final class VeloraConfig {

    private static final String FILE_NAME = "velora";

    // ---------- Внешний вид ----------
    public static final String ACCENT = "velora.accent";                       // int 0..7, палитра акцента
    public static final String FOLDERS_AT_BOTTOM = "velora.folders.bottom";    // boolean, панель вкладок внизу
    public static final String HIDE_DIALOG_PREVIEW = "velora.dialogs.hidePreview"; // boolean, без текста последнего сообщения
    public static final String COMPACT_DIVIDERS = "velora.dialogs.compactDividers"; // boolean, тонкие разделители

    // ---------- Пульт ----------
    public static final String HUB_ENABLED = "velora.hub.enabled";             // boolean
    public static final String HUB_DOUBLE_TAP = "velora.hub.doubleTap";        // boolean, открытие по двойному тапу на «Чатах»
    public static final String HUB_COLUMNS = "velora.hub.columns";             // int 4 / 6 / 8
    public static final String HUB_CHATS = "velora.hub.chats";                 // String "id,id,id"

    // ---------- Тишина ----------
    public static final String QUIET_HOURS = "velora.quiet.enabled";           // boolean
    public static final String QUIET_FROM = "velora.quiet.from";               // int, минуты от 00:00
    public static final String QUIET_TO = "velora.quiet.to";                   // int, минуты от 00:00
    public static final String QUIET_ONLY_FAVORITES = "velora.quiet.onlyFavorites"; // boolean
    public static final String QUIET_WHITELIST = "velora.quiet.whitelist";     // String "id,id"
    public static final String COMPACT_NOTIFICATIONS = "velora.notifications.compact"; // boolean
    public static final String QS_TILE = "velora.tile.enabled";                // boolean, плитка в шторке Android

    // ---------- Чаты и сообщения ----------
    public static final String QUICK_REPLIES = "velora.quickReplies";          // String, JSONArray строк
    public static final String MESSAGE_MENU_HIDDEN = "velora.messageMenu.hidden"; // String "forward,save,report"
    public static final String PHOTO_QUALITY = "velora.photo.quality";         // int: 0 обычное, 1 2K, 2 оригинал

    // ---------- Сценарии ----------
    public static final String ACTIVE_SCENARIO = "velora.scenario.active";     // String, id применённого сценария
    public static final String CUSTOM_SCENARIOS = "velora.scenario.custom";    // String, JSONObject {id: {name, values}}

    private VeloraConfig() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE);
    }

    // ---------- Базовые геттеры и сеттеры ----------

    public static boolean getBoolean(Context context, String key, boolean def) {
        return prefs(context).getBoolean(key, def);
    }

    public static void setBoolean(Context context, String key, boolean value) {
        prefs(context).edit().putBoolean(key, value).apply();
    }

    public static int getInt(Context context, String key, int def) {
        return prefs(context).getInt(key, def);
    }

    public static void setInt(Context context, String key, int value) {
        prefs(context).edit().putInt(key, value).apply();
    }

    public static String getString(Context context, String key, String def) {
        return prefs(context).getString(key, def);
    }

    public static void setString(Context context, String key, String value) {
        prefs(context).edit().putString(key, value).apply();
    }

    // ---------- Сценарии: снимок и восстановление ----------

    /** Снимок всех настроек VELORA. Используется сценариями и экспортом. */
    public static JSONObject snapshot(Context context) {
        JSONObject json = new JSONObject();
        for (Map.Entry<String, ?> entry : prefs(context).getAll().entrySet()) {
            try {
                json.put(entry.getKey(), JSONObject.wrap(entry.getValue()));
            } catch (Exception ignore) {
            }
        }
        return json;
    }

    /** Применяет снимок: пишет все ключи из JSON в наш SharedPreferences. */
    public static void applySnapshot(Context context, JSONObject snapshot) {
        if (snapshot == null) {
            return;
        }
        SharedPreferences.Editor editor = prefs(context).edit();
        Iterator<String> keys = snapshot.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = snapshot.opt(key);
            if (value instanceof Boolean) {
                editor.putBoolean(key, (Boolean) value);
            } else if (value instanceof Integer) {
                editor.putInt(key, (Integer) value);
            } else if (value instanceof Long) {
                editor.putLong(key, (Long) value);
            } else if (value instanceof Number) {
                editor.putInt(key, ((Number) value).intValue());
            } else if (value instanceof String) {
                editor.putString(key, (String) value);
            }
        }
        editor.apply();
    }

    public static void resetAll(Context context) {
        prefs(context).edit().clear().apply();
    }

    // ---------- Тихие часы ----------

    /**
     * Идут ли сейчас тихие часы. Логика чистая, её легко покрыть юнит-тестом.
     * from == to трактуем как «выключено», иначе интервал может пересекать полночь.
     */
    public static boolean isQuietNow(Context context) {
        if (!getBoolean(context, QUIET_HOURS, false)) {
            return false;
        }
        int now = currentMinutes();
        int from = getInt(context, QUIET_FROM, 23 * 60);
        int to = getInt(context, QUIET_TO, 7 * 60);
        if (from == to) {
            return false;
        }
        if (from < to) {
            return now >= from && now < to;
        }
        return now >= from || now < to;
    }

    private static int currentMinutes() {
        Calendar calendar = Calendar.getInstance();
        return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
    }
}
