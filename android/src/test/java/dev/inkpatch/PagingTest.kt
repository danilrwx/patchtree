package dev.inkpatch

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.*
import org.junit.Test

class PagingTest {
    @Test
    fun tabsOnlyMoveOnPhones() {
        assertTrue(autoHideTabs(360, false))
        assertFalse(autoHideTabs(360, true))
        assertFalse(autoHideTabs(600, false))
        assertFalse(autoHideTabs(800, true))
        val tabs = ReviewTabScroll().apply { height = 100 }
        fun drag(y: Float) = tabs.onPreScroll(Offset(0f, y), NestedScrollSource.UserInput).y
        assertEquals(Offset.Zero, tabs.onPreScroll(Offset(50f, 0f), NestedScrollSource.UserInput))
        assertEquals(Offset.Zero, tabs.onPreScroll(Offset(0f, -30f), NestedScrollSource.SideEffect))
        assertEquals(-60f, drag(-60f))
        assertEquals(-40f, drag(-90f))
        assertEquals(0f, drag(-90f))
        assertEquals(100f, drag(140f))
        assertEquals(0f, tabs.hidden)
    }

    @Test
    fun landscapeDefaultsAndOverrides() {
        assertTrue(LandscapeMode.AUTO.compact(900, 410, false))
        assertFalse(LandscapeMode.AUTO.compact(900, 410, true))
        assertFalse(LandscapeMode.AUTO.compact(1323, 992, true))
        assertFalse(LandscapeMode.AUTO.compact(1024, 600, false))
        assertTrue(LandscapeMode.COMPACT.compact(1323, 992, true))
        assertFalse(LandscapeMode.NORMAL.compact(900, 410, false))
        LandscapeMode.entries.forEach { assertFalse(it.compact(410, 900, false)) }
    }

    @Test
    fun overlapAndHeader() {
        assertEquals(1200, pageStep(1700, 100, 40, 25))
        assertEquals(1280, pageStep(1600, 0, 40, 20))
        assertEquals(1120, pageStep(1600, 0, 40, 30))
        for (height in 1..2500) {
            for (overlap in listOf(20, 25, 30)) {
                val step = pageStep(height, 0, 40, overlap)
                assertTrue(step in 1..height)
                assertTrue(
                    kotlin.math.abs(height - step - height * overlap / 100f) <=
                        maxOf(1f, height * .05f)
                )
            }
        }
    }
}
