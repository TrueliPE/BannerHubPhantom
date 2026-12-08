package com.phantom.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Private provider configuration. API keys are never persisted in plaintext. */
public final class PhantomAiSettings {
    private static final String PREFS = "phantom_ai_settings";
    private static final String ALIAS = "phantom_ai_api_key_v1";
    private static final String KEY = "api_key_ciphertext";
    private static final byte[] AAD = "com.phantom.ai.api-key.v1".getBytes(StandardCharsets.UTF_8);
    private static final String DEFAULT_ENDPOINT = "https://api.openai.com/v1";
    private static final String DEFAULT_MODEL = "gpt-4o-mini";

    private PhantomAiSettings() {}

    public static final class Value {
        public final String endpoint;
        public final String model;
        public final boolean hasKey;

        private Value(String endpoint, String model, boolean hasKey) {
            this.endpoint = endpoint;
            this.model = model;
            this.hasKey = hasKey;
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized Value load(Context context) {
        SharedPreferences prefs = preferences(context);
        return new Value(prefs.getString("endpoint", DEFAULT_ENDPOINT),
                prefs.getString("model", DEFAULT_MODEL), prefs.contains(KEY));
    }

    /** A blank key retains it only for the same endpoint; a provider change clears the old key. */
    public static synchronized void save(Context context, String endpoint, String model,
            String key) throws Exception {
        String checkedEndpoint = normalizeEndpoint(endpoint);
        String checkedModel = validateModel(model);
        SharedPreferences prefs = preferences(context);
        SharedPreferences.Editor editor = prefs.edit()
                .putString("endpoint", checkedEndpoint).putString("model", checkedModel);
        if ((key == null || key.isEmpty())
                && !checkedEndpoint.equals(prefs.getString("endpoint", DEFAULT_ENDPOINT))) editor.remove(KEY);
        if (key != null && !key.isEmpty()) {
            validateKey(key);
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(true));
                cipher.updateAAD(AAD);
                byte[] encrypted = cipher.doFinal(key.getBytes(StandardCharsets.UTF_8));
                editor.putString(KEY, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
                        + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP));
            } catch (Exception failure) {
                // Provider exceptions must never escape with key material or provider URLs.
                throw new Exception("Cannot securely store the API key. AndroidKeyStore is unavailable.");
            }
        }
        if (!editor.commit()) throw new Exception("Cannot save AI settings.");
    }

    public static synchronized void clearKey(Context context) throws Exception {
        if (!preferences(context).edit().remove(KEY).commit()) {
            throw new Exception("Cannot delete the API key.");
        }
    }

    static synchronized String readKey(Context context) throws Exception {
        String stored = preferences(context).getString(KEY, null);
        if (stored == null) throw new Exception("Set an API key in AI settings first.");
        try {
            if (stored.length() > 12000) throw new IllegalArgumentException();
            String[] parts = stored.split(":", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            if (iv.length != 12) throw new IllegalArgumentException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(false), new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            String key = new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)),
                    StandardCharsets.UTF_8);
            validateKey(key);
            return key;
        } catch (Exception failure) {
            throw new Exception("Cannot unlock the API key. Delete it and enter it again.");
        }
    }

    private static SecretKey encryptionKey(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        if (!create) throw new IllegalStateException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,
                "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    static String normalizeEndpoint(String endpoint) throws Exception {
        if (endpoint == null || endpoint.length() > 2048) throw invalidEndpoint();
        String value = endpoint.trim();
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getHost().isEmpty() || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getPort() < -1 || uri.getPort() == 0 || uri.getPort() > 65535
                    || uri.isOpaque()) throw invalidEndpoint();
            // Reject decoded controls, backslashes and dot segments, including percent-encoded ones.
            String path = uri.getPath();
            if (path != null) {
                if (path.contains("\\") || path.contains("/../") || path.endsWith("/..")
                        || path.contains("/./") || path.endsWith("/.")) throw invalidEndpoint();
                for (int i = 0; i < path.length(); i++) {
                    if (Character.isISOControl(path.charAt(i))) throw invalidEndpoint();
                }
            }
            new URL(value);
            while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
            return value;
        } catch (Exception failure) {
            throw invalidEndpoint();
        }
    }

    static URL completionUrl(String endpoint) throws Exception {
        String value = normalizeEndpoint(endpoint);
        return new URL(value.endsWith("/chat/completions") ? value : value + "/chat/completions");
    }

    private static Exception invalidEndpoint() {
        return new Exception("Use an HTTPS provider base URL or HTTPS /chat/completions URL without credentials, query or fragment.");
    }

    static String validateModel(String model) throws Exception {
        if (model == null) throw new Exception("Enter a model name.");
        String value = model.trim();
        if (value.isEmpty() || value.length() > 200) throw new Exception("Model name must contain 1–200 characters.");
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) throw new Exception("Invalid model name.");
        }
        return value;
    }

    private static void validateKey(String key) throws Exception {
        if (key.isEmpty() || key.length() > 4096) throw new Exception("API key must contain 1–4096 characters.");
        for (int i = 0; i < key.length(); i++) {
            char ch = key.charAt(i);
            if (ch < 0x21 || ch > 0x7e) throw new Exception("API key must use printable characters without spaces.");
        }
    }
}
