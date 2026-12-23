package kr.co.finel.samgim;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** 로그인 토큰을 Android Keystore의 키로 암호화해 저장한다. 화면에서는 src/native.ts가 쓴다. */
@CapacitorPlugin(name = "SessionVault")
public class SessionVaultPlugin extends Plugin {

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "formmate.session";
    private static final String ENTRY = "session";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    @PluginMethod
    public void get(PluginCall call) {
        String stored = preferences().getString(ENTRY, null);
        String value = null;
        if (stored != null) {
            try {
                value = decrypt(stored);
            } catch (Exception exception) {
                // 키가 사라졌거나 값이 깨졌으면 다시 읽을 수 없다. 지우고 새로 로그인하게 한다.
                preferences().edit().remove(ENTRY).commit();
                call.reject("저장한 로그인을 읽지 못했습니다.", exception);
                return;
            }
        }
        call.resolve(new JSObject().put("value", value == null ? JSONObject.NULL : value));
    }

    @PluginMethod
    public void set(PluginCall call) {
        String value = call.getString("value");
        if (value == null) {
            call.reject("value가 없습니다.");
            return;
        }
        try {
            finish(call, preferences().edit().putString(ENTRY, encrypt(value)).commit());
        } catch (Exception exception) {
            call.reject("로그인을 저장하지 못했습니다.", exception);
        }
    }

    @PluginMethod
    public void clear(PluginCall call) {
        finish(call, preferences().edit().remove(ENTRY).commit());
    }

    private static void finish(PluginCall call, boolean saved) {
        if (saved) {
            call.resolve();
        } else {
            call.reject("로그인 저장소에 쓰지 못했습니다.");
        }
    }

    private SharedPreferences preferences() {
        return getContext().getSharedPreferences("session-vault", Context.MODE_PRIVATE);
    }

    private static String encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        byte[] joined = new byte[IV_LENGTH + encrypted.length];
        System.arraycopy(iv, 0, joined, 0, IV_LENGTH);
        System.arraycopy(encrypted, 0, joined, IV_LENGTH, encrypted.length);
        return Base64.encodeToString(joined, Base64.NO_WRAP);
    }

    private static String decrypt(String stored) throws Exception {
        byte[] joined = Base64.decode(stored, Base64.NO_WRAP);
        if (joined.length <= IV_LENGTH) {
            throw new GeneralSecurityException("저장한 값이 너무 짧습니다.");
        }
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, joined, 0, IV_LENGTH));
        return new String(cipher.doFinal(joined, IV_LENGTH, joined.length - IV_LENGTH), StandardCharsets.UTF_8);
    }

    private static SecretKey key() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE);
        keyStore.load(null);
        if (keyStore.getKey(KEY_ALIAS, null) instanceof SecretKey existing) {
            return existing;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(
            new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        );
        return generator.generateKey();
    }
}
