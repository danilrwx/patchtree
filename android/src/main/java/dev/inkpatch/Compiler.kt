package dev.inkpatch

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

// Only packaged modules run in this renderer. Repository text is data, never HTML or script.
internal class Compiler(private val context: Context) {
    private val gate = Mutex()
    private val origin = "https://patchtree.invalid/"
    private val supported =
        Regex(
            """(?i).*\.(?:[cm]?[jt]sx?|c|cc|cpp|cxx|c\+\+|h|hh|hpp|hxx|h\+\+|ipp|inc|inl|ixx|cppm)$"""
        )

    fun supports(path: String) = supported.matches(path)

    suspend fun index(
        path: String,
        text: String,
        point: Position?,
        load: (String) -> String,
    ): List<Usage> =
        gate.withLock {
            val input =
                JSONObject()
                    .put("path", path)
                    .put("sources", JSONObject().put(path, text))
                    .put("imports", JSONObject())
            if (point != null) {
                val line = text.lineSequence().elementAt(point.line - 1)
                input.put(
                    "point",
                    JSONObject()
                        .put("line", point.line)
                        .put("text", line)
                        .put("column", line.substring(0, point.offset).toByteArray().size),
                )
            }
            val result = CompletableDeferred<String>()
            val bridge =
                object {
                    private var remaining = 32

                    @JavascriptInterface fun input() = input.toString()

                    @JavascriptInterface
                    fun source(name: String): String? {
                        if (
                            point == null ||
                                !result.isActive ||
                                remaining-- <= 0 ||
                                name.contains('\\') ||
                                name.split('/').any { it.isBlank() || it == "." || it == ".." }
                        )
                            return null
                        return runCatching { load(name) }.getOrNull()
                    }

                    @JavascriptInterface
                    fun done(rows: String) {
                        result.complete(rows)
                    }

                    @JavascriptInterface
                    fun failed(message: String) {
                        result.completeExceptionally(IllegalStateException(message))
                    }
                }
            val raw = render(bridge, result)
            parseUsages(JSONObject(raw))
        }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun render(bridge: Any, result: CompletableDeferred<String>) =
        withContext(Dispatchers.Main) {
            val view = WebView(context)
            try {
                view.settings.apply {
                    allowFileAccess = false
                    allowContentAccess = false
                    javaScriptEnabled = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }
                view.webChromeClient =
                    object : WebChromeClient() {
                        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                            if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
                                result.completeExceptionally(
                                    IllegalStateException(msg.message().take(200))
                                )
                            return true
                        }
                    }
                view.webViewClient =
                    object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                            true

                        override fun shouldInterceptRequest(
                            v: WebView,
                            r: WebResourceRequest,
                        ): WebResourceResponse {
                            val file = r.url.toString().removePrefix(origin)
                            val mime =
                                when (file) {
                                    "index.html" ->
                                        return WebResourceResponse(
                                            "text/html",
                                            "utf-8",
                                            """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; connect-src 'self'"><script type="module" src="/engine.js"></script>"""
                                                .byteInputStream(),
                                        )
                                    "engine.js",
                                    "assets/code-index/typescript.js",
                                    "assets/code-index/patchtree-clang.js" -> "text/javascript"
                                    "assets/code-index/patchtree-clang.wasm" -> "application/wasm"
                                    "assets/code-index/clang-headers.tar.gz",
                                    "assets/code-index/typescript-libs.tar.gz" ->
                                        "application/octet-stream"
                                    else -> return WebResourceResponse("text/plain", "utf-8", null)
                                }
                            val stream =
                                runCatching {
                                        context.assets.open(
                                            if (file.endsWith(".gz")) "$file.bin" else file
                                        )
                                    }
                                    .getOrNull()
                            return WebResourceResponse(mime, null, stream)
                        }

                        override fun onRenderProcessGone(
                            v: WebView,
                            detail: RenderProcessGoneDetail,
                        ): Boolean {
                            result.completeExceptionally(
                                IllegalStateException("Процесс индексации остановлен")
                            )
                            return true
                        }
                    }
                view.addJavascriptInterface(bridge, "ReaderIndex")
                view.loadUrl(origin + "index.html")
                withTimeoutOrNull(45000) { result.await() } ?: error("Индексация не ответила")
            } finally {
                result.cancel()
                view.destroy()
            }
        }
}
