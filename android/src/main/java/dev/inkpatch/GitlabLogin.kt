package dev.inkpatch

import android.net.Uri
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.json.JSONObject as J

internal const val redirect = "dev.inkpatch://oauth/gitlab"

private fun url64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

private fun nonce() = url64(ByteArray(32).also { SecureRandom().nextBytes(it) })

internal class GitlabLogin(val base: String, val client: String, val write: Boolean) {
    private val verifier = nonce()
    private val state = nonce()
    private val challenge =
        url64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    val url
        get() =
            origin(base) +
                "/oauth/authorize?client_id=" +
                enc(client) +
                "&redirect_uri=" +
                enc(redirect) +
                "&response_type=code&scope=" +
                (if (write) "api" else "read_api") +
                "&state=$state&code_challenge=$challenge&code_challenge_method=S256"

    fun exchange(callback: Uri): J {
        require(
            callback.toString().substringBefore('?') == redirect &&
                callback.getQueryParameter("state") == state
        )
        val code = callback.getQueryParameter("code")
        check(!code.isNullOrBlank()) { "GitLab did not confirm sign-in" }
        return gitlabToken(
            Http(base) { null },
            client,
            J().put("grant_type", "authorization_code")
                .put("redirect_uri", redirect)
                .put("code", code)
                .put("code_verifier", verifier),
        )
    }
}

internal fun gitlabToken(http: Transport, client: String, params: J): J {
    val reply = J(http.call("/oauth/token", params.put("client_id", client), "POST"))
    check(reply.str("access_token").isNotBlank() && reply.str("refresh_token").isNotBlank())
    return reply
        .put("client", client)
        .put("expires", System.currentTimeMillis() + reply.getLong("expires_in") * 1000L)
}
