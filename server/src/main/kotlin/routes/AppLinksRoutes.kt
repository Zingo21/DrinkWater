package routes

import config.AndroidAppConfig
import io.ktor.http.ContentType
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Android's Digital Asset Links file, which tells Android that [app] may open this server's links (App Links): an
 * invite link then opens the app, logged in, instead of the browser. Android fetches it when the app is installed and
 * checks that the app was signed with one of the listed certificates.
 */
fun Route.androidAppLinks(app: AndroidAppConfig) {
    val statement = Json.encodeToString(
        buildJsonArray {
            addJsonObject {
                putJsonArray("relation") { add("delegate_permission/common.handle_all_urls") }
                putJsonObject("target") {
                    put("namespace", "android_app")
                    put("package_name", app.packageName)
                    putJsonArray("sha256_cert_fingerprints") { app.certFingerprints.forEach { add(it) } }
                }
            }
        },
    )
    get("/.well-known/assetlinks.json") {
        call.respondText(statement, ContentType.Application.Json)
    }
}
