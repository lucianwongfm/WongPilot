package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.auth.SubscriptionAccess
import io.github.colonelpanic8.freefall.auth.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SkydivePromptsTest {
    private data class Mode(
        val name: String,
        val replies: SkydiveSignaling.Replies,
        val pinch: Boolean,
        val virtualDisplay: Boolean = false,
        val tts: Boolean = false,
        val notifications: String? = null,
        val television: Boolean = false,
    )

    private val modes =
        listOf(
            Mode("screen share over Shizuku", SkydiveSignaling.Replies.OVERLAY, pinch = true),
            Mode("screen share over Portal", SkydiveSignaling.Replies.IN_APP, pinch = false),
            Mode("main screen voice assistant", SkydiveSignaling.Replies.OVERLAY, pinch = true, tts = true),
            Mode("television", SkydiveSignaling.Replies.IN_APP, pinch = false, television = true),
            Mode("virtual display", SkydiveSignaling.Replies.IN_APP, pinch = true, virtualDisplay = true),
            Mode(
                "virtual voice assistant",
                SkydiveSignaling.Replies.IN_APP,
                pinch = true,
                virtualDisplay = true,
                tts = true,
                notifications = "Recent notifications: none",
            ),
        )

    private fun Mode.context(customInstructions: String): String {
        val payload =
            SkydiveSignaling(
                access = SubscriptionAccess { error("No network") },
                effort = "low",
                replies = replies,
                virtualDisplay = virtualDisplay,
                ttsReplies = tts,
                notificationsSummary = { notifications },
                customInstructions = customInstructions,
                television = television,
            ).payload("offer", "", SkydiveDisplay(640, 1152, 1080, 1920), pinch)
        return Json
            .parseToJsonElement(payload.toString())
            .jsonObject
            .getValue("session")
            .jsonObject
            .str("context")
            .orEmpty()
    }

    @Test
    fun `only main phone sessions separate editor focus from typing and submitting`() {
        val rules =
            listOf(
                "Locate the search field",
                "chat input for a message to the verified recipient",
                "Moments body for a post",
                "text area at the top (搜索本地或网络结果). Avoid the microphone, 按住说话 问AI",
                "a left speaker icon or the hint 可按住 转文字 indicates text mode",
                "Leave the icon alone and target the center of the message field",
                "Only in voice mode (keyboard icon or a 按住说话 button replacing the field)",
                "keyboard switch once. Wait for a fresh frame and verify the text field appeared",
                "Never toggle back and forth. If the mode is unclear, stop and ask the user",
                "Tap once inside the intended editor as a separate action",
                "Wait for a fresh frame showing a caret or keyboard",
                "issuing computer.text alone",
                "Keep digits and Chinese together in one computer.text action",
                "Never type a numeric prefix separately",
                "only with explicit user authorization",
                "verifying the exact draft and recipient or audience",
                "Never queue Enter, Send or Publish with typing",
                "without repeating or submitting",
            )
        for (mode in modes) {
            val context = mode.context("")
            for (rule in rules) {
                assertEquals("${mode.name} / $rule", !mode.virtualDisplay && !mode.television, context.contains(rule))
            }
        }
    }

    @Test
    fun `blank custom instructions add nothing in any session mode`() {
        for (mode in modes) {
            val plain = mode.context("")
            assertFalse(mode.name, plain.contains(SkydivePrompts.LIVE_CUSTOM_INSTRUCTIONS))
            assertEquals(mode.name, plain, mode.context(" \n\t "))
        }
    }

    @Test
    fun `custom instructions end the context verbatim in every session mode`() {
        val instructions =
            """
            Reply in "Español".

            To log water:
              1. Open Health → {width}
              2. Use computer.text only for typing into an app.
            """.trimIndent()
        for (mode in modes) {
            assertEquals(
                mode.name,
                "${mode.context("")}\n\n${SkydivePrompts.LIVE_CUSTOM_INSTRUCTIONS}\n$instructions",
                mode.context("\n  $instructions \n"),
            )
        }
    }
}
