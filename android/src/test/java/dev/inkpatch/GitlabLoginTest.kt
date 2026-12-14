package dev.inkpatch

import java.net.URI
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class GitlabLoginTest {
    @Test
    fun pkceIsFreshAndReadOnlyByDefault() {
        val request = GitlabLogin("https://example.org", "public", false)
        val query = URI(request.url).query
        assertTrue(query.contains("scope=read_api&"))
        assertTrue(query.contains("redirect_uri=$redirect&"))
        assertTrue(query.contains("code_challenge_method=S256"))
        assertFalse(query.contains("code_verifier="))
        assertNotEquals(request.url, GitlabLogin(request.base, request.client, false).url)
        assertTrue(GitlabLogin(request.base, request.client, true).url.contains("scope=api&"))
    }

    @Test
    fun refreshKeepsRotatedCredentialsAndExpiry() {
        val http = Transport { path, params, method ->
            assertEquals("POST", method)
            assertEquals("/oauth/token", path)
            assertEquals("public", params!!.getString("client_id"))
            assertEquals("refresh_token", params.getString("grant_type"))
            """{"access_token":"new","refresh_token":"next","expires_in":7200}"""
        }
        val token = gitlabToken(http, "public", JSONObject().put("grant_type","refresh_token"))
        assertEquals("next", token.getString("refresh_token"))
        assertTrue(token.getLong("expires") > System.currentTimeMillis())
    }
}
