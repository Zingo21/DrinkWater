package push

import com.google.auth.oauth2.GoogleCredentials
import com.google.auth.oauth2.ServiceAccountCredentials
import config.AppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.PushData
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * @param tag where the platform supports it (the web), a newer push with the same tag replaces this one, both on
 *   screen and while still waiting at the push service.
 * @param ttlSeconds how long the push service keeps trying to reach a device that is offline. News of what a
 *   friend did is stale after a day.
 * @param data what an app that shows its pushes itself needs besides the text, under the keys of [PushData], such as
 *   the drink its Cheers button toasts.
 */
data class PushMessage(
    val title: String,
    val body: String,
    val tag: String? = null,
    val ttlSeconds: Int = 24 * 3600,
    val data: Map<String, String> = emptyMap(),
)

/** A device that gets a user's pushes; for [DevicePlatform.WEB] the token is a browser's push subscription. */
/** A device to push to, in its app's [language]. */
/** [id] is the app's own id for the device, see [org.erbeenjoyers.drinkwater.api.DeviceRegistration.deviceId]. */
data class Device(
    val token: String,
    val platform: DevicePlatform,
    val language: Language = Language.English,
    val id: String? = null,
    val choices: NotificationChoices = NotificationChoices(),
    val appShowsPush: Boolean = false,
)

enum class PushResult {
    SENT,

    /** The device token is no longer valid (app uninstalled, token rotated) and should be forgotten. */
    UNREGISTERED,
    FAILED,
}

/** Delivers notifications to devices whose app isn't open. */
interface PushSender {
    /** False when push isn't configured, so callers can skip the work of looking up devices. */
    val enabled: Boolean get() = true

    /** The VAPID public key browsers subscribe with, or null when web push is off. */
    val webPushKey: String? get() = null

    suspend fun send(device: Device, message: PushMessage): PushResult

    companion object {
        /**
         * Firebase Cloud Messaging for the native apps if a service account is configured, and Web Push for
         * the web app if it has a subject. Without either, push is off.
         */
        fun fromConfig(config: AppConfig): PushSender {
            val fcm = config.fcmServiceAccountFile?.let { fcmFrom(File(it)) }
            val web = config.webPush?.let { WebPushSender(it) }
            // What the host's owner looks for in the log when notifications don't arrive.
            log.info("Push to the Android app is {}, to the web app {}", if (fcm != null) "on" else "off", if (web != null) "on" else "off")
            if (fcm == null && web == null) return NoPush
            return PlatformPushSender(native = fcm ?: NoPush, web = web ?: NoPush)
        }

        private val log = LoggerFactory.getLogger(PushSender::class.java)

        /**
         * Firebase with the key in [file], or null when there is none there yet (compose.yaml always points at where
         * it goes) or it isn't a service account key: a server without push to the Android app beats one that won't
         * start.
         */
        private fun fcmFrom(file: File): PushSender? {
            if (!file.isFile) {
                // Said every start, so that "off" in the log comes with where the key should have been.
                log.info("No Firebase service account key at {}, so no push to the Android app", file.path)
                return null
            }
            return try {
                FcmPushSender(file)
            } catch (e: Exception) {
                log.error("Could not use {} as the Firebase service account key", file.path, e)
                null
            }
        }
    }
}

/** Sends to browsers through [web] and to the native apps through [native]. */
class PlatformPushSender(private val native: PushSender, private val web: PushSender) : PushSender {
    override val webPushKey: String? get() = web.webPushKey

    override suspend fun send(device: Device, message: PushMessage): PushResult =
        if (device.platform == DevicePlatform.WEB) web.send(device, message) else native.send(device, message)
}

object NoPush : PushSender {
    override val enabled = false

    override suspend fun send(device: Device, message: PushMessage) = PushResult.FAILED
}

/**
 * Sends through the Firebase Cloud Messaging HTTP v1 API, which reaches both Android and iOS devices.
 * [serviceAccountFile] is the private key JSON downloaded from the Firebase console.
 */
class FcmPushSender(serviceAccountFile: File) : PushSender {
    private val log = LoggerFactory.getLogger(FcmPushSender::class.java)
    private val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()

    private val credentials: GoogleCredentials =
        serviceAccountFile.inputStream().use { GoogleCredentials.fromStream(it) }.createScoped(MESSAGING_SCOPE)

    private val sendUri: URI = run {
        val projectId = (credentials as? ServiceAccountCredentials)?.projectId
            ?: error("${serviceAccountFile.path} is not a service account key with a project_id")
        URI("https://fcm.googleapis.com/v1/projects/$projectId/messages:send")
    }

    override suspend fun send(device: Device, message: PushMessage): PushResult = withContext(Dispatchers.IO) {
        val body = fcmRequest(device, message).toString()

        try {
            credentials.refreshIfExpired()
            // Null only when Google handed out no token, which refreshIfExpired reports by throwing; just in case.
            val token = credentials.accessToken?.tokenValue ?: run {
                log.warn("Google gave no access token for FCM")
                return@withContext PushResult.FAILED
            }
            val request = HttpRequest.newBuilder(sendUri)
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            when {
                response.statusCode() in 200..299 -> PushResult.SENT
                response.statusCode() == 404 || "UNREGISTERED" in response.body() -> PushResult.UNREGISTERED
                else -> {
                    log.warn("FCM rejected a push with status {}: {}", response.statusCode(), response.body())
                    PushResult.FAILED
                }
            }
        } catch (e: IOException) {
            log.warn("Could not reach FCM: {}", e.message)
            PushResult.FAILED
        }
    }

    companion object {
        /**
         * The FCM request for [message]. An app that shows its pushes itself gets them as data, with high priority, or
         * Android may hold them back until the phone wakes up; Firebase shows the others itself, with only the text.
         */
        fun fcmRequest(device: Device, message: PushMessage): JsonObject = buildJsonObject {
            putJsonObject("message") {
                put("token", device.token)
                if (device.appShowsPush) {
                    putJsonObject("data") {
                        put(PushData.TITLE, message.title)
                        put(PushData.BODY, message.body)
                        message.data.forEach { (key, value) -> put(key, value) }
                    }
                    putJsonObject("android") {
                        put("priority", "HIGH")
                        put("ttl", "${message.ttlSeconds}s")
                    }
                } else {
                    putJsonObject("notification") {
                        put("title", message.title)
                        put("body", message.body)
                    }
                }
            }
        }

        private const val MESSAGING_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
        private val TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
