package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.IME_NOT_READY
import io.github.colonelpanic8.freefall.control.ShizukuControlHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneActionLogTest {
    private val tap = PhoneActionStep(4, "click", "Tap (225, 1937)", "ok", 51, "shizuku")

    @Test
    fun auxiliaryInputIsLabeledOnlyWhenUsedAndConfirmed() {
        val step = tap.copy(kind = "text", detail = "12345上山打老虎", auxiliaryInput = true)
        assertTrue(step.phoneLogLine().contains("辅助输入已核对"))
        assertFalse(step.phoneLogLine().contains(step.detail))
        val refusal = step.copy(status = "not_dispatched", reason = IME_NOT_READY).phoneLogLine()
        assertTrue(refusal.contains("尚未连接到键盘输入框"))
        assertTrue(refusal.contains("辅助输入"))
        assertFalse(refusal.contains("已核对"))
        assertFalse(step.copy(auxiliaryInput = false).phoneLogLine().contains("辅助输入"))
    }

    @Test
    fun `tap shows its position and actual dispatch and waiting times`() {
        val log = tap.copy(waitMs = 280, retried = true).phoneLogLine()
        assertTrue(log.contains("#4  [派发成功] 点击 (225, 1937)"))
        assertTrue(log.contains("等待画面 280 ms"))
        assertTrue(log.contains("执行 51 ms"))
        assertTrue(log.contains("Shizuku"))
        assertTrue(log.contains("已重试一次"))
        assertFalse(tap.phoneLogLine().contains("重试"))
    }

    @Test
    fun `skipped tap explains the reason for current and previous log formats`() {
        val skipped = tap.copy(status = "not_dispatched", detail = "Tap skipped: Screen or target changed")
        assertTrue(skipped.phoneLogLine().contains("[未派发] 点击"))
        assertTrue(skipped.phoneLogLine().contains("页面或目标位置已变化"))
        val specific = skipped.copy(reason = "Tap retry target changed").phoneLogLine()
        assertTrue(specific.contains("再次派发前发现目标位置已变化"))
        assertFalse(specific.contains("页面或目标位置已变化"))
    }

    @Test
    fun `unknown outcome requests verification only and hides raw text`() {
        val step =
            tap.copy(
                kind = "text",
                status = "outcome_unknown",
                detail = "Tap (225, 1937)",
                reason = ShizukuControlHost.HELPER_TIMEOUT_DURING_INPUT,
            )
        val log = step.phoneLogLine()
        assertTrue(log.contains("[结果未知] 输入文字"))
        assertTrue(log.contains("输入时 Shizuku 辅助服务超时"))
        assertTrue(log.contains("请先核对屏幕"))
        assertFalse(log.contains("重试"))
        assertFalse(log.contains("225"))
        assertFalse(log.contains("try again"))
    }

    @Test
    fun `focus failures are local labels only`() {
        val step = tap.copy(kind = "text", status = "not_dispatched", detail = "私人消息", reason = "text focus did not stabilize")
        assertTrue(step.phoneLogLine().contains("输入焦点未稳定"))
        assertFalse(step.phoneLogLine().contains("私人消息"))
        assertEquals("text target changed", safePhoneReason("text target changed"))
        assertNull(safePhoneReason("text target changed 私人消息"))
        assertNull(safePhoneReason(null))
    }

    @Test
    fun `no arbitrary field data can appear in log lines`() {
        val secret = "私人消息-123"
        val step = PhoneActionStep(2, secret, secret, secret, backend = secret, reason = secret)
        assertFalse(step.phoneLogLine().contains(secret))
        assertFalse(step.copy(kind = "text", detail = secret).phoneLogLine().contains(secret))
        val invalid = step.copy(kind = "click", detail = "Tap (42, 31) $secret")
        assertFalse(invalid.phoneLogLine().contains("42"))
        assertFalse(invalid.phoneLogLine().contains(secret))
        assertFalse(step.copy(kind = "click", detail = "Tap skipped: $secret", reason = null).phoneLogLine().contains(secret))
    }
}
