package dev.inkpatch

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SuggestionsTest {
    private val patch = Patch("old", "new", "@@ -2,3 +2,3 @@\n one\n-old\n+new\n three")
    private val context = SuggestionContext(Anchor("new", 3, false), patch, emptyList(), false, 13)

    @Test
    fun gitLabRange() {
        val change = context.change("suggestion:-1+1", "replacement\n", 0)
        assertEquals("one\nnew\nthree\n", change.before)
        assertEquals(2, change.start)
        assertEquals(4, change.end)
        assertNull(context.change("suggestion:-2+0", "", 0).before)
        assertEquals(
            "old\n",
            context.copy(anchor = Anchor("old", 3, true)).change("suggestion", "", 0).before,
        )
        assertFalse(isSuggestion("suggestions.go"))
    }

    @Test
    fun gitLabMetadata() {
        val data =
            JSONObject(
                """{"author":{"username":"project_4_bot_98","name":"Review helper"},"suggestions":[{"from_content":"original","to_content":"","from_line":7,"to_line":9,"applied":true,"appliable":false}]}"""
            )
        val info = noteInfo(data, false)
        assertTrue(info.bot)
        assertEquals("Review helper", info.name)
        val change = context.copy(server = info.suggestions).change("suggestion", "ignored", 0)
        assertEquals("original", change.before)
        assertTrue(change.applied)
        assertTrue(change.after.isEmpty())
    }

    @Test
    fun authorAndMentions() {
        val gitHub = noteInfo(JSONObject("""{"user":{"login":"checks[bot]","type":"Bot"}}"""), true)
        assertTrue(gitHub.bot)
        assertEquals("checks", gitHub.name)
        assertTrue(markdown("hello @ada").spanStyles.isNotEmpty())
        assertTrue(markdown("a@example.com").spanStyles.isEmpty())
        assertEquals("Предложение изменения", summary("user · ~~~suggestion:-0+0\nnew\n~~~").text)
    }
}
