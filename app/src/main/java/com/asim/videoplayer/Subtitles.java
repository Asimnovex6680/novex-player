package com.asim.videoplayer;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Reads a subtitle file the user picked. Many are not UTF-8, which the player shows as question marks. */
final class Subtitles {
    private static final int MAX = 10 << 20;

    private Subtitles() {}

    /** A UTF-8 copy in the app's own folder (Android may empty the cache), or null when it cannot be read. */
    static Uri toUtf8(Context c, Uri uri, String name) {
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] part = new byte[16384];
            for (int n; (n = in.read(part)) > 0; ) {
                b.write(part, 0, n);
                if (b.size() > MAX) return null; // not a subtitle
            }
            File dir = new File(c.getFilesDir(), "subs");
            dir.mkdirs();
            File out = new File(dir, "sub_" + System.currentTimeMillis());
            Files.write(out.toPath(), decode(b.toByteArray()).getBytes(StandardCharsets.UTF_8));
            return Uri.fromFile(out);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static String decode(byte[] b) {
        if (b.length > 1 && (b[0] == (byte) 0xff && b[1] == (byte) 0xfe || b[0] == (byte) 0xfe && b[1] == (byte) 0xff)) {
            return new String(b, StandardCharsets.UTF_16);
        }
        try {
            String s = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString();
            return s.startsWith("\ufeff") ? s.substring(1) : s;
        } catch (CharacterCodingException e) {
            // An old Windows file. Mostly letters above 127: Arabic or Urdu. Only a few: Western accents.
            int high = 0, latin = 0;
            for (byte x : b) {
                if (x < 0) high++;
                else if (Character.isLetter(x)) latin++;
            }
            return new String(b, Charset.forName(high > latin ? "windows-1256" : "windows-1252"));
        }
    }
}
