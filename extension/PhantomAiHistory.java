package com.phantom.ai;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded, private, authenticated local transcripts; no key material leaves AndroidKeyStore. */
public final class PhantomAiHistory {
    private static final String ALIAS = "phantom_ai_history_v1";
    private static final int MAX_CHARS = 64000;
    private static final int MAX_MESSAGE_CHARS = 16000;
    private static final int MAX_FILE_BYTES = 524288;
    private static final int MAX_GAMES = 32;
    private static final long MAX_DISK_BYTES = 4L * 1024 * 1024;

    private PhantomAiHistory() {}

    public static synchronized JSONArray loadDisplay(Context context, String gameId) throws Exception {
        try {
            JSONObject document = read(file(context, gameId));
            return clean(document.getJSONArray("display"), knownKey(context), 64, false);
        } catch (Exception failure) { throw storageFailure(); }
    }

    public static synchronized void appendDisplay(Context context, String gameId, String role,
            String content) throws Exception {
        try {
            File target = file(context, gameId);
            JSONObject document = read(target);
            String apiKey = knownKey(context);
            JSONArray display = document.getJSONArray("display");
            display.put(message(role, content, apiKey));
            document.put("display", clean(display, apiKey, 64, false));
            write(target, document);
        } catch (Exception failure) { throw storageFailure(); }
    }

    /** A fresh revision invalidates every outstanding model snapshot, even if the chat was empty. */
    public static synchronized void clear(Context context, String gameId) throws Exception {
        try { write(file(context, gameId), empty()); }
        catch (Exception failure) { throw storageFailure(); }
    }

    static final class Snapshot {
        final String revision;
        final String provider;
        final JSONArray messages;
        Snapshot(JSONObject document) throws Exception {
            revision = document.getString("revision");
            provider = document.getString("provider");
            messages = document.getJSONArray("model");
        }
    }

    static synchronized Snapshot loadModel(Context context, String gameId,
            PhantomAiSettings.Value config, String apiKey) throws Exception {
        try {
            File target = file(context, gameId);
            JSONObject document = read(target);
            String provider = digest(config.endpoint + "\u0000" + config.model + "\u0000" + apiKey);
            if (!provider.equals(document.getString("provider"))) {
                document.put("provider", provider).put("model", new JSONArray())
                        .put("revision", UUID.randomUUID().toString());
                write(target, document);
            }
            document.put("model", clean(document.getJSONArray("model"), apiKey, 12, true));
            return new Snapshot(document);
        } catch (Exception failure) { throw storageFailure(); }
    }

    static synchronized boolean saveModel(Context context, String gameId, Snapshot snapshot,
            String user, String assistant, String apiKey) throws Exception {
        try {
            File target = file(context, gameId);
            JSONObject document = read(target);
            if (!snapshot.revision.equals(document.getString("revision"))
                    || !snapshot.provider.equals(document.getString("provider"))) return false;
            JSONArray model = clean(document.getJSONArray("model"), apiKey, 12, true);
            model.put(message("user", user, apiKey)).put(message("assistant", assistant, apiKey));
            document.put("model", clean(model, knownKey(context), 12, true));
            write(target, document);
            return true;
        } catch (Exception failure) { throw storageFailure(); }
    }

    private static JSONObject empty() throws Exception {
        return new JSONObject().put("v", 1).put("revision", UUID.randomUUID().toString())
                .put("provider", "").put("display", new JSONArray()).put("model", new JSONArray());
    }

    private static String knownKey(Context context) throws Exception {
        synchronized (PhantomAiSettings.class) {
            return PhantomAiSettings.load(context).hasKey ? PhantomAiSettings.readKey(context) : "";
        }
    }

    private static JSONObject message(String role, String content, String key) throws Exception {
        if (role == null || role.isEmpty() || role.length() > 32 || content == null) {
            throw new IllegalArgumentException();
        }
        String safe = key.isEmpty() ? content : content.replace(key, "[REDACTED_API_KEY]");
        if (safe.length() > MAX_MESSAGE_CHARS) safe = safe.substring(0, MAX_MESSAGE_CHARS);
        return new JSONObject().put("role", role).put("content", safe);
    }

    private static JSONArray clean(JSONArray source, String key, int limit, boolean pairs) throws Exception {
        JSONArray checked = new JSONArray();
        int chars = 0;
        for (int i = 0; i < source.length(); i++) {
            JSONObject item = source.getJSONObject(i);
            if (item.length() != 2 || !(item.get("content") instanceof String)) throw new Exception();
            String role = item.getString("role");
            if (pairs && !(i % 2 == 0 ? "user" : "assistant").equals(role)) throw new Exception();
            JSONObject safe = message(role, item.getString("content"), key);
            checked.put(safe);
            chars += safe.getString("content").length();
        }
        if (pairs && source.length() % 2 != 0) throw new Exception();
        int start = 0;
        while (checked.length() - start > limit || chars > MAX_CHARS) {
            int remove = pairs ? 2 : 1;
            for (int i = 0; i < remove; i++) chars -= checked.getJSONObject(start++).getString("content").length();
        }
        JSONArray result = new JSONArray();
        for (int i = start; i < checked.length(); i++) result.put(checked.getJSONObject(i));
        return result;
    }

    private static File file(Context context, String gameId) throws Exception {
        if (context == null || (gameId != null && gameId.length() > 512)) throw new Exception();
        File directory = new File(context.getApplicationContext().getNoBackupFilesDir(), "phantom_ai_history");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new Exception();
        return new File(directory, digest(gameId == null ? "" : gameId) + ".bin");
    }

    private static String digest(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        char[] hex = new char[bytes.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            hex[i * 2] = digits[(bytes[i] & 255) >>> 4];
            hex[i * 2 + 1] = digits[bytes[i] & 15];
        }
        return new String(hex);
    }

    private static JSONObject read(File target) throws Exception {
        if (!target.exists() && !new File(target.getPath() + ".bak").exists()) return empty();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (FileInputStream input = new AtomicFile(target).openRead()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (bytes.size() + count > MAX_FILE_BYTES) throw new Exception();
                bytes.write(buffer, 0, count);
            }
        }
        byte[] encrypted = bytes.toByteArray();
        if (encrypted.length < 29 || encrypted[0] != 1) throw new Exception();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(false), new GCMParameterSpec(128, encrypted, 1, 12));
        cipher.updateAAD(target.getName().getBytes(StandardCharsets.UTF_8));
        String plaintext = new String(cipher.doFinal(encrypted, 13, encrypted.length - 13), StandardCharsets.UTF_8);
        PhantomAiClient.checkJsonNesting(plaintext);
        JSONObject document = new JSONObject(plaintext);
        if (document.getInt("v") != 1 || document.getString("revision").length() != 36
                || document.getString("provider").length() > 64) throw new Exception();
        document.put("display", clean(document.getJSONArray("display"), "", 64, false));
        document.put("model", clean(document.getJSONArray("model"), "", 12, true));
        return document;
    }

    private static void write(File target, JSONObject document) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(true));
        cipher.updateAAD(target.getName().getBytes(StandardCharsets.UTF_8));
        byte[] encrypted = cipher.doFinal(document.toString().getBytes(StandardCharsets.UTF_8));
        if (encrypted.length + 13 > MAX_FILE_BYTES) throw new Exception();
        AtomicFile atomic = new AtomicFile(target);
        FileOutputStream output = null;
        try {
            output = atomic.startWrite();
            output.write(1);
            output.write(cipher.getIV());
            output.write(encrypted);
            atomic.finishWrite(output);
        } catch (Exception failure) {
            if (output != null) atomic.failWrite(output);
            throw failure;
        }
        trimGames(target);
    }

    private static void trimGames(File current) throws Exception {
        File[] files = current.getParentFile().listFiles((directory, name) -> name.endsWith(".bin"));
        if (files == null) throw new Exception();
        long bytes = 0;
        for (File file : files) bytes += file.length();
        int remaining = files.length;
        java.util.Arrays.sort(files, (left, right) -> Long.compare(left.lastModified(), right.lastModified()));
        for (File file : files) {
            if (remaining <= MAX_GAMES && bytes <= MAX_DISK_BYTES) break;
            if (file.equals(current)) continue;
            long size = file.length();
            new AtomicFile(file).delete();
            if (file.exists()) throw new Exception();
            remaining--;
            bytes -= size;
        }
    }

    private static SecretKey encryptionKey(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        if (!create) throw new Exception();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    private static Exception storageFailure() {
        return new Exception("AI history is unavailable. Clear this chat to reset damaged history, or retry when secure storage is available.");
    }
}
