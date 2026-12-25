package app.omux.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class PairingStore {
    private static final String PROVIDER = "AndroidKeyStore";
    private final String alias;
    private final SharedPreferences preferences;

    PairingStore(Context context) {
        this(context, "omux-mobile-pairing");
    }

    PairingStore(Context context, String alias) {
        this.alias = alias;
        preferences = context.getSharedPreferences(alias, Context.MODE_PRIVATE);
    }

    String load() {
        return load("link");
    }

    String computerName() {
        return load("computerName");
    }

    private String load(String field) {
        String stored = preferences.getString(field, "");
        if (stored.isEmpty()) return "";
        try {
            String[] parts = stored.split(":", 2);
            if (parts.length != 2) return "";
            Base64.Decoder decoder = Base64.getDecoder();
            SecretKey key = key(false);
            if (key == null) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, decoder.decode(parts[0])));
            if (!field.equals("link")) cipher.updateAAD(field.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(decoder.decode(parts[1])), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException error) {
            return "";
        }
    }

    boolean save(String link) {
        return save(link, "");
    }

    boolean save(String link, String name) {
        try {
            SecretKey key = key(true);
            // Keep existing links readable by older builds. Never carry a label to a new pairing.
            var editor = preferences.edit().putString("link", seal(link, key, "link"));
            if (name.isEmpty()) editor.remove("computerName");
            else editor.putString("computerName", seal(name, key, "computerName"));
            return editor.commit();
        } catch (GeneralSecurityException | IOException error) {
            return false;
        }
    }

    private static String seal(String text, SecretKey key, String field) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        if (!field.equals("link")) cipher.updateAAD(field.getBytes(StandardCharsets.UTF_8));
        Base64.Encoder encoder = Base64.getEncoder();
        return encoder.encodeToString(cipher.getIV()) + ":"
                + encoder.encodeToString(cipher.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    }

    boolean forget() {
        return preferences.edit().remove("link").remove("computerName").commit();
    }

    private SecretKey key(boolean create) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(PROVIDER);
        store.load(null);
        if (store.containsAlias(alias)) return (SecretKey) store.getKey(alias, null);
        if (!create) return null;

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER);
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
