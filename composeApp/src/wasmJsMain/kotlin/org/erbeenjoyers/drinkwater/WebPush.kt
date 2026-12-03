@file:OptIn(ExperimentalWasmJsInterop::class)

package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import kotlinx.coroutines.withTimeoutOrNull
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import kotlin.js.Promise
import kotlin.time.Duration.Companion.seconds

/**
 * Web Push: the browser subscribes with the server's key and the subscription is what the server pushes to.
 * The service worker (sw.js) shows the notifications. [serverKey] fetches the key, or null if the server has
 * web push turned off.
 */
class WebPush(
    private val settings: Settings,
    private val serverKey: suspend () -> String?,
) : PushRegistration, NotificationPrompt {
    override val platform = DevicePlatform.WEB
    override val remindersFromServer = true

    /** The subscription as JSON, without ever asking the user: that is [ask], from a click. */
    override suspend fun token(): String? {
        if (!pushSupported() || notificationPermission() != "granted") return null
        // No server, or one with web push off: nothing the browser can do about that.
        val key = serverKeyOrNull() ?: return null
        val subscription = try {
            // A push service that can't be reached may never answer, which would look the same as Brave saying no.
            withTimeoutOrNull(SUBSCRIBE_TIMEOUT) { subscribe(key).await() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The browser's push service refused or couldn't be reached. The app works without push and tries again
            // next start; the user only hears of it when they asked for notifications, see AppViewModel.enablePush.
            throw PushUnavailable(blockedByBrave = isBrave(), cause = e)
        }
        return subscription?.toString() ?: throw PushUnavailable(blockedByBrave = isBrave())
    }

    override suspend fun state(): NotificationPrompt.State {
        if (settings.getBoolean(DISMISSED, false)) return NotificationPrompt.State.HIDDEN
        val canAsk = when {
            iosBrowserTab() -> true
            pushSupported() -> notificationPermission() == "default"
            else -> false
        }
        if (!canAsk || serverKeyOrNull() == null) return NotificationPrompt.State.HIDDEN
        return if (iosBrowserTab()) NotificationPrompt.State.ADD_TO_HOME_SCREEN else NotificationPrompt.State.ASK
    }

    override fun ask(onAnswer: (granted: Boolean) -> Unit) {
        // E.g. Safari in a tab on an iPhone, which has no Notification at all.
        if (!pushSupported()) return onAnswer(false)
        requestNotificationPermission { answer -> onAnswer(answer.toString() == "granted") }
    }

    override fun dismiss() {
        settings.putBoolean(DISMISSED, true)
    }

    private suspend fun serverKeyOrNull(): String? = try {
        serverKey()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val DISMISSED = "notification_prompt_dismissed"
        val SUBSCRIBE_TIMEOUT = 15.seconds
    }
}

private fun pushSupported(): Boolean =
    js("'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window")

/** Safari on an iPhone or iPad outside a home screen app, where web push doesn't exist. */
private fun iosBrowserTab(): Boolean =
    js("/iPhone|iPad|iPod/.test(navigator.userAgent) && !navigator.standalone && !('PushManager' in window)")

private fun notificationPermission(): String = js("Notification.permission")

/** Brave, which turns web push off by default (brave://settings/privacy, "Use Google services for push messaging"). */
private fun isBrave(): Boolean = js("typeof navigator.brave !== 'undefined'")

// Called straight from the click, before any await, or Safari won't show the question.
private fun requestNotificationPermission(onAnswer: (JsString) -> Unit): Unit =
    js("Notification.requestPermission().then(function (answer) { onAnswer(answer); })")

/**
 * The browser's push subscription for [key] (base64url) as JSON, subscribing first if needed. A subscription
 * made with another key (the server's keys were replaced) can't be reached any more, so it is renewed.
 */
private fun subscribe(key: String): Promise<JsString> = js(
    """
    navigator.serviceWorker.ready.then(function (registration) {
        var base64 = key.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - key.length % 4) % 4);
        var bytes = Uint8Array.from(atob(base64), function (c) { return c.charCodeAt(0); });
        return registration.pushManager.getSubscription().then(function (existing) {
            if (existing) {
                var current = existing.options.applicationServerKey;
                var same = current && new Uint8Array(current).join() === bytes.join();
                if (same) return existing;
                return existing.unsubscribe().then(function () {
                    return registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes });
                });
            }
            return registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes });
        });
    }).then(function (subscription) { return JSON.stringify(subscription); })
    """
)
