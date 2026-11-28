package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CustomAmountStoreTest {
    @Test
    fun `an amount the user typed in is kept, and one the server would refuse is forgotten`() {
        val settings = MapSettings()
        assertNull(CustomAmountStore(settings).load())
        CustomAmountStore(settings).save(750)
        assertEquals(750, CustomAmountStore(settings).load())
        settings.putInt("customAmountMl", 0)
        assertNull(CustomAmountStore(settings).load())
        settings.putInt("customAmountMl", 50_000)
        assertNull(CustomAmountStore(settings).load())
    }
}
