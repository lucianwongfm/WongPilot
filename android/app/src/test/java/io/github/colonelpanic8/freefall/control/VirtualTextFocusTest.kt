package io.github.colonelpanic8.freefall.control

import android.view.accessibility.AccessibilityWindowInfo
import io.github.colonelpanic8.freefall.control.ShizukuPrimitives.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class VirtualTextFocusTest {
    private val app = TextWindow(21, 7, AccessibilityWindowInfo.TYPE_APPLICATION, focused = false, active = true)
    private val ime = TextWindow(42, 7, AccessibilityWindowInfo.TYPE_INPUT_METHOD, focused = true, active = false)
    private val owner = TextWindow(21, 7, AccessibilityWindowInfo.TYPE_APPLICATION, focused = true, active = true)
    private var time = 0L
    private var reads = 0

    private fun sample(
        window: TextWindow,
        field: Int? = null,
        packageName: String = "app",
    ) = TextFocusSample(window.display, window.id, packageName, window.focused, field, field != null, false)

    private fun gate(
        checkOpen: () -> Unit = {},
        read: (Int) -> TextFocusRead<Int>?,
    ) = TextFocusGate(7, { read(++reads) }, checkOpen, { time }, { time += it })

    private fun blocked(
        reason: String,
        operation: () -> Unit,
    ) {
        val error = assertThrows(Failure::class.java) { operation() }
        assertEquals(reason, error.message)
        assertFalse(error.dispatched)
        assertFalse(error.recoverable)
    }

    @Test
    fun `keyboard can only anchor a unique virtual app with no field`() {
        assertSame(app, textApplicationWindow(7, listOf(ime, app)))
        assertNull(textApplicationWindow(7, listOf(ime)))
        val physicalApp = TextWindow(21, 0, app.type, focused = false, active = true)
        val physicalIme = TextWindow(42, 0, ime.type, focused = true, active = false)
        assertNull(textApplicationWindow(0, listOf(physicalApp, physicalIme)))
        assertNull(textApplicationWindow(7, listOf(physicalIme, app)))
        assertNull(textApplicationWindow(7, listOf(ime, physicalApp)))
        assertNull(textApplicationWindow(7, listOf(ime, owner)))
    }

    @Test
    fun `overlays ambiguous active apps and unverified targets are never used to recover focus`() {
        val overlay = TextWindow(13, 7, AccessibilityWindowInfo.TYPE_SYSTEM, focused = true, active = false)
        val other = TextWindow(22, 7, app.type, focused = false, active = true)
        val inactive = TextWindow(21, 7, app.type, focused = false, active = false)
        assertNull(textApplicationWindow(7, listOf(overlay, app)))
        assertNull(textApplicationWindow(7, listOf(ime, app, other)))
        assertNull(textApplicationWindow(7, listOf(ime, inactive)))
        assertNull(textApplicationWindow(7, listOf(ime, app, inactive)))
        assertNull(textApplicationWindow(7, listOf(owner, other)))
        assertNull(textApplicationWindow(7, emptyList()))
    }

    @Test
    fun `same virtual app survives slow IME startup then confirms the field before one edit`() {
        val monitor =
            gate { index ->
                when (index) {
                    1 -> sample(owner)
                    in 2..13 -> textApplicationWindow(7, listOf(ime, app))?.let { sample(it) }
                    else -> sample(owner, 3)
                }
            }
        val field = monitor.awaitStableField()
        assertEquals(3, field)
        assertEquals(15, reads)
        assertEquals(630L, time)
        val writes = mutableListOf<String>()
        FocusedTextField(7, "", 0, 0).edit(7, "你好", false, writes::add, { error("cursor") }) {
            assertEquals(field, monitor.currentField())
        }
        assertEquals(listOf("你好"), writes)
    }

    @Test
    fun `an unknown window cannot be replaced by a subsequent virtual app`() {
        val monitor = gate { if (it == 1) null else sample(owner, 3) }
        blocked("no focused window on the requested display") { monitor.awaitStableField() }
        assertEquals(1, reads)
    }

    @Test
    fun `late virtual window and delayed IME focus allow exactly one Chinese edit`() {
        val inactive = TextWindow(21, 7, app.type, focused = false, active = false)
        val monitor =
            gate {
                when (it) {
                    1 -> pendingVirtualWindow(7, emptyList())
                    2 -> pendingVirtualWindow(7, listOf(ime))
                    3 -> pendingVirtualWindow(7, listOf(inactive, ime))
                    4 -> PendingTextWindow(7, 21)
                    5 -> sample(app)
                    else -> sample(owner, 3)
                }
            }
        assertEquals(3, monitor.awaitStableField())
        assertEquals(7, reads)
        assertEquals(270L, time)
        val writes = mutableListOf<String>()
        FocusedTextField(7, "", 0, 0).edit(7, "计算器", false, writes::add, { error("cursor") }) {
            assertEquals(3, monitor.currentField())
        }
        assertEquals(listOf("计算器"), writes)
    }

    @Test
    fun `never treat other displays overlays or ambiguous windows as temporarily missing`() {
        val inactive = TextWindow(21, 7, app.type, focused = false, active = false)
        val overlay = TextWindow(13, 7, AccessibilityWindowInfo.TYPE_SYSTEM, focused = true, active = false)
        val foreign = TextWindow(21, 0, app.type, focused = false, active = false)
        val other = TextWindow(22, 7, app.type, focused = false, active = false)
        assertNull(pendingVirtualWindow(0, emptyList()))
        assertNull(pendingVirtualWindow(7, listOf(foreign)))
        assertNull(pendingVirtualWindow(7, listOf(overlay, inactive)))
        assertNull(pendingVirtualWindow(7, listOf(inactive, other)))
        assertNull(pendingVirtualWindow(7, listOf(ime, ime)))
        assertNull(pendingVirtualWindow(7, listOf(owner, ime)))
        assertNull(pendingVirtualWindow(7, listOf(app, inactive)))
        val monitor = gate { if (it == 1) pendingVirtualWindow(7, listOf(overlay)) else sample(owner, 3) }
        blocked("no focused window on the requested display") { monitor.awaitStableField() }
        assertEquals(1, reads)
    }

    @Test
    fun `a pending window pins its identity even before it has a root`() {
        val other = TextWindow(22, 7, app.type, focused = true, active = true)
        for (changed in listOf(PendingTextWindow(7, 22), PendingTextWindow(7, null), sample(other, 3))) {
            val monitor = gate { if (it % 2 == 1) PendingTextWindow(7, 21) else changed }
            blocked("text target changed") { monitor.awaitStableField() }
        }
        val crossDisplay = gate { PendingTextWindow(0, 21) }
        blocked("the focused field is on another display") { crossDisplay.awaitStableField() }
        assertEquals(7, reads)
    }

    @Test
    fun `a missing root cannot replace a known package`() {
        val replacement =
            gate {
                when (it) {
                    1 -> sample(app)
                    2 -> PendingTextWindow(7, 21)
                    else -> sample(owner, 3, "other")
                }
            }
        blocked("text target changed") { replacement.awaitStableField() }
        assertEquals(3, reads)
    }

    @Test
    fun `a missing root during final validation cannot reacquire the field or write`() {
        val monitor = gate { if (it == 3) PendingTextWindow(7, 21) else sample(owner, 3) }
        assertEquals(3, monitor.awaitStableField())
        val writes = mutableListOf<String>()
        blocked("no focused window on the requested display") {
            FocusedTextField(7, "", 0, 0).edit(7, "测试", false, writes::add, { error("cursor") }) {
                monitor.currentField()
            }
        }
        assertEquals(0, writes.size)
        assertEquals(3, reads)
    }

    @Test
    fun `a pending window cannot grant access to a password field`() {
        val monitor =
            gate {
                if (it == 1) {
                    PendingTextWindow(7, null)
                } else {
                    TextFocusSample(7, 21, "app", true, 3, editable = true, password = true)
                }
            }
        blocked("cannot safely insert into a password field") { monitor.awaitStableField() }
        assertEquals(2, reads)
    }

    @Test
    fun `windowless virtual startup expires in the original budget without writing`() {
        val monitor = gate { pendingVirtualWindow(7, emptyList()) }
        blocked("no focused window on the requested display") { monitor.awaitStableField() }
        assertEquals(21, reads)
        assertEquals(900L, time)
    }

    @Test
    fun `a closing lease stops the missing window poll`() {
        val monitor = gate(checkOpen = { check(time < 90L) }) { pendingVirtualWindow(7, emptyList()) }
        blocked("text focus check interrupted") { monitor.awaitStableField() }
        assertEquals(2, reads)
    }

    @Test
    fun `virtual target must stay the same app and window during startup`() {
        val replacement = TextWindow(22, 7, app.type, focused = true, active = true)
        for (changed in listOf(sample(replacement, 3), sample(owner, 3, "other"))) {
            val monitor = gate { if (it % 2 == 1) sample(app) else changed }
            blocked("text target changed") { monitor.awaitStableField() }
        }
        val physical = TextWindow(21, 0, app.type, focused = true, active = true)
        val wrongDisplay = gate { if (it % 2 == 1) sample(app) else sample(physical, 3) }
        blocked("the focused field is on another display") { wrongDisplay.awaitStableField() }
    }

    @Test
    fun `after binding any focus loss or field change blocks virtual dispatch immediately`() {
        for (changed in listOf(sample(app), sample(owner), sample(owner, 4))) {
            val monitor = gate { if (it % 2 == 1) sample(owner, 3) else changed }
            blocked("text target changed") { monitor.awaitStableField() }
        }
        assertEquals(6, reads)
    }

    @Test
    fun `virtual focus waiting respects session closure and never retries`() {
        val monitor = gate(checkOpen = { check(time < 90L) }) { sample(app) }
        blocked("text focus check interrupted") { monitor.awaitStableField() }
        assertEquals(2, reads)
        assertEquals(90L, time)
    }

    @Test
    fun `virtual focus expires even when a keyboard keeps the app active`() {
        val monitor = gate { sample(app) }
        blocked("text focus did not stabilize") { monitor.awaitStableField() }
        assertEquals(21, reads)
        assertEquals(900L, time)
    }
}
