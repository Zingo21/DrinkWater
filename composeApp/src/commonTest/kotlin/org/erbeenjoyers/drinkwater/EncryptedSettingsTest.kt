package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedSettingsTest {
    /** Stands in for the Keystore: "encrypts" by reversing and marking, and refuses what it didn't write. */
    private object Reversing : ValueCipher {
        override fun encrypt(plain: String) = "enc:" + plain.reversed()

        override fun decrypt(stored: String) = stored.removePrefix("enc:").takeIf { stored.startsWith("enc:") }?.reversed()
    }

    @Test
    fun `values are stored encrypted and read back as the type they were written as`() {
        val store = MapSettings()
        val settings = EncryptedSettings(store, Reversing)
        settings.putString("session", "{\"token\":\"abc\"}")
        settings.putInt("customAmountMl", 750)
        settings.putBoolean("reminders.enabled", true)
        settings.putLong("since", 1_700_000_000_000)

        assertEquals("enc:}\"cba\":\"nekot\"{", store.getStringOrNull("session"))
        assertEquals("{\"token\":\"abc\"}", settings.getStringOrNull("session"))
        assertEquals(750, settings.getIntOrNull("customAmountMl"))
        assertEquals(true, settings.getBoolean("reminders.enabled", false))
        assertEquals(1_700_000_000_000, settings.getLong("since", 0))
        assertEquals(setOf("session", "customAmountMl", "reminders.enabled", "since"), settings.keys)
    }

    @Test
    fun `what can't be decrypted or parsed reads as missing`() {
        val store = MapSettings()
        val settings = EncryptedSettings(store, Reversing)
        store.putString("session", "written by a key this phone no longer has")
        assertNull(settings.getStringOrNull("session"))
        assertFalse(settings.hasKey("session"))
        assertEquals("default", settings.getString("session", "default"))

        settings.putString("theme", "Dark")
        assertNull(settings.getIntOrNull("theme"))
        assertTrue(settings.hasKey("theme"))
        settings.remove("theme")
        assertFalse(settings.hasKey("theme"))
    }
}
