package de.baumann.browser.password;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Local encrypted vault for saved logins.
 *
 * <p>Every entry is stored in its own SQLite database ({@code password_vault.db}).
 * The origin is kept in plain text so lookups by site are cheap; username and
 * password are serialized to JSON and encrypted with an AES-256-GCM key that
 * lives in the Android Keystore and never leaves it.</p>
 */
public final class PasswordVault {

    private static final String TAG = "PasswordVault";
    private static final String DB_NAME = "password_vault.db";
    private static final int DB_VERSION = 1;
    private static final String TABLE = "entries";

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "foss_browser_password_vault_key_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private static volatile PasswordVault instance;
    private final DbHelper helper;

    private PasswordVault(Context context) {
        this.helper = new DbHelper(context.getApplicationContext());
    }

    public static PasswordVault getInstance(Context context) {
        if (instance == null) {
            synchronized (PasswordVault.class) {
                if (instance == null) {
                    instance = new PasswordVault(context);
                }
            }
        }
        return instance;
    }

    /**
     * Returns a canonical origin ({@code scheme://host[:port]}) for http/https URLs,
     * or {@code null} for anything else.
     */
    public static String originFromUrl(String url) {
        if (url == null) return null;
        String value = url.trim();
        if (value.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(value);
            String scheme = uri.getScheme();
            if (scheme == null) return null;
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return null;
            host = host.toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            boolean defaultPort = (port == 80 && "http".equals(scheme))
                    || (port == 443 && "https".equals(scheme));
            if (port > 0 && !defaultPort) {
                return scheme + "://" + host + ":" + port;
            }
            return scheme + "://" + host;
        } catch (Exception e) {
            return null;
        }
    }

    public static String hostOf(String origin) {
        if (origin == null) return "";
        try {
            String host = Uri.parse(origin).getHost();
            return host == null ? origin : host;
        } catch (Exception e) {
            return origin;
        }
    }

    public synchronized List<PasswordEntry> getAll() {
        List<PasswordEntry> result = new ArrayList<>();
        try (Cursor cursor = helper.getReadableDatabase().query(
                TABLE,
                new String[]{"id", "origin", "payload"},
                null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                PasswordEntry entry = decryptRow(cursor.getLong(0), cursor.getString(1), cursor.getString(2));
                if (entry != null) result.add(entry);
            }
        } catch (Exception e) {
            Log.e(TAG, "Could not load password vault", e);
        }
        result.sort(Comparator
                .comparing((PasswordEntry e) -> e.getOrigin() == null ? "" : e.getOrigin().toLowerCase(Locale.ROOT))
                .thenComparing(e -> e.getUsername() == null ? "" : e.getUsername().toLowerCase(Locale.ROOT)));
        return result;
    }

    public synchronized List<PasswordEntry> findByOrigin(String origin) {
        List<PasswordEntry> result = new ArrayList<>();
        String canonical = originFromUrl(origin);
        if (canonical == null) return result;
        for (PasswordEntry entry : getAll()) {
            if (canonical.equals(entry.getOrigin())) {
                result.add(entry);
            }
        }
        return result;
    }

    public synchronized PasswordEntry find(String origin, String username) {
        String canonical = originFromUrl(origin);
        if (canonical == null) return null;
        String user = username == null ? "" : username;
        for (PasswordEntry entry : getAll()) {
            if (canonical.equals(entry.getOrigin()) && user.equals(entry.getUsername())) {
                return entry;
            }
        }
        return null;
    }

    /**
     * Inserts a new entry or updates the existing one (matched by origin + username).
     *
     * @return the row id of the stored entry, or {@code -1} on failure
     */
    public synchronized long save(PasswordEntry entry) {
        if (entry == null) return -1;
        String canonical = originFromUrl(entry.getOrigin());
        if (canonical == null) return -1;
        String username = entry.getUsername() == null ? "" : entry.getUsername();
        String password = entry.getPassword() == null ? "" : entry.getPassword();
        long now = entry.getUpdatedAt() > 0 ? entry.getUpdatedAt() : System.currentTimeMillis();

        try {
            String payload = encryptPayload(canonical, username, password, now);
            SQLiteDatabase db = helper.getWritableDatabase();

            PasswordEntry existing = find(canonical, username);
            long targetId = existing != null ? existing.getId() : entry.getId();

            ContentValues values = new ContentValues();
            values.put("origin", canonical);
            values.put("payload", payload);

            if (targetId > 0) {
                int updated = db.update(TABLE, values, "id = ?", new String[]{String.valueOf(targetId)});
                if (updated > 0) return targetId;
            }
            return db.insert(TABLE, null, values);
        } catch (Exception e) {
            Log.e(TAG, "Could not save password entry", e);
            return -1;
        }
    }

    public synchronized void delete(long id) {
        try {
            helper.getWritableDatabase().delete(TABLE, "id = ?", new String[]{String.valueOf(id)});
        } catch (Exception e) {
            Log.e(TAG, "Could not delete password entry", e);
        }
    }

    public synchronized void deleteAll() {
        try {
            helper.getWritableDatabase().delete(TABLE, null, null);
        } catch (Exception e) {
            Log.e(TAG, "Could not clear password vault", e);
        }
    }

    private PasswordEntry decryptRow(long id, String origin, String payload) {
        try {
            JSONObject obj = new JSONObject(decryptPayload(payload));
            String username = obj.optString("u", "");
            String password = obj.optString("p", "");
            long updatedAt = obj.optLong("t", 0L);
            return new PasswordEntry(id, origin, username, password, updatedAt);
        } catch (Exception e) {
            // Corrupted row or Keystore key from another device (e.g. after backup restore).
            Log.w(TAG, "Skipping unreadable password entry: " + e.getMessage());
            return null;
        }
    }

    private static String encryptPayload(String origin, String username, String password, long updatedAt) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("o", origin);
        obj.put("u", username);
        obj.put("p", password);
        obj.put("t", updatedAt);
        byte[] plain = obj.toString().getBytes(StandardCharsets.UTF_8);

        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] iv = cipher.getIV();
        byte[] cipherText = cipher.doFinal(plain);

        byte[] combined = new byte[1 + iv.length + cipherText.length];
        combined[0] = (byte) iv.length;
        System.arraycopy(iv, 0, combined, 1, iv.length);
        System.arraycopy(cipherText, 0, combined, 1 + iv.length, cipherText.length);
        return Base64.encodeToString(combined, Base64.NO_WRAP);
    }

    private static String decryptPayload(String encoded) throws Exception {
        byte[] combined = Base64.decode(encoded, Base64.NO_WRAP);
        if (combined.length < 2) throw new IllegalArgumentException("Invalid payload");
        int ivLength = combined[0] & 0xFF;
        if (ivLength <= 0 || ivLength > 32 || combined.length <= 1 + ivLength) {
            throw new IllegalArgumentException("Invalid payload");
        }
        byte[] iv = new byte[ivLength];
        System.arraycopy(combined, 1, iv, 0, ivLength);

        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] plain = cipher.doFinal(combined, 1 + ivLength, combined.length - 1 - ivLength);
        return new String(plain, StandardCharsets.UTF_8);
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE);
        keyStore.load(null);
        KeyStore.Entry entry = keyStore.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry secretKeyEntry) {
            return secretKeyEntry.getSecretKey();
        }
        KeyGenerator keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        keyGenerator.init(spec);
        return keyGenerator.generateKey();
    }

    private static final class DbHelper extends SQLiteOpenHelper {
        DbHelper(Context context) {
            super(context, DB_NAME, null, DB_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE " + TABLE + " ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "origin TEXT NOT NULL, "
                    + "payload TEXT NOT NULL)");
            db.execSQL("CREATE INDEX idx_entries_origin ON " + TABLE + " (origin)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            // Version 1 - nothing to migrate yet.
        }
    }
}
