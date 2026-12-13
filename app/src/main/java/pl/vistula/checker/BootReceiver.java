package pl.vistula.checker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Alarms are cleared by a reboot and by an app update. This re-arms the next class reminder (and the periodic sync
 * keeps its own WorkManager schedule), so reminders do not stay silent until the app is opened.
 */
public final class BootReceiver extends BroadcastReceiver {
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null || intent.getData() != null) return;
        // Neither system broadcast in the manifest carries a data URI.
        final String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            rearm(context);
        }
    }

    private void rearm(Context context) {
        final Context app = context.getApplicationContext();
        final PendingResult pending = goAsync();
        EXECUTOR.execute(() -> {
            try {
                ClassReminderReceiver.scheduleNext(app);
            } catch (Exception e) {
                Diagnostics.swallowed("BootReceiver", e);
            } finally {
                pending.finish();
            }
        });
    }
}
