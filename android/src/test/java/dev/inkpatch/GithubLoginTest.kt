package dev.inkpatch

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GithubLoginTest {
    private fun login(vararg replies: String, lifetime: Int = 60, cancel: Boolean = false): String =
        runBlocking {
            var time = 0L
            var polls = 0
            val transport = Transport { path, body, method ->
                assertEquals("POST", method)
                assertEquals("client", body!!.getString("client_id"))
                when (path) {
                    "/login/device/code" -> {
                        assertEquals("repo", body.getString("scope"))
                        """{"device_code":"test","verification_uri":"https://github.com/login/device","user_code":"ABCD-EFGH","expires_in":$lifetime,"interval":5}"""
                    }
                    else -> {
                        assertEquals("/login/oauth/access_token", path)
                        assertEquals("test", body.getString("device_code"))
                        assertFalse(body.has("client_secret"))
                        assertEquals(listOf(5000L, 10000L, 20000L)[polls], time)
                        replies[polls++]
                    }
                }
            }
            githubDeviceLogin(
                "client",
                transport,
                { time },
                {
                    if (cancel) throw CancellationException()
                    time += it
                },
            ) {
                assertEquals("ABCD-EFGH", it)
            }
        }

    @Test
    fun loginAfterSlowDown() {
        assertEquals(
            "ok",
            login(
                """{"error":"authorization_pending"}""",
                """{"error":"slow_down"}""",
                """{"access_token":"ok"}""",
            ),
        )
    }

    @Test
    fun deniedExpiredAndCancelled() {
        assertTrue(
            assertThrows(IllegalStateException::class.java) {
                    login("""{"error":"access_denied"}""")
                }
                .message!!
                .contains("отклонён")
        )
        assertTrue(
            assertThrows(IllegalStateException::class.java) { login(lifetime = 4) }
                .message!!
                .contains("истёк")
        )
        assertThrows(CancellationException::class.java) { login(cancel = true) }
    }
}
