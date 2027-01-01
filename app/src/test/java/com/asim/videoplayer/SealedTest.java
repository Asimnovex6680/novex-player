package com.asim.videoplayer;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ApplicationProvider;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;

/** Novex-only videos: right with the password, and nothing without it. */
@RunWith(RobolectricTestRunner.class)
public class SealedTest {
    private static final String PASSWORD = "correct horse";

    private final Context context = ApplicationProvider.getApplicationContext();
    private final File file = new File(context.getFilesDir(), "film.novex");
    private final Uri uri = Uri.fromFile(file);

    @Before public void before() {
        Media.reset();
        Sealed.forget();
        Sealed.appKey = new byte[32];
        Sealed.appKey[3] = 7;
    }

    @After public void after() { Sealed.forget(); }

    private static byte[] seal(byte[] video) throws Exception { return seal(video, PASSWORD); }

    private static byte[] seal(byte[] video, String password) throws Exception {
        Sealed s = Sealed.create(password, video.length);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        s.writeHead(out);
        byte[] closed = new byte[Sealed.BLOCK + Sealed.TAG];
        for (int b = 0; b * Sealed.BLOCK < video.length; b++) {
            byte[] plain = Arrays.copyOfRange(video, b * Sealed.BLOCK, b * Sealed.BLOCK + s.bytesIn(b));
            out.write(closed, 0, s.seal(b, plain, plain.length, closed));
        }
        assertEquals(s.size(), out.size());
        return out.toByteArray();
    }

    private static byte[] noise(int n) {
        byte[] b = new byte[n];
        new Random(5).nextBytes(b);
        return b;
    }

    private byte[] read(long from, long length) throws IOException {
        DataSource d = SealedSource.factory(new DefaultDataSource.Factory(context)).createDataSource();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            long says = d.open(new DataSpec.Builder().setUri(uri).setPosition(from).setLength(length).build());
            assertNotNull(d.getUri());
            byte[] some = new byte[7001];
            for (int n; (n = d.read(some, 0, some.length)) != C.RESULT_END_OF_INPUT; ) out.write(some, 0, n);
            assertEquals(says, out.size());
        } finally {
            d.close();
        }
        return out.toByteArray();
    }

    private static String refused(byte[] file, String password) {
        return assertThrows(Sealed.Refused.class, () -> Sealed.read(new ByteArrayInputStream(file), password)).getMessage();
    }

    @Test public void readsFromAnyPlace() throws Exception {
        for (int size : new int[] {1, Sealed.BLOCK - 1, Sealed.BLOCK, 3 * Sealed.BLOCK, 3 * Sealed.BLOCK + 77}) {
            byte[] video = noise(size);
            Files.write(file.toPath(), seal(video));
            Sealed.forget();
            Sealed.unlock(context, uri, " " + PASSWORD + "\n"); // copied out of a message
            for (int from : new int[] {0, 1, Sealed.BLOCK - 1, Sealed.BLOCK, Sealed.BLOCK + 1, 2 * Sealed.BLOCK + 5, size - 1, size}) {
                if (from > size) continue;
                assertArrayEquals(Arrays.copyOfRange(video, from, size), read(from, C.LENGTH_UNSET));
                if (from == size) continue; // Media3 never asks for nothing
                int some = Math.min(70_000, size - from);
                assertArrayEquals(Arrays.copyOfRange(video, from, from + some), read(from, some));
            }
        }
    }

    @Test public void ordinaryFilesGoThrough() throws Exception {
        for (int size : new int[] {0, 3, 8, 100_000}) {
            byte[] video = noise(size);
            Files.write(file.toPath(), video);
            assertArrayEquals(video, read(0, C.LENGTH_UNSET));
            if (size > 5) assertArrayEquals(Arrays.copyOfRange(video, 5, size), read(5, C.LENGTH_UNSET));
        }
    }

    @Test public void nothingWithoutThePassword() throws Exception {
        byte[] video = "ftypmp42 a very well known text".getBytes(StandardCharsets.US_ASCII), closed = seal(video);
        assertFalse(new String(closed, StandardCharsets.ISO_8859_1).contains("ftyp"));
        assertFalse("another salt each time", Arrays.equals(closed, seal(video)));
        assertEquals("Wrong password", refused(closed, "Correct horse"));
        Files.write(file.toPath(), closed);
        assertThrows(Sealed.Locked.class, () -> read(0, C.LENGTH_UNSET));
        assertThrows(Sealed.Refused.class, () -> Sealed.unlock(context, uri, "wrong one"));
        assertNull(Sealed.known(uri));
    }

    @Test public void noticesDamage() throws Exception {
        byte[] closed = seal(noise(2 * Sealed.BLOCK + 9));
        Files.write(file.toPath(), Arrays.copyOf(closed, closed.length - 1));
        assertEquals("This file is incomplete. Copy or download it again", assertThrows(Sealed.Refused.class, () -> Sealed.unlock(context, uri, PASSWORD)).getMessage());

        byte[] swapped = closed.clone(); // two whole blocks changed places
        int one = (int) Sealed.placeOf(0), two = (int) Sealed.placeOf(1);
        System.arraycopy(closed, one, swapped, two, two - one);
        System.arraycopy(closed, two, swapped, one, two - one);
        Files.write(file.toPath(), swapped);
        Sealed.unlock(context, uri, PASSWORD);
        assertThrows(IOException.class, () -> read(0, C.LENGTH_UNSET));

        byte[] other = closed.clone();
        other[Sealed.HEAD - Sealed.TAG - 1]++; // the length
        assertEquals("Wrong password", refused(other, PASSWORD));
        other = closed.clone();
        other[8] = 3;
        assertEquals("This video needs a newer version of Novex Player", refused(other, PASSWORD));
        other = closed.clone();
        other[9] = 127; // rounds for hours
        assertEquals("This file is damaged or incomplete", refused(other, PASSWORD));
        assertEquals("This file is damaged or incomplete", refused(Arrays.copyOf(closed, 20), PASSWORD));
        assertEquals("This is not a Novex-only video", refused(new byte[100], PASSWORD));
    }

    @Test public void withoutPassword() throws Exception {
        byte[] video = noise(Sealed.BLOCK + 10), closed = seal(video, null);
        Files.write(file.toPath(), closed);
        assertTrue(assertThrows(Sealed.Locked.class, () -> read(0, C.LENGTH_UNSET)).free);
        Sealed.unlock(context, uri, null);
        assertArrayEquals(video, read(0, C.LENGTH_UNSET));
        SealedPicture data = new SealedPicture(Sealed.known(uri), new java.io.FileInputStream(file).getChannel());
        byte[] some = new byte[40];
        assertEquals(40, data.readAt(Sealed.BLOCK - 35, some, 0, 40)); // over the edge of two blocks
        assertArrayEquals(Arrays.copyOfRange(video, Sealed.BLOCK - 35, Sealed.BLOCK + 5), some);
        assertEquals(10, data.readAt(Sealed.BLOCK, some, 0, 40));
        assertEquals(-1, data.readAt(video.length, some, 0, 40));

        assertEquals("This video needs a password", refused(seal(video), null));
        Sealed.appKey[3] = 8; // another app
        assertEquals("This file is damaged or incomplete", refused(closed, null));
        Sealed.appKey = null; // built without the key
        assertEquals("This video needs the official Novex Player", refused(closed, null));
        assertArrayEquals(noise(9), open(seal(noise(9)))); // a password always works
    }

    private byte[] open(byte[] closed) throws Exception {
        Sealed.forget();
        Files.write(file.toPath(), closed);
        Sealed.unlock(context, uri, PASSWORD);
        return read(0, C.LENGTH_UNSET);
    }

    // ---------------------------------------------------------------- the screens

    private byte[] film() throws IOException { try (InputStream in = getClass().getResourceAsStream("/long.mp4")) { return in.readAllBytes(); } }

    private static void until(BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 2000 && !ok.getAsBoolean(); i++) {
            shadowOf(getMainLooper()).idleFor(Duration.ofMillis(10));
            Thread.sleep(5);
        }
        assertTrue("timed out", ok.getAsBoolean());
    }

    private static AlertDialog dialog() { return (AlertDialog) ShadowDialog.getLatestDialog(); }

    private static String message() { return ((TextView) dialog().findViewById(android.R.id.message)).getText().toString(); }

    private static void fields(View v, java.util.List<EditText> out) {
        if (v instanceof EditText) out.add((EditText) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) fields(((ViewGroup) v).getChildAt(i), out);
    }

    private static void type(String... texts) {
        java.util.List<EditText> f = new java.util.ArrayList<>();
        fields(dialog().getWindow().getDecorView(), f);
        assertEquals(texts.length, f.size());
        for (int i = 0; i < texts.length; i++) f.get(i).setText(texts[i]);
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    }

    private static androidx.appcompat.widget.SwitchCompat aSwitch(View v) {
        if (v instanceof androidx.appcompat.widget.SwitchCompat) return (androidx.appcompat.widget.SwitchCompat) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            androidx.appcompat.widget.SwitchCompat s = aSwitch(((ViewGroup) v).getChildAt(i));
            if (s != null) return s;
        }
        return null;
    }

    private static boolean secure(PlayerActivity a) { return (a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0; }

    @Test public void playerAsksForThePassword() throws Exception {
        Files.write(file.toPath(), seal(film()));
        ActivityController<PlayerActivity> ctl = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, uri));
        PlayerActivity a = ctl.setup().get();
        Player player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        until(() -> dialog() != null && dialog().isShowing());
        assertFalse(secure(a));

        dialog().getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        shadowOf(getMainLooper()).idle();
        AlertDialog first = dialog();
        a.findViewById(R.id.playBtn).performClick(); // asks again
        until(() -> dialog() != first && dialog().isShowing());

        type("not this one");
        until(() -> message().equals("Wrong password"));
        assertEquals(Player.STATE_IDLE, player.getPlaybackState());
        type(PASSWORD);
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertFalse(dialog().isShowing());
        assertTrue(player.getPlayWhenReady());
        assertEquals(1_200_000, player.getDuration(), 100);
        assertTrue(secure(a));
        assertEquals(C.ALLOW_CAPTURE_BY_NONE, player.getAudioAttributes().allowedCapturePolicy);
        assertEquals(View.VISIBLE, ((PlayerView) a.findViewById(R.id.playerView)).getVideoSurfaceView().getVisibility());
        player.seekTo(900_000);
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertNull(player.getPlayerError());

        File plain = new File(context.getFilesDir(), "plain.mp4"); // an ordinary video in the same player
        Files.write(plain.toPath(), film());
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.fromFile(plain)));
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertFalse(secure(a));
        assertEquals(C.ALLOW_CAPTURE_BY_ALL, player.getAudioAttributes().allowedCapturePolicy);

        a.finish();
        assertNull("asked again next time", Sealed.known(uri));
        ctl.pause().stop().destroy();
    }

    @Test public void opensAndIsKeptWithoutAPassword() throws Exception {
        org.robolectric.shadows.ShadowStatFs.registerStats(context.getFilesDir(), 1 << 30, 1 << 30, 1 << 30);
        ShadowDialog.reset();
        Media.video = Media.made = null; // nothing can be saved in Download: it is kept inside the app
        Robolectric.setupContentProvider(Media.class, "media");
        Files.write(file.toPath(), seal(film(), null));
        Novex novex = new Novex(context);
        assertTrue(novex.list().isEmpty());
        ActivityController<PlayerActivity> ctl = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, uri));
        PlayerActivity a = ctl.setup().get();
        Player player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertNull("nothing is asked", dialog());
        assertTrue(secure(a));
        assertTrue(player.getPlayWhenReady());
        until(() -> !novex.list().isEmpty());
        until(() -> Novex.twin(uri) != null);
        player.seekTo(600_000);
        a.finish();
        ctl.pause().stop().destroy();

        Video v = novex.list().get(0);
        assertEquals("film", v.name);
        assertEquals(1_200_000, v.duration, 100);
        assertTrue(Novex.here(context, v.uri));
        assertFalse(Novex.here(context, uri));
        assertArrayEquals("still encrypted", Files.readAllBytes(file.toPath()), Files.readAllBytes(new File(v.uri.getPath()).toPath()));
        assertEquals("goes on where it was", 600_000, new Store(context).resumeFrom(v.uri.toString()), 1000);
        Uri shared = novex.shared(v);
        assertEquals("content", shared.getScheme());

        Library.queue = Arrays.asList(v, new Video(uri, "second", Library.NOVEX, "", 1, 1, 1, 1, 1)); // from the library, with a next one
        ctl = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, v.uri).putExtra(PlayerActivity.EXTRA_QUEUE, true));
        PlayerActivity b = ctl.setup().get();
        Player again = ((PlayerView) b.findViewById(R.id.playerView)).getPlayer();
        until(() -> again.getPlaybackState() == Player.STATE_READY);
        again.seekToNextMediaItem();
        until(() -> again.getPlaybackState() == Player.STATE_READY && again.getCurrentMediaItemIndex() == 1);
        assertTrue(secure(b));
        b.finish();
        ctl.pause().stop().destroy();
        assertEquals("not kept twice", 1, novex.list().size());

        novex.rename(v, "Other");
        assertEquals("Other", novex.list().get(0).name);
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) { // shown without any permission
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            until(() -> l.getAdapter().getItemCount() > 0);
            Row r = ((RowAdapter) l.getAdapter()).getCurrentList().get(0);
            assertEquals(Library.NOVEX, r.video.folderId);
            assertEquals(1, r.count);
        }

        // Out of the app, where a file manager can see it
        Video in = novex.list().get(0);
        String old = in.uri.toString(), now = "content://media/external/downloads/9";
        byte[] closed = Files.readAllBytes(new File(in.uri.getPath()).toPath());
        Store store = new Store(context);
        store.setFavourite(old, true);
        store.prefs.edit().putString("last", old).apply();
        store.setPlaylists(new java.util.LinkedHashMap<>(java.util.Collections.singletonMap("Mine", Arrays.asList("x", old))));
        Media.made = new File(context.getFilesDir(), "out");
        Media.made.createNewFile();
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            until(() -> l.getAdapter().getItemCount() > 0);
            m.videoMenu(in);
            row("Details").performClick();
            until(() -> ShadowDialog.getLatestDialog() instanceof AlertDialog && message().startsWith("Location: inside Novex Player"));
            dialog().getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
            shadowOf(getMainLooper()).idle();
            until(() -> !Copier.busy());
            assertArrayEquals("still encrypted", closed, Files.readAllBytes(Media.made.toPath()));
            assertEquals("Other.novex.mp4", Media.put.getAsString("_display_name"));
            assertEquals("Download/Novex Player", Media.put.getAsString("relative_path"));
            Video out = novex.list().get(0);
            assertEquals(now, out.uri.toString());
            assertEquals("not there twice", 0, new File(context.getFilesDir(), "novex").list().length);
            assertEquals("goes on where it was", 600_000, store.resumeFrom(now), 1000);
            assertTrue(store.favourite(now));
            assertEquals(now, store.prefs.getString("last", null));
            assertEquals(Arrays.asList("x", now), store.playlists().get("Mine"));
            m.videoMenu(out);
            assertNull("is out already", row("Move to Download"));
            row("Details").performClick();
            until(() -> ShadowDialog.getLatestDialog() instanceof AlertDialog && message().startsWith("Location: Phone / Download / Novex Player\nFile: Other.novex.mp4"));
        }
        assertTrue(novex.delete(novex.list().get(0)));
        assertTrue(novex.list().isEmpty());
        assertEquals(0, new File(context.getFilesDir(), "novex").list().length);
        Library.queue = java.util.Collections.emptyList();
    }

    /** A line of the menu that is open, or null. */
    private static View row(String text) {
        java.util.ArrayList<View> found = new java.util.ArrayList<>();
        ShadowDialog.getLatestDialog().getWindow().getDecorView().findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT);
        View v = found.isEmpty() ? null : found.get(0);
        while (v != null && !v.hasOnClickListeners()) v = (View) v.getParent();
        return v;
    }

    /** A pretend MediaStore: one video, and one new file. */
    public static class Media extends android.content.ContentProvider {
        static File video, made, novex; // the last one only where both kinds are made
        static ContentValues put;
        static Object[][] own = {}; // files of this app: number, name, folder, size
        static Object[][] videos = {}; // all on the phone, as Library reads them
        static final java.util.Map<String, File> files = new java.util.HashMap<>(); // by their number
        static boolean foreign; // may not be deleted without asking
        static String asked;
        static java.util.concurrent.CountDownLatch slow; // the phone takes its time

        static void reset() {
            own = videos = new Object[0][];
            files.clear();
            foreign = false;
            asked = null;
            slow = null;
        }

        @Override public boolean onCreate() { return true; }
        @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws java.io.FileNotFoundException {
            int number = Integer.parseInt(u.getLastPathSegment());
            if (number > 20 && !files.containsKey("" + number)) throw new java.io.FileNotFoundException();
            if (number > 20) return ParcelFileDescriptor.open(files.get("" + number), ParcelFileDescriptor.parseMode(mode));
            return ParcelFileDescriptor.open(u.getPath().endsWith("/10") ? novex : u.getPath().contains("downloads") ? made : video, ParcelFileDescriptor.parseMode(mode));
        }
        @Override public android.database.Cursor query(Uri u, String[] cols, String s, String[] args, String o) {
            android.database.MatrixCursor c = new android.database.MatrixCursor(cols);
            if (cols != null && cols.length == 4) for (Object[] r : own) c.addRow(r);
            try {
                if (slow != null && cols != null && cols.length == 9) slow.await();
            } catch (InterruptedException e) {
                return c;
            }
            if (cols != null && cols.length == 9) for (Object[] r : videos) c.addRow(r);
            return c;
        }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) {
            if (novex != null && v.getAsString("_display_name").endsWith(".novex.mp4")) return Uri.parse("content://media/external/downloads/10");
            put = new ContentValues(v);
            return Uri.parse("content://media/external/downloads/9");
        }
        @Override public android.os.Bundle call(String method, String arg, android.os.Bundle in) {
            android.content.ClipData d = in.getParcelable("clip_data");
            asked = method + " " + d.getItemAt(0).getUri();
            android.os.Bundle out = new android.os.Bundle();
            out.putParcelable("result", android.app.PendingIntent.getActivity(getContext(), 0, new Intent("x"), android.app.PendingIntent.FLAG_IMMUTABLE));
            return out;
        }
        @Override public int delete(Uri u, String s, String[] args) { if (foreign) throw new SecurityException(); return made.delete() ? 1 : 0; }
        @Override public int update(Uri u, ContentValues v, String s, String[] args) {
            if (!u.getPath().endsWith("/10")) put.putAll(v);
            return 1;
        }
    }

    @Test public void findsThemWhereverTheyAre() throws Exception {
        Robolectric.setupContentProvider(Media.class, "media");
        File a = new File(context.getFilesDir(), "1"), b = new File(context.getFilesDir(), "2"), c = new File(context.getFilesDir(), "3");
        Files.write(a.toPath(), seal(film(), null));
        Files.write(b.toPath(), seal(film(), PASSWORD));
        Files.write(c.toPath(), film());
        Media.files.put("21", a);
        Media.files.put("22", b);
        Media.files.put("23", a);
        Media.files.put("24", c);
        Media.files.put("25", c);
        Media.videos = new Object[][] {video(21, "One.novex.mp4", 0), video(22, "VID-1.mp4", 0), video(23, "One.novex (1).mp4", 0), video(24, "broken.mp4", 0), video(25, "my.novex.trip.mp4", 5000)};
        Novex novex = new Novex(context);
        java.util.Map<String, Video> got = new java.util.TreeMap<>();
        for (Video v : novex.library(true)) got.put(v.folderId == Library.NOVEX ? "novex " + v.name : v.name, v);
        assertEquals("each once, others stay", "[broken.mp4, my.novex.trip.mp4, novex One, novex VID-1]", got.keySet().toString());
        Video locked = got.get("novex VID-1");
        assertEquals("nothing known without the password", 0, locked.duration);
        novex.learn(locked.uri, 5000, 640, 360);
        until(() -> novex.list().stream().anyMatch(v -> v.duration == 5000));
        assertTrue(Novex.here(context, locked.uri));
        assertFalse(Novex.here(context, got.get("broken.mp4").uri));

        Store store = new Store(context); // a file manager moves it: for Android that may be a new file
        store.savePosition(locked.uri.toString(), 600_000, 1_200_000);
        store.setFavourite(locked.uri.toString(), true);
        Media.files.put("31", Media.files.remove("22"));
        Media.videos = new Object[][] {video(31, "VID-1.mp4", 0)};
        Media.files.remove("21");
        Media.files.remove("23");
        List<Video> now = novex.library(true);
        assertEquals("the other one was deleted", 1, now.size());
        assertEquals("content://media/external/video/media/31", now.get(0).uri.toString());
        assertEquals(5000, now.get(0).duration);
        assertEquals(600_000, store.resumeFrom(now.get(0).uri.toString()), 1000);
        assertTrue(store.favourite(now.get(0).uri.toString()));

        // Nothing but the permission, and no question
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        try (ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class)) {
            ShadowDialog.reset();
            MainActivity m = ctl.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            until(() -> l.getAdapter().getItemCount() > 0);
            assertEquals(Library.NOVEX, ((RowAdapter) l.getAdapter()).getCurrentList().get(0).video.folderId);
            assertNull(ShadowDialog.getLatestDialog());

            Media.foreign = true; // it belongs to the file manager: Android asks
            m.videoMenu(now.get(0));
            row("Delete").performClick();
            dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            until(() -> Media.asked != null);
            assertEquals("create_delete_request content://media/external/video/media/31", Media.asked);
        }
    }

    @Test public void opensWithTheLastList() throws Exception {
        Robolectric.setupContentProvider(Media.class, "media");
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        Media.videos = new Object[][] {video(41, "One.mp4", 1000), video(42, "Two.mp4", 1000)};
        assertTrue(Library.remembered(context).isEmpty());
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            RowAdapter l = (RowAdapter) ((androidx.recyclerview.widget.RecyclerView) c.setup().get().findViewById(R.id.list)).getAdapter();
            assertTrue(c.get().findViewById(R.id.foldersTab).isSelected());
            until(() -> l.getItemCount() == 1 && l.getCurrentList().get(0).count == 2);
        }
        Media.videos = new Object[][] {video(42, "Two.mp4", 1000)}; // one was deleted meanwhile
        Media.slow = new java.util.concurrent.CountDownLatch(1);
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            RowAdapter l = (RowAdapter) ((androidx.recyclerview.widget.RecyclerView) c.setup().get().findViewById(R.id.list)).getAdapter();
            assertEquals("at once", 1, l.getItemCount());
            assertEquals(2, l.getCurrentList().get(0).count);
            assertEquals("Somewhere", l.getCurrentList().get(0).video.folder);
            Media.slow.countDown();
            until(() -> l.getCurrentList().get(0).count == 1);
        }
        Library.forget(context);
        assertTrue(Library.remembered(context).isEmpty());
        Files.write(new File(context.getCacheDir(), "library").toPath(), new byte[] {0, 0, 0, 1, 0, 0, 0, 9, 1});
        assertTrue("half a file", Library.remembered(context).isEmpty());

        List<Video> many = new java.util.ArrayList<>();
        for (int i = 0; i < 5000; i++) many.add(new Video(Uri.parse("content://media/external/video/media/" + i), "A video with a name " + i + ".mp4", i % 50, "Folder " + i % 50, i, i, i, 1920, 1080));
        Library.remember(context, many);
        long start = System.nanoTime();
        assertEquals(5000, Library.remembered(context).size());
        System.out.println("5000 remembered videos read in " + (System.nanoTime() - start) / 1_000_000 + " ms");
    }

    private static Object[] video(long id, String name, long duration) { return new Object[] {id, name, 5L, "Somewhere", duration, 1000L, 1L, 0, 0}; }

    @Test public void oldOnesGetTheNewName() throws Exception {
        Robolectric.setupContentProvider(Media.class, "media");
        Media.video = new File(context.getFilesDir(), "moved");
        Files.write(Media.video.toPath(), seal(film(), null));
        Media.put = new ContentValues();
        Media.own = new Object[][] {{7L, "Mine.novex", "Movies/Drama/", 1L}, {8L, "x.novex.txt", "Download/", 1L}};
        Novex novex = new Novex(context);
        Uri now = Uri.parse("content://media/external/file/7");
        assertFalse("not known yet", Novex.here(context, now));
        List<Video> all = novex.library(false);
        assertEquals(1, all.size());
        assertEquals("Mine", all.get(0).name);
        assertEquals(now, all.get(0).uri);
        assertTrue(Novex.here(context, now));
        assertEquals("Mine.novex.mp4", Media.put.getAsString("_display_name"));
        assertEquals("video/mp4", Media.put.getAsString("mime_type"));
    }

    @Test public void namesWithoutTheEnding() {
        assertEquals("Film", Sealed.plain("Film.novex.mp4"));
        assertEquals("Film", Sealed.plain("Film.NOVEX"));
        assertEquals("Film (1)", Sealed.plain("Film.novex (1).mp4"));
        assertEquals("Film", Sealed.plain("Film.mp4"));
        assertEquals("Film.novexes", Sealed.plain("Film.novexes"));
    }

    @Test public void openedOnesAreKeptInDownload() throws Exception {
        org.robolectric.shadows.ShadowStatFs.registerStats(context.getFilesDir(), 1 << 30, 1 << 30, 1 << 30);
        Robolectric.setupContentProvider(Media.class, "media");
        Media.made = new File(context.getFilesDir(), "kept");
        Media.made.createNewFile();
        byte[] closed = seal(film(), null);
        Files.write(file.toPath(), closed);
        Sealed s = Sealed.read(context, uri, null);
        boolean[] done = {false};
        Novex novex = new Novex(context);
        org.junit.Assume.assumeTrue(context.getFilesDir().getUsableSpace() > 2L << 30);
        novex.keep(uri, s, "From a friend", 1000, 640, 360, () -> done[0] = true);
        until(() -> done[0]);
        assertEquals("From a friend.novex.mp4", Media.put.getAsString("_display_name"));
        assertEquals("Download/Novex Player", Media.put.getAsString("relative_path"));
        assertArrayEquals(closed, Files.readAllBytes(Media.made.toPath()));
        assertEquals("content://media/external/downloads/9", novex.list().get(0).uri.toString());
        assertEquals(novex.list().get(0).uri, Novex.twin(uri));
    }

    @Test public void copiesIntoAnotherFolder() throws Exception {
        Media.video = new File(context.getFilesDir(), "video");
        Media.made = file;
        byte[] film = new byte[700_001];
        new java.util.Random(5).nextBytes(film);
        Files.write(Media.video.toPath(), film);
        Robolectric.setupContentProvider(Media.class, "media");
        Video v = new Video(Uri.parse("content://media/external/video/media/1"), "My film.mp4", 1, "Camera", 1, film.length, 1, 1, 1);
        String[] said = {""};
        Copier.listener = new Copier.Listener() {
            @Override public void progress(int percent) {}
            @Override public void over(String message) { said[0] = message; }
        };
        try {
            file.delete();
            file.createNewFile();
            Copier.start(context, java.util.Collections.singletonList(v), "Movies/Drama");
            assertTrue(Copier.busy());
            until(() -> !Copier.busy());
            assertEquals("1 video copied to Movies/Drama", said[0]);
            org.junit.Assert.assertArrayEquals(film, Files.readAllBytes(file.toPath()));
            org.junit.Assert.assertArrayEquals("the video itself stays", film, Files.readAllBytes(Media.video.toPath()));
            assertEquals("My film.mp4", Media.put.getAsString("_display_name"));
            assertEquals("Movies/Drama", Media.put.getAsString("relative_path"));
            assertEquals(0, (int) Media.put.getAsInteger("is_pending"));
            Copier.start(context, Arrays.asList(v, v), "Movies/Drama");
            Copier.cancel();
            until(() -> !Copier.busy());
            assertTrue(said[0], said[0].startsWith("Stopped. 0 of 2") && (!file.exists() || Arrays.equals(film, Files.readAllBytes(file.toPath()))));
            Media.video.delete();
            Copier.start(context, java.util.Collections.singletonList(v), "Movies/Drama");
            until(() -> !Copier.busy());
            assertTrue(said[0], said[0].startsWith("0 of 1"));
            assertFalse("nothing half done stays", file.exists());
        } finally {
            Copier.listener = null;
        }
    }

    @Test public void makesACopyThatPlays() throws Exception {
        Media.video = new File(context.getFilesDir(), "video");
        Media.made = file;
        Media.put = null;
        file.delete();
        file.createNewFile();
        Files.write(Media.video.toPath(), film());
        Robolectric.setupContentProvider(Media.class, "media");
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            Video v = new Video(Uri.parse("content://media/external/video/media/1"), "My film.mp4", 1, "Camera", 1, 1, 1, 1, 1);
            m.askSeal(v);
            aSwitch(dialog().getWindow().getDecorView()).setChecked(true);
            type("short", "short");
            assertTrue(dialog().isShowing());
            type(PASSWORD, "correct house");
            assertTrue(dialog().isShowing());
            assertFalse(Sealer.busy());
            type(PASSWORD, PASSWORD);
            assertTrue(Sealer.busy());
            until(() -> !Sealer.busy());
            assertTrue(message(), message().startsWith("My film.novex.mp4"));
        }
        assertEquals("My film.novex.mp4", Media.put.getAsString("_display_name"));
        assertEquals("Download/Novex Player", Media.put.getAsString("relative_path"));
        assertEquals(0, (int) Media.put.getAsInteger("is_pending"));
        assertArrayEquals("the original is untouched", film(), Files.readAllBytes(Media.video.toPath()));
        Sealed.unlock(context, uri, PASSWORD);
        assertArrayEquals(film(), read(0, C.LENGTH_UNSET));

        assertEquals("My film", new Novex(context).list().get(0).name);

        // Without a password: one touch
        Video film = new Video(Uri.parse("content://media/external/video/media/1"), "My film.mp4", 1, "Camera", 1, 1, 1, 1, 1);
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            m.askSeal(film);
            assertFalse(aSwitch(dialog().getWindow().getDecorView()).isChecked());
            dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            assertTrue(Sealer.busy());
            until(() -> !Sealer.busy());
            dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick(); // share
            Intent sent = null;
            shadowOf(getMainLooper()).idle();
            for (Intent i; sent == null && (i = shadowOf(m).getNextStartedActivity()) != null; ) sent = i.getParcelableExtra(Intent.EXTRA_INTENT); // the question for permission is one too
            assertEquals("content://media/external/downloads/9", sent.getParcelableExtra(Intent.EXTRA_STREAM).toString());
            assertTrue(sent.getStringExtra(Intent.EXTRA_TEXT).contains(MainActivity.APP_LINK));
        }
        Sealed.forget();
        Sealed.unlock(context, uri, null);
        assertArrayEquals(film(), read(0, C.LENGTH_UNSET));

        // Stopped: nothing half made stays
        Sealer.start(context, film, PASSWORD);
        Sealer.cancel();
        until(() -> !Sealer.busy());
        assertFalse(file.exists());
    }
}
