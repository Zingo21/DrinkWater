@file:OptIn(ExperimentalWasmJsInterop::class)

package org.erbeenjoyers.drinkwater

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.ComposeViewport
import com.russhwolf.settings.StorageSettings
import drinkwater.composeapp.generated.resources.Res
import drinkwater.composeapp.generated.resources.figtree
import drinkwater.composeapp.generated.resources.fredoka
import kotlinx.browser.document
import kotlinx.browser.window
import org.erbeenjoyers.drinkwater.client.DrinkWaterApi
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.preloadFont

@JsModule("@js-joda/timezone")
external object JsJodaTimeZoneModule

// Referencing the module makes the bundler include it, which registers the time zone rules.
private val jsJodaTz = JsJodaTimeZoneModule

/**
 * The web app. The DrinkWater server serves it, so the server is always the page's own origin and,
 * unlike the native apps, the app is never pointed anywhere else.
 *
 * The session lives in the browser's localStorage, readable by any script on this origin; the app
 * loads no third-party scripts, which is what keeps that acceptable.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalResourceApi::class)
fun main() {
    val server = ServerConfig(url = window.location.origin, editable = false)
    val settings = StorageSettings()
    // Its own client: the push key is fetched before anyone logs in, and needs no token.
    val keyClient = DrinkWaterApi(server.url)
    val push = WebPush(settings) { keyClient.webPushKey() }
    var invite by mutableStateOf(inviteCodeFromLink(window.location.pathname, window.location.hash))
    // Out of the address bar once read, so a reload or a bookmark doesn't carry the invite around.
    if (invite != null) window.history.replaceState(null, "", "/")
    ComposeViewport(document.body!!) {
        // Fonts from compose resources load asynchronously in a browser, so without this the app would draw first in
        // the fallback font and then jump to Fredoka and Figtree. Until both are here the page shows its background
        // (index.html), which it does anyway while the app itself loads; index.html already started the downloads.
        val display by preloadFont(Res.font.fredoka, FontWeight.SemiBold)
        val text by preloadFont(Res.font.figtree)
        if (display == null || text == null) return@ComposeViewport
        App(
            settings,
            server,
            push = push,
            notificationPrompt = push,
            invite = invite,
            onInviteTaken = { invite = null },
            shareLink = if (canShareLinks()) ::shareLink else null,
        )
    }
}

/** The share sheet: Safari and Chrome on phones, Safari and Edge on desktops; Firefox and Chrome on Linux have none. */
private fun canShareLinks(): Boolean = js("typeof navigator.share === 'function'")

// Called straight from the click: browsers only open the share sheet in answer to one. Cancelling it rejects.
private fun shareLink(url: String): Unit = js("navigator.share({ url: url }).catch(function () {})")
