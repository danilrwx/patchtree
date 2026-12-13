package dev.inkpatch

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.io.Serializable
import org.json.JSONObject

data class Suggestion(
    val start: Int?,
    val end: Int?,
    val before: String?,
    val after: String,
    val applied: Boolean = false,
    val applicable: Boolean? = null,
    val id: Long? = null,
) : Serializable {
    private companion object {
        const val serialVersionUID = 6409310123911354378L
    }
}

data class NoteInfo(
    val login: String,
    val name: String,
    val bot: Boolean,
    val suggestions: List<Suggestion> = emptyList(),
    val noteId: Long? = null,
    val createdAt: String? = null,
) : Serializable {
    private companion object {
        const val serialVersionUID = -4237511787099592336L
    }
}

fun noteInfo(note: JSONObject, github: Boolean): NoteInfo {
    val user = note.getJSONObject(if (github) "user" else "author")
    val login = user.str(if (github) "login" else "username")
    val bot =
        user.optBoolean("bot") ||
            user.str("type").equals("Bot", true) ||
            login.endsWith("[bot]") ||
            Regex("""(?:project|group)_\d+_bot(?:_\w+)?""").matches(login)
    val changes =
        note.optJSONArray("suggestions")?.objects().orEmpty().mapNotNull { item ->
            if (item.isNull("to_content")) return@mapNotNull null
            Suggestion(
                item.optInt("from_line").takeIf { it > 0 },
                item.optInt("to_line").takeIf { it > 0 },
                if (item.isNull("from_content")) null else item.str("from_content"),
                item.str("to_content"),
                item.optBoolean("applied"),
                if (item.isNull("appliable")) null else item.optBoolean("appliable"),
                item.optLong("id").takeIf { it > 0 },
            )
        }
    return NoteInfo(
        login,
        user.str("name").ifBlank { login.removeSuffix("[bot]") },
        bot,
        changes,
        note.optLong("id").takeIf { it > 0 },
        note.str("created_at"),
    )
}

fun Discussion.info(i: Int): NoteInfo {
    val login = notes[i].substringBefore(" · ")
    return metadata?.getOrNull(i)
        ?: NoteInfo(login, login.removeSuffix("[bot]"), login.endsWith("[bot]"))
}

private val suggestionSyntax = Regex("""suggestion(?::-(\d+)\+(\d+))?""")

fun isSuggestion(info: String) = suggestionSyntax.matches(info.trim())

data class SuggestionContext(
    val anchor: Anchor?,
    val patch: Patch?,
    val server: List<Suggestion>,
    val color: Boolean,
    val size: Int,
) {
    fun change(info: String, code: String, ordinal: Int): Suggestion {
        val provided = server.getOrNull(ordinal)
        if (provided?.before != null) return provided
        val match = suggestionSyntax.matchEntire(info.trim())
        val above = match?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val below = match?.groupValues?.get(2)?.toIntOrNull() ?: 0
        val start = provided?.start ?: anchor?.number?.minus(above)
        val end = provided?.end ?: anchor?.number?.plus(below)
        val original =
            if (
                start != null &&
                    end != null &&
                    start > 0 &&
                    end >= start &&
                    end - start <= 1000 &&
                    anchor != null
            ) {
                val rows =
                    patch
                        ?.lines()
                        .orEmpty()
                        .mapNotNull { l ->
                            (if (anchor.left) l.old else l.new)?.let { it to l.text }
                        }
                        .toMap()
                val found = (start..end).mapNotNull { rows[it] }
                if (found.size == end - start + 1) found.joinToString("\n") + "\n" else null
            } else null
        return Suggestion(
            start,
            end,
            original,
            provided?.after ?: code,
            provided?.applied ?: false,
            provided?.applicable,
        )
    }
}

@Composable
fun Reader.suggestionContext(anchor: Anchor?, info: NoteInfo? = null): SuggestionContext {
    val patch =
        anchor?.let { a ->
            review.files.firstOrNull { (if (a.left) it.old else it.path) == a.path }
        }
    return SuggestionContext(anchor, patch, info?.suggestions.orEmpty(), mode == 2, font())
}

@Composable
fun Author(info: NoteInfo) {
    val ink = LocalContentColor.current
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier.size(32.dp).border(1.dp, ink, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (info.bot)
                Canvas(Modifier.size(20.dp)) {
                    val u = size.width / 20
                    drawRoundRect(
                        ink,
                        Offset(2 * u, 5 * u),
                        Size(16 * u, 12 * u),
                        androidx.compose.ui.geometry.CornerRadius(3 * u),
                        Stroke(1.5f * u),
                    )
                    drawLine(ink, Offset(10 * u, 5 * u), Offset(10 * u, 2 * u), 1.5f * u)
                    drawCircle(ink, 1.3f * u, Offset(7 * u, 11 * u))
                    drawCircle(ink, 1.3f * u, Offset(13 * u, 11 * u))
                }
            else
                Text(
                    info.name
                        .split(" ")
                        .filter { it.isNotBlank() }
                        .take(2)
                        .joinToString("") { it.take(1) }
                        .uppercase(),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                info.name,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!info.bot && !info.name.equals(info.login, true))
                Text("@" + info.login, style = MaterialTheme.typography.bodySmall)
        }
        if (info.bot)
            Text(
                "Бот",
                Modifier.border(1.dp, ink, RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall,
            )
    }
}

@Composable
fun SuggestedChange(change: Suggestion, context: SuggestionContext) {
    val scale = LocalInterfaceScale.current
    val ink = LocalContentColor.current
    val style = LocalCode.current
    val shape = RoundedCornerShape(7.dp)
    val range =
        change.start
            ?.let {
                if (change.end != null && it != change.end) "$it–${change.end}" else it.toString()
            }
            .orEmpty()
    Column(
        Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outline, shape)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    change.applied -> "✓ Применено"
                    change.applicable == false -> "Нельзя применить"
                    else -> "Предложенная правка"
                },
                Modifier.weight(1f),
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                if (range.isEmpty()) "" else "L" + range,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        HorizontalDivider()
        if (change.before == null)
            Text(
                "Исходный код недоступен",
                Modifier.padding(9.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        val beforeLines =
            remember(change.before) { change.before?.removeSuffix("\n")?.lines().orEmpty() }
        val afterLines = remember(change.after) { change.after.removeSuffix("\n").lines() }
        for (added in listOf(false, true)) {
            val body = if (added) change.after else change.before
            if (body.isNullOrEmpty()) continue
            val bg =
                when {
                    !context.color -> Color.Transparent
                    added -> style.palette.add
                    else -> style.palette.del
                }
            if (added && !change.before.isNullOrEmpty()) HorizontalDivider()
            Column(Modifier.fillMaxWidth().background(bg).padding(vertical = 5.dp)) {
                val rows = if (added) afterLines else beforeLines
                val tokens = syntaxRows(context.anchor?.path.orEmpty(), rows)
                rows.forEachIndexed { i, line ->
                    val changes =
                        remember(beforeLines, afterLines, i) {
                            if (i < beforeLines.size && i < afterLines.size)
                                wordDiff(beforeLines[i], afterLines[i])
                            else null
                        }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(
                            change.start?.let { (it + i).toString() }.orEmpty(),
                            Modifier.widthIn(min = 22.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = ((context.size - 2) / scale).sp,
                            textAlign = TextAlign.End,
                            lineHeight = ((context.size + 6) / scale).sp,
                        )
                        if (!context.color)
                            Text(
                                if (added) "+" else "−",
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                fontSize = (context.size / scale).sp,
                                lineHeight = ((context.size + 6) / scale).sp,
                                color = ink,
                            )
                        Text(
                            buildAnnotatedString {
                                val display = CodeLine(line, style.tabWidth)
                                append(display.text)
                                paint(tokens[i], style, display)
                                markWords(
                                    display,
                                    changes,
                                    added,
                                    style,
                                    if (context.color) 2 else 0,
                                )
                            },
                            Modifier.weight(1f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = (context.size / scale).sp,
                            lineHeight = ((context.size + 6) / scale).sp,
                        )
                    }
                }
            }
        }
        if (change.after.isEmpty())
            Text(
                "Удалить строки",
                Modifier.padding(9.dp),
                style = MaterialTheme.typography.labelMedium,
            )
    }
}
