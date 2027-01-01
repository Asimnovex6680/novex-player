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
            assertEquals("Other.novex", Media.put.getAsString("_display_name"));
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
            until(() -> ShadowDialog.getLatestDialog() instanceof AlertDialog && message().startsWith("Location: Phone / Download / Novex Player\nFile: Other.novex"));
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

        @Override public boolean onCreate() { return true; }
        @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws java.io.FileNotFoundException {
            return ParcelFileDescriptor.open(u.getPath().endsWith("/10") ? novex : u.getPath().contains("downloads") ? made : video, ParcelFileDescriptor.parseMode(mode));
        }
        @Override public android.database.Cursor query(Uri u, String[] cols, String s, String[] args, String o) {
            android.database.MatrixCursor c = new android.database.MatrixCursor(cols);
            if (cols != null && cols.length == 4) for (Object[] r : own) c.addRow(r);
            return c;
        }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) {
            if (novex != null && v.getAsString("_display_name").endsWith(".novex")) return Uri.parse("content://media/external/downloads/10");
            put = new ContentValues(v);
            return Uri.parse("content://media/external/downloads/9");
        }
        @Override public int delete(Uri u, String s, String[] args) { return made.delete() ? 1 : 0; }
        @Override public int update(Uri u, ContentValues v, String s, String[] args) {
            if (!u.getPath().endsWith("/10")) put.putAll(v);
            return 1;
        }
    }

    /** The folders of the phone, as Android's file picker shows them. Numbers of documents are paths below "root". */
    public static class Documents extends android.content.ContentProvider {
        static File root;

        private static File at(Uri u) { return new File(root, android.provider.DocumentsContract.getDocumentId(u).substring("primary:".length())); }
        @Override public boolean onCreate() { return true; }
        @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws java.io.FileNotFoundException { return ParcelFileDescriptor.open(at(u), ParcelFileDescriptor.parseMode(mode)); }
        @Override public android.database.Cursor query(Uri u, String[] cols, String s, String[] args, String o) {
            android.database.MatrixCursor c = new android.database.MatrixCursor(cols);
            String id = android.provider.DocumentsContract.getDocumentId(u);
            if (cols.length == 1) {
                c.addRow(new Object[] {at(u).getName()});
                return c;
            }
            File[] in = at(u).listFiles();
            if (in != null) for (File f : in) c.addRow(new Object[] {id + "/" + f.getName(), f.getName(), f.isDirectory() ? "vnd.android.document/directory" : "application/octet-stream"});
            return c;
        }
        @Override public android.os.Bundle call(String method, String arg, android.os.Bundle in) {
            Uri u = in.getParcelable("uri");
            android.os.Bundle out = new android.os.Bundle();
            if (method.equals("android:deleteDocument")) at(u).delete();
            if (method.equals("android:renameDocument")) {
                File now = new File(at(u).getParentFile(), in.getString("_display_name"));
                at(u).renameTo(now);
                String id = android.provider.DocumentsContract.getDocumentId(u);
                out.putParcelable("uri", android.provider.DocumentsContract.buildDocumentUriUsingTree(u, id.substring(0, id.lastIndexOf('/') + 1) + now.getName()));
            }
            return out;
        }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) { return null; }
        @Override public int delete(Uri u, String s, String[] args) { return 0; }
        @Override public int update(Uri u, ContentValues v, String s, String[] args) { return 0; }
    }

    @Test public void findsThemInFolders() throws Exception {
        Media.own = new Object[0][];
        Robolectric.setupContentProvider(Media.class, "media");
        Robolectric.setupContentProvider(Documents.class, "com.android.externalstorage.documents");
        Documents.root = new File(context.getFilesDir(), "phone");
        File deep = new File(Documents.root, "Films/Drama/Old");
        assertTrue(deep.mkdirs());
        byte[] free = seal(film(), null), locked = seal(film(), PASSWORD);
        File one = new File(deep, "One.novex"), two = new File(Documents.root, "Films/Two.NOVEX");
        Files.write(one.toPath(), free);
        Files.write(two.toPath(), locked);
        Files.write(new File(deep, "Same again.novex").toPath(), free);
        Files.write(new File(deep, "not one of ours.novex").toPath(), new byte[100]);
        Files.write(new File(deep, "film.mp4").toPath(), film());

        Novex novex = new Novex(context);
        assertEquals("nothing was allowed yet", 0, novex.find());
        Uri tree = android.provider.DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Films");
        assertFalse(Novex.allow(context, android.provider.DocumentsContract.buildTreeDocumentUri("some.cloud", "x")));
        assertTrue(Novex.allow(context, tree));
        assertEquals("Phone/Films", Novex.folderName(Novex.folders(context).get(0)));
        assertEquals("each video once", 2, novex.find());
        assertEquals("nothing new", 0, novex.find());
        java.util.Map<String, Video> list = new java.util.HashMap<>();
        for (Video v : novex.list()) list.put(v.name, v);
        Video secret = list.get("Two"), open = list.containsKey("One") ? list.get("One") : list.get("Same again");
        assertTrue(Novex.here(context, secret.uri));
        assertEquals("Phone/Films", novex.where(secret)[0]);
        assertEquals("Two.NOVEX", novex.where(secret)[1]);
        assertEquals("Phone/Films/Drama/Old", novex.where(open)[0]);
        assertEquals("nothing known without the password", 0, secret.duration);
        novex.learn(secret.uri, 5000, 640, 360);
        until(() -> novex.list().stream().anyMatch(v -> v.duration == 5000));

        Store store = new Store(context);
        store.savePosition(secret.uri.toString(), 600_000, 1_200_000);
        File moved = new File(deep, "Two.novex"); // with a file manager
        assertTrue(two.renameTo(moved));
        assertEquals("the same video in another place", 1, novex.find());
        Video now = novex.list().stream().filter(v -> v.name.equals("Two")).findFirst().get();
        assertEquals("Phone/Films/Drama/Old", novex.where(now)[0]);
        assertEquals(5000, now.duration);
        assertEquals(600_000, store.resumeFrom(now.uri.toString()), 1000);

        novex.rename(now, "Three");
        assertTrue(new File(deep, "Three.novex").exists());
        now = novex.list().stream().filter(v -> v.name.equals("Three")).findFirst().get();
        assertEquals("Three.novex", novex.where(now)[1]);
        assertEquals(0, novex.find());
        assertTrue(novex.delete(now));
        assertFalse(new File(deep, "Three.novex").exists());
        assertEquals(1, novex.list().size());

        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) { // one that comes while the app is open
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            Files.write(two.toPath(), locked);
            m.findViewById(R.id.menuBtn).performClick();
            row("Find Novex videos").performClick();
            row("Look again").performClick();
            until(() -> l.getAdapter().getItemCount() > 0 && ((RowAdapter) l.getAdapter()).getCurrentList().get(0).count == 2);
        }
        Novex.forgetFolder(context, tree);
        assertTrue(Novex.folders(context).isEmpty());
    }

    @Test public void asksWhereALostOneIs() throws Exception {
        Media.own = new Object[0][];
        Robolectric.setupContentProvider(Media.class, "media");
        Robolectric.setupContentProvider(Documents.class, "com.android.externalstorage.documents");
        Documents.root = new File(context.getFilesDir(), "phone");
        File films = new File(Documents.root, "Films"), before = new File(films, "One.novex"), after = new File(Documents.root, "One.novex");
        assertTrue(films.mkdirs());
        Files.write(before.toPath(), seal(film(), null));
        Novex novex = new Novex(context);
        assertTrue(Novex.allow(context, android.provider.DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Films")));
        assertEquals(1, novex.find());
        assertTrue(novex.lost().isEmpty());
        Store store = new Store(context);
        store.savePosition(novex.list().get(0).uri.toString(), 600_000, 1_200_000);

        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class);
        MainActivity m = c.setup().get();
        androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
        until(() -> l.getAdapter().getItemCount() > 0);
        ShadowDialog.reset();
        c.pause().stop();
        assertTrue(before.renameTo(after)); // where no folder may be chosen
        c.restart().start().resume();
        until(() -> ShadowDialog.getLatestDialog() != null);
        assertTrue(message(), message().startsWith("\"One\" is not in the old place"));
        until(() -> novex.lost().isEmpty()); // asked once
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(getMainLooper()).idle();
        org.robolectric.shadows.ShadowActivity.IntentForResult asked = shadowOf(m).getNextStartedActivityForResult();
        while (!Intent.ACTION_OPEN_DOCUMENT.equals(asked.intent.getAction())) asked = shadowOf(m).getNextStartedActivityForResult(); // the permission first
        Uri chosen = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:One.novex");
        shadowOf(m).receiveResult(asked.intent, android.app.Activity.RESULT_OK, new Intent().setData(chosen));
        until(() -> !novex.list().isEmpty());
        Video v = novex.list().get(0);
        assertEquals(chosen, v.uri);
        assertEquals("One", v.name);
        assertEquals("Phone", novex.where(v)[0]);
        assertEquals("One.novex", novex.where(v)[1]);
        assertTrue(Novex.here(context, chosen));
        until(() -> store.resumeFrom(chosen.toString()) > 0); // written right after the address
        assertEquals("goes on where it was", 600_000, store.resumeFrom(chosen.toString()), 1000);
        assertEquals("chosen twice", 1, novex.add(Arrays.asList(chosen)));
        Files.write(new File(Documents.root, "other.novex").toPath(), new byte[100]);
        assertEquals(0, novex.add(Arrays.asList(android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:other.novex"))));
        assertTrue(after.delete());
        assertEquals("lost once more", 1, novex.lost().size());
        c.pause().stop().destroy();
    }

    @Test public void findsItsOwnAfterTheyWereMoved() throws Exception {
        Robolectric.setupContentProvider(Media.class, "media");
        Media.video = new File(context.getFilesDir(), "moved");
        Files.write(Media.video.toPath(), seal(film(), null));
        Media.own = new Object[][] {{7L, "Mine.novex", "Movies/Drama/", 1L}, {8L, "x.novex.txt", "Download/", 1L}};
        Novex novex = new Novex(context);
        Uri now = Uri.parse("content://media/external/file/7");
        assertFalse("not known yet", Novex.here(context, now));
        assertEquals(1, novex.find());
        assertEquals("Mine", novex.list().get(0).name);
        assertEquals(now, novex.list().get(0).uri);
        assertTrue(Novex.here(context, now));
        Media.own = new Object[0][];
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
        assertEquals("From a friend.novex", Media.put.getAsString("_display_name"));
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
            assertTrue(message(), message().startsWith("My film.novex"));
        }
        assertEquals("My film.novex", Media.put.getAsString("_display_name"));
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
