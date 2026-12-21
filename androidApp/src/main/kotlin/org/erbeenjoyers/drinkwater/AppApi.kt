package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings
import java.util.Locale
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.client.DrinkWaterApi

/**
 * The server the app talks to, as chosen in the app, for the parts that run without it: the home screen widget and
 * the Cheers button on a push. [token] is the logged-in session's, if any.
 */
internal fun appApi(settings: Settings, token: String?): DrinkWaterApi = DrinkWaterApi(
    ServerConfig.forBuild(BuildConfig.DEBUG, BuildConfig.DEV_SERVER_URL, BuildConfig.RELEASE_SERVER_URL)
        .chosenUrl(ServerUrlStore(settings)),
    language = Language.of(Locale.getDefault().language),
).apply { this.token = token }
