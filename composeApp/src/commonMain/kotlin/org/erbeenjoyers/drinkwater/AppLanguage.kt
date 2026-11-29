package org.erbeenjoyers.drinkwater

import androidx.compose.ui.text.intl.Locale
import org.erbeenjoyers.drinkwater.api.Language

/**
 * The language the app is in: the device's, when DrinkWater speaks it, else English. The texts in composeResources
 * follow the same locale; this is for text made in code, like notifications and dates, and for telling the server.
 */
fun appLanguage(): Language = Language.of(Locale.current.language)
