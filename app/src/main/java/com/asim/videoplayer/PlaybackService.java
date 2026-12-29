package com.asim.videoplayer;

import android.content.Context;
import android.content.Intent;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

/**
 * Keeps the sound going with the screen off or another app open, and shows the media notification.
 * The player and its session belong to {@link PlayerActivity}; this only keeps them alive.
 */
public class PlaybackService extends MediaSessionService {
    private static MediaSession session;
    private static PlaybackService running;

    static void attach(Context c, MediaSession s) {
        if (running != null && session != null && session != s) running.removeSession(session);
        session = s;
        try {
            c.startService(new Intent(c, PlaybackService.class));
        } catch (IllegalStateException e) {
            // Android thinks we are already in the background: the video itself goes on without the service
        }
    }

    /** Call before releasing the session. */
    static void detach(MediaSession s) {
        if (session != s) return;
        session = null;
        if (running != null) {
            running.removeSession(s);
            running.stopSelf();
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        running = this;
    }

    @Override public int onStartCommand(@Nullable Intent intent, int flags, int id) {
        if (session == null) stopSelf();
        else if (!isSessionAdded(session)) addSession(session);
        super.onStartCommand(intent, flags, id);
        return START_NOT_STICKY;
    }

    @Nullable @Override public MediaSession onGetSession(@NonNull MediaSession.ControllerInfo info) { return session; }

    @Override public void onDestroy() {
        running = null;
        super.onDestroy();
    }
}
