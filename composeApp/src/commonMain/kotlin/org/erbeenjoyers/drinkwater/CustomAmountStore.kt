package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings
import org.erbeenjoyers.drinkwater.api.MAX_AMOUNT_ML

/**
 * The amount the user typed in on the drink screen, e.g. for their own 750 ml bottle, so that it is there as one tap
 * the next time. Kept on the device like the theme: it goes with the bottle at hand, not the account.
 */
class CustomAmountStore(private val settings: Settings) {
    fun load(): Int? = settings.getIntOrNull(KEY)?.takeIf { it in 1..MAX_AMOUNT_ML }

    fun save(amountMl: Int) {
        settings.putInt(KEY, amountMl)
    }

    private companion object {
        const val KEY = "customAmountMl"
    }
}
