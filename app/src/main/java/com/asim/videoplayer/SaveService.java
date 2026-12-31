package com.asim.videoplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.PowerManager;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/** Keeps the app going while {@link Saver}, {@link Sealer} or {@link Copier} works: Android freezes an app some seconds after it has left the screen. */
@RequiresApi(29)
public class SaveService extends Service {
    private static final String CHANNEL = "save";
    private static SaveService running;

    private int startId;
    private PowerManager.WakeLock awake;

    static void start(Context c) {
        try {
            c.startService(new Intent(c, SaveService.class));
        } catch (IllegalStateException e) {
            // already in the background: it is saved without the service, as long as Android lets it
        }
    }

    static void stop() {
        if (running != null) running.stopSelf(running.startId); // not when the next one has begun meanwhile
    }

    static void show(String text) {
        if (running != null) running.getSystemService(NotificationManager.class).notify(1, running.notification(text));
    }

    private Notification notification(String text) {
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(text).setOngoing(true).setOnlyAlertOnce(true).build();
    }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Saving videos and audio", NotificationManager.IMPORTANCE_LOW));
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NovexPlayer:save");
        awake.acquire(60 * 60_000); // also with the screen off
    }

    @Override public int onStartCommand(@Nullable Intent intent, int flags, int id) {
        startId = id;
        running = this;
        if (Saver.busy() || Sealer.busy() || Copier.busy()) {
            try {
                startForeground(1, notification("Saving..."), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } catch (IllegalStateException e) {
                // left the screen in this very moment: as in start()
            }
        } else stopSelf(id); // was over before we came
        return START_NOT_STICKY;
    }

    /** Android 15 allows six hours a day. */
    @Override public void onTimeout(int id, int type) {
        Saver.cancel();
        Sealer.cancel();
        Copier.cancel();
        stopSelf(); // now: Android waits only a few seconds
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        if (running == this) running = null;
        if (awake.isHeld()) awake.release();
        super.onDestroy();
    }
}
