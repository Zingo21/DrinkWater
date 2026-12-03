import config.AppConfig
import config.JwtConfig
import config.WebPushConfig
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertSame
import push.NoPush
import push.PlatformPushSender
import push.PushSender

class PushConfigTest {
    private val dir = createTempDirectory("drinkwater-push").toFile()

    @AfterTest
    fun deleteDir() {
        dir.deleteRecursively()
    }

    private fun config(fcmFile: File?, webPush: Boolean = false) = AppConfig(
        "jdbc:sqlite::memory:",
        JwtConfig(secret = "test-secret"),
        fcmServiceAccountFile = fcmFile?.path,
        webPush = if (webPush) WebPushConfig("mailto:test@example.com", File(dir, "vapid.keys").path) else null,
    )

    @Test
    fun `no Firebase key where compose expects it yet means no Android push, not a server that won't start`() {
        assertSame(NoPush, PushSender.fromConfig(config(File(dir, "service-account.json"))))
    }

    @Test
    fun `a file that isn't a service account key is left out the same way`() {
        val wrong = File(dir, "service-account.json").apply { writeText("""{"type": "not a service account"}""") }
        assertSame(NoPush, PushSender.fromConfig(config(wrong)))
        // Web push still works without it.
        assertIs<PlatformPushSender>(PushSender.fromConfig(config(wrong, webPush = true)))
    }
}
