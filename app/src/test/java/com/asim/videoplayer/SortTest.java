package com.asim.videoplayer;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;

/** "Sort by" in the library, as somebody uses it: another order, and back to the episodes. */
@RunWith(RobolectricTestRunner.class)
public class SortTest {
    private static final String EPISODES = "Drama Ep 1.mp4, ARY Drama Ep 2.mp4, Drama Ep 3.mp4, Drama Ep 10.mp4, Holiday.mp4";
    private final Application app = ApplicationProvider.getApplicationContext();

    @Test public void thereAndBackAgain() throws Exception {
        SealedTest.Media.reset();
        Robolectric.setupContentProvider(SealedTest.Media.class, "media");
        Library.forget(app);
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO);
        SealedTest.Media.videos = new Object[][] {video(1, "Drama Ep 3.mp4", 5), video(2, "Drama Ep 10.mp4", 6), video(3, "Drama Ep 1.mp4", 9), video(4, "ARY Drama Ep 2.mp4", 7), video(5, "Holiday.mp4", 8)};
        new Store(app).prefs.edit().putBoolean("folders", false).commit();
        ActivityController<MainActivity> main = Robolectric.buildActivity(MainActivity.class).setup();
        RecyclerView list = main.get().findViewById(R.id.list);
        until(list, EPISODES);
        for (int other = 1; other < Library.SORTS.length; other++) {
            choose(main.get(), other);
            if (other == 5) until(list, "Drama Ep 1.mp4, Holiday.mp4, ARY Drama Ep 2.mp4, Drama Ep 10.mp4, Drama Ep 3.mp4");
            choose(main.get(), 0);
            until(list, EPISODES);
        }
        main.pause().stop().destroy();
    }

    private static Object[] video(long id, String name, long date) { return new Object[] {id, name, 5L, "Somewhere", 1000L * id, 1000L * (9 - id), date, 0, 0}; }

    private static void choose(MainActivity m, int order) {
        m.findViewById(R.id.sortBtn).performClick();
        shadowOf(((AlertDialog) ShadowDialog.getLatestDialog()).getListView()).performItemClick(order);
    }

    private static void until(RecyclerView list, String names) throws Exception {
        String now = "";
        for (int i = 0; i < 300 && !now.equals(names); i++) {
            shadowOf(getMainLooper()).idleFor(Duration.ofMillis(10));
            Thread.sleep(5);
            StringBuilder s = new StringBuilder();
            for (Row r : ((RowAdapter) list.getAdapter()).getCurrentList()) s.append(s.length() == 0 ? "" : ", ").append(r.video.name);
            now = s.toString();
        }
        assertEquals(names, now);
    }
}
