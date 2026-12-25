package org.telegram.messenger;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.telegram.ui.LauncherIconController;

import java.util.Calendar;

/**
 * Switches the launcher icon between the day and the night variant by local time, independent of the
 * phone's own theme. The day icon is shown from DAY_START to NIGHT_START.
 */
public class VeloraIconSchedule {

    public static final int DAY_START = 7;
    public static final int NIGHT_START = 20;
    private static final String PREF_AUTO = "velora_icon_auto";
    public static final String ACTION_TICK = "org.telegram.messenger.VELORA_ICON_TICK";

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    public static boolean isAuto() {
        return prefs(ApplicationLoader.applicationContext).getBoolean(PREF_AUTO, true);
    }

    public static void setAuto(boolean auto) {
        final Context context = ApplicationLoader.applicationContext;
        prefs(context).edit().putBoolean(PREF_AUTO, auto).apply();
        if (auto) {
            apply(context);
        }
        schedule(context);
    }

    public static boolean isNight(Calendar now) {
        final int hour = now.get(Calendar.HOUR_OF_DAY);
        return hour >= NIGHT_START || hour < DAY_START;
    }

    /** Applies the icon that matches the current time, if the automatic mode is on. */
    public static void apply(Context context) {
        try {
            if (!prefs(context).getBoolean(PREF_AUTO, true)) {
                return;
            }
            final LauncherIconController.LauncherIcon target =
                    isNight(Calendar.getInstance()) ? LauncherIconController.LauncherIcon.NIGHT : LauncherIconController.LauncherIcon.DEFAULT;
            if (!LauncherIconController.isEnabled(target)) {
                LauncherIconController.setIcon(target);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static PendingIntent pendingIntent(Context context) {
        final Intent intent = new Intent(context, VeloraIconReceiver.class).setAction(ACTION_TICK);
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Arms (or cancels) the alarm for the next day/night boundary. */
    public static void schedule(Context context) {
        try {
            final AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarmManager == null) {
                return;
            }
            final PendingIntent pendingIntent = pendingIntent(context);
            if (!prefs(context).getBoolean(PREF_AUTO, true)) {
                alarmManager.cancel(pendingIntent);
                return;
            }
            final Calendar now = Calendar.getInstance();
            final Calendar next = (Calendar) now.clone();
            next.set(Calendar.MINUTE, 0);
            next.set(Calendar.SECOND, 5);
            next.set(Calendar.MILLISECOND, 0);
            long best = Long.MAX_VALUE;
            for (int hour : new int[]{DAY_START, NIGHT_START}) {
                next.set(Calendar.HOUR_OF_DAY, hour);
                long t = next.getTimeInMillis();
                if (t <= now.getTimeInMillis()) {
                    t += 24L * 60 * 60 * 1000;
                }
                best = Math.min(best, t);
            }
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC, best, pendingIntent);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }
}
