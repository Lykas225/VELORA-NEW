package org.telegram.ui.Velora;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * VELORA / каркас. Сценарии («Стандарт», «Фокус», «Ночь», «В дороге») и свои сценарии.
 *
 * Сценарий = JSONObject со значениями ключей VeloraConfig. Применение — это
 * запись значений в SharedPreferences + вызов побочных эффектов (VeloraApplier).
 */
public final class VeloraScenarioManager {

    public static final String STANDARD = "standard";
    public static final String FOCUS = "focus";
    public static final String NIGHT = "night";
    public static final String ROAD = "road";

    public static final String[] BUILT_IN = {STANDARD, FOCUS, NIGHT, ROAD};
    public static final String[] BUILT_IN_TITLES = {"Стандарт", "Фокус", "Ночь", "В дороге"};

    private VeloraScenarioManager() {
    }

    // ---------- Применение ----------

    public static void apply(Context context, String scenarioId) {
        JSONObject values = getValues(context, scenarioId);
        if (values == null) {
            return;
        }
        VeloraConfig.applySnapshot(context, values);
        VeloraConfig.setString(context, VeloraConfig.ACTIVE_SCENARIO, scenarioId);
        VeloraApplier.apply(context);
    }

    /** Значения встроенного или своего сценария; null — если такого нет. */
    public static JSONObject getValues(Context context, String scenarioId) {
        JSONObject builtIn = builtInValues(scenarioId);
        if (builtIn != null) {
            return builtIn;
        }
        JSONObject custom = customScenarios(context).optJSONObject(scenarioId);
        return custom != null ? custom.optJSONObject("values") : null;
    }

    public static String getTitle(Context context, String scenarioId) {
        for (int i = 0; i < BUILT_IN.length; i++) {
            if (BUILT_IN[i].equals(scenarioId)) {
                return BUILT_IN_TITLES[i];
            }
        }
        JSONObject custom = customScenarios(context).optJSONObject(scenarioId);
        return custom != null ? custom.optString("name", "Мой сценарий") : "Сценарий";
    }

    /** id применённого сценария; по умолчанию — «Стандарт». */
    public static String getActive(Context context) {
        return VeloraConfig.getString(context, VeloraConfig.ACTIVE_SCENARIO, STANDARD);
    }

    // ---------- Встроенные сценарии ----------

    private static JSONObject builtInValues(String scenarioId) {
        JSONObject values = new JSONObject();
        try {
            switch (scenarioId) {
                case FOCUS:
                    // «Фокус»: уведомления не мешают, но не теряются.
                    values.put(VeloraConfig.QUIET_HOURS, true);
                    values.put(VeloraConfig.QUIET_ONLY_FAVORITES, true);
                    values.put(VeloraConfig.COMPACT_NOTIFICATIONS, true);
                    break;
                case NIGHT:
                    // «Ночь»: тихо до утра, минимум лишнего на экране.
                    values.put(VeloraConfig.QUIET_HOURS, true);
                    values.put(VeloraConfig.QUIET_FROM, 23 * 60);
                    values.put(VeloraConfig.QUIET_TO, 7 * 60);
                    values.put(VeloraConfig.COMPACT_NOTIFICATIONS, true);
                    values.put(VeloraConfig.HIDE_DIALOG_PREVIEW, true);
                    break;
                case ROAD:
                    // «В дороге»: бережём трафик и внимание.
                    values.put(VeloraConfig.PHOTO_QUALITY, 0);
                    values.put(VeloraConfig.QUIET_ONLY_FAVORITES, true);
                    values.put(VeloraConfig.COMPACT_NOTIFICATIONS, true);
                    break;
                case STANDARD:
                default:
                    // «Стандарт»: возвращаем значения по умолчанию.
                    values.put(VeloraConfig.QUIET_HOURS, false);
                    values.put(VeloraConfig.QUIET_ONLY_FAVORITES, false);
                    values.put(VeloraConfig.COMPACT_NOTIFICATIONS, false);
                    values.put(VeloraConfig.HIDE_DIALOG_PREVIEW, false);
                    values.put(VeloraConfig.PHOTO_QUALITY, 0);
                    break;
            }
        } catch (JSONException ignore) {
        }
        return values;
    }

    // ---------- Свои сценарии ----------

    public static JSONObject customScenarios(Context context) {
        try {
            return new JSONObject(VeloraConfig.getString(context, VeloraConfig.CUSTOM_SCENARIOS, "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    /**
     * Сохраняет текущее состояние настроек VELORA как сценарий.
     *
     * @return id нового сценария.
     */
    public static String saveCurrent(Context context, String name) {
        JSONObject custom = customScenarios(context);
        String id = "custom_" + System.currentTimeMillis();
        try {
            JSONObject item = new JSONObject();
            item.put("name", name);
            item.put("values", VeloraConfig.snapshot(context));
            custom.put(id, item);
        } catch (JSONException ignore) {
        }
        VeloraConfig.setString(context, VeloraConfig.CUSTOM_SCENARIOS, custom.toString());
        VeloraConfig.setString(context, VeloraConfig.ACTIVE_SCENARIO, id);
        return id;
    }

    public static void deleteCustom(Context context, String id) {
        JSONObject custom = customScenarios(context);
        custom.remove(id);
        VeloraConfig.setString(context, VeloraConfig.CUSTOM_SCENARIOS, custom.toString());
    }
}
