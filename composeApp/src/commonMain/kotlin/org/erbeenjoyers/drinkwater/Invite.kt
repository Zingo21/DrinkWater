package org.erbeenjoyers.drinkwater

import org.erbeenjoyers.drinkwater.api.INVITE_PATH

/** How invite links carried the code before [INVITE_PATH]: `https://<server>/#invite=<code>`. */
private const val OLD_INVITE_FRAGMENT = "invite="

/**
 * The link that makes whoever opens it a friend of the user whose invite [code] it is: the Android app where it is
 * installed, otherwise the web app on [serverUrl]. The code is the fragment, which browsers never send to the server,
 * so it stays out of logs on the way.
 */
fun inviteLink(serverUrl: String, code: String): String = "${serverUrl.trimEnd('/')}$INVITE_PATH#$code"

/**
 * The invite code in a link the app was opened with, given its [path] and [fragment] (with or without its `#`), or
 * null if it isn't an invite link. Links shared before [INVITE_PATH] existed, `/#invite=<code>`, still work.
 */
fun inviteCodeFromLink(path: String, fragment: String?): String? {
    val hash = fragment.orEmpty().removePrefix("#")
    val code = when {
        path.trimEnd('/') == INVITE_PATH -> hash
        hash.startsWith(OLD_INVITE_FRAGMENT) -> hash.removePrefix(OLD_INVITE_FRAGMENT)
        else -> return null
    }
    return code.takeIf { it.isNotBlank() }
}
