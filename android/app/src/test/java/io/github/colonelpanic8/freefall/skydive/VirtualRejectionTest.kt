package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.PortalCommandFailure
import io.github.colonelpanic8.freefall.control.ScreenPoint
import io.github.colonelpanic8.freefall.control.ScreenPrimitives
import io.github.colonelpanic8.freefall.control.openVirtualApp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualRejectionTest {
    private val text = ScreenPrimitives.inputCommand("测试", false)
    private val launch = openVirtualApp("计算器")
    private val tap = ScreenPrimitives.tap(ScreenPoint(250, 137))

    @Test
    fun `only confirmed focus refusals can drop a single text step`() {
        for (reason in listOf(
            "no focused window on the requested display",
            "text focus did not stabilize",
            "no editable text field is focused",
        )) {
            val refusal = PortalCommandFailure(reason, dispatched = false)
            assertTrue(rejectVirtualStep(text, refusal))
            assertFalse(rejectVirtualStep(launch, refusal))
            assertFalse(rejectVirtualStep(tap, refusal))
            assertFalse(rejectVirtualStep(text, PortalCommandFailure(reason, dispatched = true)))
        }
    }

    @Test
    fun `keep fatal delivery and sensitive failures fatal`() {
        for (reason in listOf("input outcome unknown", "cannot safely insert into a password field", "text target changed", "unknown")) {
            val refusal = PortalCommandFailure(reason, dispatched = false)
            assertFalse(rejectVirtualStep(text, refusal))
            assertFalse(rejectVirtualStep(launch, refusal))
        }
        assertFalse(rejectVirtualStep(launch, PortalCommandFailure("app candidates shown", dispatched = true)))
    }

    @Test
    fun `virtual command cannot be invoked via ordinary Shizuku or a TV`() {
        val screen = SkydiveDisplay(576, 1280, 720, 1600)
        val open = Json.parseToJsonElement("""{"type":"computer.text","text":"@ff OPEN 计算器"}""").jsonObject
        val parser = SkydiveCommands(screen, supportsPinch = true, virtualApps = true)
        val input = parser.parse(open) as ScreenCommand.Input
        assertEquals(launch, input.command)
        assertTrue(parser.isLocalGesture(open))
        assertFalse(input.detail.contains("计算器"))
        assertTrue(runCatching { SkydiveCommands(screen, supportsPinch = true).parse(open) }.isFailure)
        assertTrue(runCatching { SkydiveCommands(screen, true, true, true).parse(open) }.isFailure)
    }

    @Test
    fun `guidance includes local and visual paths only on the virtual display`() {
        fun instructions(virtual: Boolean) =
            SkydivePrompts.context(
                SkydiveDisplay(576, 1280, 720, 1600),
                SkydiveSignaling.Replies.IN_APP,
                supportsPinch = true,
                virtualDisplay = virtual,
            )
        assertTrue(instructions(true).contains("@ff open 计算器"))
        assertTrue(instructions(true).contains("scroll"))
        assertFalse(instructions(false).contains("@ff open"))
    }
}
