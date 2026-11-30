package org.erbeenjoyers.drinkwater

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val PREFS_NAME = "secure_settings"
private const val KEY_ALIAS = "drinkwater_settings"

/** Where androidx.security-crypto's EncryptedSharedPreferences kept the settings until it was deprecated. */
private const val OLD_PREFS_NAME = "session"

/**
 * The app's settings, among them the login token, with every value encrypted by an AES key that never leaves the
 * Android Keystore ([KeystoreCipher]). Settings saved by earlier versions move over the first time.
 */
fun createSecureSettings(context: Context): Settings {
    val settings = EncryptedSettings(
        SharedPreferencesSettings(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)),
        KeystoreCipher(KEY_ALIAS),
    )
    moveFromEncryptedSharedPreferences(context, settings)
    return settings
}

/**
 * Copies what EncryptedSharedPreferences holds into [settings] and deletes its file, so updating the app doesn't log
 * anyone out. Runs until the old file is gone; if it can't be read, e.g. its key went missing with a backup restored
 * onto another phone, it is deleted all the same and the user logs in again, as they would have before.
 * androidx.security-crypto stays a dependency only for this; it can go once updated phones have run it.
 */
@Suppress("DEPRECATION")
private fun moveFromEncryptedSharedPreferences(context: Context, into: Settings) {
    if (!File(context.dataDir, "shared_prefs/$OLD_PREFS_NAME.xml").exists()) return
    try {
        val old = androidx.security.crypto.EncryptedSharedPreferences.create(
            OLD_PREFS_NAME,
            androidx.security.crypto.MasterKeys.getOrCreate(androidx.security.crypto.MasterKeys.AES256_GCM_SPEC),
            context,
            androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        old.all.forEach { (key, value) ->
            when (value) {
                is String -> into.putString(key, value)
                is Int -> into.putInt(key, value)
                is Long -> into.putLong(key, value)
                is Float -> into.putFloat(key, value)
                is Boolean -> into.putBoolean(key, value)
            }
        }
    } catch (e: Exception) {
        Log.w("DrinkWater", "Could not read the old settings; starting over", e)
    }
    context.deleteSharedPreferences(OLD_PREFS_NAME)
}

/**
 * AES-256-GCM with a key the Android Keystore generates and keeps: the app can use it but never read it, so a copy of
 * the app's files is no use without the phone. Each value gets its own IV, stored in front of it.
 */
private class KeystoreCipher(private val alias: String) : ValueCipher {
    private val key: SecretKey by lazy {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey ?: generate()
    }

    private fun generate(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        val sealed = cipher.iv + cipher.doFinal(plain.encodeToByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String? =
        try {
            val sealed = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            }
            cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES).decodeToString()
        } catch (e: Exception) {
            // Another key wrote it (the Keystore lost ours, or a backup came from another phone), or it is damaged.
            null
        }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
