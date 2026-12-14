package dev.inkpatch

import java.net.*
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject as J

fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

fun origin(base: String): String {
    val u = URI(base.trim().trimEnd('/'))
    require(
        u.scheme == "https" &&
            u.host != null &&
            u.rawUserInfo == null &&
            u.rawQuery == null &&
            u.rawFragment == null &&
            u.path.orEmpty().isEmpty()
    ) {
        "Enter HTTPS origin"
    }
    return u.toString()
}

internal class MissingResource : IllegalStateException("Access denied or resource missing")

fun interface Transport {
    fun call(path: String, body: J?, method: String): String
}

class Http(base: String, val token: () -> String?) : Transport {
    private val host = origin(base)

    override fun call(path: String, body: J?, method: String): String =
        request(path, body, method, "application/json") {
            it.bufferedReader().use { reader -> reader.readText() }
        }

    fun image(path: String, github: Boolean): ByteArray =
        request(
            path,
            null,
            "GET",
            if (github) "application/vnd.github.raw+json" else "application/octet-stream",
        ) { stream ->
            val bytes = java.io.ByteArrayOutputStream()
            val block = ByteArray(16384)
            while (true) {
                val n = stream.read(block)
                if (n < 0) break
                check(bytes.size() + n <= 8 * 1024 * 1024)
                bytes.write(block, 0, n)
            }
            bytes.toByteArray()
        }

    fun log(path: String, github: Boolean): String =
        request(
            path,
            null,
            "GET",
            if (github) "application/vnd.github+json" else "text/plain",
            github,
            ::logTail,
        )

    private fun <T> request(
        path: String,
        body: J?,
        method: String,
        accept: String,
        signedLog: Boolean = false,
        read: (java.io.InputStream) -> T,
    ): T {
        require(path.startsWith("/") && !path.startsWith("//") && '\\' !in path)
        val url = URL(host + path)
        require(url.toURI().rawAuthority == URI(host).rawAuthority)
        val c = url.openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 12000
            c.readTimeout = 25000
            c.requestMethod = method
            token()?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.setRequestProperty("Accept", accept)
            c.useCaches = false
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val bytes = body.toString().toByteArray()
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            when (val n = c.responseCode) {
                in 200..299 -> return c.inputStream.use(read)
                401 -> error("Reconnect your account or check token expiration")
                403 -> error("Insufficient permissions or rate limit exceeded API")
                404 -> throw MissingResource()
                302 -> {
                    check(signedLog && host == "https://api.github.com")
                    val target = URL(c.getHeaderField("Location"))
                    check(
                        target.protocol == "https" &&
                            target.userInfo == null &&
                            target.port in listOf(-1, 443)
                    )
                    val download = target.openConnection() as HttpsURLConnection
                    try {
                        download.instanceFollowRedirects = false
                        download.connectTimeout = 12000
                        download.readTimeout = 25000
                        download.useCaches = false
                        check(download.responseCode == 200) { "Log unavailable" }
                        return download.inputStream.use(read)
                    } finally {
                        download.disconnect()
                    }
                }
                in 300..399 -> error("Redirect blocked")
                else -> error("HTTP $n")
            }
        } finally {
            c.disconnect()
        }
    }
}

fun JSONArray.objects() = List(length()) { getJSONObject(it) }

fun J.str(k: String) = if (isNull(k)) "" else get(k).toString()
