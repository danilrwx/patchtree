package dev.inkpatch

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SyntaxTest {
    @Test
    fun tabStopsAndSourceOffsets() {
        val raw = "\tя\tRead()"
        for (width in listOf(2, 4, 8)) {
            val line = CodeLine(raw, width)
            assertEquals(" ".repeat(width) + "я" + " ".repeat(width - 1) + "Read()", line.text)
            assertEquals(width * 2, line.display(3))
            assertEquals(0, line.original(width - 1))
            for (i in 0..raw.length) assertEquals(i, line.original(line.display(i)))
        }
        assertEquals("    code", CodeLine("    code", 2).text)
        assertEquals("ab  c", CodeLine("ab\tc", 2).text)
    }

    @Test
    fun palettes() {
        val all = readPalettes(File("../shared/themes/themes.json").readText())
        assertEquals(202, all.map { it.name }.distinct().size)
        assertTrue(all.all { it.colors.size == 16 || it.colors.size == 24 })
        for (github in all.filter { it.name == "Github Light" || it.name == "Github Dark" }) {
            assertTrue(github.add.green > github.add.red)
            assertTrue(github.del.red > github.del.green)
            assertTrue(
                github.accent.blue > github.accent.green && github.accent.green > github.accent.red
            )
            assertFalse(github.colors.any { it.blue >= it.red && it.red > it.green })
        }
        val p = all.first { it.name == "One Dark" }
        val binary = File("unused")
        val mono = CodeStyle(0, p, binary, true)
        val gray = CodeStyle(1, p, binary, true)
        val color = CodeStyle(2, p, binary, true)
        for (src in listOf("ab", "\tx")) {
            val short = CodeLine(src, 4)
            val highlighted =
                androidx.compose.ui.text.buildAnnotatedString {
                    append(short.text)
                    paint(listOf(Token(0, 4, "comment"), Token(0, 2, "function")), color, short)
                }
            assertEquals(short.text.length, highlighted.spanStyles.single().end)
        }
        assertEquals(Color.Unspecified, mono.span("function").color)
        assertNull(mono.span("function").fontWeight)
        assertEquals(FontWeight.Bold, gray.span("keyword").fontWeight)
        assertEquals(Color.Unspecified, gray.span("comment").color)
        assertEquals(Color.Unspecified, gray.span("keyword").color)
        assertEquals(
            androidx.compose.ui.text.font.FontStyle.Italic,
            gray.span("comment.line").fontStyle,
        )
        assertNull(CodeStyle(1, p, binary, true, italicComments = false).span("comment").fontStyle)
        assertNull(mono.span("comment").fontStyle)
        assertEquals(FontWeight.Medium, gray.span("string").fontWeight)
        assertEquals(p.colors[14], color.span("keyword").color)
        assertEquals(p.colors[11], color.span("string").color)
    }

    @Test
    fun fileTypes() {
        assertEquals("go", grammar("src/x.go"))
        assertEquals("typescript", grammar("App.tsx"))
        assertEquals("yaml", grammar("a.yml"))
        assertNull(grammar("image.jpg"))
    }

    @Test
    fun offsetsAndSides() {
        val binary = File("build/syntax/desktop/highlight")
        org.junit.Assume.assumeTrue(binary.canExecute())
        val lines =
            listOf(
                Line(1, null, '-', "var old = 42"),
                Line(null, 1, '+', "var newName = \"🌱\" // тест"),
                Line(2, 2, ' ', "/* first"),
                Line(3, 3, ' ', "last */"),
            )
        val rows = parseDiff(binary, "go", lines)
        assertTrue(rows[0]!!.any { it.kind == "number" })
        assertTrue(
            rows[1]!!.any { it.kind == "comment" && it.start == lines[1].text.indexOf("//") }
        )
        assertTrue(rows[3]!!.any { it.kind == "comment" && it.start == 0 })
    }
}
