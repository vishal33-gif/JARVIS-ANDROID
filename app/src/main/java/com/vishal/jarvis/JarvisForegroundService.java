package com.vishal.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * User-enabled persistent JARVIS session indicator.
 * This service does not keep the microphone open or run an always-on wake word.
 */
public class JarvisForegroundService extends Service {
    private static final String CHANNEL_ID = "jarvis_active_session";
    private static final int NOTIFICATION_ID = 4101;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        Notification notification = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            getSharedPreferences("jarvis_memory", MODE_PRIVATE).edit()
                    .putBoolean("jarvis_service_running", true).apply();
        } catch (SecurityException | IllegalStateException error) {
            getSharedPreferences("jarvis_memory", MODE_PRIVATE).edit()
                    .putBoolean("jarvis_enabled", false)
                    .putBoolean("jarvis_service_running", false).apply();
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Do not let Android's sticky restart resurrect a session after the
        // user has switched JARVIS OFF in the app.
        boolean enabled = getSharedPreferences("jarvis_memory", MODE_PRIVATE)
                .getBoolean("jarvis_enabled", false);
        if (!enabled) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "JARVIS Active Session", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shows when the user has enabled the JARVIS session.");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("JARVIS is ON")
                .setContentText("Your JARVIS session is enabled. Tap to open the assistant.")
                .setContentIntent(pending)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        return builder.build();
    }

    @Override
    public void onDestroy() {
        getSharedPreferences("jarvis_memory", MODE_PRIVATE).edit()
                .putBoolean("jarvis_service_running", false).apply();
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
