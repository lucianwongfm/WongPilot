package io.github.colonelpanic8.freefall.control

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppGridTest {
    private val samsung = GridEntry("samsung-main", "计算器", "com.sec.android.app.popupcalculator")
    private val clock = GridEntry("clock-main", "Clock", "example.clock")
    private var entries = listOf(samsung, clock, GridEntry("analog", "Analog Clock", "example.analog"))
    private var dispatches = 0
    private var launchResult = true
    private var launched: String? = null
    private var shown: Pair<String, AppOpenResult>? = null

    private fun open(name: String): AppOpenResult =
        chooseGridApp(entries, name, { query, result -> shown = query to result }) {
            dispatches++
            launched = it.component
            launchResult
        }

    @Test
    fun `exact display label takes precedence over substring matches`() {
        assertEquals(AppOpenResult.OPENED, open("  cLoCk  "))
        assertEquals("clock-main", launched)
        assertEquals(1, dispatches)
        assertNull(shown)
    }

    @Test
    fun `regional calculator aliases use the installed launcher component`() {
        for (name in listOf("計算機", "計算器", "计算器", "Calculator", "Samsung Calculator")) {
            assertTrue(samsung.matches(name))
            assertEquals(AppOpenResult.OPENED, open(name))
            assertEquals("samsung-main", launched)
        }
        entries = listOf(samsung.copy(label = "Calculator"))
        assertEquals(AppOpenResult.OPENED, open("计算器"))
    }

    @Test
    fun `alias does not grant localized match to unrelated packages`() {
        entries = listOf(samsung.copy(packageName = "other"))
        assertEquals(AppOpenResult.NOT_FOUND, open("Calculator"))
        assertEquals(0, dispatches)
    }

    @Test
    fun `conflicting aliases or duplicate labels ask instead of choosing`() {
        entries += GridEntry("another-calc", "Calculator", "com.google.android.calculator")
        entries += GridEntry("second-clock", "CLOCK", "example.other")
        for (query in listOf("计算器", "calculator", "Clock")) {
            assertEquals(AppOpenResult.AMBIGUOUS, open(query))
            assertEquals(query to AppOpenResult.AMBIGUOUS, shown)
        }
        assertEquals(0, dispatches)
    }

    @Test
    fun `partial matches only filter and misses restore the full list`() {
        assertEquals(AppOpenResult.FILTERED, open("Analog"))
        assertEquals("Analog" to AppOpenResult.FILTERED, shown)
        assertEquals(AppOpenResult.NOT_FOUND, open("missing"))
        assertEquals("" to AppOpenResult.NOT_FOUND, shown)
        assertEquals(0, dispatches)
    }

    @Test
    fun `no direct launch by package id component or URI even with a fallback label`() {
        entries += GridEntry("other-main", "fallback.app", "fallback.app")
        for (name in listOf("fallback.app", clock.packageName, clock.component, "intent://example.clock")) {
            assertTrue(open(name) in setOf(AppOpenResult.FILTERED, AppOpenResult.NOT_FOUND))
        }
        assertEquals(0, dispatches)
    }

    @Test
    fun `rejected names and invalid single line text do not trigger actions`() {
        val invalid = listOf("Clock\n", "Clock\u0000", "\u202eClock", "z".repeat(97))
        for (name in invalid) {
            assertFalse(validGridText(name))
            assertEquals(AppOpenResult.UNAVAILABLE, open(name))
        }
        assertEquals(AppOpenResult.UNAVAILABLE, open("  "))
        assertEquals(0, dispatches)
        assertNull(shown)
    }

    @Test
    fun `failed launch does not try again or use a different launcher`() {
        launchResult = false
        assertEquals(AppOpenResult.FAILED, open("Clock"))
        assertEquals(1, dispatches)
        assertEquals("Clock" to AppOpenResult.FAILED, shown)
    }

    @Test
    fun `grid edits preserve selection semantics for Chinese and clear before replacement`() {
        assertEquals(GridEdit("计算器", 2), editGridText("计器", 1, 1, "算", false))
        assertEquals(GridEdit("计算器", 2), editGridText("计xx器", 1, 3, "算", false))
        assertEquals(GridEdit("時計", 2), editGridText("other", 1, 2, "時計", true))
        assertEquals(GridEdit("", 0), editGridText("時計", 0, 0, "", true))
        assertNull(editGridText("计", 1, 2, "算", false))
        assertNull(editGridText("计".repeat(96), 0, 0, "算", false))
        assertNull(editGridText("计", 0, 1, "\n", true))
    }

    @Test
    fun `a grid edit that would leave no icons cannot report a successful search`() {
        assertFalse(GridEdit("不存在的测试程序", 8).hasMatches(entries))
        assertTrue(GridEdit("計算機", 3).hasMatches(entries))
        assertTrue(GridEdit(" 计 ", 3).hasMatches(entries))
        assertTrue(GridEdit("", 0).hasMatches(entries))
    }

    private var visible: Int? = 7
    private var loaded = false
    private var focused = false
    private var query = ""
    private val page =
        GridPage(
            display = { visible },
            ready = { loaded },
            open = ::open,
            search = { text, clear ->
                if (focused) query = if (clear) text else query + text
                focused
            },
            fallback = { query = "" },
        )

    @After
    fun detachPage() {
        VirtualAppGrid.detach(page)
    }

    @Test
    fun `page is present while loading but cannot handle commands until ready`() {
        VirtualAppGrid.attach(page)
        assertTrue(VirtualAppGrid.present(7))
        assertFalse(VirtualAppGrid.ready(7))
        assertEquals(AppOpenResult.UNAVAILABLE, VirtualAppGrid.open(7, "Clock"))
        assertFalse(VirtualAppGrid.search(7, "计", false))
        assertFalse(VirtualAppGrid.fallback(7))
        loaded = true
        assertTrue(VirtualAppGrid.ready(7))
        assertEquals(AppOpenResult.OPENED, VirtualAppGrid.open(7, "Clock"))
        loaded = false
        assertEquals(AppOpenResult.UNAVAILABLE, VirtualAppGrid.open(7, "Clock"))
        assertEquals(1, dispatches)
    }

    @Test
    fun `cannot use default display different display or a stale page`() {
        VirtualAppGrid.attach(page)
        loaded = true
        focused = true
        assertFalse(VirtualAppGrid.present(8))
        assertEquals(AppOpenResult.UNAVAILABLE, VirtualAppGrid.open(8, "Clock"))
        assertFalse(VirtualAppGrid.search(8, "计", false))
        visible = 0
        assertFalse(VirtualAppGrid.present(0))
        visible = null
        assertFalse(VirtualAppGrid.fallback(7))
        visible = 7
        VirtualAppGrid.detach(page)
        assertFalse(VirtualAppGrid.ready(7))
        assertFalse(VirtualAppGrid.search(7, "计", false))
        assertEquals(0, dispatches)
        assertEquals("", query)
    }

    @Test
    fun `late detach cannot replace a newer page and search never triggers launch`() {
        val old = GridPage({ 7 }, { true }, ::open, { _, _ -> false }, {})
        VirtualAppGrid.attach(old)
        VirtualAppGrid.attach(page)
        VirtualAppGrid.detach(old)
        loaded = true
        assertFalse(VirtualAppGrid.search(7, "计", false))
        focused = true
        assertTrue(VirtualAppGrid.search(7, "计", true))
        assertTrue(VirtualAppGrid.search(7, "算器", false))
        assertFalse(VirtualAppGrid.search(7, "Clock\n", true))
        assertEquals("计算器", query)
        assertTrue(VirtualAppGrid.fallback(7))
        assertEquals("", query)
        assertEquals(0, dispatches)
    }
}
