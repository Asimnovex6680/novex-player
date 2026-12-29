package com.asim.videoplayer;

import android.app.Activity;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * The fingerprint (or a face the phone trusts as much) instead of the PIN. Android asks for it and only says yes or no.
 * The yes is proved with a key that Android destroys when a fingerprint is added: whoever knows the PIN of the phone
 * could add their own, and must not get into the private folder with it.
 */
@RequiresApi(30)
final class Finger {
    private static final String KEY = "private_folder";
    private static final int STRONG = BiometricManager.Authenticators.BIOMETRIC_STRONG;

    private Finger() {}

    static boolean there(Activity a) {
        BiometricManager m = a.getSystemService(BiometricManager.class);
        return m != null && m.canAuthenticate(STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
    }

    /** For the fingerprints of now. */
    static boolean newKey() {
        try {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setUserAuthenticationRequired(true)
                    .setInvalidatedByBiometricEnrollment(true).build());
            g.generateKey();
            return true;
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    private static Cipher cipher() {
        try {
            KeyStore s = KeyStore.getInstance("AndroidKeyStore");
            s.load(null);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, (SecretKey) s.getKey(KEY, null));
            return c;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            return null; // no key, or the fingerprints of the phone are not the same any more
        }
    }

    /** Asks for it. Says "" for yes, and otherwise what to tell the user (null: nothing). Not possible at all: false. */
    static boolean ask(Activity a, CancellationSignal stop, Consumer<String> answer) {
        Cipher c = cipher();
        if (c == null) return false;
        new BiometricPrompt.Builder(a).setTitle("Private folder").setNegativeButton("Use PIN", a.getMainExecutor(), (d, w) -> answer.accept(null))
                .setAllowedAuthenticators(STRONG).setConfirmationRequired(false).build()
                .authenticate(new BiometricPrompt.CryptoObject(c), stop, a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult r) {
                        try {
                            r.getCryptoObject().getCipher().doFinal(new byte[1]);
                            answer.accept("");
                        } catch (GeneralSecurityException | RuntimeException e) {
                            answer.accept("Please use your PIN");
                        }
                    }

                    @Override public void onAuthenticationError(int code, CharSequence why) {
                        boolean closed = code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED;
                        answer.accept(closed || why == null ? null : why.toString());
                    }
                });
        return true;
    }
}
