package io.github.colonelpanic8.freefall.ui

import io.github.colonelpanic8.freefall.control.ScreenControlStatus
import io.github.colonelpanic8.freefall.control.ScreenRouteStatus
import io.github.colonelpanic8.freefall.control.ShizukuControlHost
import io.github.colonelpanic8.freefall.data.FreefallSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLabelsTest {
    @Test
    fun effortLabelsKeepTheirProtocolOrder() {
        assertEquals(listOf("无", "极低", "低", "中", "高", "极高"), FreefallSettings.EFFORTS.map(::effortName))
        assertEquals("new-value", effortName("new-value"))
    }

    @Test
    fun accessStatesRemainDistinctAndDoNotChangeReadiness() {
        val allowed = ScreenControlStatus(shizukuAccess = ShizukuControlHost.ALLOWED)
        val pending = allowed.copy(shizukuAccess = ShizukuControlHost.NOT_ALLOWED)
        assertTrue(settingsStatus(checkNotNull(allowed.shizukuAccess)).contains("已获授权"))
        assertTrue(settingsStatus(checkNotNull(pending.shizukuAccess)).contains("尚未获授权"))
        assertTrue(allowed.shizukuReady)
        assertFalse(pending.shizukuReady)
        assertTrue(settingsStatus(ShizukuControlHost.HELPER_TIMEOUT_DURING_INPUT).contains("先核对屏幕"))
    }

    @Test
    fun modeSwitchHidesThePreviousRoutesUntilTheNewProbeCompletes() {
        val main = ScreenRouteStatus("independent", "无障碍独立模式", ScreenRouteStatus.Health.READY, "已连接")
        val shizuku = main.copy(id = "shizuku")
        val enhanced = ScreenControlStatus(listOf(shizuku, main.copy(id = "portal")), ShizukuControlHost.ALLOWED)
        val independent = ScreenControlStatus(listOf(main))
        assertEquals("independent", independent.forSelectedMode(true).activeRoute?.id)
        assertEquals("shizuku", enhanced.forSelectedMode(false).activeRoute?.id)
        assertFalse(independent.forSelectedMode(false).ready)
        assertFalse(enhanced.forSelectedMode(true).ready)
        assertFalse(enhanced.forSelectedMode(true).shizukuReady)
        assertFalse(ScreenControlStatus(listOf(main, shizuku)).forSelectedMode(true).ready)
    }

    @Test
    fun knownDiagnosticsKeepPortAndIdentityWarningsWithoutEchoingRawErrors() {
        assertEquals("已连接到端口 8080。", settingsStatus("Connected on port 8080."))
        assertTrue(settingsStatus("Portal is not responding on 127.0.0.1:65535.").contains("127.0.0.1:65535"))
        val changed = "The TV's identity changed. If you reset it, forget it here and pair again."
        assertTrue(tvPairingMessage(changed).contains("身份已变更"))
        assertFalse(tvPairingMessage("The TV refused the connection: PRIVATE").contains("PRIVATE"))
        assertFalse(settingsStatus("Connected on port PRIVATE.").contains("PRIVATE"))
    }
}
