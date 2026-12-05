package config

import org.erbeenjoyers.drinkwater.SERVER_PORT
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

data class AppConfig(
    val databaseUrl: String,
    val jwt: JwtConfig,
    /** Path to the Firebase service account key used to send push notifications. Push is off when null. */
    val fcmServiceAccountFile: String? = null,
    /** The built web app (index.html and the files next to it), served at `/`. Not served when null. */
    val webAppDir: File? = null,
    /**
     * Header the hosting proxy puts the client's real address in, e.g. `CF-Connecting-IP`. Without it every
     * request seems to come from the proxy, and all users would share one rate limit. Only set it behind a
     * proxy that always overwrites the header, or clients can pick their own address.
     */
    val trustedClientIpHeader: String? = null,
    /** The admin panel, or null to not run one. */
    val admin: AdminConfig? = null,
    /** Push to the web app, or null to leave it off. */
    val webPush: WebPushConfig? = null,
    /** What `GET /version` reports; the image sets it when CI builds it, see the Dockerfile. */
    val version: String = DEV_VERSION,
    /** The Android app that may open this server's invite links, or null to leave them to the browser. */
    val androidApp: AndroidAppConfig? = null,
) {
    companion object {
        private const val DEV_JWT_SECRET = "dev-only-secret-change-me"
        const val DEV_VERSION = "dev"

        /** Where `./gradlew :composeApp:wasmJsBrowserDistribution` puts the web app, seen from `./gradlew :server:run`. */
        private const val DEV_WEB_APP_DIR = "../composeApp/build/dist/wasmJs/productionExecutable"

        /** `WEB_APP_DIR`, or the web app built in this checkout if there is one. */
        private fun webAppDirFromEnvironment(): File? {
            System.getenv("WEB_APP_DIR")?.let { path ->
                val dir = File(path)
                require(File(dir, "index.html").isFile) { "WEB_APP_DIR has no index.html: ${dir.absolutePath}" }
                return dir
            }
            return File(DEV_WEB_APP_DIR).takeIf { File(it, "index.html").isFile }
        }

        /** The admin panel runs only when `ADMIN_TAILSCALE_USERS` names someone who may use it. */
        private fun adminFromEnvironment(): AdminConfig? {
            val logins = System.getenv("ADMIN_TAILSCALE_USERS").orEmpty()
                .split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            if (logins.isEmpty()) return null
            val port = System.getenv("ADMIN_PORT")?.toInt() ?: AdminConfig.DEFAULT_PORT
            require(port != SERVER_PORT) { "ADMIN_PORT must differ from the app's port $SERVER_PORT" }
            return AdminConfig(
                port,
                logins,
                host = System.getenv("ADMIN_HOST") ?: AdminConfig.DEFAULT_HOST,
                issueRepository = AdminConfig.issueRepositoryFromEnvironment(),
            )
        }

        fun databaseUrlFromEnvironment(): String = System.getenv("DATABASE_URL") ?: "jdbc:sqlite:drinkwater.db"

        /**
         * Reads `DATABASE_URL`, `JWT_SECRET`, `FCM_SERVICE_ACCOUNT_FILE`, `WEB_APP_DIR`, `TRUSTED_CLIENT_IP_HEADER`,
         * `ADMIN_TAILSCALE_USERS`, `ADMIN_PORT`, `ADMIN_HOST`, `FEEDBACK_GITHUB_REPO`, `WEB_PUSH_SUBJECT`, `WEB_PUSH_KEYS_FILE`,
         * `DRINKWATER_VERSION`, `ANDROID_APP_CERT_SHA256` and `ANDROID_APP_PACKAGE` from the environment. Outside development mode `JWT_SECRET` is required, so a real
         * deployment never signs tokens with the dev secret.
         */
        fun fromEnvironment(developmentMode: Boolean): AppConfig {
            val secret = System.getenv("JWT_SECRET")
                ?: if (developmentMode) {
                    println("⚠️ JWT_SECRET is not set, using an insecure development secret")
                    DEV_JWT_SECRET
                } else {
                    error("JWT_SECRET must be set when not running in development mode")
                }
            return AppConfig(
                databaseUrl = databaseUrlFromEnvironment(),
                jwt = JwtConfig(secret = secret),
                fcmServiceAccountFile = System.getenv("FCM_SERVICE_ACCOUNT_FILE")?.takeIf { it.isNotBlank() },
                webAppDir = webAppDirFromEnvironment(),
                trustedClientIpHeader = System.getenv("TRUSTED_CLIENT_IP_HEADER"),
                admin = adminFromEnvironment(),
                webPush = System.getenv("WEB_PUSH_SUBJECT")?.takeIf { it.isNotBlank() }?.let { subject ->
                    WebPushConfig(subject, keysFile = System.getenv("WEB_PUSH_KEYS_FILE") ?: "vapid.keys")
                },
                version = System.getenv("DRINKWATER_VERSION")?.takeIf { it.isNotBlank() } ?: DEV_VERSION,
                androidApp = AndroidAppConfig.fromEnvironment(),
            )
        }
    }
}

/**
 * The admin panel listens on [host]:[port], for `tailscale serve` to make reachable inside the tailnet. [host] is
 * 127.0.0.1 so nothing else reaches it; in Docker it is 0.0.0.0 and compose.yaml publishes the port on the host's
 * 127.0.0.1 instead. [allowedLogins] are the Tailscale login names (as in `Tailscale-User-Login`) that may use it.
 * [issueRepository] (`owner/name` on GitHub) gives each feedback message a button that opens a new issue there, filled
 * in for the admin to check and submit; null leaves it out.
 */
data class AdminConfig(
    val port: Int,
    val allowedLogins: Set<String>,
    val host: String = DEFAULT_HOST,
    val issueRepository: String? = null,
) {
    companion object {
        const val DEFAULT_PORT = 8090
        const val DEFAULT_HOST = "127.0.0.1"

        /**
         * Set by the image (Dockerfile, build.yml, release.yml) to the repository CI built it from, so the button works
         * with no setting on the host. A name of its own, because compose.yaml sets FEEDBACK_GITHUB_REPO even when .env
         * doesn't, to an empty value that would hide one baked into the image.
         */
        const val BUILT_IN_ISSUE_REPOSITORY_ENV = "BUILT_IN_FEEDBACK_GITHUB_REPO"

        private val repositoryName = Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+")

        /** `FEEDBACK_GITHUB_REPO`, else [BUILT_IN_ISSUE_REPOSITORY_ENV]; null when neither is set. */
        fun issueRepositoryFromEnvironment(env: (String) -> String? = System::getenv): String? {
            val repository = env("FEEDBACK_GITHUB_REPO").orEmpty().ifBlank { env(BUILT_IN_ISSUE_REPOSITORY_ENV).orEmpty() }.trim()
            if (repository.isEmpty()) return null
            // It goes into a link: anything but a plain owner/name would point somewhere else on GitHub.
            require(repositoryName.matches(repository)) { "FEEDBACK_GITHUB_REPO must be owner/name, not $repository" }
            return repository
        }
    }
}

/**
 * Web Push. [subject] is how push services can reach whoever runs the server, a `mailto:` address or an
 * `https://` URL; Apple's push service rejects pushes without a valid one. [keysFile] holds the server's VAPID
 * keys and is created on first start.
 */
data class WebPushConfig(val subject: String, val keysFile: String) {
    init {
        require(subject.startsWith("mailto:") || subject.startsWith("https://")) {
            "WEB_PUSH_SUBJECT must start with mailto: or https://"
        }
    }
}

data class JwtConfig(
    val secret: String,
    val issuer: String = "drinkwater-server",
    val audience: String = "drinkwater-app",
    val realm: String = "DrinkWater",
    val tokenLifetime: Duration = 30.days,
)

/**
 * The Android app that may open invite links (App Links, `/.well-known/assetlinks.json`): its [packageName] and the
 * SHA-256 fingerprints of the certificates it is signed with, as `AB:CD:…` (`keytool -list -v` prints them).
 */
data class AndroidAppConfig(val certFingerprints: List<String>, val packageName: String = DEFAULT_PACKAGE) {
    init {
        require(certFingerprints.isNotEmpty()) { "ANDROID_APP_CERT_SHA256 needs at least one fingerprint" }
        certFingerprints.forEach { fingerprint ->
            require(FINGERPRINT.matches(fingerprint)) {
                "ANDROID_APP_CERT_SHA256 must be SHA-256 fingerprints like AB:CD:…, 32 pairs each: $fingerprint"
            }
        }
    }

    companion object {
        const val DEFAULT_PACKAGE = "org.erbeenjoyers.drinkwater"
        private val FINGERPRINT = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){31}$")

        /**
         * Set by the release image (Dockerfile, release.yml) to the fingerprint of the key that signed that release's
         * APK, so a host running a release needs no setting of its own. A name of its own, because compose.yaml sets
         * ANDROID_APP_CERT_SHA256 even when .env doesn't, to an empty value that would hide one baked into the image.
         */
        const val BUILT_IN_ENV = "BUILT_IN_ANDROID_APP_CERT_SHA256"

        /**
         * From `ANDROID_APP_CERT_SHA256` (comma-separated, any letter case), else [BUILT_IN_ENV], and
         * `ANDROID_APP_PACKAGE`; null when neither names a fingerprint.
         */
        fun fromEnvironment(env: (String) -> String? = System::getenv): AndroidAppConfig? {
            val configured = env("ANDROID_APP_CERT_SHA256").orEmpty().ifBlank { env(BUILT_IN_ENV).orEmpty() }
            val fingerprints = configured.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            if (fingerprints.isEmpty()) return null
            return AndroidAppConfig(fingerprints, env("ANDROID_APP_PACKAGE")?.takeIf { it.isNotBlank() } ?: DEFAULT_PACKAGE)
        }
    }
}
