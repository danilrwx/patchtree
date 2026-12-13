package dev.inkpatch

import android.graphics.BitmapFactory
import android.text.Html
import android.text.style.StyleSpan
import android.text.style.URLSpan
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private val decoding = Semaphore(1)

@Composable
internal fun Reader.ImageDiff(patch: Patch) {
    val api = source as? Api ?: return
    val e = entry
    val r = review
    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (left in listOf(true, false)) {
            if (patch.oneSided && left != patch.deleted) continue
            val path = if (left) patch.old else patch.path
            val sha = if (left) r.base else r.head
            val label = if (left) "До" else "После"
            key(sha, path, left) {
                var image by remember {
                    mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
                }
                var loading by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    try {
                        image =
                            withContext(Dispatchers.IO) {
                                decoding.withPermit {
                                    val bytes = api.image(e, sha, path)
                                    val opts =
                                        BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                    check(opts.outWidth > 0 && opts.outHeight > 0)
                                    opts.inJustDecodeBounds = false
                                    while (
                                        maxOf(opts.outWidth, opts.outHeight) /
                                            opts.inSampleSize.coerceAtLeast(1) > 1024
                                    ) opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                        ?.asImageBitmap()
                                }
                            }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (_: Exception) {
                        image = null
                    } finally {
                        loading = false
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelSmall)
                    val bitmap = image
                    if (bitmap != null)
                        Image(bitmap, label, Modifier.fillMaxWidth().heightIn(max = 300.dp))
                    else Text(if (loading) "Загрузка…" else "Предпросмотр недоступен")
                }
            }
        }
    }
}

// Render only text and spans. No WebView, external resources or executable links.
private fun formatted(html: String): AnnotatedString {
    val spanned = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
    return buildAnnotatedString {
        append(spanned.toString())
        for (span in spanned.getSpans(0, spanned.length, Any::class.java)) {
            val style =
                when (span) {
                    is URLSpan ->
                        SpanStyle(
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline,
                        )
                    is StyleSpan ->
                        SpanStyle(
                            fontWeight = if (span.style and 1 != 0) FontWeight.Bold else null,
                            fontStyle = if (span.style and 2 != 0) FontStyle.Italic else null,
                        )
                    else -> continue
                }
            addStyle(style, spanned.getSpanStart(span), spanned.getSpanEnd(span))
        }
    }
}

@Composable
internal fun Reader.RemoteMarkdown(raw: String, context: SuggestionContext) {
    val api = source as Api
    val repo = entry.repo
    var text by remember(raw, repo) { mutableStateOf<AnnotatedString?>(null) }
    var failed by remember(raw, repo) { mutableStateOf(false) }
    LaunchedEffect(raw, repo) {
        try {
            text = withContext(Dispatchers.IO) { formatted(api.renderMarkdown(repo, raw)) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
        when {
            failed -> {
                Text("Сервер недоступен · локальный просмотр")
                Markdown(raw, context = context)
            }
            text != null -> SelectionContainerForPreview(text!!)
            else -> Text("Загрузка…")
        }
    }
}

@Composable
private fun SelectionContainerForPreview(text: AnnotatedString) {
    androidx.compose.foundation.text.selection.SelectionContainer { Text(text) }
}
