package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings

/** Encrypts the values [EncryptedSettings] keeps. [decrypt] gives null for anything it can't read back. */
interface ValueCipher {
    fun encrypt(plain: String): String

    fun decrypt(stored: String): String?
}

/**
 * [Settings] whose values [store] only ever holds encrypted with [cipher]; the keys stay readable, they are names like
 * `session`. Every value is kept as text, so a value that doesn't decrypt or doesn't parse as the type asked for,
 * e.g. after a backup was restored onto a phone without the key, reads as missing instead of failing.
 */
class EncryptedSettings(private val store: Settings, private val cipher: ValueCipher) : Settings {
    override val keys: Set<String> get() = store.keys
    override val size: Int get() = store.size

    override fun clear() = store.clear()

    override fun remove(key: String) = store.remove(key)

    override fun hasKey(key: String): Boolean = read(key) != null

    private fun write(key: String, value: String) = store.putString(key, cipher.encrypt(value))

    private fun read(key: String): String? = store.getStringOrNull(key)?.let(cipher::decrypt)

    override fun putString(key: String, value: String) = write(key, value)
    override fun getStringOrNull(key: String): String? = read(key)
    override fun getString(key: String, defaultValue: String): String = read(key) ?: defaultValue

    override fun putInt(key: String, value: Int) = write(key, value.toString())
    override fun getIntOrNull(key: String): Int? = read(key)?.toIntOrNull()
    override fun getInt(key: String, defaultValue: Int): Int = getIntOrNull(key) ?: defaultValue

    override fun putLong(key: String, value: Long) = write(key, value.toString())
    override fun getLongOrNull(key: String): Long? = read(key)?.toLongOrNull()
    override fun getLong(key: String, defaultValue: Long): Long = getLongOrNull(key) ?: defaultValue

    override fun putFloat(key: String, value: Float) = write(key, value.toString())
    override fun getFloatOrNull(key: String): Float? = read(key)?.toFloatOrNull()
    override fun getFloat(key: String, defaultValue: Float): Float = getFloatOrNull(key) ?: defaultValue

    override fun putDouble(key: String, value: Double) = write(key, value.toString())
    override fun getDoubleOrNull(key: String): Double? = read(key)?.toDoubleOrNull()
    override fun getDouble(key: String, defaultValue: Double): Double = getDoubleOrNull(key) ?: defaultValue

    override fun putBoolean(key: String, value: Boolean) = write(key, value.toString())
    override fun getBooleanOrNull(key: String): Boolean? = read(key)?.toBooleanStrictOrNull()
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = getBooleanOrNull(key) ?: defaultValue
}
