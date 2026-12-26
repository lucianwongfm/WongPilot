package io.github.colonelpanic8.freefall.control

import io.github.colonelpanic8.freefall.skydive.FrameStamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualGridActionsTest {
    private val app = openVirtualApp("计算器")
    private val query = ScreenPrimitives.inputCommand("计算器", false)
    private val page = TestPage()

    private class TestPage : VirtualAppsPage {
        var loaded = true
        var focused = true
        var result = AppOpenResult.OPENED
        val calls = mutableListOf<String>()

        override fun present(displayId: Int) = displayId == 7

        override fun ready(displayId: Int) = present(displayId) && loaded

        override fun open(
            displayId: Int,
            label: String,
        ): AppOpenResult {
            calls += "open $displayId $label"
            return result
        }

        override fun search(
            displayId: Int,
            text: String,
            clear: Boolean,
        ): Boolean {
            if (!focused) return false
            calls += "search $displayId $text $clear"
            return true
        }

        override fun fallback(displayId: Int): Boolean {
            calls += "browse $displayId"
            return true
        }
    }

    @Test
    fun `no implicit Home or physical-display launch and no typing when grid is unready`() {
        assertEquals(GridAction.INVALID, page.route(0, app))
        assertEquals(GridAction.UNAVAILABLE, page.route(9, app))
        assertEquals(GridAction.OUTSIDE, page.route(9, query))
        page.loaded = false
        assertEquals(GridAction.UNAVAILABLE, page.route(7, app))
        assertEquals(GridAction.UNAVAILABLE, page.route(7, query))
        assertTrue(page.calls.isEmpty())
    }

    @Test
    fun `only the dedicated app request can launch and the title is preserved`() {
        assertEquals(GridAction.SEARCH, page.route(7, query))
        assertEquals(GridAction.SEARCH, page.route(7, ScreenPrimitives.inputCommand("Calendar", true)))
        assertEquals(GridAction.LAUNCH, page.route(7, app))
        assertEquals(listOf("search 7 计算器 false", "search 7 Calendar true", "open 7 计算器"), page.calls)
    }

    @Test
    fun `lost search focus selects local browsing instead of keyboard injection`() {
        page.focused = false
        assertEquals(GridAction.BROWSE, page.route(7, query))
        assertEquals(listOf("browse 7"), page.calls)
    }

    @Test
    fun `fallback actions are not success receipts`() {
        for (result in AppOpenResult.entries - AppOpenResult.OPENED) {
            page.result = result
            val action = page.route(7, app)
            assertTrue(action.failure != null)
            assertEquals(result != AppOpenResult.UNAVAILABLE, action.changed)
        }
    }

    @Test
    fun `commands cannot use uri component or control syntax`() {
        for (name in listOf(" ", "app/.Example", "file:foo", "intent://evil", "a\nb", "x".repeat(97), "\u202efoo")) {
            assertTrue(runCatching { openVirtualApp(name) }.isFailure)
        }
        assertEquals(GridAction.INVALID, page.route(7, ScreenPrimitives.inputCommand("test\n", false)))
        assertEquals(GridAction.INVALID, page.route(7, query.copy(params = app.params)))
        assertTrue(page.calls.isEmpty())
    }

    @Test
    fun `a stale image after a grid update cannot authorize an input`() {
        val barrier = GridFrameBarrier()
        val base = FrameStamp(11, 9, 8, 6)
        val redraws = mutableListOf<Long>()
        assertEquals(base, barrier.observe(base, 10, redraws::add))
        barrier.changed(20)
        assertFalse(barrier.observe(base, 25, redraws::add).usable)
        assertFalse(barrier.observe(base.copy(timestampNanos = 23), 30, redraws::add).usable)
        assertFalse(barrier.observe(base.copy(sequence = 12, timestampNanos = 20), 40, redraws::add).usable)
        assertTrue(redraws.isEmpty())
        repeat(3) { assertFalse(barrier.observe(base.copy(sequence = 12), 500_000_000, redraws::add).usable) }
        assertEquals(listOf(12L), redraws)
        val next = barrier.observe(FrameStamp(13, 500_000_040, 8, 6), 500_000_070, redraws::add)
        assertTrue(next.usable)
        assertEquals(11L, next.lastInputSequence)
        assertEquals(20L, next.lastInputNanos)
        val tap = FrameStamp(14, 600_000_020, 13, 600_000_010)
        assertEquals(tap, barrier.observe(tap, 600_000_040, redraws::add))
        barrier.changed(700_000_000)
        assertFalse(barrier.observe(tap, 700_000_080, redraws::add).usable)
    }
}
