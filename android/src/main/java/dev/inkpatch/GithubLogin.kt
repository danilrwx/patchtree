package dev.inkpatch

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject as J

internal suspend fun githubDeviceLogin(
    client: String,
    http: Transport,
    now: () -> Long = { SystemClock.elapsedRealtime() },
    wait: suspend (Long) -> Unit = { delay(it) },
    showCode: (String) -> Unit,
): String {
    suspend fun post(path: String, body: J) =
        withContext(Dispatchers.IO) {
            J(http.call("/login/$path", body.put("client_id", client), "POST"))
        }
    val prompt = post("device/code", J().put("scope", "repo"))
    check(
        prompt.str("verification_uri") == "https://github.com/login/device" &&
            prompt.str("device_code").isNotBlank() &&
            prompt.str("user_code").isNotBlank()
    ) {
        "GitHub не выдал код. Проверьте настройки Device Flow."
    }
    val deadline = now() + prompt.getLong("expires_in") * 1000
    var interval = prompt.optLong("interval", 5).coerceAtLeast(5)
    val grant =
        J().put("device_code", prompt.getString("device_code"))
            .put("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
    showCode(prompt.getString("user_code"))
    while (now() < deadline) {
        wait(minOf(interval * 1000, deadline - now()))
        if (now() >= deadline) break
        val reply = post("oauth/access_token", grant)
        when (reply.str("error")) {
            "authorization_pending" -> continue
            "slow_down" -> interval = maxOf(interval + 5, reply.optLong("interval"))
            "expired_token" -> break
            "access_denied" -> error("Вход отклонён в GitHub")
            "" -> return reply.getString("access_token").also { check(it.isNotBlank()) }
            else -> error("GitHub не подтвердил вход. Запросите новый код.")
        }
    }
    error("Срок действия кода истёк. Запросите новый код.")
}

@Composable
internal fun Reader.GithubLogin(writes: Boolean, cancel: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf("") }
    val context = LocalContext.current
    BackHandler { cancel() }
    LaunchedEffect(Unit) {
        try {
            val token =
                githubDeviceLogin(
                    BuildConfig.GITHUB_CLIENT_ID,
                    Http("https://github.com") { null },
                ) {
                    code = it
                }
            code = ""
            val login =
                withContext(Dispatchers.IO) {
                    Api(true, Http("https://api.github.com") { token }).identity()
                }
            val name = "GitHub https://github.com $login"
            task({
                db.connect(name, token)
                prefs.edit().putBoolean("write:" + hash(name), writes).apply()
                name
            }) {
                choose(it, db.api(it))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            code = ""
            failure =
                if (e is IllegalStateException) e.message ?: "Не удалось войти"
                else "Ошибка подключения к GitHub. Проверьте сеть и повторите вход."
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Section("Вход в GitHub")
        when {
            failure.isNotBlank() -> Text(failure)
            code.isBlank() -> Text("Подключаемся к GitHub…")
            else -> {
                Text("Откройте github.com/login/device на этом или другом устройстве и введите код")
                SelectionContainer {
                    Text(
                        code,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.headlineLarge,
                    )
                }
                ActionButton("Открыть GitHub", Modifier.fillMaxWidth(), primary = true) {
                    runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/login/device"),
                                )
                            )
                        }
                        .onFailure {
                            message = "Откройте github.com/login/device на другом устройстве"
                        }
                }
                Text("После подтверждения вернитесь в Patchtree. Вход завершится автоматически.")
            }
        }
        Btn(if (failure.isBlank()) "Отмена" else "Назад") { if (!busy) cancel() }
    }
}
