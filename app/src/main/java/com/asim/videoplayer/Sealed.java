package com.asim.videoplayer;

import android.content.Context;
import android.net.Uri;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongPredicate;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * A Novex-only video (.novex.mp4): a whole video file, encrypted. Other players see only noise.
 *
 * Head: "NOVEXVID", kind (1 byte), number (int), salt (16 bytes), length of the video (long), and a tag that only the right key makes.
 * Kind 1 needs a password; the number is how many rounds PBKDF2 makes with it. Kind 2 opens in every Novex Player: its key is made from the one that is
 * built into the app, and the number says which of them (there is only 1 so far). That keeps other players out, but nobody who takes the app apart.
 * Then the video in blocks of 64 KB, each with AES-256-GCM and its own tag, so the player can begin at any of them.
 * The key of a file also comes from its salt, which is new for every file: so the number of the block is enough as nonce.
 * The head is part of every tag. Blocks that were changed, moved or left out are noticed.
 */
final class Sealed {
    /** Android shows an app the files of others only when they are called like a video. So ours are, and are found wherever they lie. */
    static final String ENDING = ".novex.mp4";
    static final String OLD = ".novex"; // until 3.9.3
    static final int SHORTEST = 8; // of a password. Whoever has the file can try as many as he likes
    static final int MAGIC = 8, HEAD = 53, TAG = 16, BLOCK = 1 << 16;
    private static final byte[] START = "NOVEXVID".getBytes(StandardCharsets.US_ASCII);
    private static final int PASSWORD = 1, FREE = 2, FIXED = HEAD - TAG, SALT = 16;
    private static final int ROUNDS = 300_000, MOST_ROUNDS = 5_000_000; // more would keep the phone busy for minutes: not one of our files

    /** The one built into the app, or null: it is not in the source, see README. The same in every version, or older videos stay shut. */
    static byte[] appKey = bytes(BuildConfig.NOVEX_KEY);

    /** The files that were opened, until the player is closed. */
    private static final Map<Uri, Sealed> open = new ConcurrentHashMap<>();

    /** Not a missing file, but Media3 tries every other problem three more times before it tells us. */
    static final class Locked extends FileNotFoundException {
        final Uri uri;
        final boolean free; // no password needed, only unlock()

        Locked(Uri uri, byte[] first) {
            super("locked");
            this.uri = uri;
            free = first[MAGIC] == FREE;
        }
    }

    /** Its message is for the user. */
    static final class Refused extends IOException {
        Refused(String message) { super(message); }
    }

    final long length; // of the video inside
    private final byte[] head;
    private final SecretKeySpec key;

    private Sealed(byte[] head, long length, SecretKeySpec key) {
        this.head = head;
        this.length = length;
        this.key = key;
    }

    static Sealed known(Uri uri) { return open.get(uri); }

    static void forget() { open.clear(); }

    /** The first bytes of a file: MAGIC or more. */
    static boolean is(byte[] first) { return Arrays.equals(Arrays.copyOf(first, MAGIC), START); }

    /** The name of a file without our ending: also of "Film.novex (1).mp4", as Android calls the second one. */
    static String plain(String file) { return file.replaceAll("(?i)\\.mp4$", "").replaceAll("(?i)\\.novex(?![\\p{L}\\d])", ""); }

    /** Can videos without a password be made with this app? */
    static boolean hasAppKey() { return appKey != null; }

    private static byte[] bytes(String hex) {
        if (hex.isEmpty()) return null;
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Makes the head of a new file. A null password: for everybody with Novex Player. Slow on purpose, like {@link #read}: not on the main thread. */
    static Sealed create(String password, long length) throws GeneralSecurityException {
        if (password == null) return with(appKey, length);
        byte[] salt = salt();
        return new Sealed(head(PASSWORD, ROUNDS, salt, length), length, key(password, salt, ROUNDS));
    }

    /** With a key both sides know: also on the way from phone to phone, see Transfer. */
    static Sealed with(byte[] master, long length) throws GeneralSecurityException {
        byte[] salt = salt();
        return new Sealed(head(FREE, 1, salt, length), length, key(master, salt));
    }

    private static byte[] salt() {
        byte[] salt = new byte[SALT];
        new SecureRandom().nextBytes(salt);
        return salt;
    }

    private static byte[] head(int kind, int number, byte[] salt, long length) {
        return ByteBuffer.allocate(FIXED).put(START).put((byte) kind).putInt(number).put(salt).putLong(length).array();
    }

    void writeHead(OutputStream out) throws IOException, GeneralSecurityException {
        out.write(head);
        out.write(cipher(Cipher.ENCRYPT_MODE, -1).doFinal());
    }

    static Sealed read(Context c, Uri uri, String password) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("not opened");
            return read(in, password);
        } catch (RuntimeException e) { // whatever the app it comes from throws
            throw new IOException(e);
        }
    }

    /** The password only counts where one is needed. */
    static Sealed read(InputStream in, String password) throws IOException { return read(in, password, appKey); }

    static Sealed read(InputStream in, String password, byte[] master) throws IOException {
        byte[] head = new byte[FIXED], tag = new byte[TAG];
        try {
            fill(in, head);
            fill(in, tag);
        } catch (EOFException e) {
            throw new Refused("This file is damaged or incomplete");
        }
        ByteBuffer b = ByteBuffer.wrap(head);
        byte[] first = new byte[MAGIC], salt = new byte[SALT];
        b.get(first);
        if (!is(first)) throw new Refused("This is not a Novex-only video");
        int kind = b.get(), number = b.getInt();
        boolean free = kind == FREE;
        if (!free && kind != PASSWORD || free && number != 1) throw new Refused("This video needs a newer version of Novex Player");
        if (free && master == null) throw new Refused("This video needs the official Novex Player");
        if (!free && password == null) throw new Refused("This video needs a password");
        b.get(salt);
        long length = b.getLong();
        if (number < 1 || number > MOST_ROUNDS || length < 0) throw new Refused("This file is damaged or incomplete");
        try {
            Sealed s = new Sealed(head, length, free ? key(master, salt) : key(password, salt, number));
            s.cipher(Cipher.DECRYPT_MODE, -1).doFinal(tag);
            return s;
        } catch (AEADBadTagException e) {
            throw new Refused(free ? "This file is damaged or incomplete" : "Wrong password");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** From now on the player can read this file. The password may be null for one that has none. */
    static void unlock(Context c, Uri uri, String password) throws IOException {
        Sealed s = read(c, uri, password);
        long there = SeekFixer.size(c, uri);
        if (there > 0 && there < s.size()) throw new Refused("This file is incomplete. Copy or download it again");
        open.put(uri, s);
    }

    /** For the repaired copy of this video, see SeekFixer: nothing but this one can open it. */
    Sealed again(long length) throws GeneralSecurityException { return with(key.getEncoded(), length); }

    /** Lets the player read such a copy. False when it is not one of this video, or not whole. */
    boolean unlock(File copy) {
        try (InputStream in = new FileInputStream(copy)) {
            Sealed s = read(in, null, key.getEncoded());
            if (s.size() != copy.length()) return false;
            open.put(Uri.fromFile(copy), s);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Different for every file ever made, and the same for all copies of it. */
    String id() { return id(head); }

    static String id(byte[] head) {
        StringBuilder s = new StringBuilder();
        for (int i = MAGIC + 5; i < MAGIC + 5 + SALT; i++) s.append(String.format("%02x", head[i]));
        return s.toString();
    }

    /** Of the whole file. */
    long size() { return HEAD + length + (length + BLOCK - 1) / BLOCK * TAG; }

    static long placeOf(long block) { return HEAD + block * (BLOCK + TAG); }

    /** How many bytes of the video are in this block. */
    int bytesIn(long block) { return (int) Math.min(BLOCK, length - block * BLOCK); }

    int seal(long block, byte[] in, int n, byte[] out) throws GeneralSecurityException { return cipher(Cipher.ENCRYPT_MODE, block).doFinal(in, 0, n, out); }

    /** The whole file, head and blocks. The bytes of the video that are done go to "done", which says no to stop. */
    void write(InputStream video, OutputStream out, LongPredicate done) throws IOException, GeneralSecurityException {
        writeHead(out);
        byte[] plain = new byte[BLOCK], closed = new byte[BLOCK + TAG];
        for (long block = 0; block * BLOCK < length; block++) {
            int want = bytesIn(block);
            for (int have = 0, n; have < want; have += n) if ((n = video.read(plain, have, want - have)) < 0) throw new IOException("shorter than it said");
            out.write(closed, 0, seal(block, plain, want, closed));
            if (!done.test(block * BLOCK + want)) throw new IOException("stopped");
        }
        if (video.read() >= 0) throw new IOException("longer than it said"); // still being recorded
    }

    /** What is inside, from the first byte to the last. "in" stands right behind the head. */
    InputStream inside(InputStream in) {
        return new InputStream() {
            private final byte[] plain = new byte[BLOCK];
            private long block;
            private int at, end;

            private boolean more() throws IOException {
                if (at < end) return true;
                if (block * BLOCK >= length) return false;
                byte[] raw = new byte[bytesIn(block) + TAG];
                fill(in, raw);
                try {
                    end = unseal(block++, raw, raw.length, plain);
                } catch (GeneralSecurityException e) {
                    throw new IOException("damaged", e);
                }
                at = 0;
                return true;
            }

            @Override public int read() throws IOException { return more() ? plain[at++] & 255 : -1; }

            @Override public int read(byte[] to, int offset, int n) throws IOException {
                if (n == 0) return 0;
                if (!more()) return -1;
                n = Math.min(n, end - at);
                System.arraycopy(plain, at, to, offset, n);
                at += n;
                return n;
            }
        };
    }

    /** Never gives out anything that was changed. */
    int unseal(long block, byte[] in, int n, byte[] out) throws GeneralSecurityException { return cipher(Cipher.DECRYPT_MODE, block).doFinal(in, 0, n, out); }

    /** Block -1 is the tag of the head. */
    private Cipher cipher(int mode, long block) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(TAG * 8, ByteBuffer.allocate(12).putInt(0).putLong(block).array()));
        c.updateAAD(head);
        return c;
    }

    /** Written the same way by every keyboard, and without the space that comes along when it is copied out of a message. */
    static String tidy(String password) { return Normalizer.normalize(password, Normalizer.Form.NFC).trim(); }

    private static SecretKeySpec key(byte[] master, byte[] salt) throws GeneralSecurityException {
        if (master == null) throw new GeneralSecurityException("no key in this build");
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(master, "HmacSHA256"));
        return new SecretKeySpec(m.doFinal(salt), "AES");
    }

    private static SecretKeySpec key(String password, byte[] salt, int rounds) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(tidy(password).toCharArray(), salt, rounds, 256);
        try {
            return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
        } catch (IllegalArgumentException e) { // an empty password
            throw new GeneralSecurityException(e);
        } finally {
            spec.clearPassword();
        }
    }

    static void fill(InputStream in, byte[] to) throws IOException {
        for (int at = 0, n; at < to.length; at += n) if ((n = in.read(to, at, to.length - at)) < 0) throw new EOFException();
    }
}
