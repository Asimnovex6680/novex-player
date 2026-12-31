package com.asim.videoplayer;

import android.content.Context;
import android.net.Uri;
import java.io.EOFException;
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
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * A Novex-only video (.novex): a whole video file, encrypted with a password. Other players see only noise.
 *
 * Head: "NOVEXVID", version (1 byte), rounds (int), salt (16 bytes), length of the video (long), and a tag that only the right password makes.
 * Then the video in blocks of 64 KB, each with AES-256-GCM and its own tag, so the player can begin at any of them.
 * The key comes from the password and the salt, which is new for every file: so the number of the block is enough as nonce.
 * The head is part of every tag. Blocks that were changed, moved or left out are noticed.
 */
final class Sealed {
    static final String ENDING = ".novex";
    static final int SHORTEST = 8; // of a password. Whoever has the file can try as many as he likes
    static final int MAGIC = 8, HEAD = 53, TAG = 16, BLOCK = 1 << 16;
    private static final byte[] START = "NOVEXVID".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1, FIXED = HEAD - TAG, SALT = 16;
    private static final int ROUNDS = 300_000, MOST_ROUNDS = 5_000_000; // more would keep the phone busy for minutes: not one of our files

    /** The files whose password was typed, until the player is closed. */
    private static final Map<Uri, Sealed> open = new ConcurrentHashMap<>();

    /** Not a missing file, but Media3 tries every other problem three more times before it tells us. */
    static final class Locked extends FileNotFoundException {
        final Uri uri;

        Locked(Uri uri) {
            super("password needed");
            this.uri = uri;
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

    /** The first MAGIC bytes of a file. */
    static boolean is(byte[] first) { return Arrays.equals(first, START); }

    /** Makes the head of a new file. Slow on purpose, like {@link #read}: not on the main thread. */
    static Sealed create(String password, long length) throws GeneralSecurityException {
        byte[] salt = new byte[SALT];
        new SecureRandom().nextBytes(salt);
        byte[] head = ByteBuffer.allocate(FIXED).put(START).put((byte) VERSION).putInt(ROUNDS).put(salt).putLong(length).array();
        return new Sealed(head, length, key(password, salt, ROUNDS));
    }

    void writeHead(OutputStream out) throws IOException, GeneralSecurityException {
        out.write(head);
        out.write(cipher(Cipher.ENCRYPT_MODE, -1).doFinal());
    }

    static Sealed read(InputStream in, String password) throws IOException {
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
        if (b.get() != VERSION) throw new Refused("This video needs a newer version of Novex Player");
        int rounds = b.getInt();
        b.get(salt);
        long length = b.getLong();
        if (rounds < 1 || rounds > MOST_ROUNDS || length < 0) throw new Refused("This file is damaged or incomplete");
        try {
            Sealed s = new Sealed(head, length, key(password, salt, rounds));
            s.cipher(Cipher.DECRYPT_MODE, -1).doFinal(tag);
            return s;
        } catch (AEADBadTagException e) {
            throw new Refused("Wrong password");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** From now on the player can read this file. */
    static void unlock(Context c, Uri uri, String password) throws IOException {
        Sealed s;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("not opened");
            s = read(in, password);
        } catch (RuntimeException e) { // whatever the app it comes from throws
            throw new IOException(e);
        }
        long there = SeekFixer.size(c, uri);
        if (there > 0 && there < s.size()) throw new Refused("This file is incomplete. Copy or download it again");
        open.put(uri, s);
    }

    /** Of the whole file. */
    long size() { return HEAD + length + (length + BLOCK - 1) / BLOCK * TAG; }

    static long placeOf(long block) { return HEAD + block * (BLOCK + TAG); }

    /** How many bytes of the video are in this block. */
    int bytesIn(long block) { return (int) Math.min(BLOCK, length - block * BLOCK); }

    int seal(long block, byte[] in, int n, byte[] out) throws GeneralSecurityException { return cipher(Cipher.ENCRYPT_MODE, block).doFinal(in, 0, n, out); }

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

    private static void fill(InputStream in, byte[] to) throws IOException {
        for (int at = 0, n; at < to.length; at += n) if ((n = in.read(to, at, to.length - at)) < 0) throw new EOFException();
    }
}
