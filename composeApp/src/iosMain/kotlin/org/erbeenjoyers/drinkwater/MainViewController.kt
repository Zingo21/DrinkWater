package org.erbeenjoyers.drinkwater

import org.erbeenjoyers.drinkwater.api.DevicePlatform
import androidx.compose.ui.window.ComposeUIViewController
import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import platform.Foundation.NSBundle
import kotlin.experimental.ExperimentalNativeApi

/**
 * The server debug builds start on, from `DevServerUrl` in Info.plist (set through
 * `DEV_SERVER_URL` in Config.xcconfig). The simulator shares the Mac's network, so by default
 * that is a server started with `./gradlew :server:run` on localhost.
 */
private fun devServerUrl(): String =
    (NSBundle.mainBundle.objectForInfoDictionaryKey("DevServerUrl") as? String)
        ?.let(::normalizeServerUrl)
        ?: "http://localhost:$SERVER_PORT"

/** The server release builds start on, from `ReleaseServerUrl` in Info.plist (`RELEASE_SERVER_URL` in Local.xcconfig). */
private fun releaseServerUrl(): String =
    NSBundle.mainBundle.objectForInfoDictionaryKey("ReleaseServerUrl") as? String ?: ""

@OptIn(ExperimentalNativeApi::class)
private val server by lazy {
    ServerConfig.forBuild(Platform.isDebugBinary, devServerUrl(), releaseServerUrl())
}

@OptIn(ExperimentalSettingsImplementation::class)
private val settings by lazy { KeychainSettings(service = "org.erbeenjoyers.drinkwater") }

// Called from Swift, iosApp's ContentView, which Kotlin doesn't see.
@Suppress("unused")
fun MainViewController() = ComposeUIViewController { App(settings, server, platform = DevicePlatform.IOS) }
