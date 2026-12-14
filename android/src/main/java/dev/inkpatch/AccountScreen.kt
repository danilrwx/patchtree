package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*

internal fun Reader.completeGitlab(callback: android.net.Uri) {
    val request = loginRequest ?: return
    loginRequest = null
    task({
        val token = request.exchange(callback)
        val client = Api(false, Http(request.base) { token.getString("access_token") })
        val name = "GitLab " + request.base + " " + client.identity()
        db.connect(name, "oauth:" + token)
        prefs.edit().putBoolean("write:" + hash(name), request.write).apply()
        name
    }) {
        choose(it, db.api(it))
    }
}

@Composable
internal fun Reader.Login() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var clientId by remember { mutableStateOf("") }
    var gitlabOauth by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { loginRequest = null } }
    var gh by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("") }
    var writes by remember { mutableStateOf(false) }
    var pat by remember { mutableStateOf("") }
    var device by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    if (device) {
        GithubLogin(writes) { device = false }
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        val accounts = prefs.all.keys.filter { it.startsWith("account:") }.sorted()
        var adding by remember { mutableStateOf(accounts.isEmpty()) }
        if (screen == "patchtree") Section("Accounts")
        accounts.forEach {
            val name = it.substringAfter(':')
            val parts = name.split(" ")
            LinkRow(parts.last(), parts.first() + "  ·  " + parts[1].removePrefix("https://")) {
                choose(name, db.api(name))
            }
        }
        LinkRow("Demo", "Local request without an account") {
            choose("Demo", Demo(prefs.getBoolean("push", false)))
        }
        if (accounts.isNotEmpty())
            Btn(if (adding) "Collapse" else "＋ Add account") { adding = !adding }
        if (!adding) return@Column
        Tabs(listOf("GitLab", "GitHub"), if (gh) 1 else 0) {
            manual = false
            gh = it == 1
            pat = ""
            writes = false
        }
        Spacer(Modifier.height(12.dp))
        if (!gh)
            Field(host, "https://gitlab.example.org") {
                host = it
                pat = ""
            }
        val oauth = gh && BuildConfig.GITHUB_CLIENT_ID.isNotEmpty()
        if (oauth && !manual)
            Text(
                "The GitHub repo scope grants read and write access to public and private repositories. The checkbox below only limits what Patchtree can do.",
                Modifier.padding(10.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        else if (!gh && gitlabOauth) {
            Field(clientId, "GitLab application ID") { clientId = it }
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(
                    "Redirect URI · $redirect",
                    Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else Field(pat, "PAT", true) { pat = it }
        Row {
            Checkbox(writes, { writes = it })
            Text(
                "Allow review submissions, reviewer changes and CI actions",
                Modifier.padding(top = 10.dp),
            )
        }
        if (!gh) {
            Btn(if (gitlabOauth) "Use PAT" else "Sign in with GitLab") {
                gitlabOauth = !gitlabOauth
                pat = ""
                loginRequest = null
            }
            if (gitlabOauth) {
                ActionButton(
                    "Open GitLab",
                    Modifier.fillMaxWidth(),
                    primary = true,
                    enabled = !busy && clientId.isNotBlank() && host.isNotBlank(),
                ) {
                    runCatching {
                            val request = GitlabLogin(origin(host), clientId.trim(), writes)
                            loginRequest = request
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(request.url),
                                )
                            )
                        }
                        .onFailure {
                            loginRequest = null
                            message = "Check the GitLab URL and make sure a browser is available"
                        }
                }
                return@Column
            }
        }
        if (oauth) {
            if (!manual)
                ActionButton(
                    "Sign in with GitHub",
                    Modifier.fillMaxWidth(),
                    primary = true,
                    enabled = !busy,
                ) {
                    device = true
                }
            Btn(if (manual) "Sign in with a GitHub code" else "Use PAT") {
                manual = !manual
                pat = ""
            }
            if (!manual) return@Column
        }
        ActionButton(
            "Verify and connect",
            primary = true,
            click = {
                val secret = pat.trim()
                pat = ""
                task({
                    require(secret.isNotEmpty())
                    val base = if (gh) "https://github.com" else origin(host)
                    val api = Api(gh, Http(if (gh) "https://api.github.com" else base) { secret })
                    val name = (if (gh) "GitHub " else "GitLab ") + base + " " + api.identity()
                    db.connect(name, secret)
                    prefs.edit().putBoolean("write:" + hash(name), writes).apply()
                    name
                }) {
                    choose(it, db.api(it))
                }
            },
            enabled = pat.isNotBlank() && (gh || host.isNotBlank()),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        )
    }
}
