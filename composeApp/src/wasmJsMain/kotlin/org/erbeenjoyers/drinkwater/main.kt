@file:OptIn(ExperimentalWasmJsInterop::class)

package org.erbeenjoyers.drinkwater

import org.erbeenjoyers.drinkwater.api.DevicePlatform
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

// Referencing the module makes the bundler include it, which registers the time zone rules; nothing reads it.
@Suppress("unused")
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
    var safeArea by mutableStateOf(SafeArea.read())
    // Turning the phone moves the edges, e.g. the notch to a side.
    window.addEventListener("resize") { SafeArea.read().let { if (it != safeArea) safeArea = it } }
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
            platform = DevicePlatform.WEB,
            invite = invite,
            onInviteTaken = { invite = null },
            shareLink = if (canShareLinks()) ::shareLink else null,
            saveFile = ::saveFile,
            safeArea = safeArea.insets,
        )
    }
}

/** The share sheet: Safari and Chrome on phones, Safari and Edge on desktops; Firefox and Chrome on Linux have none. */
private fun canShareLinks(): Boolean = js("typeof navigator.share === 'function'")

/**
 * Saves a file the app made. iPhones and iPads get the share sheet, which has "Save to Files": a web app on their Home
 * Screen can't download. Elsewhere it downloads. The share sheet only opens in answer to a recent tap, which the time
 * fetching the history can outlast; then it downloads too. Cancelling the sheet rejects, and that is the end of it.
 */
private fun saveFile(name: String, type: String, content: String): Unit = js(
    """(() => {
        const file = new File([content], name, { type: type });
        const download = () => {
            const url = URL.createObjectURL(file);
            const link = document.createElement("a");
            link.href = url;
            link.download = name;
            document.documentElement.appendChild(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(url), 10000);
        };
        const ua = navigator.userAgent;
        const apple = /iPhone|iPad|iPod/.test(ua) || (ua.includes("Macintosh") && navigator.maxTouchPoints > 1);
        if (apple && navigator.canShare && navigator.canShare({ files: [file] })) {
            navigator.share({ files: [file] }).catch((e) => { if (e.name !== "AbortError") download(); });
        } else {
            download();
        }
    })()""",
)

// Called straight from the click: browsers only open the share sheet in answer to one. Cancelling it rejects.
private fun shareLink(url: String): Unit = js("navigator.share({ url: url }).catch(function () {})")

/**
 * The parts of the screen the page draws under (index.html's `viewport-fit=cover`) but should keep clear, such as an
 * iPhone's home indicator below a web app added to the home screen. Compose doesn't know about them in a browser, so
 * they are read from CSS: the `env(safe-area-inset-*)` padding of an invisible element, in CSS pixels, which are the
 * app's dp.
 */
private data class SafeArea(val top: Double, val right: Double, val bottom: Double, val left: Double) {
    val insets get() = WindowInsets(left = left.dp, top = top.dp, right = right.dp, bottom = bottom.dp)

    companion object {
        // Outside <body>, which the app takes over.
        private val probe = createSafeAreaProbe()

        fun read() = SafeArea(
            top = paddingOf(probe, "top"),
            right = paddingOf(probe, "right"),
            bottom = paddingOf(probe, "bottom"),
            left = paddingOf(probe, "left"),
        )
    }
}

private fun createSafeAreaProbe(): JsAny = js(
    """(() => {
        const probe = document.createElement("div");
        probe.style.cssText = "position: fixed; top: 0; left: 0; visibility: hidden; pointer-events: none; " +
            "padding: env(safe-area-inset-top) env(safe-area-inset-right) env(safe-area-inset-bottom) env(safe-area-inset-left)";
        document.documentElement.appendChild(probe);
        return probe;
    })()""",
)

private fun paddingOf(probe: JsAny, side: String): Double = js("parseFloat(getComputedStyle(probe)['padding-' + side]) || 0")
