package org.telegram.messenger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Re-applies the day/night icon at the boundary, after boot, after an update and when the clock changes. */
public class VeloraIconReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        VeloraIconSchedule.apply(context);
        VeloraIconSchedule.schedule(context);
    }
}
