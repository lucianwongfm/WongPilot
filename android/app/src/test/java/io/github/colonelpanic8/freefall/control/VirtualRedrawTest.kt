package io.github.colonelpanic8.freefall.control

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualRedrawTest {
    private val redraw = VirtualRedraw()
    private val input = 1_000_000_000L

    @Test
    fun `normal captures leave first frame and fresh buffers alone`() {
        assertFalse(redraw.needsRedraw(0L, null, 0L, 0L, input, 0L))
        assertFalse(redraw.needsRedraw(1L, input, 0L, 0L, input, 0L))
        assertFalse(redraw.needsRedraw(2L, input + 1L, 1L, input, input + 500_000_000L, 0L))
    }

    @Test
    fun `static display permits one extra composition per matching request sequence`() {
        assertTrue(redraw.needsRedraw(7L, input + 1L, 6L, input, input + 150_000_000L, 7L))
        assertFalse(redraw.needsRedraw(7L, input + 1L, 6L, input, input + 180_000_000L, 7L))
        assertFalse(redraw.needsRedraw(8L, input + 2L, 6L, input, input + 260_000_000L, 7L))
        assertTrue(redraw.needsRedraw(8L, input + 2L, 6L, input, input + 400_000_000L, 8L))
    }

    @Test
    fun `invalid or stale requests never replace a newer image`() {
        assertFalse(redraw.needsRedraw(7L, input, 0L, 0L, input, -1L))
        assertFalse(redraw.needsRedraw(7L, null, 0L, 0L, input, 7L))
        assertFalse(redraw.needsRedraw(7L, input, 0L, 0L, input, 8L))
        assertFalse(redraw.needsRedraw(7L, input, 0L, 0L, input, 6L))
        assertTrue(redraw.needsRedraw(7L, input, 0L, 0L, input, 7L))
    }

    @Test
    fun `no-op fallback still waits 350ms and runs only once per input`() {
        assertFalse(redraw.needsRedraw(4L, input, 4L, input, input + 349_999_999L, 0L))
        assertTrue(redraw.needsRedraw(4L, input, 4L, input, input + 350_000_000L, 0L))
        assertFalse(redraw.needsRedraw(4L, input, 4L, input, input + 900_000_000L, 0L))
        assertTrue(redraw.needsRedraw(5L, input + 1L, 4L, input, input + 950_000_000L, 5L))
        val next = input + 1_000_000_000L
        assertTrue(redraw.needsRedraw(6L, next, 5L, next, next + 350_000_000L, 0L))
    }
}
