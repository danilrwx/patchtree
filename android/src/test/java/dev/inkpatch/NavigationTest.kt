package dev.inkpatch

import org.junit.Assert.*
import org.junit.Test

class NavigationTest {
    @Test
    fun positionTags() {
        val text = "/* 🌿 */ a.Run(); b.Run()"
        val offset = text.lastIndexOf("Run")
        val point = Position("project", "head", "x.go", 1, offset)
        val start = text.take(offset).toByteArray().size
        val refs = listOf(Usage(1, start, start + 3, Destination("b.go", 8, 9, true)))
        assertEquals(
            listOf(Destination("b.go", 8, 9, true)),
            resolvePoint(point, text, "Run", refs),
        )
        assertTrue(
            resolvePoint(point.copy(offset = text.indexOf("Run")), text, "Run", refs).isEmpty()
        )
    }

    @Test
    fun demoMatchesSource() {
        for (pushed in listOf(false, true)) {
            val demo = Demo(pushed)
            val e = demo.inbox(1).single()
            val r = demo.read(e)
            val f = r.files.first()
            val old = demo.file(e, r.base, f.old).lines()
            val new = demo.file(e, r.head, f.path).lines()
            for (line in f.lines()) {
                line.old?.let { assertEquals(old[it - 1], line.text) }
                line.new?.let { assertEquals(new[it - 1], line.text) }
            }
        }
    }
}
