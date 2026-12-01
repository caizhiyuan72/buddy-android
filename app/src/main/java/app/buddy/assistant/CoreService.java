package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.IBinder;

/** Keeps the local assistant running for chats, reminders and their tools. */
public final class CoreService extends Service {
    private static final String CHANNEL = "assistant_service";
    private static final int NOTIFICATION = 21;
    private static boolean requested;

    /** Called on the main thread from a visible Buddy screen, the screen service or an alarm. */
    static BuddyRuntime ensure(Context context) {
        if (!requested) {
            try {
                context.startForegroundService(new Intent(context, CoreService.class));
                requested = true;
            } catch (IllegalStateException | SecurityException e) {
                // Android may disallow a foreground-service start from a background delivery.
                // The runtime still serves the current process, and we retry on the next visible screen.
                android.util.Log.w("Buddy", "Foreground service start unavailable", e);
            }
        }
        return BuddyRuntime.start(context);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                getString(R.string.core_service_channel), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.core_service_running))
                .setContentIntent(open).setOngoing(true).build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION, notification);
        }
        requested = true;
        BuddyRuntime.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        BuddyRuntime.start(this).onConfigurationChanged(configuration);
    }

    @Override
    public void onDestroy() {
        requested = false;
        super.onDestroy();
    }
}
